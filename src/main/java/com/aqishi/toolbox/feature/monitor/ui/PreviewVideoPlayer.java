package com.aqishi.toolbox.feature.monitor.ui;

import com.aqishi.toolbox.feature.monitor.application.VideoPlayer;
import com.aqishi.toolbox.feature.monitor.domain.VideoSource;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Default player supporting live HTTP(S) snapshot polling via a shared daemon scheduler,
 * while non-HTTP demo streams stay lightweight with zero idle timer redraws.
 */
final class PreviewVideoPlayer implements VideoPlayer {

    private static final ScheduledExecutorService SHARED_FETCHER =
            Executors.newSingleThreadScheduledExecutor(DaemonThreads.factory("video-snapshot"));

    private final VideoSource source;
    private final Runnable frameListener;
    private final boolean httpSnapshot;

    private volatile boolean playing;
    private volatile boolean closed;
    private volatile BufferedImage latestFrame;
    private ScheduledFuture<?> pollTask;

    PreviewVideoPlayer(VideoSource source, Runnable frameListener) {
        this.source = source;
        this.frameListener = frameListener;
        String url = source == null || source.url() == null ? "" : source.url().trim().toLowerCase(Locale.ROOT);
        this.httpSnapshot = url.startsWith("http://") || url.startsWith("https://");
    }

    @Override
    public synchronized void start() {
        if (closed || playing) {
            return;
        }
        playing = true;
        if (httpSnapshot) {
            pollTask = SHARED_FETCHER.scheduleWithFixedDelay(
                    this::fetchSnapshot, 0L, 1500L, TimeUnit.MILLISECONDS);
        } else {
            SwingUtilities.invokeLater(frameListener);
        }
    }

    private void fetchSnapshot() {
        if (closed || !playing) {
            return;
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(source.url().trim());
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(3500);
            if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                try (InputStream is = conn.getInputStream()) {
                    BufferedImage img = ImageIO.read(is);
                    if (img != null && !closed && playing) {
                        latestFrame = img;
                        SwingUtilities.invokeLater(frameListener);
                    }
                }
            }
        } catch (Exception ignored) {
            // Transient snapshot fetch errors keep last good frame or fallback placeholder
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @Override
    public synchronized void stop() {
        playing = false;
        cancelPollTask();
        SwingUtilities.invokeLater(frameListener);
    }

    @Override
    public boolean isPlaying() {
        return !closed && playing;
    }

    @Override
    public BufferedImage frame() {
        return latestFrame;
    }

    @Override
    public synchronized void close() {
        closed = true;
        playing = false;
        latestFrame = null;
        cancelPollTask();
    }

    private void cancelPollTask() {
        ScheduledFuture<?> task = pollTask;
        pollTask = null;
        if (task != null) {
            task.cancel(true);
        }
    }
}
