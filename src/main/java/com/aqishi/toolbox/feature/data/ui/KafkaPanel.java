package com.aqishi.toolbox.feature.data.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.Hex;
import com.aqishi.toolbox.util.SearchMatcher;

import com.aqishi.toolbox.feature.codec.ui.JsonPanel;
import com.aqishi.toolbox.feature.codec.ui.XmlPanel;
import com.aqishi.toolbox.feature.data.application.KafkaBrowserService;
import com.aqishi.toolbox.feature.data.application.KafkaProfileStore;
import com.aqishi.toolbox.feature.data.domain.KafkaClientProperties;
import com.aqishi.toolbox.feature.data.domain.KafkaConsumerLag;
import com.aqishi.toolbox.feature.data.domain.KafkaMessageFormat;
import com.aqishi.toolbox.feature.data.domain.KafkaSubscriberAnalysis;
import com.aqishi.toolbox.domain.KafkaProfile;
import com.aqishi.toolbox.domain.KafkaSensitiveProperties;
import com.aqishi.toolbox.infra.secrets.ProfileSecretManager;
import com.aqishi.toolbox.infra.secrets.SecretStore;
import com.aqishi.toolbox.ui.secrets.ProfileSecretUi;
import com.aqishi.toolbox.feature.network.ssh.domain.RemoteEndpoint;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshTunnelBridge;
import com.aqishi.toolbox.feature.network.ssh.infra.KafkaTunnelSupport;
import com.aqishi.toolbox.feature.network.ssh.infra.KafkaBrokerTunnels;
import com.aqishi.toolbox.feature.network.ssh.domain.KafkaBrokerTunnelPlan;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.infra.kafka.KafkaClient;
import com.aqishi.toolbox.infra.messaging.KafkaResource;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.util.UIUtils;

import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;

import javax.swing.*;
import javax.swing.text.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import javax.swing.RowFilter;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

/**
 * Kafka 管理工具面板：支持连接到 Kafka 集群，浏览主题和消费组，查看消费 Lag，拉取并检索消息，以及发送测试消息。
 */
public class KafkaPanel extends ToolPanel implements ManagedResourceOwner {

    private static final int DEFAULT_KAFKA_PORT = 9093;
    private static final int MAX_PREVIEW_BYTES = 256;
    private static final int MAX_FILTER_SCAN_BYTES = 64 * 1024;
    private static final long MAX_FETCH_TOTAL_BYTES = 64L * 1024 * 1024;

    private JComboBox<String> profileCombo;
    private JButton saveProfileBtn;
    private JButton delProfileBtn;
    private final KafkaProfileStore profileStore;
    /** Owns the live profile map; credential property lines live in the vault. */
    private final ProfileSecretManager<KafkaProfile> secretManager;
    private final ProfileSecretUi<KafkaProfile> secretUi;
    private final Map<String, KafkaProfile> profiles;
    /** Credential lines last filled in from the vault; cleared from the form on lock. */
    private String vaultFilledSecretLines;
    private boolean ignoreProfileEvents = false;

    // Collapsible Connection Config
    private Card connectionCard;
    private Badges.BadgeLabel statusBadge;
    private StatusStrip statusStrip;

    private JTextField serversField;
    private JTextArea customPropsArea;
    private JCheckBox useSshCheck;
    private JComboBox<SshConnectionConfig> sshCombo;
    private JButton testBtn;
    private JButton connBtn;
    /** 连接状态：常驻连接卡片标题带右侧，文字 + 语义色双重表达 */
    private JLabel connStatusLabel;

    private volatile boolean isConnected = false;
    private volatile AdminClient adminClient = null;
    private volatile KafkaResource adminResource;
    private volatile KafkaBrowserService browserService;
    private final KafkaClient kafkaClient = new KafkaClient();
    private final java.util.concurrent.atomic.AtomicLong connectGeneration = new java.util.concurrent.atomic.AtomicLong();
    private final Runnable sshChanges = this::refreshSshConfigs;
    private volatile boolean closed;
    private String activeBootstrapServers = "";
    private Properties activeCustomProperties = new Properties();
    /** Bootstrap forwards of the current SSH connection (127.0.0.1, ephemeral ports). */
    private volatile List<SshTunnelBridge.BridgeResult> activeSshBridges = new ArrayList<>();
    private volatile Set<String> activeSshBootstrapHosts = Collections.emptySet();
    /** One forward per advertised broker, opened once the cluster metadata is known. */
    private volatile KafkaBrokerTunnels brokerTunnels;
    /** Broker host to local address mapping installed on every client of the connection. */
    private volatile KafkaTunnelSupport.Routing activeSshRouting;

    // Left Workspace: Topics & Consumer Groups JTabbedPane
    private JTabbedPane leftTabbedPane;
    
    // Topics Tab
    private JTextField topicSearchField;
    private JList<String> topicList;
    private DefaultListModel<String> topicListModel;
    private final List<String> allTopicsList = new ArrayList<>();
    private JButton refreshTopicsBtn;

    // Consumer Groups Tab
    private JTextField groupSearchField;
    private JList<String> groupList;
    private DefaultListModel<String> groupListModel;
    private final List<String> allGroupsList = new ArrayList<>();
    private JButton refreshGroupsBtn;

    // Right Workspace: Tabs
    private JTabbedPane rightTabbedPane;

    // Tab 1: Group Lag
    private JTable lagTable;
    private DefaultTableModel lagTableModel;
    private JLabel lagStatusLabel;

    // Tab 2: Message Viewer
    private JComboBox<String> partitionCombo;
    private JComboBox<String> offsetStrategyCombo;
    private JSpinner msgLimitSpinner;
    private JTextField msgSearchField;
    private JTable messageTable;
    private DefaultTableModel messageTableModel;
    private TableRowSorter<DefaultTableModel> messageTableSorter;
    private JTextArea messageDetailArea;
    private JComboBox<String> detailViewModeCombo;
    private JLabel formatDetectStatusLabel;
    private JButton floatJsonBtn;
    private JButton floatXmlBtn;
    private JTable messageHeadersTable;
    private DefaultTableModel messageHeadersTableModel;
    private JButton fetchBtn;
    private JButton cancelFetchBtn;
    private SwingWorker<List<ConsumerRecord<byte[], byte[]>>, Void> fetchWorker;
    private JLabel fetchStatusLabel;
    private final List<ConsumerRecord<byte[], byte[]>> fetchedRecords = new ArrayList<>();
    private boolean userManualModeSet = false;

    // Tab 3: Message Producer
    private JTextField produceKeyField;
    private JTextArea produceHeadersArea;
    private JTextArea produceValueArea;
    private JButton produceSendBtn;
    private JLabel produceStatusLabel;

    // Tab 4: Topic Subscribers
    private static final int TAB_SUBSCRIBERS = 3;
    private JTable subscriberGroupTable;
    private DefaultTableModel subscriberGroupTableModel;
    private JTable subscriberMemberTable;
    private DefaultTableModel subscriberMemberTableModel;
    private JLabel subscribersStatusLabel;
    private final Map<String, List<MemberDescription>> groupTopicActiveMembers = new HashMap<>();
    private String selectedTopic = null;
    private String loadedSubscriberTopic = null;
    private SwingWorker<KafkaSubscriberAnalysis.Result, Void> subscribersWorker = null;
    private SwingWorker<List<Integer>, Void> partitionsWorker = null;

    // Tab 5: Logging / Console Tab
    private JTextArea consoleOutput;

    public KafkaPanel() {
        this(SecretStore.disabled());
    }

    /** @param secrets vault-backed store for credential properties; {@link SecretStore#disabled()} keeps none */
    public KafkaPanel(SecretStore secrets) {
        this(secrets, java.util.prefs.Preferences.userNodeForPackage(KafkaPanel.class));
    }

    public KafkaPanel(SecretStore secrets, java.util.prefs.Preferences preferences) {
        super(ToolCatalog.KAFKA_CONNECTOR);
        this.profileStore = new KafkaProfileStore(preferences);
        secretManager = new ProfileSecretManager<>(KafkaProfileStore.SECRET_NAMESPACE,
                profileStore, secrets, SwingUtilities::invokeLater);
        profiles = secretManager.profiles();
        secretUi = new ProfileSecretUi<>(secretManager, this::getView);
        secretManager.addListener(new ProfileSecretManager.Listener() {
            @Override
            public void onSecretsLocked() {
                dropVaultFilledProperties();
            }

            @Override
            public void onSecretsUnlocked() {
                KafkaProfile selected = selectedProfile();
                if (selected != null && customPropsArea != null && customPropsArea.isEnabled()
                        && KafkaSensitiveProperties.sensitivePart(customPropsArea.getText()).isEmpty()) {
                    showProfileProperties(selected);
                }
            }
        });
    }

    private KafkaProfile selectedProfile() {
        Object name = profileCombo == null ? null : profileCombo.getSelectedItem();
        return name == null ? null : profiles.get(name.toString());
    }

    /** Public property lines plus the credential lines known right now (vault or legacy). */
    private void showProfileProperties(KafkaProfile p) {
        String secret = secretManager.knownSecrets(p).get(KafkaProfile.SECRET_PROPERTIES);
        vaultFilledSecretLines = p.plaintextPending ? null : secret;
        customPropsArea.setText(KafkaSensitiveProperties.merge(
                KafkaSensitiveProperties.publicPart(p.customProperties), secret));
    }

    private void dropVaultFilledProperties() {
        String filled = vaultFilledSecretLines;
        vaultFilledSecretLines = null;
        if (filled == null || customPropsArea == null) return;
        String current = customPropsArea.getText();
        if (filled.equals(KafkaSensitiveProperties.sensitivePart(current))) {
            customPropsArea.setText(KafkaSensitiveProperties.publicPart(current));
        }
    }

    /** Resolves vault-held credential lines (asking to unlock) before {@code action}. */
    private void withStoredCredentials(Runnable action) {
        KafkaProfile selected = selectedProfile();
        if (selected == null || !secretManager.needsUnlock(selected)
                || !KafkaSensitiveProperties.sensitivePart(customPropsArea.getText()).isEmpty()) {
            action.run();
            return;
        }
        secretUi.withSecrets(selected, false, resolution -> {
            String secret = resolution.field(KafkaProfile.SECRET_PROPERTIES);
            if (secret != null) {
                vaultFilledSecretLines = secret;
                customPropsArea.setText(KafkaSensitiveProperties.merge(customPropsArea.getText(), secret));
            }
            action.run();
        });
    }

    @Override
    protected JComponent build() {
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("data.kit.disconnected"));
        JPanel root = Layouts.page();

        // 连接配置固定在顶部（可整块折叠），状态徽章与连接/断开按钮常驻 Header
        root.add(buildConnectionCard(), BorderLayout.NORTH);

        // 运维控制台的固定动线是「选对象 → 看详情」，左窄右宽用可拖动分隔条按 3:7 分栏
        root.add(Layouts.splitHorizontal(buildBrowser(), buildWorkspace(), 0.3), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        // --- Hook Listeners ---
        setupListeners();

        // --- Load Profiles ---
        loadProfilesFromPrefs();

        return secretUi.wrap(root);
    }

