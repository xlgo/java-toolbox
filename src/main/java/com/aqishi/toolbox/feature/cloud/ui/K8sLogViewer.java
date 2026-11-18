package com.aqishi.toolbox.feature.cloud.ui;

import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.aqishi.toolbox.util.UIUtils;
import com.fasterxml.jackson.databind.JsonNode;

import javax.net.ssl.HttpsURLConnection;
import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Pod 日志查看窗口：静态日志分页加载，可选实时追踪（Follow）。
 *
 * <p>从 {@code K8sManagerPanel} 拆出；集群连接参数经 {@link K8sClusterContext} 读取。</p>
 */
final class K8sLogViewer {

    private K8sLogViewer() {
    }

    /** 拉取目标 Pod 的容器列表后打开日志窗口。 */
    static void open(Component parent, K8sClusterContext ctx, String ns, String podName) {
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                String resp = ctx.request("GET",
                        "/api/v1/namespaces/" + encode(ns) + "/pods/" + encode(podName), null);
                JsonNode root = Json.mapper().readTree(resp);
                List<String> list = new ArrayList<>();
                JsonNode specs = root.path("spec").path("containers");
                if (specs.isArray()) {
                    for (JsonNode c : specs) {
                        list.add(c.path("name").asText());
                    }
                }
                return list;
            }

            @Override
            protected void done() {
                try {
                    List<String> containers = get();
                    if (containers.isEmpty()) {
                        UIUtils.error(parent, "找不到容器配置！");
                        return;
                    }
                    show(parent, ctx, ns, podName, containers);
                } catch (Exception ex) {
                    UIUtils.error(parent, "加载 Pod 详情失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    private static void show(Component parent, K8sClusterContext ctx,
                             String ns, String podName, List<String> containers) {
        Window owner = parent instanceof Window w ? w
                : (parent == null ? null : SwingUtilities.getWindowAncestor(parent));
        JDialog dialog = new JDialog(owner, "Pod 日志: " + podName, Dialog.ModalityType.MODELESS);
        dialog.setSize(880, 600);
        dialog.setLocationRelativeTo(owner != null ? owner : parent);
        AutoCloseable windowResource = () -> SwingUtilities.invokeLater(dialog::dispose);
        ctx.transfers().registerResource(windowResource);
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent event) { ctx.transfers().unregisterResource(windowResource); }
        });

        JPanel content = Layouts.page();
        StatusStrip statusStrip = new StatusStrip();
        // 容器选择、追踪开关与加载动作是同一条工具栏，窄窗口下按钮不换行、下拉不被拉宽
        ActionBar top = new ActionBar();
        JComboBox<String> containerCombo = Fields.combo(new String[0], 200);
        for (String c : containers) {
            containerCombo.addItem(c);
        }
        top.left(Fields.label("选择容器 (Container)"));
        top.left(containerCombo);

        JCheckBox previousCheck = Fields.check(I18n.get("cloud.kit.previousLogs"), false);
        top.left(previousCheck);

        JCheckBox followCheck = Fields.check(I18n.get("cloud.kit.followLogs"), false);
        top.left(followCheck);

        JButton loadMoreBtn = Buttons.secondary("加载前500行");
        loadMoreBtn.setEnabled(false);
        top.left(loadMoreBtn);

        JTextArea area = Fields.output(20, 80);
        area.setLineWrap(false);
        CodeEditor editor = CodeEditor.wrap(area, true);
        JScrollPane sp = editor.getScrollPane();

