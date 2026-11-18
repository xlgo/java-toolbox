package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.application.BoundedLogBuffer;
import com.aqishi.toolbox.feature.network.application.MqttLogEntry;
import com.aqishi.toolbox.feature.network.application.MqttSession;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.paho.client.mqttv3.MqttMessage;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * MQTT v3.1 / v3.1.1 client tool.
 *
 * <p>遵循 ui.kit 2.0 Card 槽位契约：状态徽章与连接/断开按钮置顶 Header，
 * 使用惰性会话创建、显示生命周期定时器绑定与无弹窗状态栏反馈。</p>
 */
public class MqttClientPanel extends ToolPanel implements ManagedResourceOwner {

    private final MqttSession.ClientFactory clientFactory;
    private volatile MqttSession session;
    private final BoundedLogBuffer<MqttLogEntry> logBuffer = new BoundedLogBuffer<>();
    private final Timer logFlushTimer;
    private volatile boolean closed;

    private JTextField brokerUrlField;
    private JTextField clientIdField;
    private JTextField usernameField;
    private JPasswordField passwordField;
    private JSpinner keepAliveSpinner;
    private JCheckBox cleanSessionCheckBox;

    private JButton connectBtn;
    private JButton disconnectBtn;
    private Badges.BadgeLabel statusBadge;
    private StatusStrip statusStrip;

    private JTextField subTopicField;
    private JComboBox<Integer> subQosCombo;
    private JButton subBtn;
    private DefaultTableModel subTableModel;
    private JTable subTable;

    private JTextField pubTopicField;
    private JComboBox<Integer> pubQosCombo;
    private JCheckBox retainCheckBox;
    private JTextArea pubPayloadArea;
    private JButton pubBtn;
    private JButton formatJsonBtn;

    private MqttMessageTableModel msgTableModel;
    private JTable msgTable;
    private JTextArea msgDetailArea;
    private JLabel logStatsLabel;

    private Card connCard;
    private State currentState = State.DISCONNECTED;

    private boolean publishInFlight;
    private boolean subscribeInFlight;
    private boolean lastCleanSession = true;
    private JButton unsubBtn;

    public MqttClientPanel() {
        this(null);
    }

    /** Test seam: {@code factory == null} uses real Paho clients. */
    MqttClientPanel(MqttSession.ClientFactory factory) {
        super(ToolCatalog.MQTT_CLIENT);
        this.clientFactory = factory;
        this.logFlushTimer = new Timer(100, e -> flushLog());
        this.logFlushTimer.setCoalesce(true);
    }

    private MqttSession getSession() {
        MqttSession s = this.session;
        if (s == null) {
            synchronized (this) {
                s = this.session;
                if (s == null) {
                    s = clientFactory == null
                            ? new MqttSession(new PanelListener(), SwingUtilities::invokeLater)
                            : new MqttSession(new PanelListener(), SwingUtilities::invokeLater, clientFactory);
                    if (closed) {
                        s.close();
                    }
                    this.session = s;
                }
            }
        }
        return s;
    }

    @Override
    protected JComponent build() {
        closed = false;
        JPanel mainPanel = Layouts.page();
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("tool.mqtt.status.disconnected"));

        // 1. 顶栏：MQTT Broker 连接配置
        mainPanel.add(buildConnectionCard(), BorderLayout.NORTH);

        // 2. 主区：左侧（订阅 + 发布）/ 右侧（实时消息流与详情）
        JPanel leftPanel = Layouts.box(0, Tokens.SPACE_SM);
        leftPanel.add(buildSubscribeCard(), BorderLayout.NORTH);
        leftPanel.add(buildPublishCard(), BorderLayout.CENTER);

        JComponent rightPanel = buildMessageLogCard();
        JSplitPane mainSplit = Layouts.splitHorizontal(leftPanel, rightPanel, 0.46, 0.46);
        mainPanel.add(mainSplit, BorderLayout.CENTER);
        mainPanel.add(statusStrip, BorderLayout.SOUTH);

