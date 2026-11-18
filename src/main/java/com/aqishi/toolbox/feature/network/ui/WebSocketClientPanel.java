package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.application.BoundedLogBuffer;
import com.aqishi.toolbox.feature.network.application.HeartbeatScheduler;
import com.aqishi.toolbox.feature.network.application.WebSocketSession;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.aqishi.toolbox.util.UIUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.net.URI;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * WebSocket 长连接调试客户端：
 * 遵循 ui.kit 2.0 Card 槽位契约、语义徽章与非模态状态反馈，
 * 并通过惰性会话创建与显示状态定时器绑定实现低资源占用。
 */
public class WebSocketClientPanel extends ToolPanel implements ManagedResourceOwner {

    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private final HeartbeatScheduler.Ticker ticker;
    private volatile WebSocketSession session;

    private JTextField urlField;
    private JButton connectBtn;
    private JButton disconnectBtn;
    private Badges.BadgeLabel statusBadge;
    private StatusStrip statusStrip;

    private DefaultTableModel headersTableModel;
    private JTable headersTable;

    private JTextArea sendTextArea;
    private JTextArea logTextArea;
    private JLabel logStatsLabel;
    private volatile BoundedTextLog log;

    private JCheckBox heartbeatCheckBox;
    private JSpinner heartbeatIntervalSpinner;
    private JTextField heartbeatPayloadField;

    private Card topCard;
    private State currentState = State.DISCONNECTED;

    public WebSocketClientPanel() {
        this(null);
    }

    /** Test seam: {@code ticker == null} uses a real daemon heartbeat thread. */
    WebSocketClientPanel(HeartbeatScheduler.Ticker ticker) {
        super(ToolCatalog.WEBSOCKET_CLIENT);
        this.ticker = ticker;
    }

    private WebSocketSession getSession() {
        WebSocketSession s = this.session;
        if (s == null) {
            synchronized (this) {
                s = this.session;
                if (s == null) {
                    s = ticker == null
                            ? new WebSocketSession(new PanelListener(), SwingUtilities::invokeLater)
                            : new WebSocketSession(new PanelListener(), SwingUtilities::invokeLater, ticker);
                    this.session = s;
                }
            }
        }
        return s;
    }

    @Override
    protected JComponent build() {
        JPanel mainPanel = Layouts.page();
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("tool.websocket.status.disconnected"));

        // --- 顶栏：WebSocket 地址与连接控制 ---
        urlField = Fields.mono("wss://echo.websocket.events");
        urlField.addActionListener(e -> connectWebSocket());
        JComboBox<String> presetCombo = Fields.combo(new String[]{
                "wss://echo.websocket.events",
                "wss://socketsbay.com/wss/v2/1/demo/",
                "ws://localhost:8080/ws"
        }, 220);
        presetCombo.addActionListener(e -> urlField.setText((String) presetCombo.getSelectedItem()));

        statusBadge = Badges.neutral(I18n.get("tool.websocket.status.disconnected"));
        connectBtn = Buttons.primary(I18n.get("tool.websocket.btn.connect"), WorkbenchIcons.play());
        connectBtn.addActionListener(e -> connectWebSocket());

        disconnectBtn = Buttons.danger(I18n.get("tool.websocket.btn.disconnect"), WorkbenchIcons.stop());
        disconnectBtn.setEnabled(false);
        disconnectBtn.addActionListener(e -> disconnectWebSocket());

        JPanel urlRow = Layouts.box(Tokens.SPACE_SM, 0);
        urlRow.add(urlField, BorderLayout.CENTER);
        urlRow.add(presetCombo, BorderLayout.EAST);

        topCard = Card.collapsible(I18n.get("tool.websocket.url"));
        topCard.addHeaderStatus(statusBadge);
        topCard.addHeaderAction(disconnectBtn);
        topCard.addHeaderAction(connectBtn);
        topCard.setContent(urlRow);