    /** 标签页内容容器：比 page() 更薄的一层内边距，免得和外层页边距叠加过厚 */
    private static JPanel tabPage() {
        JPanel page = Layouts.box(0, Tokens.SPACE_MD);
        page.setBorder(KitBorders.padding(Tokens.SPACE_MD));
        return page;
    }

    /** 卡片底部状态文字：小一号字 + 次要色，不跟表格内容抢视线 */
    private static JLabel statusLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(Tokens.fontCaption());
        label.setForeground(Tokens.mutedForeground());
        return label;
    }

    // ==================== 顶部：连接配置卡片 ====================

    /**
     * 连接卡片：标题带本身就是折叠开关，右侧常驻连接状态。
     *
     * <p>没有直接用 {@code Card.titled(...)}，因为标题文案要跟着折叠状态变
     * （「点击折叠 / 点击展开」），所以自己拼一条与卡片标题带等高的行，
     * 再用 {@link Card.Hairline} 跟表单分隔，视觉上与其它卡片一致。</p>
     */
    private Card buildConnectionCard() {
        connStatusLabel = new JLabel();
        connStatusLabel.setFont(Tokens.fontCaption());
        statusBadge = Badges.neutral(I18n.get("data.kit.disconnected"));

        profileCombo = Fields.combo(new String[0], 180);
        profileCombo.addActionListener(e -> onProfileSelected());
        saveProfileBtn = Buttons.secondary("保存配置");
        delProfileBtn = Buttons.danger("删除配置");

        serversField = Fields.text("127.0.0.1:9093");
        testBtn = Buttons.secondary("测试连接");
        connBtn = Buttons.primary("连接");

        customPropsArea = new JTextArea(2, 40);
        customPropsArea.setFont(Tokens.fontMono());
        customPropsArea.putClientProperty("JTextArea.placeholderText", "例如: \nrequest.timeout.ms=6000\nsecurity.protocol=PLAINTEXT");

        useSshCheck = new JCheckBox("启用 SSH 隧道");
        java.util.List<SshConnectionConfig> sshList = SshConfigStore.getInstance().getAll();
        sshCombo = Fields.combo(sshList.toArray(new SshConnectionConfig[0]));
        sshCombo.setEnabled(false);
        useSshCheck.addActionListener(e -> sshCombo.setEnabled(useSshCheck.isSelected() && !isConnected));
        SshConfigStore.getInstance().addChangeListener(sshChanges);

        JPanel sshRow = Layouts.box(Tokens.SPACE_MD, 0);
        sshRow.add(useSshCheck, BorderLayout.WEST);
        sshRow.add(sshCombo, BorderLayout.CENTER);

        FormGrid form = new FormGrid();
        form.rowCompact("已存配置:", profileCombo, Layouts.wrapRow(saveProfileBtn, delProfileBtn));
        form.row("Bootstrap Servers:", serversField);
        form.row("SSH 隧道:", sshRow);
        form.row("连接提示:", Fields.note("隧道模式请填写 SSH 服务器可访问的 Kafka 地址；如果 Broker 返回的 advertised.listeners 是本机不可达地址，连接会明确提示需要调整 Kafka 端配置。"));
        form.row("自定义属性 (Key=Value):", Fields.scrollBoxed(customPropsArea));

        connectionCard = Card.titled(getLabel()).setCollapsible(true);
        connectionCard.addHeaderAction(statusBadge);
        connectionCard.addHeaderAction(testBtn);
        connectionCard.addHeaderAction(connBtn);
        connectionCard.setContent(form);

        bindConnectionStatus();
        return connectionCard;
    }

    private void bindConnectionStatus() {
        updateConnStatus();
        connBtn.addPropertyChangeListener("text", e -> updateConnStatus());
    }

    private void updateConnStatus() {
        boolean connected = "断开".equals(connBtn.getText());
        connStatusLabel.setText(connected ? "状态：已连接" : "状态：未连接");
        connStatusLabel.setForeground(connected ? Tokens.success() : Tokens.danger());
        if (statusBadge != null) {
            statusBadge.setBadge(
                    connected ? I18n.get("data.kit.connected") : I18n.get("data.kit.disconnected"),
                    connected ? Badges.Tone.SUCCESS : Badges.Tone.NEUTRAL);
        }
    }

    // ==================== 左栏：对象浏览 ====================

    /** 左栏：主题 / 消费组两个列表，各自带过滤框与刷新按钮 */
    private JComponent buildBrowser() {
        leftTabbedPane = new JTabbedPane();
        leftTabbedPane.setBorder(null);

        topicSearchField = Fields.text("", "过滤主题...");
        topicSearchField.setToolTipText(I18n.get("tool.kafka.filter.topic.tooltip"));
        refreshTopicsBtn = Buttons.secondary("刷新");
        topicListModel = new DefaultListModel<>();
        topicList = new JList<>(topicListModel);
        topicList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        leftTabbedPane.addTab("主题 (Topics)", listTab(topicSearchField, refreshTopicsBtn, topicList));

        groupSearchField = Fields.text("", "过滤消费组...");
        groupSearchField.setToolTipText(I18n.get("tool.kafka.filter.group.tooltip"));
        refreshGroupsBtn = Buttons.secondary("刷新");
        groupListModel = new DefaultListModel<>();
        groupList = new JList<>(groupListModel);
        groupList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        leftTabbedPane.addTab("消费组 (Groups)", listTab(groupSearchField, refreshGroupsBtn, groupList));

        return leftTabbedPane;
    }

    /** 列表页：过滤框吃掉整行宽度、刷新按钮贴右，列表卡片吸收剩余高度 */
    private static JComponent listTab(JTextField search, JButton refresh, JList<String> list) {
        JPanel bar = Layouts.box(Tokens.SPACE_SM, 0);
        bar.add(search, BorderLayout.CENTER);
        bar.add(refresh, BorderLayout.EAST);

        Card card = Card.plain().setFlush(true);
        card.setContent(Fields.scroll(list));

        JPanel page = tabPage();
        page.add(bar, BorderLayout.NORTH);
        page.add(card, BorderLayout.CENTER);
        return page;
    }

    // ==================== 右栏：详情与操作 ====================

    /** 右栏：Lag / 消息 / 生产 / 订阅者 / 日志五个视图，保留原有的标签页结构 */
    private JComponent buildWorkspace() {
        rightTabbedPane = new JTabbedPane();
        rightTabbedPane.setBorder(null);
        rightTabbedPane.addTab("消费 Lag 详情", buildLagTab());
        rightTabbedPane.addTab("消息查看", buildViewerTab());
        rightTabbedPane.addTab("发送消息模拟", buildProducerTab());
        rightTabbedPane.addTab("主题订阅者", buildSubscribersTab());
        rightTabbedPane.addTab("控制台日志", buildConsoleTab());
        return rightTabbedPane;
    }

    /** 消费 Lag：单表铺满，提示语挂在卡片底部状态条上，不再单独占一行 */
    private JComponent buildLagTab() {
        lagTableModel = new DefaultTableModel(new String[]{"主题", "分区 ID", "已提交 Offset", "最新 Log End Offset", "消费 Lag"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) { return false; }
        };
        lagTable = new JTable(lagTableModel);
        Tables.style(lagTable);
        lagStatusLabel = statusLabel("选择左侧消费组查看消费详情。(提示: 双击主题可直接切换到相应主题)");

        Card card = Card.plain().setFlush(true);
        card.setContent(Fields.scroll(lagTable));
        card.setFooter(lagStatusLabel);

        JPanel page = tabPage();
        page.add(card, BorderLayout.CENTER);
        return page;
    }

    /** 消息查看：顶部一条过滤/拉取操作条，下面「列表 + 详情」上下分栏 */
    private JComponent buildViewerTab() {
        // 下拉框给固定宽度（组件库允许的例外），否则会被 ActionBar 拉成几倍宽
        partitionCombo = Fields.combo(new String[0], 110);
        offsetStrategyCombo = Fields.combo(new String[]{
                "最新位置",
                "从头开始"
        }, 140);
        offsetStrategyCombo.setSelectedItem("最新位置");

        msgLimitSpinner = Fields.spinner(100, 1, 100000, 100);

        msgSearchField = Fields.text("", "过滤 Value/Key...");
        fetchBtn = Buttons.primary("拉取消息");
        fetchBtn.setMinimumSize(fetchBtn.getPreferredSize());
        cancelFetchBtn = Buttons.danger(I18n.get("devtools.cancel"));
        cancelFetchBtn.setEnabled(false);
        cancelFetchBtn.addActionListener(e -> cancelFetchMessages());

        ActionBar bar = new ActionBar();
        bar.left(Fields.label("分区:"));
        bar.left(partitionCombo);
        bar.left(Fields.label("策略:"));
        bar.left(offsetStrategyCombo);
        bar.left(Fields.label("数量:"));
        bar.left(msgLimitSpinner);
        bar.left(Fields.label("检索:"));
        bar.left(msgSearchField);
        bar.right(cancelFetchBtn);
        bar.right(fetchBtn);

        Card controls = Card.plain();
        controls.setContent(bar);

        messageTableModel = new DefaultTableModel(new String[]{"分区 ID", "Offset", "时间戳", "Headers 数量", "Key 长度", "Key", "Value 长度", "Value"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) { return false; }
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                switch (columnIndex) {
                    case 0: return Integer.class;
                    case 1: return Long.class;
                    case 3: return Integer.class;
                    case 4: return Integer.class;
                    case 6: return Integer.class;
                    default: return String.class;
                }
            }
        };
        messageTable = new JTable(messageTableModel);
        Tables.style(messageTable);
        messageTableSorter = new TableRowSorter<>(messageTableModel);
        messageTable.setRowSorter(messageTableSorter);

        fetchStatusLabel = statusLabel("选择左侧主题。");
        Card listCard = Card.plain().setFlush(true);
        listCard.setContent(Fields.scroll(messageTable));
        listCard.setFooter(fetchStatusLabel);

        messageDetailArea = new JTextArea();
        messageDetailArea.setFont(Tokens.fontMono());
        messageDetailArea.setEditable(false);
        messageDetailArea.setLineWrap(true);
        messageDetailArea.setWrapStyleWord(true);
        messageDetailArea.setBorder(KitBorders.padding(Tokens.SPACE_SM));

        JPanel messageDetailContainer = new JPanel(new BorderLayout(0, 2));

        JPanel detailToolBar = new JPanel(new BorderLayout(Tokens.SPACE_SM, 0));
        detailToolBar.setOpaque(false);
        detailToolBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Tokens.border()),
                BorderFactory.createEmptyBorder(4, 8, 4, 8)
        ));

        detailViewModeCombo = Fields.combo(new String[]{"🔤 文本模式", "🔢 HEX 模式"}, 110);
        detailToolBar.add(detailViewModeCombo, BorderLayout.WEST);

        formatDetectStatusLabel = Fields.caption("");

        JButton beautifyInlineBtn = Buttons.secondary(I18n.get("network.kit.beautify"));
        beautifyInlineBtn.addActionListener(e -> {
            String txt = messageDetailArea.getText();
            if (txt == null || txt.isBlank()) return;
            try {
                messageDetailArea.setText(JsonFormatter.pretty(txt));
                messageDetailArea.setCaretPosition(0);
            } catch (Exception ex) {
                if (statusStrip != null) statusStrip.warn(Errors.describeRoot(ex));
            }
        });
        JButton copyDetailBtn = Buttons.secondary(I18n.get("devtools.copy"));
        Buttons.bindCopy(copyDetailBtn, () -> messageDetailArea.getText(), statusStrip);

        floatJsonBtn = UIUtils.button("{ } JSON", 85);
        floatJsonBtn.setToolTipText("JSON 格式化工具");
        floatXmlBtn = UIUtils.button("< > XML", 85);
        floatXmlBtn.setToolTipText("XML 格式化工具");

        floatJsonBtn.addActionListener(e -> {
            String txt = messageDetailArea.getSelectedText();
            if (txt == null || txt.trim().isEmpty()) {
                txt = messageDetailArea.getText();
            }
            if (txt == null || txt.trim().isEmpty()) {
                if (statusStrip != null) statusStrip.info("请先选择需要格式化的消息内容！");
                return;
            }
            jumpToFormatter("json.format", txt);
        });

        floatXmlBtn.addActionListener(e -> {
            String txt = messageDetailArea.getSelectedText();
            if (txt == null || txt.trim().isEmpty()) {
                txt = messageDetailArea.getText();
            }
            if (txt == null || txt.trim().isEmpty()) {
                if (statusStrip != null) statusStrip.info("请先选择需要格式化的消息内容！");
                return;
            }
            jumpToFormatter("xml.format", txt);
        });

        JPanel rightBtnsPanel = Layouts.wrapRow(Tokens.SPACE_XS, 0,
                formatDetectStatusLabel, beautifyInlineBtn, copyDetailBtn, floatJsonBtn, floatXmlBtn);

        detailToolBar.add(rightBtnsPanel, BorderLayout.EAST);

        messageDetailContainer.add(detailToolBar, BorderLayout.NORTH);
        messageDetailContainer.add(CodeEditor.wrap(messageDetailArea), BorderLayout.CENTER);

        messageHeadersTableModel = new DefaultTableModel(new String[]{"属性名称 (Key)", "属性值 (Value)"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) { return false; }
        };
        messageHeadersTable = new JTable(messageHeadersTableModel);
        Tables.style(messageHeadersTable);

        JTabbedPane messageDetailTabbedPane = new JTabbedPane();
        messageDetailTabbedPane.setBorder(null);
        messageDetailTabbedPane.addTab("消息内容 (Value)", messageDetailContainer);
        messageDetailTabbedPane.addTab("消息属性 (Headers)", Fields.scroll(messageHeadersTable));

        Card detailCard = Card.plain().setFlush(true);
        detailCard.setContent(messageDetailTabbedPane);

        JPanel page = tabPage();
        page.add(controls, BorderLayout.NORTH);
        page.add(Layouts.splitVertical(listCard, detailCard, 0.5), BorderLayout.CENTER);
        return page;
    }

    /** 发送消息：Key / Headers 是短表单放上面，Value 需要空间所以独占一张铺满卡片 */
    private JComponent buildProducerTab() {
        produceKeyField = Fields.text("");

        produceHeadersArea = new JTextArea(3, 40);
        produceHeadersArea.setFont(Tokens.fontMono());
        produceHeadersArea.putClientProperty("JTextArea.placeholderText", "例如:\ntraceId=123456\napp=toolbox\ncontent-type=application/json");

        FormGrid form = new FormGrid();
        form.row("Key (可选):", produceKeyField);
        form.row("自定义属性 (Headers, Key=Value):", Fields.scrollBoxed(produceHeadersArea));

        Card metaCard = Card.titled("消息元数据");
        metaCard.setContent(form);

        produceValueArea = new JTextArea();
        produceValueArea.setFont(Tokens.fontMono());
        produceValueArea.setLineWrap(true);
        produceValueArea.setWrapStyleWord(true);
        produceValueArea.setBorder(KitBorders.padding(Tokens.SPACE_SM));

        produceSendBtn = Buttons.primary("发送消息");
        produceStatusLabel = statusLabel("");

        Card valueCard = Card.flush("Value (内容)");
        valueCard.setContent(CodeEditor.wrap(produceValueArea));
        valueCard.addHeaderAction(produceSendBtn);
        valueCard.setFooter(produceStatusLabel);

        KeyStroke sendStroke = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        produceValueArea.getInputMap(JComponent.WHEN_FOCUSED).put(sendStroke, "kafka.send");
        produceValueArea.getActionMap().put("kafka.send", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                produceMessage();
            }
        });

        JPanel page = tabPage();
        page.add(metaCard, BorderLayout.NORTH);
        page.add(valueCard, BorderLayout.CENTER);
        return page;
    }

    /** 主题订阅者：消费组与其成员是主从关系，用上下分栏代替两个 TitledBorder */
    private JComponent buildSubscribersTab() {
        subscriberGroupTableModel = new DefaultTableModel(new String[]{"消费组 ID", "状态 (State)", "订阅类型", "当前总成员数"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) { return false; }
        };
        subscriberGroupTable = new JTable(subscriberGroupTableModel);
        Tables.style(subscriberGroupTable);
        subscriberGroupTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        Card groupCard = Card.flush("订阅了该主题的消费组");
        groupCard.setContent(Fields.scroll(subscriberGroupTable));
        JButton refreshSubscribersBtn = Buttons.secondary(I18n.get("tool.kafka.subscribers.refresh"));
        refreshSubscribersBtn.addActionListener(e -> {
            if (selectedTopic != null && !selectedTopic.isEmpty()) {
                loadTopicSubscribers(selectedTopic);
            }
        });
        groupCard.addHeaderAction(refreshSubscribersBtn);

        subscriberMemberTableModel = new DefaultTableModel(new String[]{"消费者成员 ID", "客户端 ID (ClientId)", "主机 (Host)", "分配的分区"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) { return false; }
        };
        subscriberMemberTable = new JTable(subscriberMemberTableModel);
        Tables.style(subscriberMemberTable);
        subscriberMemberTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        subscribersStatusLabel = statusLabel(I18n.get("tool.kafka.subscribers.hint"));
        Card memberCard = Card.flush("选中消费组的活跃消费者成员 (分配了该主题分区)");
        memberCard.setContent(Fields.scroll(subscriberMemberTable));
        memberCard.setFooter(subscribersStatusLabel);

        JPanel page = tabPage();
        page.add(Layouts.splitVertical(groupCard, memberCard, 0.45), BorderLayout.CENTER);
        return page;
    }

    /** 控制台日志：铺满型卡片，长堆栈才有地方展开 */
    private JComponent buildConsoleTab() {
        consoleOutput = new JTextArea();
        consoleOutput.setFont(Tokens.fontMono());
        consoleOutput.setEditable(false);
        consoleOutput.setBorder(KitBorders.padding(Tokens.SPACE_SM));

        Card card = Card.plain().setFlush(true);
        card.setContent(Fields.scroll(consoleOutput));

        JPanel page = tabPage();
        page.add(card, BorderLayout.CENTER);
        return page;
    }

    private void setupListeners() {
        saveProfileBtn.addActionListener(e -> saveProfile());
        delProfileBtn.addActionListener(e -> deleteProfile());

        testBtn.addActionListener(e -> testConnection());
        connBtn.addActionListener(e -> toggleConnection());

        refreshTopicsBtn.addActionListener(e -> loadTopicsList());
        refreshGroupsBtn.addActionListener(e -> loadGroupsList());

        // Sidebar List Selection Listeners
        topicList.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            String topic = topicList.getSelectedValue();
            if (topic != null) {
                onTopicSelected(topic);
            }
        });

        // Topic List Double Click -> Auto fetch latest 50 messages
        topicList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && topicList.getSelectedValue() != null) {
                    selectTopic(topicList.getSelectedValue(), true);
                }
            }
        });

        detailViewModeCombo.addActionListener(e -> {
            userManualModeSet = true;
            int viewIdx = messageTable.getSelectedRow();
            if (viewIdx >= 0) {
                int modelIdx = messageTable.convertRowIndexToModel(viewIdx);
                if (modelIdx >= 0 && modelIdx < fetchedRecords.size()) {
                    displayMessageValue(fetchedRecords.get(modelIdx));
                }
            }
        });

        // Message Table selection -> Value formatting & Headers list
        messageTable.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            userManualModeSet = false;
            int viewIdx = messageTable.getSelectedRow();
            messageHeadersTableModel.setRowCount(0);
            if (viewIdx >= 0) {
                int modelIdx = messageTable.convertRowIndexToModel(viewIdx);
                if (modelIdx >= 0 && modelIdx < fetchedRecords.size()) {
                    ConsumerRecord<byte[], byte[]> rec = fetchedRecords.get(modelIdx);
                    displayMessageValue(rec);

                    if (rec.headers() != null) {
                        for (Header header : rec.headers()) {
                            String hKey = header.key();
                            String hVal = header.value() != null ? new String(header.value(), StandardCharsets.UTF_8) : "[null]";
                            messageHeadersTableModel.addRow(new Object[]{hKey, hVal});
                        }
                    }
                } else {
                    messageDetailArea.setText("");
                    detectAndHighlightFormat("");
                }
            } else {
                messageDetailArea.setText("");
                detectAndHighlightFormat("");
            }
        });

        groupList.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            String group = groupList.getSelectedValue();
            if (group != null) {
                onGroupSelected(group);
            }
        });

        // Tab Switch Listener: 切换到主题订阅者时按需懒加载
        rightTabbedPane.addChangeListener(e -> {
            if (rightTabbedPane.getSelectedIndex() == TAB_SUBSCRIBERS) {
                if (selectedTopic != null && !selectedTopic.isEmpty()) {
                    if (!selectedTopic.equals(loadedSubscriberTopic)) {
                        loadTopicSubscribers(selectedTopic);
                    }
                } else {
                    subscribersStatusLabel.setText(I18n.get("tool.kafka.subscribers.hint"));
                }
            }
        });

        // Filter Topics
        topicSearchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filterTopics(); }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filterTopics(); }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filterTopics(); }
        });

        // Filter Consumer Groups
        groupSearchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filterGroups(); }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filterGroups(); }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filterGroups(); }
        });

        // Filter Messages
        msgSearchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filterMessages(); }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filterMessages(); }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filterMessages(); }
        });

        // Lag Table double click -> Switch to Topic & Auto fetch latest 50
        lagTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && lagTable.getSelectedRow() != -1) {
                    int row = lagTable.getSelectedRow();
                    String topic = (String) lagTableModel.getValueAt(row, 0);
                    if (topic != null && !topic.trim().isEmpty()) {
                        selectTopic(topic.trim(), true);
                    }
                }
            }
        });
        subscriberGroupTable.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            int row = subscriberGroupTable.getSelectedRow();
            subscriberMemberTableModel.setRowCount(0);
            if (row >= 0) {
                String groupId = (String) subscriberGroupTable.getValueAt(row, 0);
                java.util.List<MemberDescription> members = groupTopicActiveMembers.get(groupId);
                if (members != null) {
                    String selectedTopic = topicList.getSelectedValue();
                    for (MemberDescription m : members) {
                        java.util.List<Integer> partitions = new java.util.ArrayList<>();
                        for (TopicPartition tp : m.assignment().topicPartitions()) {
                            if (tp.topic().equals(selectedTopic)) {
                                partitions.add(tp.partition());
                            }
                        }
                        java.util.Collections.sort(partitions);
                        String partitionStr = partitions.toString();

                        subscriberMemberTableModel.addRow(new Object[]{
                                m.consumerId(), m.clientId(), m.host(), partitionStr
                        });
                    }
                }
            }
        });

        // Subscriber Group Table Double Click -> Switch to Consumer Group Lag
        subscriberGroupTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && subscriberGroupTable.getSelectedRow() != -1) {
                    int row = subscriberGroupTable.getSelectedRow();
                    String groupId = (String) subscriberGroupTableModel.getValueAt(row, 0);
                    if (groupId != null && !groupId.trim().isEmpty()) {
                        selectGroup(groupId.trim());
                    }
                }
            }
        });

        // Fetch & Produce actions
        fetchBtn.addActionListener(e -> fetchMessages());
        produceSendBtn.addActionListener(e -> produceMessage());

        // Context Menus for Message Viewer
        setupMessageDetailContextMenu();
        setupMessageTableContextMenu();
    }

    private void setupMessageDetailContextMenu() {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem jsonItem = new JMenuItem("进入 JSON 格式化工具");
        jsonItem.addActionListener(e -> {
            String txt = messageDetailArea.getSelectedText();
            if (txt == null || txt.trim().isEmpty()) {
                txt = messageDetailArea.getText();
            }
            if (txt == null || txt.trim().isEmpty()) {
                UIUtils.info(getView(), "请先选择需要格式化的消息内容！");
                return;
            }
            jumpToFormatter("json.format", txt);
        });

        JMenuItem xmlItem = new JMenuItem("进入 XML 格式化工具");
        xmlItem.addActionListener(e -> {
            String txt = messageDetailArea.getSelectedText();
            if (txt == null || txt.trim().isEmpty()) {
                txt = messageDetailArea.getText();
            }
            if (txt == null || txt.trim().isEmpty()) {
                UIUtils.info(getView(), "请先选择需要格式化的消息内容！");
                return;
            }
            jumpToFormatter("xml.format", txt);
        });

        JMenuItem copyItem = new JMenuItem("复制选中文本");
        copyItem.addActionListener(e -> {
            String sel = messageDetailArea.getSelectedText();
            if (sel != null && !sel.isEmpty()) {
                UIUtils.copyToClipboard(sel);
            } else if (!messageDetailArea.getText().isEmpty()) {
                UIUtils.copyToClipboard(messageDetailArea.getText());
            }
        });

        JMenuItem selectAllItem = new JMenuItem("全选");
        selectAllItem.addActionListener(e -> messageDetailArea.selectAll());

        menu.add(jsonItem);
        menu.add(xmlItem);
        menu.addSeparator();
        menu.add(copyItem);
        menu.add(selectAllItem);

        messageDetailArea.setComponentPopupMenu(menu);

        // 显式监听右键点击，确保各外观包下右键弹出菜单无缝响应
        messageDetailArea.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                showMenu(e);
            }
            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                showMenu(e);
            }
            private void showMenu(java.awt.event.MouseEvent e) {
                if (e.isPopupTrigger() || SwingUtilities.isRightMouseButton(e)) {
                    menu.show(e.getComponent(), e.getX(), e.getY());
                }
            }
        });

        // 监听选区变化：选中文本时自动识别格式并高亮对应悬浮按钮 + HEX 模式双向选区同步
        messageDetailArea.addCaretListener(e -> {
            String sel = messageDetailArea.getSelectedText();
            if (sel != null && !sel.trim().isEmpty()) {
                detectAndHighlightFormat(sel);
            } else {
                detectAndHighlightFormat(messageDetailArea.getText());
            }
            syncHexSelection();
        });
    }

    private void detectAndHighlightFormat(String rawText) {
        if (floatJsonBtn == null || floatXmlBtn == null || formatDetectStatusLabel == null) return;

        if (rawText == null || rawText.trim().isEmpty()) {
            floatJsonBtn.setText("{ } JSON");
            floatXmlBtn.setText("< > XML");
            formatDetectStatusLabel.setText("");
            return;
        }

        String selText = messageDetailArea.getSelectedText();
        boolean hasSelection = (selText != null && !selText.trim().isEmpty());
        String selectionHint = hasSelection ? "【已选中 " + selText.length() + " 字符】" : null;

        switch (KafkaMessageFormat.detect(rawText)) {
            case EMPTY -> {
                floatJsonBtn.setText("{ } JSON");
                floatXmlBtn.setText("< > XML");
                formatDetectStatusLabel.setText("");
            }
            case JSON -> {
                floatJsonBtn.setText("★ { } JSON");
                floatXmlBtn.setText("< > XML");
                formatDetectStatusLabel.setText(selectionHint != null ? selectionHint : "智能检测: JSON 结构");
            }
            case XML -> {
                floatXmlBtn.setText("★ < > XML");
                floatJsonBtn.setText("{ } JSON");
                formatDetectStatusLabel.setText(selectionHint != null ? selectionHint : "智能检测: XML 结构");
            }
            default -> {
                floatJsonBtn.setText("{ } JSON");
                floatXmlBtn.setText("< > XML");
                formatDetectStatusLabel.setText(selectionHint != null ? selectionHint : "");
            }
        }
    }

    private void setupMessageTableContextMenu() {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem jsonItem = new JMenuItem("进入 JSON 格式化工具");
        jsonItem.addActionListener(e -> {
            int viewIdx = messageTable.getSelectedRow();
            if (viewIdx >= 0) {
                int modelIdx = messageTable.convertRowIndexToModel(viewIdx);
                if (modelIdx >= 0 && modelIdx < fetchedRecords.size()) {
                    ConsumerRecord<byte[], byte[]> rec = fetchedRecords.get(modelIdx);
                    byte[] v = rec.value();
                    String valStr = v != null ? new String(v, StandardCharsets.UTF_8) : "";
                    if (!valStr.trim().isEmpty()) {
                        jumpToFormatter("json.format", valStr);
                    } else {
                        UIUtils.info(getView(), "选中的消息 Value 为空！");
                    }
                }
            } else {
                UIUtils.info(getView(), "请先在表格中选择一条消息！");
            }
        });

        JMenuItem xmlItem = new JMenuItem("进入 XML 格式化工具");
        xmlItem.addActionListener(e -> {
            int viewIdx = messageTable.getSelectedRow();
            if (viewIdx >= 0) {
                int modelIdx = messageTable.convertRowIndexToModel(viewIdx);
                if (modelIdx >= 0 && modelIdx < fetchedRecords.size()) {
                    ConsumerRecord<byte[], byte[]> rec = fetchedRecords.get(modelIdx);
                    byte[] v = rec.value();
                    String valStr = v != null ? new String(v, StandardCharsets.UTF_8) : "";
                    if (!valStr.trim().isEmpty()) {
                        jumpToFormatter("xml.format", valStr);
                    } else {
                        UIUtils.info(getView(), "选中的消息 Value 为空！");
                    }
                }
            } else {
                UIUtils.info(getView(), "请先在表格中选择一条消息！");
            }
        });

        JMenuItem copyValItem = new JMenuItem("复制 Value 内容");
        copyValItem.addActionListener(e -> {
            int viewIdx = messageTable.getSelectedRow();
            if (viewIdx >= 0) {
                int modelIdx = messageTable.convertRowIndexToModel(viewIdx);
                if (modelIdx >= 0 && modelIdx < fetchedRecords.size()) {
                    ConsumerRecord<byte[], byte[]> rec = fetchedRecords.get(modelIdx);
                    if (rec.value() != null) {
                        byte[] v = rec.value();
                        if ("🔢 HEX 模式".equals(detailViewModeCombo.getSelectedItem())) {
                            UIUtils.copyToClipboard(formatHexDump(v));
                        } else {
                            UIUtils.copyToClipboard(new String(v, StandardCharsets.UTF_8));
                        }
                    }
                }
            }
        });

        JMenuItem copyKeyItem = new JMenuItem("复制 Key 内容");
        copyKeyItem.addActionListener(e -> {
            int viewIdx = messageTable.getSelectedRow();
            if (viewIdx >= 0) {
                int modelIdx = messageTable.convertRowIndexToModel(viewIdx);
                if (modelIdx >= 0 && modelIdx < fetchedRecords.size()) {
                    ConsumerRecord<byte[], byte[]> rec = fetchedRecords.get(modelIdx);
                    if (rec.key() != null) {
                        UIUtils.copyToClipboard(new String(rec.key(), StandardCharsets.UTF_8));
                    }
                }
            }
        });

        menu.add(jsonItem);
        menu.add(xmlItem);
        menu.addSeparator();
        menu.add(copyValItem);
        menu.add(copyKeyItem);

        messageTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                showMenu(e);
            }
            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                showMenu(e);
            }
            private void showMenu(java.awt.event.MouseEvent e) {
                if (e.isPopupTrigger()) {
                    int row = messageTable.rowAtPoint(e.getPoint());
                    if (row >= 0 && row < messageTable.getRowCount()) {
                        messageTable.setRowSelectionInterval(row, row);
                    }
                    menu.show(e.getComponent(), e.getX(), e.getY());
                }
            }
        });
    }

    private void jumpToFormatter(String toolId, String text) {
        com.aqishi.toolbox.ui.MainFrame mainFrame = com.aqishi.toolbox.ui.MainFrame.getMainFrame(getView());
        if (mainFrame != null) {
            ToolPanel targetTool = mainFrame.findTool(toolId);
            if ("json.format".equals(toolId) && targetTool instanceof JsonPanel) {
                ((JsonPanel) targetTool).formatTextWithReturn(text, "kafka.connector", "Kafka 工具");
            } else if ("xml.format".equals(toolId) && targetTool instanceof XmlPanel) {
                ((XmlPanel) targetTool).formatTextWithReturn(text, "kafka.connector", "Kafka 工具");
            }
            mainFrame.selectTool(toolId);
        }
    }

    private void filterGroups() {
        SearchMatcher matcher = SearchMatcher.of(groupSearchField.getText());
        groupListModel.clear();
        for (String g : allGroupsList) {
            if (matcher.test(g)) {
                groupListModel.addElement(g);
            }
        }
    }

    private void filterMessages() {
        String rawInput = msgSearchField.getText();
        if (rawInput == null || rawInput.trim().isEmpty()) {
            messageTableSorter.setRowFilter(null);
            return;
        }

        String query = rawInput.trim().toLowerCase(Locale.ROOT);
        String normalizedQuery = stripWhitespace(query);

        messageTableSorter.setRowFilter(new RowFilter<DefaultTableModel, Integer>() {
            @Override
            public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                // 优先匹配表格中已解码的 Key 与 Value 预览列
                String keyCell = entry.getStringValue(5);
                if (matchesFilterQuery(keyCell, query, normalizedQuery)) {
                    return true;
                }
                String previewCell = entry.getStringValue(7);
                if (matchesFilterQuery(previewCell, query, normalizedQuery)) {
                    return true;
                }

                int modelRow = entry.getIdentifier();
                if (modelRow >= 0 && modelRow < fetchedRecords.size()) {
                    ConsumerRecord<byte[], byte[]> rec = fetchedRecords.get(modelRow);
                    byte[] vBytes = rec.value();
                    if (vBytes != null && vBytes.length > MAX_PREVIEW_BYTES && !isBinaryData(vBytes)) {
                        String val = new String(vBytes, 0, Math.min(vBytes.length, MAX_FILTER_SCAN_BYTES), StandardCharsets.UTF_8);
                        if (matchesFilterQuery(val, query, normalizedQuery)) {
                            return true;
                        }
                    }

                    byte[] kBytes = rec.key();
                    if (kBytes != null && kBytes.length > MAX_PREVIEW_BYTES && !isBinaryData(kBytes)) {
                        String key = new String(kBytes, 0, Math.min(kBytes.length, MAX_FILTER_SCAN_BYTES), StandardCharsets.UTF_8);
                        if (matchesFilterQuery(key, query, normalizedQuery)) {
                            return true;
                        }
                    }
                }
                return false;
            }
        });
    }

    private static String stripWhitespace(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (!Character.isWhitespace(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    private static boolean matchesFilterQuery(String text, String lowerQuery, String normalizedQuery) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        if (containsIgnoreCase(text, lowerQuery)) {
            return true;
        }
        return !normalizedQuery.isEmpty() && containsIgnoreWhitespaceAndCase(text, normalizedQuery);
    }

    private static boolean containsIgnoreCase(String text, String lowerQuery) {
        int qLen = lowerQuery.length();
        if (qLen == 0) {
            return true;
        }
        int limit = text.length() - qLen;
        for (int i = 0; i <= limit; i++) {
            if (text.regionMatches(true, i, lowerQuery, 0, qLen)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsIgnoreWhitespaceAndCase(String text, String normalizedLowerQuery) {
        int tLen = text.length();
        int qLen = normalizedLowerQuery.length();
        if (qLen == 0) {
            return true;
        }
        char first = normalizedLowerQuery.charAt(0);
        for (int i = 0; i < tLen; i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || Character.toLowerCase(c) != first) {
                continue;
            }
            int ti = i + 1;
            int qi = 1;
            while (qi < qLen && ti < tLen) {
                char tc = text.charAt(ti++);
                if (Character.isWhitespace(tc)) {
                    continue;
                }
                if (Character.toLowerCase(tc) != normalizedLowerQuery.charAt(qi)) {
                    break;
                }
                qi++;
            }
            if (qi == qLen) {
                return true;
            }
        }
        return false;
    }

    private void selectTopic(String topicName) {
        selectTopic(topicName, false);
    }

    private void selectTopic(String topicName, boolean autoFetch) {
        leftTabbedPane.setSelectedIndex(0);
        if (!topicSearchField.getText().isEmpty()) {
            topicSearchField.setText("");
        }
        if (allTopicsList.contains(topicName)) {
            topicList.setSelectedValue(topicName, true);
        }
        onTopicSelected(topicName);
        rightTabbedPane.setSelectedIndex(1);

        if (autoFetch) {
            // 双击主题 = 拉取最新 50 条。早先选的是下拉框里不存在的选项，被静默忽略，
            // 实际沿用了当前的策略与条数。
            offsetStrategyCombo.setSelectedIndex(0);
            msgLimitSpinner.setValue(50);
            fetchMessages();
        }
    }

    private void selectGroup(String groupId) {
        leftTabbedPane.setSelectedIndex(1);
        if (groupSearchField != null && !groupSearchField.getText().isEmpty()) {
            groupSearchField.setText("");
        }
        if (allGroupsList.contains(groupId)) {
            groupList.setSelectedValue(groupId, true);
        }
        onGroupSelected(groupId);
        rightTabbedPane.setSelectedIndex(0);
    }

    private void consoleLog(String msg) {
        SwingUtilities.invokeLater(() -> {
            consoleOutput.append(msg + "\n\n");
            consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());
        });
    }

    private Properties parseCustomProperties() {
        try {
            return KafkaClientProperties.parseText(customPropsArea.getText());
        } catch (Exception ex) {
            consoleLog("解析自定义属性出错: " + ex.getMessage());
            return new Properties();
        }
    }

    /**
     * Establishes the SSH forwards of a Kafka connection and returns the address the client
     * uses to bootstrap.
     *
     * <p>Only the bootstrap servers are forwarded here, each on 127.0.0.1 as before. The
     * brokers advertised in Metadata are reached through their own forwards, which are only
     * possible once that metadata is known; see {@link #openBrokerTunnels}.</p>
     */
    private String resolveBootstrapServers(String rawServers) throws Exception {
        List<RemoteEndpoint> endpoints = RemoteEndpoint.parseList(rawServers, DEFAULT_KAFKA_PORT);
        if (useSshCheck == null || !useSshCheck.isSelected()) {
            StringBuilder normalized = new StringBuilder();
            for (RemoteEndpoint endpoint : endpoints) {
                if (normalized.length() > 0) normalized.append(',');
                normalized.append(endpoint.format());
            }
            return normalized.toString();
        }
        SshConnectionConfig sshCfg = (SshConnectionConfig) sshCombo.getSelectedItem();
        if (sshCfg == null) {
            throw new IllegalArgumentException("请选择用于隧道的 SSH 服务器配置");
        }
        if (endpoints.isEmpty()) throw new IllegalArgumentException("Kafka Bootstrap Servers 格式不正确");

        StringBuilder resolved = new StringBuilder();
        List<SshTunnelBridge.BridgeResult> bridges = new ArrayList<>();
        try {
            for (RemoteEndpoint endpoint : endpoints) {
                SshTunnelBridge.BridgeResult bridge = SshTunnelBridge.bridgeEphemeral(
                        sshCfg.getId(), endpoint.getHost(), endpoint.getPort());
                bridges.add(bridge);
                if (resolved.length() > 0) resolved.append(',');
                resolved.append(bridge.getLocalHost()).append(':').append(bridge.getLocalPort());
            }
        } catch (Exception error) {
            for (SshTunnelBridge.BridgeResult bridge : bridges) bridge.close();
            throw error;
        }
        activeSshBridges = bridges;
        activeSshBootstrapHosts = localBootstrapHosts(bridges);
        return resolved.toString();
    }

    private static Set<String> localBootstrapHosts(List<SshTunnelBridge.BridgeResult> bridges) {
        Set<String> hosts = new LinkedHashSet<>();
        for (SshTunnelBridge.BridgeResult bridge : bridges) {
            if (bridge != null && bridge.getLocalPort() > 0) hosts.add(bridge.getLocalHost());
        }
        return hosts;
    }

    private static Properties kafkaProperties(String bootstrapServers, Properties custom) {
        return KafkaClientProperties.withDefaults(bootstrapServers, custom);
    }

    /**
     * Routing installed on every Kafka client of the current connection, or null when it was
     * made without SSH. Deliberately independent of the SSH check box: unticking it while
     * connected must not let new consumers resolve advertised brokers on their own.
     */
    private KafkaTunnelSupport.Routing tunnelRouting() {
        return activeSshRouting;
    }

    /**
     * Opens one forward per advertised broker once the cluster metadata is known.
     *
     * <p>Each distinct advertised {@code host:port} gets its own local address and the
     * advertised port, because a Kafka client always dials the advertised port and only the
     * host name of an address can be rewritten from inside the client. Two brokers that share
     * a port on different hosts therefore stay distinguishable. When that is impossible — a
     * platform whose loopback has a single address, or a local port already taken — the
     * connection fails with an explanation instead of talking to the wrong broker.</p>
     */
    private void openBrokerTunnels(Object metadataSource, Properties clientProperties)
            throws Exception {
        SshConnectionConfig sshCfg = (SshConnectionConfig) sshCombo.getSelectedItem();
        if (sshCfg == null) {
            throw new IllegalStateException(I18n.get("tool.kafka.tunnel.noSshConfig"));
        }
        if (activeSshBridges.isEmpty()) {
            throw new IllegalStateException(I18n.get("tool.kafka.tunnel.notEstablished"));
        }

        List<KafkaBrokerTunnelPlan.Endpoint> advertised;
        try {
            advertised = KafkaTunnelSupport.awaitAdvertisedBrokers(metadataSource, Duration.ofSeconds(20));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        }
        if (advertised.isEmpty()) {
            // No readable metadata on the admin client: ask a broker through a bootstrap
            // forward, which answers about the whole cluster as well.
            try {
                advertised = advertisedBrokersThroughBootstrap(clientProperties);
            } catch (Exception error) {
                if (!isKafkaNodeAssignmentTimeout(error)) throw error;
                throw new IllegalStateException(I18n.get("tool.kafka.tunnel.noBrokers"), error);
            }
        }
        if (advertised.isEmpty()) {
            throw new IllegalStateException(I18n.get("tool.kafka.tunnel.noBrokers"));
        }

        try {
            brokerTunnels = KafkaBrokerTunnels.open(advertised,
                    KafkaTunnelSupport.supportsMultipleLoopbackAddresses(),
                    KafkaTunnelSupport::isBindable,
                    (host, port, address, localPort) -> SshTunnelBridge.bridgeExact(
                            sshCfg.getId(), host, port, address, localPort),
                    activeSshBootstrapHosts);
        } catch (KafkaBrokerTunnelPlan.PlanningException planning) {
            throw new IllegalStateException(explainPlanningProblem(planning));
        }
        activeSshRouting = brokerTunnels.routing();
    }

    /**
     * Reads the advertised brokers with a short-lived consumer whose only reachable
     * addresses are the local bootstrap forwards.
     */
    private List<KafkaBrokerTunnelPlan.Endpoint> advertisedBrokersThroughBootstrap(
            Properties clientProperties) throws Exception {
        Properties props = new Properties();
        if (clientProperties != null) props.putAll(clientProperties);
        props.setProperty(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                ByteArrayDeserializer.class.getName());
        props.setProperty(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                ByteArrayDeserializer.class.getName());
        props.setProperty(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        try (KafkaConsumer<byte[], byte[]> consumer = new KafkaConsumer<>(props)) {
            KafkaTunnelSupport.configure(consumer,
                    KafkaTunnelSupport.Routing.bootstrapOnly(activeSshBootstrapHosts));
            Map<String, List<PartitionInfo>> topics = consumer.listTopics(Duration.ofSeconds(15));
            return KafkaTunnelSupport.endpointsOf(leaderNodes(topics));
        }
    }

    private static Set<Node> leaderNodes(Map<String, List<PartitionInfo>> topics) {
        Set<Node> nodes = new LinkedHashSet<>();
        for (List<PartitionInfo> partitions : topics.values()) {
            for (PartitionInfo partition : partitions) {
                Node leader = partition.leader();
                if (leader != null) nodes.add(leader);
                for (Node replica : partition.replicas()) {
                    if (replica != null) nodes.add(replica);
                }
            }
        }
        return nodes;
    }

    /** Turns an impossible mapping into the fix the user can apply. */
    private static String explainPlanningProblem(KafkaBrokerTunnelPlan.PlanningException problem) {
        List<String> endpoints = new ArrayList<>();
        for (KafkaBrokerTunnelPlan.Endpoint endpoint : problem.endpoints()) {
            endpoints.add(endpoint.toString());
        }
        String brokers = String.join(", ", endpoints);
        if (problem.problem() == KafkaBrokerTunnelPlan.Problem.DUPLICATE_PORT) {
            return I18n.get("tool.kafka.tunnel.duplicatePort", brokers);
        }
        return I18n.get("tool.kafka.tunnel.portInUse", brokers);
    }

    private static boolean isKafkaNodeAssignmentTimeout(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof org.apache.kafka.common.errors.TimeoutException
                    || current.getClass().getSimpleName().contains("TimeoutException")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * Kafka clients use the broker addresses returned in metadata after the bootstrap
     * connection, so the routing must be installed before any broker connection is attempted.
     * A connection without SSH builds no routing and keeps the default resolution.
     */
    private void verifySshBrokerMetadata(AdminClient client, Properties clientProperties)
            throws Exception {
        if (useSshCheck == null || !useSshCheck.isSelected()) {
            activeSshRouting = null;
            return;
        }
        // Until the broker forwards exist, only the bootstrap forwards may be dialled; an
        // advertised name such as localhost:9092 must not reach a local process instead.
        KafkaTunnelSupport.configure(client,
                KafkaTunnelSupport.Routing.bootstrapOnly(activeSshBootstrapHosts));
        openBrokerTunnels(client, clientProperties);
        // The admin client existed before the broker addresses were known.
        KafkaTunnelSupport.configure(client, activeSshRouting);
    }

    private void verifyAndListTopics(AdminClient client, Properties clientProperties)
            throws Exception {
        verifySshBrokerMetadata(client, clientProperties);
        try {
            client.listTopics().names().get();
        } catch (Exception error) {
            if (useSshCheck != null && useSshCheck.isSelected()
                    && isKafkaNodeAssignmentTimeout(error)) {
                throw new IllegalStateException("SSH 隧道已建立，但 Kafka 在访问 Broker 节点时超时。请检查 SSH 服务端是否允许 AllowTcpForwarding、Kafka 的 advertised.listeners 是否返回了本机不可达的地址，并确认 Bootstrap Servers 使用的是 SSH 服务器可访问的远程地址。", error);
            }
            throw error;
        }
    }

    private void refreshSshConfigs() {
        Runnable refresh = () -> {
            if (sshCombo == null) return;
            String selectedId = null;
            SshConnectionConfig selected = (SshConnectionConfig) sshCombo.getSelectedItem();
            if (selected != null) selectedId = selected.getId();
            sshCombo.removeAllItems();
            for (SshConnectionConfig config : SshConfigStore.getInstance().getAll()) {
                sshCombo.addItem(config);
            }
            if (selectedId != null) {
                for (int i = 0; i < sshCombo.getItemCount(); i++) {
                    if (selectedId.equals(sshCombo.getItemAt(i).getId())) {
                        sshCombo.setSelectedIndex(i);
                        break;
                    }
                }
            }
            sshCombo.setEnabled(useSshCheck != null && useSshCheck.isSelected());
        };
        if (SwingUtilities.isEventDispatchThread()) refresh.run();
        else SwingUtilities.invokeLater(refresh);
    }

    private void releaseSshBridges() {
        KafkaBrokerTunnels perBroker = brokerTunnels;
        brokerTunnels = null;
        List<SshTunnelBridge.BridgeResult> bridges = activeSshBridges;
        activeSshBridges = new ArrayList<>();
        activeSshRouting = null;
        activeSshBootstrapHosts = Collections.emptySet();
        if (perBroker == null && (bridges == null || bridges.isEmpty())) {
            return;
        }
        Runnable closeTask = () -> {
            if (perBroker != null) perBroker.close();
            if (bridges != null) {
                for (SshTunnelBridge.BridgeResult bridge : bridges) {
                    if (bridge != null) bridge.close();
                }
            }
        };
        if (!closed && SwingUtilities.isEventDispatchThread()) {
            DaemonThreads.factory("kafka-ssh-close").newThread(closeTask).start();
        } else {
            closeTask.run();
        }
    }

    private void testConnection() {
        withStoredCredentials(this::testConnectionNow);
    }

    private void testConnectionNow() {
        String servers = serversField.getText().trim();
        Properties custom = parseCustomProperties();

        // 测试与正式连接共用 SSH 隧道字段，测试期间禁止点"连接"，否则测试结束时会关掉正式连接的隧道。
        testBtn.setEnabled(false);
        connBtn.setEnabled(false);
        consoleLog("正在测试连接: " + servers);

        new SwingWorker<Void, Void>() {
            private String err = null;
            @Override
            protected Void doInBackground() throws Exception {
                String targetServers = resolveBootstrapServers(servers);
                Properties props = kafkaProperties(targetServers, custom);

                KafkaResource resource = kafkaClient.connect(props);
                try {
                    verifyAndListTopics(kafkaClient.adminClient(resource), props);
                } finally {
                    resource.close();
                }
                return null;
            }

            @Override
            protected void done() {
                testBtn.setEnabled(true);
                connBtn.setEnabled(true);
                try {
                    get();
                    if (statusStrip != null) statusStrip.success(I18n.get("data.kit.connected"));
                    consoleLog("连接测试成功。");
                } catch (Exception ex) {
                    err = Errors.describeRoot(ex);
                    if (statusStrip != null) statusStrip.error(err);
                    consoleLog("连接测试失败: " + err);
                } finally {
                    releaseSshBridges();
                }
            }
        }.execute();
    }

    private void toggleConnection() {
        if (isConnected) {
            disconnect();
        } else {
            connect();
        }
    }

    private void connect() {
        withStoredCredentials(this::connectNow);
    }

    private void connectNow() {
        String servers = serversField.getText().trim();
        Properties custom = parseCustomProperties();

        connBtn.setEnabled(false);
        testBtn.setEnabled(false);
        consoleLog("正在建立 Kafka 连接: " + servers);
        final long gen = connectGeneration.incrementAndGet();

        new SwingWorker<KafkaResource, Void>() {
            private String err = null;
            private String resolvedServers;

            @Override
            protected KafkaResource doInBackground() throws Exception {
                resolvedServers = resolveBootstrapServers(servers);
                Properties props = kafkaProperties(resolvedServers, custom);
                KafkaResource resource = kafkaClient.connect(props);
                try {
                    verifyAndListTopics(kafkaClient.adminClient(resource), props);
                } catch (Exception error) {
                    resource.close();
                    throw error;
                }
                return resource;
            }

            @Override
            protected void done() {
                try {
                    KafkaResource opened = get();
                    if (closed || gen != connectGeneration.get()) {
                        DaemonThreads.factory("kafka-discard").newThread(opened::close).start();
                        releaseSshBridges();
                        return;
                    }
                    adminResource = opened;
                    adminClient = kafkaClient.adminClient(adminResource);
                    isConnected = true;
                    activeBootstrapServers = resolvedServers == null ? servers : resolvedServers;
                    activeCustomProperties = custom;
                    browserService = new KafkaBrowserService(adminClient,
                            activeBootstrapServers, activeCustomProperties);

                    connBtn.setText("断开");
                    connBtn.setEnabled(true);
                    if (statusStrip != null) statusStrip.success(I18n.get("data.kit.connected"));

                    // Disable inputs
                    profileCombo.setEnabled(false);
                    saveProfileBtn.setEnabled(false);
                    delProfileBtn.setEnabled(false);
                    serversField.setEnabled(false);
                    useSshCheck.setEnabled(false);
                    sshCombo.setEnabled(false);
                    customPropsArea.setEnabled(false);

                    consoleLog("成功连接到 Kafka 集群！");

                    if (connectionCard != null && !connectionCard.isCollapsed()) {
                        connectionCard.setCollapsed(true);
                    }

                    // Load topics & groups
                    loadTopicsList();
                    loadGroupsList();
                } catch (Exception ex) {
                    if (closed || gen != connectGeneration.get()) {
                        releaseSshBridges();
                        return;
                    }
                    err = Errors.describeRoot(ex);
                    connBtn.setEnabled(true);
                    testBtn.setEnabled(true);
                    if (statusStrip != null) statusStrip.error(err);
                    consoleLog("连接 Kafka 失败: " + err);
                    releaseSshBridges();
                }
            }
        }.execute();
    }

    private void disconnect() {
        connectGeneration.incrementAndGet();
        KafkaResource resource = adminResource;
        adminResource = null;
        adminClient = null;
        browserService = null;
        KafkaBrokerTunnels perBroker = brokerTunnels;
        brokerTunnels = null;
        List<SshTunnelBridge.BridgeResult> bridges = activeSshBridges;
        activeSshBridges = new ArrayList<>();
        activeSshRouting = null;
        activeSshBootstrapHosts = Collections.emptySet();

        if (resource != null || perBroker != null || (bridges != null && !bridges.isEmpty())) {
            Runnable closeTask = () -> {
                if (resource != null) {
                    resource.close();
                    consoleLog("Kafka 管理端连接已关闭。");
                }
                if (perBroker != null) {
                    perBroker.close();
                }
                if (bridges != null) {
                    for (SshTunnelBridge.BridgeResult bridge : bridges) {
                        if (bridge != null) bridge.close();
                    }
                }
            };
            if (!closed && SwingUtilities.isEventDispatchThread()) {
                DaemonThreads.factory("kafka-disconnect").newThread(closeTask).start();
            } else {
                closeTask.run();
            }
        }

        isConnected = false;
        connBtn.setText("连接");
        testBtn.setEnabled(true);
        if (statusStrip != null) statusStrip.neutral(I18n.get("data.kit.disconnected"));

        profileCombo.setEnabled(true);
        saveProfileBtn.setEnabled(true);
        delProfileBtn.setEnabled(true);
        serversField.setEnabled(true);
        useSshCheck.setEnabled(true);
        sshCombo.setEnabled(useSshCheck.isSelected());
        customPropsArea.setEnabled(true);

        if (connectionCard != null && connectionCard.isCollapsed()) {
            connectionCard.setCollapsed(false);
        }
        cancelFetchMessages();

        // Clear UI contents
        allTopicsList.clear();
        topicListModel.clear();
        allGroupsList.clear();
        groupListModel.clear();

        lagTableModel.setRowCount(0);
        lagStatusLabel.setText("连接断开。");

        partitionCombo.removeAllItems();
        messageTableModel.setRowCount(0);
        messageDetailArea.setText("");
        fetchedRecords.clear();
        fetchStatusLabel.setText("连接断开。");

        subscriberGroupTableModel.setRowCount(0);
        subscriberMemberTableModel.setRowCount(0);
        subscribersStatusLabel.setText("连接断开。");
        groupTopicActiveMembers.clear();

        cancelSubscribersWorker();
        if (fetchWorker != null && !fetchWorker.isDone()) {
            fetchWorker.cancel(true);
        }
        fetchWorker = null;
        if (partitionsWorker != null && !partitionsWorker.isDone()) {
            partitionsWorker.cancel(true);
        }
        partitionsWorker = null;
        selectedTopic = null;
        loadedSubscriberTopic = null;
    }

    /**
     * Closes the persistent admin client and SSH tunnels without changing
     * Swing state. Invoked by the desktop shell during shutdown.
     */
    @Override
    public void closeResources() {
        closed = true;
        connectGeneration.incrementAndGet();
        SshConfigStore.getInstance().removeChangeListener(sshChanges);
        cancelSubscribersWorker();
        if (fetchWorker != null && !fetchWorker.isDone()) {
            fetchWorker.cancel(true);
        }
        fetchWorker = null;
        if (partitionsWorker != null && !partitionsWorker.isDone()) {
            partitionsWorker.cancel(true);
        }
        partitionsWorker = null;
        KafkaResource resource = adminResource;
        adminResource = null;
        adminClient = null;
        browserService = null;
        if (resource != null) resource.close();
        releaseSshBridges();
    }

    private void loadTopicsList() {
        if (!isConnected || adminClient == null) return;
        consoleLog("正在加载 Kafka 主题列表...");
        new SwingWorker<Set<String>, Void>() {
            @Override
            protected Set<String> doInBackground() throws Exception {
                return browserService.listTopics();
            }

            @Override
            protected void done() {
                try {
                    Set<String> names = get();
                    allTopicsList.clear();
                    allTopicsList.addAll(names);
                    Collections.sort(allTopicsList);

                    filterTopics();
                    consoleLog("主题列表加载成功，共 " + allTopicsList.size() + " 个主题。");
                } catch (Exception ex) {
                    consoleLog("加载主题列表失败: " + Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    private void filterTopics() {
        SearchMatcher matcher = SearchMatcher.of(topicSearchField.getText());
        topicListModel.clear();
        for (String topic : allTopicsList) {
            if (matcher.test(topic)) {
                topicListModel.addElement(topic);
            }
        }
    }

    private void loadGroupsList() {
        if (!isConnected || adminClient == null) return;
        consoleLog("正在加载消费组列表...");
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                return browserService.listGroupIds();
            }

            @Override
            protected void done() {
                try {
                    List<String> groups = get();
                    allGroupsList.clear();
                    allGroupsList.addAll(groups);

                    filterGroups();
                    consoleLog("消费组列表加载成功，共 " + allGroupsList.size() + " 个消费组。");
                } catch (Exception ex) {
                    consoleLog("加载消费组失败: " + Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    private void onTopicSelected(String topicName) {
        this.selectedTopic = topicName;
        if (rightTabbedPane.getSelectedIndex() == 0) {
            rightTabbedPane.setSelectedIndex(1);
        }
        fetchStatusLabel.setText("当前选定主题: " + topicName);
        produceStatusLabel.setText("发布至主题: " + topicName);

        // Load partitions into partitionCombo
        if (partitionsWorker != null && !partitionsWorker.isDone()) {
            partitionsWorker.cancel(true);
        }
        final String targetTopic = topicName;
        partitionsWorker = new SwingWorker<List<Integer>, Void>() {
            @Override
            protected List<Integer> doInBackground() throws Exception {
                return browserService.partitionsOf(targetTopic);
            }

            @Override
            protected void done() {
                if (isCancelled() || !targetTopic.equals(selectedTopic)) {
                    return;
                }
                try {
                    List<Integer> list = get();
                    partitionCombo.removeAllItems();
                    partitionCombo.addItem("所有");
                    for (Integer p : list) {
                        partitionCombo.addItem(String.valueOf(p));
                    }
                } catch (java.util.concurrent.CancellationException ignored) {
                } catch (Exception ex) {
                    if (targetTopic.equals(selectedTopic)) {
                        consoleLog("获取主题分区失败: " + ex.getMessage());
                    }
                }
            }
        };
        partitionsWorker.execute();

        // 主题订阅者：按需懒加载。若当前停留在“主题订阅者”页签，则立即加载；否则取消前序任务并重置状态，等待切页时加载
        if (rightTabbedPane.getSelectedIndex() == TAB_SUBSCRIBERS) {
            loadTopicSubscribers(topicName);
        } else {
            cancelSubscribersWorker();
            loadedSubscriberTopic = null;
            subscriberGroupTableModel.setRowCount(0);
            subscriberMemberTableModel.setRowCount(0);
            groupTopicActiveMembers.clear();
            subscribersStatusLabel.setText(I18n.get("tool.kafka.subscribers.hint"));
        }
    }

    private void onGroupSelected(String groupId) {
        rightTabbedPane.setSelectedIndex(0); // Switch to Lag View
        lagStatusLabel.setText("正在查询消费组消费情况: " + groupId);
        lagTableModel.setRowCount(0);

        new SwingWorker<List<KafkaConsumerLag>, Void>() {
            @Override
            protected List<KafkaConsumerLag> doInBackground() throws Exception {
                return browserService.lagOf(groupId);
            }

            @Override
            protected void done() {
                try {
                    List<KafkaConsumerLag> data = get();
                    lagTableModel.setRowCount(0);
                    for (KafkaConsumerLag info : data) {
                        lagTableModel.addRow(new Object[]{
                                info.topic(), info.partition(), info.committedOffset(),
                                info.latestOffset(), info.lag()
                        });
                    }
                    lagStatusLabel.setText("消费组 '" + groupId + "' 消费状态已更新，共计监测 " + data.size() + " 个分区。");
                } catch (Exception ex) {
                    lagStatusLabel.setText("查询 Lag 详情失败: " + Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    private void fetchMessages() {
        String topic = topicList.getSelectedValue();
        if (topic == null) {
            UIUtils.info(getView(), "请在左侧选择一个主题！");
            return;
        }

        String partStr = (String) partitionCombo.getSelectedItem();
        String strategy = (String) offsetStrategyCombo.getSelectedItem();
        final Integer partition = (partStr == null || partStr.startsWith("所有"))
                ? null : Integer.parseInt(partStr);
        final boolean fromBeginning = strategy != null && strategy.startsWith("从头开始");

        int parsedLimit = 100;
        try {
            msgLimitSpinner.commitEdit();
            parsedLimit = ((Number) msgLimitSpinner.getValue()).intValue();
        } catch (Exception ignored) {
            Object val = msgLimitSpinner.getValue();
            if (val instanceof Number) {
                parsedLimit = ((Number) val).intValue();
            }
        }
        if (parsedLimit <= 0) parsedLimit = 100;
        final int limit = parsedLimit;

        fetchBtn.setEnabled(false);
        if (cancelFetchBtn != null) cancelFetchBtn.setEnabled(true);
        fetchStatusLabel.setText("正在拉取消息...");
        messageTableModel.setRowCount(0);
        messageDetailArea.setText("");
        fetchedRecords.clear();

        if (fetchWorker != null && !fetchWorker.isDone()) {
            fetchWorker.cancel(true);
        }
        SwingWorker<List<ConsumerRecord<byte[], byte[]>>, Void> worker = new SwingWorker<>() {
            @Override
            protected List<ConsumerRecord<byte[], byte[]>> doInBackground() throws Exception {
                List<ConsumerRecord<byte[], byte[]>> raw = browserService.fetchMessages(
                        topic, partition, fromBeginning, limit, tunnelRouting());
                List<ConsumerRecord<byte[], byte[]>> bounded = new ArrayList<>(raw.size());
                long totalBytes = 0;
                for (ConsumerRecord<byte[], byte[]> rec : raw) {
                    if (isCancelled()) break;
                    long recBytes = (rec.key() != null ? rec.key().length : 0)
                            + (rec.value() != null ? rec.value().length : 0);
                    if (!bounded.isEmpty() && totalBytes + recBytes > MAX_FETCH_TOTAL_BYTES) {
                        break;
                    }
                    bounded.add(rec);
                    totalBytes += recBytes;
                }
                return bounded;
            }

            @Override
            protected void done() {
                if (fetchWorker != this) return;
                fetchWorker = null;
                fetchBtn.setEnabled(true);
                if (cancelFetchBtn != null) cancelFetchBtn.setEnabled(false);
                if (isCancelled()) {
                    fetchStatusLabel.setText(I18n.get("devtools.cancelled"));
                    return;
                }
                try {
                    List<ConsumerRecord<byte[], byte[]>> list = get();
                    fetchedRecords.addAll(list);

                    DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
                    RowFilter<? super DefaultTableModel, ? super Integer> activeFilter =
                            messageTableSorter.getRowFilter();
                    messageTable.setRowSorter(null);
                    try {
                        messageTableModel.setRowCount(0);
                        for (ConsumerRecord<byte[], byte[]> rec : list) {
                            String timeStr = "";
                            try {
                                LocalDateTime ldt = LocalDateTime.ofInstant(Instant.ofEpochMilli(rec.timestamp()), ZoneId.systemDefault());
                                timeStr = formatter.format(ldt);
                            } catch (Exception ignored) {
                                Errors.ignored("格式化消息时间戳失败，时间列留空", ignored);
                            }

                            byte[] kBytes = rec.key();
                            int kLen = kBytes != null ? kBytes.length : 0;
                            String kVal = kBytes != null
                                    ? (isBinaryData(kBytes) ? bytesToHexShort(kBytes)
                                    : new String(kBytes, 0, Math.min(kBytes.length, MAX_PREVIEW_BYTES), StandardCharsets.UTF_8))
                                    : "[null]";

                            byte[] vBytes = rec.value();
                            int vLen = vBytes != null ? vBytes.length : 0;
                            String vVal = vBytes != null
                                    ? (isBinaryData(vBytes) ? bytesToHexShort(vBytes)
                                    : new String(vBytes, 0, Math.min(vBytes.length, MAX_PREVIEW_BYTES), StandardCharsets.UTF_8))
                                    : "[null]";

                            int hCount = rec.headers() != null ? rec.headers().toArray().length : 0;

                            // Clean values for grid display
                            if (vVal.length() > 60) {
                                vVal = vVal.substring(0, 60) + "...";
                            }

                            messageTableModel.addRow(new Object[]{
                                    rec.partition(), rec.offset(), timeStr, hCount, kLen, kVal, vLen, vVal
                            });
                        }
                    } finally {
                        messageTable.setRowSorter(messageTableSorter);
                        if (activeFilter != null) {
                            messageTableSorter.setRowFilter(activeFilter);
                        }
                    }

                    fetchStatusLabel.setText("已拉取 " + list.size() + " 条消息。");
                } catch (CancellationException ignored) {
                    fetchStatusLabel.setText(I18n.get("devtools.cancelled"));
                } catch (Exception ex) {
                    fetchStatusLabel.setText("拉取失败: " + Errors.describeRoot(ex));
                    consoleLog("拉取消息失败: " + Errors.describeRoot(ex));
                }
            }
        };
        fetchWorker = worker;
        worker.execute();
    }

    private void cancelFetchMessages() {
        SwingWorker<List<ConsumerRecord<byte[], byte[]>>, Void> worker = fetchWorker;
        fetchWorker = null;
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
        if (fetchBtn != null) fetchBtn.setEnabled(true);
        if (cancelFetchBtn != null) cancelFetchBtn.setEnabled(false);
        if (fetchStatusLabel != null) fetchStatusLabel.setText(I18n.get("devtools.cancelled"));
    }

    private void produceMessage() {
        String topic = topicList.getSelectedValue();
        if (topic == null) {
            UIUtils.info(getView(), "请在左侧选择目标主题！");
            return;
        }

        String key = produceKeyField.getText().trim();
        String headersTxt = produceHeadersArea.getText().trim();
        String val = produceValueArea.getText();

        produceSendBtn.setEnabled(false);
        produceStatusLabel.setText("正在发送中...");

        new SwingWorker<RecordMetadata, Void>() {
            @Override
            protected RecordMetadata doInBackground() throws Exception {
                return browserService.produce(topic, key, headersTxt, val, tunnelRouting());
            }

            @Override
            protected void done() {
                produceSendBtn.setEnabled(true);
                try {
                    RecordMetadata meta = get();
                    produceStatusLabel.setText("发送成功！分区: " + meta.partition() + " | Offset: " + meta.offset());
                    consoleLog("消息发布成功！主题: " + meta.topic() + " | 分区: " + meta.partition() + " | Offset: " + meta.offset());
                    if (statusStrip != null) {
                        statusStrip.success(I18n.get("data.kit.sentOk") + " · P" + meta.partition() + "@" + meta.offset());
                    }
                } catch (Exception ex) {
                    produceStatusLabel.setText("发送失败！");
                    if (statusStrip != null) statusStrip.error(Errors.describeRoot(ex));
                    consoleLog("发送消息失败: " + Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    private String tryFormatJson(String raw) {
        return KafkaMessageFormat.tryFormatJson(raw);
    }

    // --- Saved Profiles Management ---
    private void saveProfile() {
        String name = UIUtils.input(getView(), "请输入要保存的 Kafka 配置名称:", "");
        if (name == null || name.trim().isEmpty()) return;
        name = name.trim();

        KafkaProfile p = new KafkaProfile(
                name,
                serversField.getText().trim(),
                customPropsArea.getText().trim()
        );
        p.useSsh = useSshCheck != null && useSshCheck.isSelected();
        SshConnectionConfig selectedSsh = sshCombo == null ? null : (SshConnectionConfig) sshCombo.getSelectedItem();
        p.sshServerId = selectedSsh != null ? selectedSsh.getId() : null;
        final String savedName = name;
        secretUi.save(savedName, p, outcome -> {
            if (outcome == ProfileSecretManager.SaveOutcome.SAVED_WITH_SECRET) {
                String shown = KafkaSensitiveProperties.sensitivePart(customPropsArea.getText());
                vaultFilledSecretLines = shown.isEmpty() ? null : shown;
            }
            refreshProfilesCombo(savedName);
            if (statusStrip != null) statusStrip.success(I18n.get("data.kit.savedOk") + ": " + savedName);
        });
    }

    private void deleteProfile() {
        String name = (String) profileCombo.getSelectedItem();
        if (name == null) return;
        boolean opt = UIUtils.confirm(getView(), "确定要删除 Kafka 配置 '" + name + "' 吗？", "确认删除");
        if (opt) {
            try {
                secretManager.delete(name);
            } catch (Exception ex) {
                Errors.log("保存 Kafka 连接配置失败", ex);
            }
            refreshProfilesCombo(null);
            if (statusStrip != null) statusStrip.info(name);
        }
    }

    private void loadProfilesFromPrefs() {
        try {
            secretManager.ensureLoaded();
            refreshProfilesCombo(null);
        } catch (Exception ex) {
            Errors.log("加载 Kafka 连接配置失败", ex);
        }
    }


    private void refreshProfilesCombo(String selectName) {
        ignoreProfileEvents = true;
        profileCombo.removeAllItems();
        for (String n : profiles.keySet()) {
            profileCombo.addItem(n);
        }
        boolean applyFirst = false;
        if (selectName != null) {
            profileCombo.setSelectedItem(selectName);
        } else if (profileCombo.getItemCount() > 0) {
            profileCombo.setSelectedIndex(0);
            applyFirst = true;
        }
        ignoreProfileEvents = false;
        // 必须在恢复事件之后再应用：早先在 ignoreProfileEvents=true 期间调用，onProfileSelected 直接返回，
        // 首个配置从未被自动填入。
        if (applyFirst) {
            onProfileSelected();
        }
    }

    private void onProfileSelected() {
        if (ignoreProfileEvents) return;
        String name = (String) profileCombo.getSelectedItem();
        if (name == null) return;
        KafkaProfile p = profiles.get(name);
        if (p == null) return;

        ignoreProfileEvents = true;
        serversField.setText(p.bootstrapServers);
        showProfileProperties(p);
        if (useSshCheck != null && sshCombo != null) {
            useSshCheck.setSelected(p.useSsh);
            sshCombo.setEnabled(p.useSsh && !isConnected);
            if (p.sshServerId != null) {
                for (int i = 0; i < sshCombo.getItemCount(); i++) {
                    SshConnectionConfig item = sshCombo.getItemAt(i);
                    if (item != null && p.sshServerId.equals(item.getId())) {
                        sshCombo.setSelectedIndex(i);
                        break;
                    }
                }
            }
        }
        ignoreProfileEvents = false;
    }

    private void cancelSubscribersWorker() {
        if (subscribersWorker != null && !subscribersWorker.isDone()) {
            subscribersWorker.cancel(true);
        }
        subscribersWorker = null;
    }

    private void loadTopicSubscribers(String topicName) {
        if (!isConnected || adminClient == null || topicName == null || topicName.isEmpty()) return;

        cancelSubscribersWorker();

        final String targetTopic = topicName;
        subscribersStatusLabel.setText("正在查询主题 '" + targetTopic + "' 的订阅者...");
        subscriberGroupTableModel.setRowCount(0);
        subscriberMemberTableModel.setRowCount(0);
        groupTopicActiveMembers.clear();

        subscribersWorker = new SwingWorker<KafkaSubscriberAnalysis.Result, Void>() {
            @Override
            protected KafkaSubscriberAnalysis.Result doInBackground() throws Exception {
                if (isCancelled()) return null;
                return browserService.subscribersOf(targetTopic, msg -> {
                    if (!isCancelled() && targetTopic.equals(selectedTopic)) {
                        consoleLog(msg);
                    }
                });
            }

            @Override
            protected void done() {
                if (isCancelled() || !targetTopic.equals(selectedTopic)) {
                    return;
                }
                try {
                    KafkaSubscriberAnalysis.Result result = get();
                    if (result == null) return;
                    loadedSubscriberTopic = targetTopic;
                    groupTopicActiveMembers.putAll(result.activeMembers());
                    subscriberGroupTableModel.setRowCount(0);
                    subscriberMemberTableModel.setRowCount(0);

                    for (KafkaSubscriberAnalysis.Subscriber s : result.subscribers()) {
                        String typeStr = s.active() ? "活动中 (Active)" : "历史/仅含Offset (Inactive)";
                        subscriberGroupTableModel.addRow(new Object[]{
                                s.groupId(), s.state(), typeStr, s.totalMembers()
                        });
                    }

                    subscribersStatusLabel.setText("主题 '" + targetTopic + "' 订阅者查询成功，找到 "
                            + result.subscribers().size() + " 个订阅消费组。");
                } catch (java.util.concurrent.CancellationException ignored) {
                } catch (Exception ex) {
                    if (targetTopic.equals(selectedTopic)) {
                        subscribersStatusLabel.setText("查询订阅者失败: " + Errors.describeRoot(ex));
                        consoleLog("查询主题订阅者失败: " + Errors.describeRoot(ex));
                    }
                }
            }
        };
        subscribersWorker.execute();
    }

    private void displayMessageValue(ConsumerRecord<byte[], byte[]> rec) {
        if (rec == null || rec.value() == null) {
            messageDetailArea.setText("");
            formatDetectStatusLabel.setText("");
            return;
        }
        byte[] vBytes = rec.value();
        boolean isBin = isBinaryData(vBytes);

        String currentMode = (String) detailViewModeCombo.getSelectedItem();
        if (isBin && "🔤 文本模式".equals(currentMode) && !userManualModeSet) {
            detailViewModeCombo.setSelectedItem("🔢 HEX 模式");
            currentMode = "🔢 HEX 模式";
        }

        if ("🔢 HEX 模式".equals(currentMode)) {
            messageDetailArea.setFont(Tokens.fontMono());
            messageDetailArea.setLineWrap(false);
            messageDetailArea.setText(formatHexDump(vBytes));
            messageDetailArea.setCaretPosition(0);
            formatDetectStatusLabel.setText(isBin ? "⚠️ 二进制消息 (HEX)" : "HEX 视图");
            floatJsonBtn.setText("{ } JSON");
            floatXmlBtn.setText("< > XML");
        } else {
            messageDetailArea.setFont(Tokens.fontMono());
            messageDetailArea.setLineWrap(true);
            messageDetailArea.setWrapStyleWord(true);
            String valStr = new String(vBytes, StandardCharsets.UTF_8);
            messageDetailArea.setText(tryFormatJson(valStr));
            messageDetailArea.setCaretPosition(0);
            detectAndHighlightFormat(valStr);
        }
    }

    private static boolean isBinaryData(byte[] bytes) {
        return KafkaMessageFormat.isBinaryData(bytes);
    }

    private static String formatHexDump(byte[] bytes) {
        return KafkaMessageFormat.formatHexDump(bytes);
    }

    private static Highlighter.HighlightPainter getHexHighlightPainter() {
        Color c = Tokens.accent();
        return new DefaultHighlighter.DefaultHighlightPainter(new Color(c.getRed(), c.getGreen(), c.getBlue(), 96));
    }

    private void syncHexSelection() {
        if (detailViewModeCombo == null || !"🔢 HEX 模式".equals(detailViewModeCombo.getSelectedItem())) {
            return;
        }

        Highlighter hl = messageDetailArea.getHighlighter();
        hl.removeAllHighlights();

        int start = messageDetailArea.getSelectionStart();
        int end = messageDetailArea.getSelectionEnd();
        if (start >= end) return;

        String text = messageDetailArea.getText();
        if (text == null || text.length() < 79) return;

        Set<Integer> highlightedHexStarts = new HashSet<>();
        Set<Integer> highlightedAsciiStarts = new HashSet<>();

        for (int pos = start; pos < end; pos++) {
            int r = pos / 79;
            int offsetInLine = pos % 79;

            if (offsetInLine >= 61 && offsetInLine < 77) {
                int c = offsetInLine - 61;
                int hStart = r * 79 + (c < 8 ? 10 + c * 3 : 35 + (c - 8) * 3);
                highlightedHexStarts.add(hStart);
            } else if (offsetInLine >= 10 && offsetInLine < 58) {
                int c = -1;
                if (offsetInLine < 34) {
                    c = (offsetInLine - 10) / 3;
                } else if (offsetInLine >= 35) {
                    c = 8 + (offsetInLine - 35) / 3;
                }
                if (c >= 0 && c < 16) {
                    int aStart = r * 79 + 61 + c;
                    highlightedAsciiStarts.add(aStart);
                }
            }
        }

        try {
            Highlighter.HighlightPainter painter = getHexHighlightPainter();
            for (int hStart : highlightedHexStarts) {
                if (hStart + 2 <= text.length()) {
                    hl.addHighlight(hStart, hStart + 2, painter);
                }
            }
            for (int aStart : highlightedAsciiStarts) {
                if (aStart + 1 <= text.length()) {
                    hl.addHighlight(aStart, aStart + 1, painter);
                }
            }
        } catch (BadLocationException ignored) {
        }
    }

    private static String bytesToHexShort(byte[] bytes) {
        if (bytes == null) return "[null]";
        int limit = Math.min(bytes.length, 20);
        String body = Hex.toHexUpper(bytes, 0, limit);
        return bytes.length > limit ? "0x" + body + "..." : "0x" + body;
    }
}