        applyState(State.DISCONNECTED);
        Timers.bindToShowing(mainPanel, logFlushTimer, () -> !closed, this::flushLog);
        logFlushTimer.start();
        return mainPanel;
    }

    private Card buildConnectionCard() {
        brokerUrlField = Fields.mono("tcp://broker.emqx.io:1883");
        brokerUrlField.addActionListener(e -> doConnect());

        JComboBox<String> presetCombo = Fields.combo(new String[]{
                "tcp://broker.emqx.io:1883",
                "tcp://test.mosquitto.org:1883",
                "tcp://127.0.0.1:1883"
        }, 210);
        presetCombo.addActionListener(e -> brokerUrlField.setText((String) presetCombo.getSelectedItem()));

        statusBadge = Badges.neutral(I18n.get("tool.mqtt.status.disconnected"));
        connectBtn = Buttons.primary(I18n.get("tool.mqtt.btn.connect"), WorkbenchIcons.play());
        connectBtn.addActionListener(e -> doConnect());

        disconnectBtn = Buttons.danger(I18n.get("tool.mqtt.btn.disconnect"), WorkbenchIcons.stop());
        disconnectBtn.setEnabled(false);
        disconnectBtn.addActionListener(e -> doDisconnect());

        clientIdField = Fields.mono("toolbox-" + UUID.randomUUID().toString().substring(0, 8));
        clientIdField.setColumns(14);
        usernameField = Fields.text("");
        usernameField.setColumns(9);
        passwordField = Fields.password();
        passwordField.setColumns(9);
        keepAliveSpinner = Fields.spinner(60, 5, 3600, 5);
        cleanSessionCheckBox = Fields.check(I18n.get("tool.mqtt.cleanSession"), true);

        JPanel row1 = Layouts.box(Tokens.SPACE_SM, 0);
        row1.add(brokerUrlField, BorderLayout.CENTER);
        row1.add(presetCombo, BorderLayout.EAST);

        JPanel row2 = Layouts.wrapRow(Tokens.SPACE_MD, Tokens.SPACE_XS,
                Fields.label(I18n.get("tool.mqtt.clientId")), clientIdField,
                Fields.label(I18n.get("tool.mqtt.username")), usernameField,
                Fields.label(I18n.get("tool.mqtt.password")), passwordField,
                Fields.label(I18n.get("tool.mqtt.keepAlive")), keepAliveSpinner,
                cleanSessionCheckBox);

        FormGrid form = new FormGrid();
        form.row(I18n.get("tool.mqtt.broker"), row1);
        form.fullRow(row2);

        connCard = Card.collapsible(I18n.get("tool.mqtt.broker"));
        connCard.addHeaderStatus(statusBadge);
        connCard.addHeaderAction(disconnectBtn);
        connCard.addHeaderAction(connectBtn);
        connCard.setContent(form);
        return connCard;
    }

    private Card buildSubscribeCard() {
        subTopicField = Fields.mono("testtopic/#");
        subQosCombo = Fields.combo(new Integer[]{0, 1, 2}, 65);
        subBtn = Buttons.secondary(I18n.get("tool.mqtt.sub.btn"));
        subBtn.addActionListener(e -> doSubscribe());
        unsubBtn = Buttons.ghost(I18n.get("tool.mqtt.sub.unsubscribe"));
        unsubBtn.addActionListener(e -> doUnsubscribe());

        JPanel subBar = Layouts.box(Tokens.SPACE_XS, 0);
        subBar.add(subTopicField, BorderLayout.CENTER);
        subBar.add(Layouts.wrapRow(Tokens.SPACE_XS, 0,
                Fields.label("QoS:"), subQosCombo), BorderLayout.EAST);

        subTableModel = new DefaultTableModel(new Object[]{
                "Topic", "QoS", I18n.get("tool.mqtt.sub.col.status")}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        subTable = new JTable(subTableModel);
        Tables.style(subTable);
        subTable.getColumnModel().getColumn(1).setPreferredWidth(45);
        subTable.getColumnModel().getColumn(2).setPreferredWidth(80);
        // 选中无通配符的订阅主题时自动同步至发布区 Topic
        subTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && pubTopicField != null) {
                int row = subTable.getSelectedRow();
                if (row >= 0) {
                    String t = String.valueOf(subTableModel.getValueAt(row, 0));
                    if (!t.contains("#") && !t.contains("+")) {
                        pubTopicField.setText(t);
                    }
                }
            }
        });

        JScrollPane tableScroll = Fields.scroll(subTable);
        tableScroll.setPreferredSize(new Dimension(200, 110));

        JPanel body = Layouts.box(0, Tokens.SPACE_XS);
        body.add(subBar, BorderLayout.NORTH);
        body.add(tableScroll, BorderLayout.CENTER);

        Card card = Card.collapsible(I18n.get("tool.mqtt.sub.title"));
        card.addHeaderAction(unsubBtn);
        card.addHeaderAction(subBtn);
        card.setContent(body);
        return card;
    }

    private Card buildPublishCard() {
        pubTopicField = Fields.mono("testtopic/demo");
        pubTopicField.setColumns(14);
        pubQosCombo = Fields.combo(new Integer[]{0, 1, 2}, 65);
        retainCheckBox = Fields.check(I18n.get("tool.mqtt.pub.retain"), false);

        JPanel pubBar = Layouts.box(Tokens.SPACE_SM, 0);
        pubBar.add(Fields.label("Topic:"), BorderLayout.WEST);
        pubBar.add(pubTopicField, BorderLayout.CENTER);
        pubBar.add(Layouts.wrapRow(Tokens.SPACE_SM, 0,
                Fields.label("QoS:"), pubQosCombo, retainCheckBox), BorderLayout.EAST);

        pubPayloadArea = Fields.area(6, 30);
        pubPayloadArea.setFont(Tokens.fontMono());
        pubPayloadArea.setText("{\n  \"msg\": \"Hello MQTT\",\n  \"time\": " + System.currentTimeMillis() + "\n}");

        int mask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, mask);
        pubPayloadArea.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "mqtt.publish");
        pubPayloadArea.getActionMap().put("mqtt.publish", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                doPublish();
            }
        });

        formatJsonBtn = Buttons.snug(I18n.get("tool.mqtt.pub.format"));
        formatJsonBtn.addActionListener(e -> formatPubPayload());
        pubBtn = Buttons.primary(I18n.get("tool.mqtt.pub.send"), WorkbenchIcons.play());
        pubBtn.addActionListener(e -> doPublish());

        JPanel body = Layouts.box(0, Tokens.SPACE_XS);
        body.add(pubBar, BorderLayout.NORTH);
        body.add(CodeEditor.wrap(pubPayloadArea, true), BorderLayout.CENTER);

        Card card = Card.flush(I18n.get("tool.mqtt.pub.title"));
        card.addHeaderAction(formatJsonBtn);
        card.addHeaderAction(pubBtn);
        card.setContent(body);
        return card;
    }

    private JComponent buildMessageLogCard() {
        msgTableModel = new MqttMessageTableModel();
        msgTable = new JTable(msgTableModel);
        Tables.style(msgTable);
        msgTable.getColumnModel().getColumn(0).setPreferredWidth(60);
        msgTable.getColumnModel().getColumn(1).setPreferredWidth(80);
        msgTable.getColumnModel().getColumn(2).setPreferredWidth(120);
        msgTable.getColumnModel().getColumn(3).setPreferredWidth(40);
        msgTable.getColumnModel().getColumn(4).setPreferredWidth(50);
        msgTable.getColumnModel().getColumn(5).setPreferredWidth(200);

        TableRowSorter<MqttMessageTableModel> sorter = new TableRowSorter<>(msgTableModel);
        msgTable.setRowSorter(sorter);

        JTextField filterField = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        filterField.setColumns(14);
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyLogFilter(sorter, filterField.getText()); }
            @Override public void removeUpdate(DocumentEvent e) { applyLogFilter(sorter, filterField.getText()); }
            @Override public void changedUpdate(DocumentEvent e) { applyLogFilter(sorter, filterField.getText()); }
        });

        msgTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int viewRow = msgTable.getSelectedRow();
                if (viewRow >= 0) {
                    int modelRow = msgTable.convertRowIndexToModel(viewRow);
                    if (modelRow >= 0 && modelRow < msgTableModel.getRowCount()) {
                        showDetail(msgTableModel.entryAt(modelRow).payload());
                    }
                }
            }
        });

        logStatsLabel = Fields.caption("");
        JButton copyBtn = Buttons.snug(I18n.get("tool.mqtt.log.copy"), WorkbenchIcons.copy());
        JButton clearBtn = Buttons.ghost(I18n.get("tool.mqtt.log.clear"), WorkbenchIcons.clear());
        clearBtn.addActionListener(e -> clearLog());

        msgDetailArea = Fields.output(6, 30);
        msgDetailArea.setFont(Tokens.fontMono());
        Buttons.bindCopy(copyBtn, msgDetailArea::getText, statusStrip);

        JSplitPane msgSplit = Layouts.splitVertical(
                Fields.scroll(msgTable), CodeEditor.wrap(msgDetailArea, true), 0.62, 0.62);

        Card card = Card.flush(I18n.get("tool.mqtt.log.title"));
        card.addHeaderStatus(logStatsLabel);
        card.addHeaderAction(filterField);
        card.addHeaderAction(copyBtn);
        card.addHeaderAction(clearBtn);
        card.setContent(msgSplit);
        updateLogStats();
        return card;
    }

    private static void applyLogFilter(TableRowSorter<MqttMessageTableModel> sorter, String query) {
        String text = query == null ? "" : query.trim();
        sorter.setRowFilter(text.isEmpty() ? null : RowFilter.regexFilter("(?i)" + Pattern.quote(text)));
    }

    private void showDetail(String payload) {
        try {
            ObjectMapper mapper = Json.prettyMapper();
            Object jsonObj = mapper.readValue(payload, Object.class);
            msgDetailArea.setText(mapper.writeValueAsString(jsonObj));
        } catch (Exception ex) {
            msgDetailArea.setText(payload);
        }
        msgDetailArea.setCaretPosition(0);
    }

    private void doConnect() {
        String brokerUrl = brokerUrlField.getText().trim();
        if (brokerUrl.isEmpty()) {
            statusStrip.error(I18n.get("tool.mqtt.err.noBroker"));
            return;
        }

        // Everything the io thread needs is captured here, on the EDT.
        MqttSession.Settings settings = new MqttSession.Settings(
                brokerUrl,
                clientIdField.getText().trim(),
                usernameField.getText().trim(),
                passwordField.getPassword(),
                (Integer) keepAliveSpinner.getValue(),
                cleanSessionCheckBox.isSelected());
        lastCleanSession = settings.cleanSession();

        applyState(State.CONNECTING);
        appendLog(MqttLogEntry.system("-", I18n.get("tool.mqtt.log.connecting", brokerUrl)));
        getSession().connect(settings);
    }

    private void doDisconnect() {
        if (session != null) {
            session.disconnect();
        }
        applyState(State.DISCONNECTED);
        markSubscriptions(I18n.get("tool.mqtt.sub.col.inactive"));
        appendLog(MqttLogEntry.system("-", I18n.get("tool.mqtt.log.manualDisconnect")));
    }

    /** Releases the MQTT client without updating Swing controls during exit. */
    @Override
    public void closeResources() {
        MqttSession s;
        synchronized (this) {
            closed = true;
            s = this.session;
        }
        stopLogFlushTimer();
        if (s != null) {
            s.close();
        }
    }

    private void doSubscribe() {
        if (!isConnected()) {
            statusStrip.warn(I18n.get("tool.mqtt.warn.noConnection"));
            return;
        }

        String topic = subTopicField.getText().trim();
        if (topic.isEmpty()) {
            statusStrip.error(I18n.get("tool.mqtt.err.noSubTopic"));
            return;
        }
        int qos = (Integer) subQosCombo.getSelectedItem();

        subscribeInFlight = true;
        updateActionButtons();
        getSession().subscribe(topic, qos);
    }

    private void doUnsubscribe() {
        int viewRow = subTable.getSelectedRow();
        if (viewRow < 0) {
            return;
        }
        int row = subTable.convertRowIndexToModel(viewRow);
        String topic = String.valueOf(subTableModel.getValueAt(row, 0));
        subTableModel.removeRow(row);
        if (isConnected() && session != null) {
            session.unsubscribe(topic);
        }
    }

    /** Rewrites the status column of every subscription row. */
    private void markSubscriptions(String status) {
        for (int i = 0; i < subTableModel.getRowCount(); i++) {
            subTableModel.setValueAt(status, i, 2);
        }
    }

    private void doPublish() {
        if (!isConnected()) {
            statusStrip.warn(I18n.get("tool.mqtt.warn.noConnection"));
            return;
        }

        String topic = pubTopicField.getText().trim();
        if (topic.isEmpty()) {
            statusStrip.error(I18n.get("tool.mqtt.err.noPubTopic"));
            return;
        }
        int qos = (Integer) pubQosCombo.getSelectedItem();
        boolean retain = retainCheckBox.isSelected();
        String payloadStr = pubPayloadArea.getText();

        publishInFlight = true;
        updateActionButtons();
        getSession().publish(topic, payloadStr.getBytes(StandardCharsets.UTF_8), qos, retain, payloadStr);
    }

    private void formatPubPayload() {
        String text = pubPayloadArea.getText();
        if (text != null && !text.trim().isEmpty()) {
            try {
                ObjectMapper mapper = Json.prettyMapper();
                Object jsonObj = mapper.readValue(text, Object.class);
                pubPayloadArea.setText(mapper.writeValueAsString(jsonObj));
            } catch (Exception ex) {
                statusStrip.error(I18n.get("tool.mqtt.err.formatFailed", Errors.describeRoot(ex)));
            }
        }
    }

    private boolean isConnected() {
        return currentState == State.CONNECTED;
    }

    private enum State { DISCONNECTED, CONNECTING, CONNECTED, LOST }

    private void applyState(State state) {
        currentState = state;
        boolean connected = state == State.CONNECTED;
        boolean editable = state == State.DISCONNECTED || state == State.LOST;
        switch (state) {
            case CONNECTED -> {
                String text = I18n.get("tool.mqtt.status.connected");
                statusBadge.setBadge(text, Badges.Tone.SUCCESS);
                statusStrip.success(text);
            }
            case CONNECTING -> {
                String text = I18n.get("tool.mqtt.status.connecting");
                statusBadge.setBadge(text, Badges.Tone.WARNING);
                statusStrip.info(text);
            }
            case LOST -> {
                String text = I18n.get("tool.mqtt.status.lost");
                statusBadge.setBadge(text, Badges.Tone.DANGER);
                statusStrip.warn(text);
            }
            default -> {
                String text = I18n.get("tool.mqtt.status.disconnected");
                statusBadge.setBadge(text, Badges.Tone.NEUTRAL);
                statusStrip.neutral(text);
            }
        }

        publishInFlight = false;
        subscribeInFlight = false;
        updateActionButtons();

        brokerUrlField.setEnabled(editable);
        clientIdField.setEnabled(editable);
        usernameField.setEnabled(editable);
        passwordField.setEnabled(editable);
        keepAliveSpinner.setEnabled(editable);
        cleanSessionCheckBox.setEnabled(editable);
    }

    private void updateActionButtons() {
        boolean connecting = State.CONNECTING == currentState;
        boolean connected = isConnected();
        connectBtn.setEnabled(!connected && !connecting);
        // While connecting the user may still cancel: the attempt is abandoned,
        // not interrupted, and its late result is discarded.
        disconnectBtn.setEnabled(connected || connecting);
        pubBtn.setEnabled(connected && !publishInFlight);
        subBtn.setEnabled(connected && !subscribeInFlight);
    }

    private void flushLog() {
        BoundedLogBuffer.Flush<MqttLogEntry> flush = logBuffer.drain();
        if (flush.isEmpty()) {
            return;
        }
        int lastBefore = msgTableModel.getRowCount() - 1;
        boolean followTail = msgTable.getSelectionModel().isSelectionEmpty()
                || msgTable.getSelectedRow() == lastBefore;

        msgTableModel.apply(flush);
        if (followTail && msgTableModel.getRowCount() > 0) {
            int lastView = msgTable.convertRowIndexToView(msgTableModel.getRowCount() - 1);
            if (lastView >= 0) {
                msgTable.scrollRectToVisible(msgTable.getCellRect(lastView, 0, true));
            }
        }
        if (flush.evictedCount() > 0 || flush.droppedCount() > 0) {
            updateLogStats();
        }
    }

    private void clearLog() {
        logBuffer.clear();
        msgTableModel.clear();
        msgDetailArea.setText("");
        updateLogStats();
    }

    private void updateLogStats() {
        if (logStatsLabel == null) {
            return;
        }
        String text = I18n.get("tool.mqtt.log.stats",
                logBuffer.retainedSize() + logBuffer.pendingSize(), logBuffer.maxRetained());
        long trimmed = logBuffer.trimmedTotal();
        long dropped = logBuffer.droppedTotal();
        if (trimmed > 0 || dropped > 0) {
            text = text + "  " + I18n.get("tool.mqtt.log.trimmed", trimmed, dropped);
        }
        logStatsLabel.setText(text);
    }

    private void appendLog(MqttLogEntry entry) {
        logBuffer.offer(entry);
    }

    private void stopLogFlushTimer() {
        logFlushTimer.stop();
    }

    /** Session callbacks. State events arrive on the EDT; log events on network threads. */
    private final class PanelListener implements MqttSession.Listener {
        @Override
        public void onConnected(String brokerUrl) {
            applyState(State.CONNECTED);
            if (connCard != null && !connCard.isCollapsed()) connCard.setCollapsed(true);
            if (lastCleanSession) {
                subTableModel.setRowCount(0);
            } else {
                // The broker resumes a persistent session together with its subscriptions.
                markSubscriptions(I18n.get("tool.mqtt.sub.col.subscribed"));
            }
            appendLog(MqttLogEntry.system("-", I18n.get("tool.mqtt.log.connected", brokerUrl)));
        }

        @Override
        public void onConnectionLost(String reason) {
            applyState(State.LOST);
            markSubscriptions(I18n.get("tool.mqtt.sub.col.inactive"));
            String detail = reason == null || reason.isEmpty() ? I18n.get("tool.mqtt.log.unknown") : reason;
            appendLog(MqttLogEntry.system("-", I18n.get("tool.mqtt.log.connectionLost", detail)));
        }

        @Override
        public void onSubscribed(String topic, int qos) {
            subscribeInFlight = false;
            updateActionButtons();
            subTableModel.addRow(new Object[]{topic, qos, I18n.get("tool.mqtt.sub.col.subscribed")});
            appendLog(MqttLogEntry.system(topic, I18n.get("tool.mqtt.log.subscribed", topic, qos)));
        }

        @Override
        public void onUnsubscribed(String topic) {
            appendLog(MqttLogEntry.system(topic, I18n.get("tool.mqtt.log.unsubscribed", topic)));
        }

        @Override
        public void onPublished(String topic, int qos, boolean retain, String payload) {
            publishInFlight = false;
            updateActionButtons();
            appendLog(MqttLogEntry.of(MqttLogEntry.Direction.SENT, topic, qos, retain, payload));
        }

        @Override
        public void onFailed(MqttSession.Operation operation, String message) {
            if (operation == MqttSession.Operation.CONNECT) {
                applyState(State.DISCONNECTED);
                statusStrip.error(I18n.get("tool.mqtt.err.connectFailed", message));
                return;
            }
            if (operation == MqttSession.Operation.SUBSCRIBE) {
                subscribeInFlight = false;
                updateActionButtons();
                statusStrip.error(I18n.get("tool.mqtt.err.subscribeFailed", message));
                return;
            }
            if (operation == MqttSession.Operation.PUBLISH) {
                publishInFlight = false;
                updateActionButtons();
                statusStrip.error(I18n.get("tool.mqtt.err.publishFailed", message));
                return;
            }
            statusStrip.error(I18n.get("tool.mqtt.err.operationFailed", message));
        }

        @Override
        public void onMessage(String topic, MqttMessage message) {
            String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
            appendLog(MqttLogEntry.of(MqttLogEntry.Direction.RECEIVED, topic,
                    message.getQos(), message.isRetained(), payload));
        }
    }

    // ---- test seams (package-private, EDT only) ----

    String stateForTest() {
        return currentState.name();
    }

    void clickConnectForTest() {
        connectBtn.doClick();
    }

    void clickDisconnectForTest() {
        disconnectBtn.doClick();
    }

    void clickPublishForTest() {
        pubBtn.doClick();
    }

    boolean publishEnabledForTest() {
        return pubBtn.isEnabled();
    }

    void flushLogForTest() {
        flushLog();
    }

    int logRowsForTest() {
        return msgTableModel.getRowCount();
    }

    MqttMessageTableModel logModelForTest() {
        return msgTableModel;
    }

    long logTrimmedForTest() {
        return logBuffer.trimmedTotal();
    }

    String logStatsForTest() {
        return logStatsLabel.getText();
    }

    boolean logTimerRunningForTest() {
        return logFlushTimer.isRunning();
    }

    MqttSession sessionForTest() {
        return getSession();
    }

    /** Feeds the log the way the Paho callback thread does. Thread-safe. */
    void offerLogForTest(MqttLogEntry entry) {
        appendLog(entry);
    }
}