        // --- 中间 Split 面板：左发送控制 / 右收发日志流 ---
        // 请求头配置（可折叠且默认收起，释放消息收发空间）
        String[] headerCols = {"Header Name", "Header Value"};
        headersTableModel = new DefaultTableModel(headerCols, 0);
        headersTable = new JTable(headersTableModel);
        Tables.style(headersTable);
        headersTable.setFont(Tokens.fontMono());

        JButton addHeaderBtn = Buttons.snug(I18n.get("tool.websocket.headers.add"));
        addHeaderBtn.addActionListener(e -> headersTableModel.addRow(new Object[]{"Authorization", "Bearer token"}));
        JButton delHeaderBtn = Buttons.snug(I18n.get("tool.websocket.headers.remove"));
        delHeaderBtn.addActionListener(e -> {
            int row = headersTable.getSelectedRow();
            if (row >= 0) {
                headersTableModel.removeRow(row);
            }
        });

        Card headersCard = Card.collapsible(I18n.get("tool.websocket.headers"));
        headersCard.setCollapsed(true);
        headersCard.addHeaderAction(addHeaderBtn);
        headersCard.addHeaderAction(delHeaderBtn);
        JScrollPane headersScroll = Fields.scroll(headersTable);
        headersScroll.setPreferredSize(new Dimension(200, 120));
        headersCard.setContent(headersScroll);

        // 消息发送卡片
        sendTextArea = Fields.area(8, 36);
        sendTextArea.setFont(Tokens.fontMono());
        sendTextArea.setText("{\n  \"action\": \"ping\",\n  \"data\": \"Hello WebSocket\"\n}");

        JButton formatJsonBtn = Buttons.snug(I18n.get("tool.websocket.send.format"));
        formatJsonBtn.addActionListener(e -> formatSendTextJson());
        JButton sendMsgBtn = Buttons.primary(I18n.get("tool.websocket.send.btn"), WorkbenchIcons.play());
        sendMsgBtn.addActionListener(e -> sendTextMessage());