        final int[] currentTailLines = {1000};
        // 跨线程读写的跟随状态：连接在建连之前就要发布，停止时才能断开它。
        // 读超时为 0（持续跟随），interrupt() 解不开阻塞的读取，只有断开套接字才能让线程退出。
        final java.util.concurrent.atomic.AtomicReference<HttpURLConnection> activeConn =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<Thread> activeThread =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.atomic.AtomicBoolean> activeCancel =
                new java.util.concurrent.atomic.AtomicReference<>();
        final Object logBufferLock = new Object();
        final StringBuilder pendingLog = new StringBuilder();
        final Runnable flushPendingLogs = () -> {
            String chunk;
            synchronized (logBufferLock) {
                if (pendingLog.length() == 0) {
                    return;
                }
                chunk = pendingLog.toString();
                pendingLog.setLength(0);
            }
            java.util.concurrent.atomic.AtomicBoolean currentCancel = activeCancel.get();
            if (currentCancel != null && currentCancel.get()) {
                return;
            }
            area.append(chunk);
            trimToLastLines(area, MAX_FOLLOW_LINES);
            area.setCaretPosition(area.getDocument().getLength());
        };
        final javax.swing.Timer followFlushTimer = new javax.swing.Timer(100, e -> flushPendingLogs.run());
        Timers.bindToShowing(content, followFlushTimer, followCheck::isSelected, null);

        JScrollBar verticalBar = sp.getVerticalScrollBar();
        verticalBar.addAdjustmentListener(e -> {
            boolean atTop = (verticalBar.getValue() == 0 && area.getDocument().getLength() > 0);
            loadMoreBtn.setEnabled(atTop && !followCheck.isSelected());
        });

        Runnable stopFollowing = () -> {
            followFlushTimer.stop();
            synchronized (logBufferLock) {
                pendingLog.setLength(0);
            }
            java.util.concurrent.atomic.AtomicBoolean cancel = activeCancel.getAndSet(null);
            if (cancel != null) {
                cancel.set(true);
            }
            final Thread t = activeThread.getAndSet(null);
            final HttpURLConnection conn = activeConn.getAndSet(null);

            if (t != null || conn != null) {
                Thread closer = new Thread(() -> {
                    if (t != null) {
                        t.interrupt();
                    }
                    if (conn != null) {
                        try {
                            conn.disconnect();
                        } catch (Exception ex) {
                            Errors.ignored("断开 K8s 日志追踪连接失败，连接已废弃", ex);
                        }
                    }
                }, "k8s-log-follow-stop");
                closer.setDaemon(true);
                closer.start();
            }
        };

