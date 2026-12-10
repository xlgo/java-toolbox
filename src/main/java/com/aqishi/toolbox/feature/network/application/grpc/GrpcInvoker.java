package com.aqishi.toolbox.feature.network.application.grpc;

import com.aqishi.toolbox.feature.network.domain.grpc.GrpcRequest;
import com.aqishi.toolbox.feature.network.domain.grpc.GrpcResponse;
import com.aqishi.toolbox.util.I18n;
import io.grpc.*;
import io.grpc.okhttp.OkHttpChannelBuilder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * gRPC 动态调用服务。
 * 支持 Unary（一元调用）与 Server Streaming（服务端流式调用），
 * 提供元数据 Header 注入、超时控制、主动取消及通道生命周期管理。
 */
public final class GrpcInvoker implements AutoCloseable {

    private final Map<String, ManagedChannel> channelPool = new ConcurrentHashMap<>();

    public interface StreamCallback {
        void onMessage(int index, byte[] data);
    }

    /**
     * 执行 gRPC 调用。
     *
     * @param request        请求参数
     * @param streamCallback 流式消息回调（可选，为 null 时仅收集到 GrpcResponse 中）
     * @param activeCallHolder 用于让调用方持有当前 ClientCall 句柄以便随时 cancel
     * @return CompletableFuture 包含调用结果
     */
    public CompletableFuture<GrpcResponse> invoke(
            GrpcRequest request,
            StreamCallback streamCallback,
            Consumer<Runnable> activeCallHolder
    ) {
        Metadata headers = requestHeaders(request.metadata());
        CompletableFuture<GrpcResponse> future = new CompletableFuture<>();
        long startTime = System.currentTimeMillis();

        ManagedChannel channel;
        try {
            channel = getOrCreateChannel(request.host(), request.port(), request.useTls());
        } catch (Exception e) {
            future.complete(new GrpcResponse(
                    Status.Code.UNAVAILABLE.value(),
                    Status.Code.UNAVAILABLE.name(),
                    I18n.get("tool.grpc.connect.failed", e.getMessage()),
                    0,
                    null,
                    null,
                    null
            ));
            return future;
        }

        MethodDescriptor.Marshaller<byte[]> marshaller = new MethodDescriptor.Marshaller<>() {
            @Override
            public InputStream stream(byte[] value) {
                return new ByteArrayInputStream(value == null ? new byte[0] : value);
            }

            @Override
            public byte[] parse(InputStream stream) {
                try {
                    return stream.readAllBytes();
                } catch (IOException e) {
                    throw new RuntimeException(I18n.get("tool.grpc.read.failed"), e);
                }
            }
        };

        MethodDescriptor.MethodType methodType = request.serverStreaming()
                ? MethodDescriptor.MethodType.SERVER_STREAMING
                : MethodDescriptor.MethodType.UNARY;

        MethodDescriptor<byte[], byte[]> methodDescriptor = MethodDescriptor.<byte[], byte[]>newBuilder()
                .setType(methodType)
                .setFullMethodName(MethodDescriptor.generateFullMethodName(request.fullServiceName(), request.methodName()))
                .setRequestMarshaller(marshaller)
                .setResponseMarshaller(marshaller)
                .build();

        int timeoutSec = request.timeoutSeconds() > 0 ? request.timeoutSeconds() : 15;
        CallOptions callOptions = CallOptions.DEFAULT.withDeadlineAfter(timeoutSec, TimeUnit.SECONDS);

        ClientCall<byte[], byte[]> call = channel.newCall(methodDescriptor, callOptions);
        List<byte[]> receivedMessages = Collections.synchronizedList(new ArrayList<>());
        Map<String, String> receivedTrailers = new ConcurrentHashMap<>();
        AtomicBoolean completed = new AtomicBoolean(false);

        ClientCall.Listener<byte[]> listener = new ClientCall.Listener<>() {
            @Override
            public void onHeaders(Metadata responseHeaders) {
                extractMetadata(responseHeaders, receivedTrailers);
            }

            @Override
            public void onMessage(byte[] message) {
                receivedMessages.add(message);
                if (streamCallback != null) {
                    streamCallback.onMessage(receivedMessages.size(), message);
                }
                if (request.serverStreaming()) {
                    call.request(1);
                }
            }

            @Override
            public void onClose(Status status, Metadata trailers) {
                if (completed.compareAndSet(false, true)) {
                    long duration = System.currentTimeMillis() - startTime;
                    extractMetadata(trailers, receivedTrailers);

                    byte[] lastResponse = receivedMessages.isEmpty() ? new byte[0] : receivedMessages.get(0);
                    future.complete(new GrpcResponse(
                            status.getCode().value(),
                            status.getCode().name(),
                            status.getDescription() != null ? status.getDescription() : "",
                            duration,
                            lastResponse,
                            new ArrayList<>(receivedMessages),
                            receivedTrailers
                    ));
                }
            }
        };

        try {
            call.start(listener, headers);
            call.sendMessage(request.requestBytes());
            call.halfClose();
            call.request(request.serverStreaming() ? 1 : 2);
            if (activeCallHolder != null) {
                activeCallHolder.accept(() -> call.cancel(I18n.get("tool.grpc.call.cancelReason"), null));
            }
        } catch (RuntimeException error) {
            call.cancel(null, error);
            throw error;
        }

        return future;
    }

    private static Metadata requestHeaders(Map<String, String> values) {
        Metadata headers = new Metadata();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank()) {
                Metadata.Key<String> key = Metadata.Key.of(entry.getKey().trim(), Metadata.ASCII_STRING_MARSHALLER);
                headers.put(key, Objects.toString(entry.getValue(), ""));
            }
        }
        return headers;
    }

    private static void extractMetadata(Metadata metadata, Map<String, String> target) {
        if (metadata == null) return;
        for (String key : metadata.keys()) {
            if (key.endsWith(Metadata.BINARY_HEADER_SUFFIX)) {
                Metadata.Key<byte[]> binKey = Metadata.Key.of(key, Metadata.BINARY_BYTE_MARSHALLER);
                byte[] bytes = metadata.get(binKey);
                if (bytes != null) {
                    target.put(key, Base64.getEncoder().encodeToString(bytes));
                }
            } else {
                Metadata.Key<String> asciiKey = Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER);
                String val = metadata.get(asciiKey);
                if (val != null) {
                    target.put(key, val);
                }
            }
        }
    }

    private ManagedChannel getOrCreateChannel(String host, int port, boolean useTls) {
        String key = host + ":" + port + ":" + useTls;
        return channelPool.computeIfAbsent(key, k -> {
            OkHttpChannelBuilder builder = OkHttpChannelBuilder.forAddress(host, port);
            if (useTls) {
                builder.useTransportSecurity();
            } else {
                builder.usePlaintext();
            }
            return builder.build();
        });
    }

    @Override
    public void close() {
        for (ManagedChannel ch : channelPool.values()) {
            try {
                ch.shutdownNow().awaitTermination(1, TimeUnit.SECONDS);
            } catch (Exception ignored) {}
        }
        channelPool.clear();
    }
}