        int shortcutMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, shortcutMask);
        sendTextArea.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "ws.send");
        sendTextArea.getActionMap().put("ws.send", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                sendTextMessage();
            }
        });

        heartbeatCheckBox = Fields.check(I18n.get("tool.websocket.heartbeat.enable"), false);
        heartbeatIntervalSpinner = Fields.spinner(5, 1, 60, 1);
        heartbeatPayloadField = Fields.mono("ping");
        heartbeatPayloadField.setColumns(8);

        heartbeatCheckBox.addActionListener(e -> applyHeartbeatSettings(true));
        heartbeatIntervalSpinner.addChangeListener(e -> applyHeartbeatSettings(false));
        heartbeatPayloadField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyHeartbeatSettings(false); }
            @Override public void removeUpdate(DocumentEvent e) { applyHeartbeatSettings(false); }
            @Override public void changedUpdate(DocumentEvent e) { applyHeartbeatSettings(false); }
        });

        JPanel heartbeatBar = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                heartbeatCheckBox,
                Fields.label(I18n.get("tool.websocket.heartbeat.interval")),
                heartbeatIntervalSpinner,
                Fields.label(I18n.get("tool.websocket.heartbeat.payload")),
                heartbeatPayloadField);

        Card sendCard = Card.flush(I18n.get("tool.websocket.send.title"));
        sendCard.addHeaderAction(formatJsonBtn);
        sendCard.addHeaderAction(sendMsgBtn);
        sendCard.setContent(CodeEditor.wrap(sendTextArea, true));
        sendCard.setFooter(heartbeatBar);

        JPanel leftPanel = Layouts.box(0, Tokens.SPACE_SM);
        leftPanel.add(headersCard, BorderLayout.NORTH);
        leftPanel.add(sendCard, BorderLayout.CENTER);

        // 右侧面板 (收发调试日志)
        logTextArea = Fields.output(12, 36);
        logTextArea.setFont(Tokens.fontMono());
        logStatsLabel = Fields.caption("");
        JButton clearLogBtn = Buttons.ghost(I18n.get("tool.websocket.log.clear"), WorkbenchIcons.clear());
        clearLogBtn.addActionListener(e -> {
            if (log != null) {
                log.clear();
            }
        });
        JButton copyLogBtn = Buttons.snug(I18n.get("tool.websocket.log.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyLogBtn, logTextArea::getText, statusStrip);

        log = new BoundedTextLog(logTextArea, BoundedLogBuffer.DEFAULT_MAX_RETAINED, l -> updateLogStats());
        updateLogStats();

        Card rightCard = Card.flush(I18n.get("tool.websocket.log.title"));
        rightCard.addHeaderStatus(logStatsLabel);
        rightCard.addHeaderAction(clearLogBtn);
        rightCard.addHeaderAction(copyLogBtn);
        rightCard.setContent(Fields.scroll(logTextArea));

        JSplitPane mainSplit = Layouts.splitHorizontal(leftPanel, rightCard, 0.45, 0.45);
        mainPanel.add(topCard, BorderLayout.NORTH);
        mainPanel.add(mainSplit, BorderLayout.CENTER);
        mainPanel.add(statusStrip, BorderLayout.SOUTH);

        applyState(State.DISCONNECTED);
        log.bindToShowing(mainPanel);
        log.start();
        return mainPanel;
    }

    private enum State { DISCONNECTED, CONNECTING, CONNECTED }

    private void connectWebSocket() {
        String urlStr = urlField.getText().trim();
        if (urlStr.isEmpty()) {
            statusStrip.warn(I18n.get("tool.websocket.warn.noUrl"));
            return;
        }
        URI uri;
        try {
            uri = new URI(urlStr);
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new IllegalArgumentException(urlStr);
            }
        } catch (Exception e) {
            applyState(State.DISCONNECTED);
            String msg = I18n.get("tool.websocket.log.createFailed", e.getMessage());
            appendLog("[ERROR]", msg);
            statusStrip.error(msg);
            return;
        }
        Map<String, String> headers = new HashMap<>();
        for (int i = 0; i < headersTableModel.getRowCount(); i++) {
            String k = String.valueOf(headersTableModel.getValueAt(i, 0)).trim();
            String v = String.valueOf(headersTableModel.getValueAt(i, 1)).trim();
            if (!k.isEmpty()) headers.put(k, v);
        }

        applyHeartbeatSettings(false);
        applyState(State.CONNECTING);
        appendLog("[SYSTEM]", I18n.get("tool.websocket.log.connecting", uri));
        getSession().connect(uri, headers);
    }

    private void disconnectWebSocket() {
        // The session drops every late event of this socket, so the panel settles its own state.
        if (session != null) {
            session.disconnect();
        }
        applyState(State.DISCONNECTED);
        appendLog("[CLOSED]", I18n.get("tool.websocket.log.closedByUser"));
    }

    /** Releases the socket, heartbeat and log timer without relying on visible UI. */
    @Override
    public void closeResources() {
        BoundedTextLog l = log;
        if (l != null) {
            l.stop();
        }
        WebSocketSession s = session;
        if (s != null) {
            s.close();
        }
    }

    private void sendTextMessage() {
        if (currentState != State.CONNECTED) {
            statusStrip.warn(I18n.get("tool.websocket.warn.notConnected"));
            return;
        }
        String msg = sendTextArea.getText();
        if (msg.isEmpty()) return;
        getSession().send(msg);
    }

    /**
     * Pushes the heartbeat controls into the session. The session keeps the
     * setting across reconnects and runs the timer only while connected.
     */
    private void applyHeartbeatSettings(boolean announce) {
        boolean enabled = heartbeatCheckBox.isSelected();
        int intervalSec = (Integer) heartbeatIntervalSpinner.getValue();
        getSession().configureHeartbeat(enabled, intervalSec * 1000L, heartbeatPayloadField.getText());
        if (announce) {
            appendLog("[SYSTEM]", enabled
                    ? I18n.get("tool.websocket.log.heartbeatOn", intervalSec)
                    : I18n.get("tool.websocket.log.heartbeatOff"));
        }
    }

    private void applyState(State state) {
        currentState = state;
        switch (state) {
            case CONNECTED -> {
                String text = I18n.get("tool.websocket.status.connected");
                statusBadge.setBadge(text, Badges.Tone.SUCCESS);
                statusStrip.success(text);
            }
            case CONNECTING -> {
                String text = I18n.get("tool.websocket.status.connecting");
                statusBadge.setBadge(text, Badges.Tone.WARNING);
                statusStrip.info(text);
            }
            default -> {
                String text = I18n.get("tool.websocket.status.disconnected");
                statusBadge.setBadge(text, Badges.Tone.NEUTRAL);
                statusStrip.neutral(text);
            }
        }
        connectBtn.setEnabled(state == State.DISCONNECTED);
        disconnectBtn.setEnabled(state != State.DISCONNECTED);
        if (urlField != null) {
            urlField.setEnabled(state == State.DISCONNECTED);
        }
    }

    /** Thread-safe: only queues the line; the log timer renders it on the EDT. */
    private void appendLog(String tag, String text) {
        BoundedTextLog l = log;
        if (l != null) {
            l.append(LOG_TIME.format(LocalTime.now()) + " " + tag + " " + text);
        }
    }

    private void updateLogStats() {
        BoundedTextLog l = log;
        if (l == null || logStatsLabel == null) {
            return;
        }
        String text = "";
        if (l.trimmedTotal() > 0 || l.droppedTotal() > 0) {
            text = I18n.get("tool.websocket.log.trimmed", l.trimmedTotal(), l.droppedTotal(), l.maxLines());
        }
        logStatsLabel.setText(text);
    }

    private void formatSendTextJson() {
        String input = sendTextArea.getText().trim();
        if (input.isEmpty()) return;
        try {
            ObjectMapper mapper = Json.prettyMapper();
            Object obj = mapper.readValue(input, Object.class);
            sendTextArea.setText(mapper.writeValueAsString(obj));
        } catch (Exception e) {
            statusStrip.error(I18n.get("tool.websocket.err.formatFailed", Errors.describeRoot(e)));
        }
    }

    /** Session callbacks: state events arrive on the EDT, log events on socket threads. */
    private final class PanelListener implements WebSocketSession.Listener {
        @Override
        public void onOpen(int httpStatus) {
            applyState(State.CONNECTED);
            if (topCard != null && !topCard.isCollapsed()) topCard.setCollapsed(true);
            appendLog("[CONNECTED]", I18n.get("tool.websocket.log.opened", httpStatus));
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {
            applyState(State.DISCONNECTED);
            appendLog("[CLOSED]", I18n.get("tool.websocket.log.closed", code, reason));
        }

        @Override
        public void onError(String message) {
            appendLog("[ERROR]", I18n.get("tool.websocket.log.error", message));
            if (statusStrip != null) {
                statusStrip.error(message);
            }
        }

        @Override
        public void onMessage(String text) {
            appendLog("[RECV]", text);
        }

        @Override
        public void onSent(String text) {
            appendLog("[SENT]", text);
        }

        @Override
        public void onHeartbeat(String payload) {
            appendLog("[HEARTBEAT]", payload);
        }
    }

    // ---- test seams (package-private, EDT only) ----

    String stateForTest() {
        return currentState.name();
    }

    void setUrlForTest(String url) {
        urlField.setText(url);
    }

    void setHeartbeatForTest(boolean enabled, int intervalSec, String payload) {
        heartbeatIntervalSpinner.setValue(intervalSec);
        heartbeatPayloadField.setText(payload);
        if (heartbeatCheckBox.isSelected() != enabled) {
            heartbeatCheckBox.doClick();
        }
    }

    void clickConnectForTest() {
        connectBtn.doClick();
    }

    void clickDisconnectForTest() {
        disconnectBtn.doClick();
    }

    WebSocketSession sessionForTest() {
        return getSession();
    }

    BoundedTextLog logForTest() {
        return log;
    }
}