        Runnable startFollowing = () -> {
            String c = (String) containerCombo.getSelectedItem();
            if (c == null) return;
            area.setText("正在开启追踪日志...\n");
            synchronized (logBufferLock) {
                pendingLog.setLength(0);
            }
            java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
            activeCancel.set(cancelled);
            followFlushTimer.start();
            Thread t = new Thread(() -> {
                HttpURLConnection conn = null;
                try {
                    String path = "/api/v1/namespaces/" + encode(ns) + "/pods/" + encode(podName)
                            + "/log?container=" + encode(c) + "&follow=true&tailLines=200";
                    URL url = new URL(ctx.serverUrl().replaceAll("/+$", "") + path);
                    conn = (HttpURLConnection) url.openConnection(java.net.Proxy.NO_PROXY);
                    conn.setInstanceFollowRedirects(false);
                    activeConn.set(conn);
                    if (cancelled.get()) {
                        return;
                    }
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(0); // Infinite read timeout
                    conn.setRequestMethod("GET");
                    if (ctx.token() != null && !ctx.token().trim().isEmpty()) {
                        conn.setRequestProperty("Authorization", "Bearer " + ctx.token());
                    }
                    conn.setRequestProperty("Accept", "application/json");

                    if (conn instanceof HttpsURLConnection) {
                        applyTls((HttpsURLConnection) conn, ctx);
                    }

                    int code = conn.getResponseCode();
                    if (code >= 200 && code < 300) {
                        SwingUtilities.invokeLater(() -> area.setText(""));
                        try (InputStream is = conn.getInputStream();
                             java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(is, StandardCharsets.UTF_8))) {
                            String line;
                            while (!cancelled.get() && (line = reader.readLine()) != null) {
                                synchronized (logBufferLock) {
                                    pendingLog.append(line).append('\n');
                                    if (pendingLog.length() > 512 * 1024) {
                                        int keepFrom = pendingLog.indexOf("\n", pendingLog.length() - 256 * 1024);
                                        if (keepFrom > 0) {
                                            pendingLog.delete(0, keepFrom + 1);
                                        }
                                    }
                                }
                            }
                        }
                        if (!cancelled.get()) {
                            SwingUtilities.invokeLater(flushPendingLogs);
                        }
                    } else {
                        try (InputStream es = conn.getErrorStream();
                             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                            String err = "";
                            if (es != null) {
                                byte[] buf = new byte[4096];
                                int len;
                                while ((len = es.read(buf)) != -1) {
                                    bos.write(buf, 0, len);
                                }
                                err = bos.toString("UTF-8");
                            }
                            final String errMsg = "HTTP " + code + (err.isEmpty() ? "" : ": " + err);
                            SwingUtilities.invokeLater(() -> area.setText("无法追踪日志: " + errMsg));
                        }
                    }
                } catch (Exception ex) {
                    if (!cancelled.get()) {
                        SwingUtilities.invokeLater(() -> {
                            flushPendingLogs.run();
                            area.append("\n[追踪日志断开]: " + ex.getMessage() + "\n");
                        });
                    }
                } finally {
                    if (conn != null) {
                        conn.disconnect();
                    }
                }
            });
            activeThread.set(t);
            t.setDaemon(true);
            t.start();
        };

        Runnable logFetcher = () -> {
            String c = (String) containerCombo.getSelectedItem();
            if (c == null) return;
            boolean previous = previousCheck.isSelected();

            stopFollowing.run();
            if (followCheck.isSelected() && !previous) {
                startFollowing.run();
            } else {
                area.setText("正在加载日志，请稍候...");
                new SwingWorker<String, Void>() {
                    @Override
                    protected String doInBackground() throws Exception {
                        String path = "/api/v1/namespaces/" + encode(ns) + "/pods/" + encode(podName)
                                + "/log?container=" + encode(c) + "&tailLines=" + currentTailLines[0]
                                + (previous ? "&previous=true" : "");
                        return ctx.request("GET", path, null);
                    }

                    @Override
                    protected void done() {
                        try {
                            area.setText(get());
                            statusStrip.clear();
                        } catch (Exception ex) {
                            area.setText("加载日志失败: " + ex.getMessage());
                            statusStrip.error(Errors.describeRoot(ex));
                        }
                    }
                }.execute();
            }
        };

        loadMoreBtn.addActionListener(e -> {
            String c = (String) containerCombo.getSelectedItem();
            if (c == null) return;
            boolean previous = previousCheck.isSelected();

            loadMoreBtn.setEnabled(false);
            currentTailLines[0] += 500;
            area.insert("正在加载历史日志...\n", 0);

            new SwingWorker<String, Void>() {
                @Override
                protected String doInBackground() throws Exception {
                    String path = "/api/v1/namespaces/" + encode(ns) + "/pods/" + encode(podName)
                            + "/log?container=" + encode(c) + "&tailLines=" + currentTailLines[0]
                            + (previous ? "&previous=true" : "");
                    return ctx.request("GET", path, null);
                }

                @Override
                protected void done() {
                    try {
                        String logs = get();
                        int oldLineCount = area.getLineCount();
                        area.setText(logs);
                        int newLineCount = area.getLineCount();
                        int addedLines = newLineCount - oldLineCount;
                        if (addedLines > 0) {
                            try {
                                int offset = area.getLineStartOffset(addedLines);
                                area.setCaretPosition(offset);
                            } catch (Exception ignored) {
                                Errors.ignored("滚动日志视图到新增行失败，不影响日志内容", ignored);
                            }
                        }
                        statusStrip.clear();
                    } catch (Exception ex) {
                        statusStrip.error(Errors.describeRoot(ex));
                    }
                }
            }.execute();
        });

        containerCombo.addActionListener(e -> {
            currentTailLines[0] = 1000;
            logFetcher.run();
        });
        previousCheck.addActionListener(e -> {
            if (previousCheck.isSelected()) {
                followCheck.setSelected(false);
                followCheck.setEnabled(false);
            } else {
                followCheck.setEnabled(true);
            }
            currentTailLines[0] = 1000;
            logFetcher.run();
        });
        followCheck.addActionListener(e -> {
            currentTailLines[0] = 1000;
            logFetcher.run();
        });

        JButton refreshBtn = Buttons.secondary("刷新日志");
        refreshBtn.addActionListener(e -> {
            currentTailLines[0] = 1000;
            logFetcher.run();
        });
        top.left(refreshBtn);

        // 日志关键词查找定位栏
        ActionBar searchBar = new ActionBar();
        JTextField searchField = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        searchField.setColumns(24);
        JButton nextMatchBtn = Buttons.secondary(I18n.get("nav.search.label"), WorkbenchIcons.search());
        Runnable findNext = () -> {
            String query = searchField.getText();
            if (query == null || query.isEmpty()) {
                statusStrip.clear();
                return;
            }
            String text = area.getText();
            String lowerText = text.toLowerCase(java.util.Locale.ROOT);
            String lowerQuery = query.toLowerCase(java.util.Locale.ROOT);
            int total = 0;
            int idx;
            int from = 0;
            int startFrom = Math.max(0, area.getSelectionEnd());
            int firstIdx = -1;
            int nextIdx = -1;
            int nextNum = 0;
            while ((idx = lowerText.indexOf(lowerQuery, from)) >= 0) {
                total++;
                if (firstIdx < 0) firstIdx = idx;
                if (nextIdx < 0 && idx >= startFrom) {
                    nextIdx = idx;
                    nextNum = total;
                }
                from = idx + Math.max(1, lowerQuery.length());
            }
            if (total == 0) {
                statusStrip.warn("0 / 0");
                return;
            }
            int targetIdx = nextIdx >= 0 ? nextIdx : firstIdx;
            int matchNum = nextIdx >= 0 ? nextNum : 1;
            area.requestFocusInWindow();
            area.select(targetIdx, targetIdx + query.length());
            statusStrip.info(matchNum + " / " + total);
        };
        searchField.addActionListener(e -> findNext.run());
        nextMatchBtn.addActionListener(e -> findNext.run());
        searchBar.left(searchField);
        searchBar.left(nextMatchBtn);

        JPanel headerPanel = Layouts.stack(Tokens.SPACE_XS, top, searchBar);

        JButton copyBtn = Buttons.secondary(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, area::getText, statusStrip);
        JButton closeBtn = Buttons.ghost("关闭");
        closeBtn.addActionListener(e -> dialog.dispose());

        JPanel bottom = Layouts.box(Tokens.SPACE_MD, 0);
        bottom.add(statusStrip, BorderLayout.CENTER);
        bottom.add(Layouts.wrapRow(copyBtn, closeBtn), BorderLayout.EAST);

        // 日志区放 CENTER 吃掉全部剩余高度，工具栏与动作行只占各自首选高度
        content.add(headerPanel, BorderLayout.NORTH);
        content.add(editor, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        dialog.setContentPane(content);

        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                stopFollowing.run();
            }

            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                stopFollowing.run();
            }
        });

        // Fetch logs initially
        logFetcher.run();

        dialog.setVisible(true);
    }

    /** 把当前集群的 TLS 材料应用到日志追踪连接。 */
    private static void applyTls(HttpsURLConnection connection, K8sClusterContext ctx) {
        if (ctx.socketFactory() != null) {
            connection.setSSLSocketFactory(ctx.socketFactory());
        }
        if (ctx.hostnameVerifier() != null) {
            connection.setHostnameVerifier(ctx.hostnameVerifier());
        }
    }

    /** 跟随模式最多保留的行数；日志量大的 Pod 否则会让文本区与内存无限增长。 */
    private static final int MAX_FOLLOW_LINES = 5000;

    private static void trimToLastLines(JTextArea area, int maxLines) {
        int excess = area.getLineCount() - maxLines;
        if (excess <= 0) {
            return;
        }
        try {
            area.getDocument().remove(0, area.getLineStartOffset(excess));
        } catch (javax.swing.text.BadLocationException impossible) {
            Errors.ignored("Failed to trim log text", impossible);
        }
    }

    private static String encode(String pathSegment) {
        return java.net.URLEncoder.encode(pathSegment, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
