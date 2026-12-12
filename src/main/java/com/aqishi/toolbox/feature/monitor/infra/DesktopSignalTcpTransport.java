package com.aqishi.toolbox.feature.monitor.infra;

import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.util.I18n;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/** TCP signaling uses a four-byte big-endian length followed by UTF-8 JSON. */
final class DesktopSignalTcpTransport implements DesktopSignalClient.Transport {
    private static final int MAX_FRAME_BYTES = 128 * 1024;
    private static final int CONNECT_TIMEOUT_MILLIS = 10_000;
    private static final int IDLE_TIMEOUT_MILLIS = 65_000;

    private final DesktopSignalClient client;
    private final String host;
    private final int port;
    private final boolean secure;
    private final Socket socket = new Socket();
    private final BlockingQueue<byte[]> outbound = new ArrayBlockingQueue<>(16);
    private volatile boolean closed;
    private volatile boolean open;
    private boolean started;
    private Thread writer;

    DesktopSignalTcpTransport(URI uri, DesktopSignalClient client) {
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw new IllegalArgumentException(I18n.get("remote_desktop.signal_tcp_url"));
        }
        this.client = client;
        String address = uri.getHost();
        this.host = address.startsWith("[") ? address.substring(1, address.length() - 1) : address;
        this.port = uri.getPort() < 0 ? 21702 : uri.getPort();
        this.secure = "tls".equals(uri.getScheme());
    }

    @Override public synchronized void connect() {
        if (started || closed) {
            throw new IllegalStateException("TCP signal connection has already been used");
        }
        started = true;
        DaemonThreads.factory("desktop-signal-tcp-read").newThread(this::readMessages).start();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        open = false;
        outbound.clear();
        if (writer != null) writer.interrupt();
        try {
            socket.close();
        } catch (IOException ignored) {
            // The connection is being torn down.
        }
    }

    @Override public boolean isOpen() {
        return open;
    }

    @Override public synchronized void send(String message) {
        if (!open) {
            throw new IllegalStateException("TCP signal connection is closed");
        }
        byte[] frame = message.getBytes(StandardCharsets.UTF_8);
        if (frame.length == 0 || frame.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Signal frame is outside the allowed size");
        }
        if (!outbound.offer(frame)) {
            close();
            throw new IllegalStateException("TCP signal send queue is full");
        }
    }

    @Override public void ping() {
        send("{\"type\":\"ping\"}");
    }

    private void readMessages() {
        String reason = "";
        try (Socket connected = openSocket()) {
            if (!startWriter(connected)) return;
            client.connected();
            DataInputStream input = new DataInputStream(new BufferedInputStream(connected.getInputStream()));
            while (!closed) {
                int length = input.readInt();
                if (length <= 0 || length > MAX_FRAME_BYTES) {
                    throw new IOException("Invalid TCP signal frame length");
                }
                byte[] message = new byte[length];
                input.readFully(message);
                client.receiveMessage(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(message)).toString());
            }
        } catch (EOFException ignored) {
            // The peer closed the stream.
        } catch (IOException | RuntimeException error) {
            if (!closed) {
                reason = error.getMessage();
                client.connectionError(error);
            }
        } finally {
            boolean remote = !closed;
            close();
            client.disconnected(remote ? 1006 : 1000, reason, remote);
        }
    }

    private Socket openSocket() throws IOException {
        socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLIS);
        socket.setTcpNoDelay(true);
        if (!secure) {
            socket.setSoTimeout(IDLE_TIMEOUT_MILLIS);
            return socket;
        }
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tlsSocket = (SSLSocket) factory.createSocket(socket, host, port, true);
        try {
            SSLParameters parameters = tlsSocket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            tlsSocket.setSSLParameters(parameters);
            tlsSocket.setSoTimeout(CONNECT_TIMEOUT_MILLIS);
            tlsSocket.startHandshake();
            tlsSocket.setSoTimeout(IDLE_TIMEOUT_MILLIS);
            return tlsSocket;
        } catch (IOException | RuntimeException error) {
            try {
                tlsSocket.close();
            } catch (IOException closeError) {
                error.addSuppressed(closeError);
            }
            throw error;
        }
    }

    private synchronized boolean startWriter(Socket connected) throws IOException {
        if (closed) return false;
        DataOutputStream output = new DataOutputStream(new BufferedOutputStream(connected.getOutputStream()));
        writer = DaemonThreads.factory("desktop-signal-tcp-write").newThread(() -> writeMessages(output));
        open = true;
        writer.start();
        return true;
    }

    private void writeMessages(DataOutputStream output) {
        try {
            while (!closed) {
                byte[] frame = outbound.take();
                output.writeInt(frame.length);
                output.write(frame);
                output.flush();
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException error) {
            if (!closed) {
                client.connectionError(error);
                close();
            }
        }
    }
}
