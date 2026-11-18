package com.aqishi.toolbox.feature.data.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.data.application.RedisKeyScanner;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.ConfigManager;
import com.aqishi.toolbox.feature.data.application.RedisValueWriter;
import com.aqishi.toolbox.feature.data.domain.RedisValueEdit;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshTunnelBridge;
import com.aqishi.toolbox.domain.RedisProfile;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.infra.redis.RedisClient;
import com.aqishi.toolbox.infra.redis.RedisResource;
import com.aqishi.toolbox.infra.redis.RedisProfileStore;
import com.aqishi.toolbox.infra.secrets.ProfileSecretManager;
import com.aqishi.toolbox.infra.secrets.SecretStore;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.secrets.ProfileSecretUi;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.util.UIUtils;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.ScanParams;
import redis.clients.jedis.ScanResult;
import redis.clients.jedis.Tuple;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.tree.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Redis 管理工具：连接管理、键浏览器、值编辑、命令控制台。
 */
public class RedisPanel extends ToolPanel implements ManagedResourceOwner {
    private static final String KEY_BATCH_SIZE_SETTING = "redis.keys.batchSize";
    private static final int MAX_COLLECTION_PREVIEW = 1000;
    private final Runnable sshChanges = this::refreshSshConfigs;
    // Profile Management Support
    private JComboBox<String> profileCombo;
    private JButton saveProfileBtn;
    private JButton delProfileBtn;
    private final RedisProfileStore profileStore = new RedisProfileStore(
            java.util.prefs.Preferences.userNodeForPackage(RedisPanel.class));
    /** Owns the live profile map; passwords live in the vault, never in preferences. */
    private final ProfileSecretManager<RedisProfile> secretManager;
    private final ProfileSecretUi<RedisProfile> secretUi;
    private final Map<String, RedisProfile> profiles;
    private boolean ignoreProfileEvents = false;
    private JTextField hostField;
    private JTextField portField;
    private JPasswordField passField;
    private JComboBox<Integer> dbCombo;
    private JCheckBox useSshCheck;
    private JComboBox<SshConnectionConfig> sshCombo;
    private JButton connBtn;
    private Card connectionCard;
    private Badges.BadgeLabel statusBadge;
    private StatusStrip statusStrip;
    /** 连接状态：兼容旧文本标识，主显示位于 statusBadge */
    private JLabel connStatusLabel;
    private boolean isConnected = false;
    private final List<String> cmdHistory = new ArrayList<>();
    private int cmdHistoryIndex = -1;

    private JTextField searchField;
    private JButton refreshBtn;
    private JButton moreKeysBtn;
    private JSpinner keyBatchSizeSpinner;
    private JLabel keyStatus;
    private RedisKeyScanner keyScanner;
    private SwingWorker<KeyBrowserResult, Void> keyWorker;
    private final java.util.concurrent.atomic.AtomicLong keyGeneration = new java.util.concurrent.atomic.AtomicLong();
    private volatile boolean closed;
    private record KeyBrowserResult(RedisKeyScanner.Page page, RedisKeyNode root) { }
    private JList<String> keyList;
    private DefaultListModel<String> keyListModel;
    private JButton addKeyBtn;
    private JButton delKeyBtn;

    // Tree View Support
    private JCheckBox treeCheck;
    private JTextField delimiterField;
    private JPanel listOrTreeCardPanel;
    private CardLayout listOrTreeLayout;
    private JTree keyTree;
    private DefaultTreeModel treeModel;

    private JLabel keyNameLabel;
    private JLabel keyTypeLabel;
    private JTextField ttlField;
    private JButton updateTtlBtn;

    private JPanel valueCardPanel;
    private CardLayout valueCardLayout;

    // String Editor
    private JTextArea stringArea;

    // Hash Editor
    private JTable hashTable;
    private DefaultTableModel hashModel;
    private JButton addHashRowBtn;
    private JButton delHashRowBtn;

    // List Editor
    private JTable listTable;
    private DefaultTableModel listModel;
    private JButton addListRowBtn;
    private JButton delListRowBtn;

    // Set Editor
    private JTable setTable;
    private DefaultTableModel setModel;
    private JButton addSetRowBtn;
    private JButton delSetRowBtn;

    // ZSet Editor
    private JTable zsetTable;
    private DefaultTableModel zsetModel;
    private JButton addZsetRowBtn;
    private JButton delZsetRowBtn;

    private JButton saveValueBtn;

    // Console
    private JTextArea consoleOutput;
    private JTextField consoleInput;
    private JButton runCmdBtn;

    private volatile Jedis jedis;
    private volatile RedisResource redisResource;
    private final RedisClient redisClient = new RedisClient();
    private String connHost;
    private int connPort;
    private String connPassword;
    private int connDb;
    private volatile SshTunnelBridge.BridgeResult activeSshBridge;
    /** Jedis connections are stateful and must not be used by concurrent workers. */
    private final Object redisLock = new Object();
    /** 只在 EDT 上读写；后台任务需要 key 时，须在提交前把它拷到局部变量。 */
    private String currentSelectedKey = null;
    private final RedisValueWriter valueWriter = new RedisValueWriter();

    public RedisPanel() {
        this(SecretStore.disabled());
    }

    /** @param secrets vault-backed store for saved passwords; {@link SecretStore#disabled()} keeps none */
    public RedisPanel(SecretStore secrets) {
        super(ToolCatalog.REDIS_MANAGEMENT);
        secretManager = new ProfileSecretManager<>(RedisProfileStore.SECRET_NAMESPACE,
                profileStore, secrets, SwingUtilities::invokeLater);
        profiles = secretManager.profiles();
        secretUi = new ProfileSecretUi<>(secretManager, this::getView);
    }

    private RedisProfile selectedProfile() {
        Object name = profileCombo == null ? null : profileCombo.getSelectedItem();
        return name == null ? null : profiles.get(name.toString());
    }

    @Override
    protected JComponent build() {
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("data.kit.disconnected"));
        JPanel root = Layouts.page();

        // 连接配置固定在顶部，高度自适应；主体是「键浏览 → 值详情」的左右两栏，底部 StatusStrip 替代轻操作弹窗
        root.add(buildConnectionCard(), BorderLayout.NORTH);
        root.add(Layouts.splitHorizontal(buildKeyBrowser(), buildWorkspace(), 0.3), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        // Initialize connection state & actions
        toggleState(false);
        initActions(runCmdBtn);

        secretUi.bind(passField, this::selectedProfile, "password");
        return secretUi.wrap(root);
    }

    /** 标签页内容容器：比 page() 更薄的一层内边距，免得和外层页边距叠加过厚 */
    private static JPanel tabPage() {
        JPanel page = Layouts.box(0, Tokens.SPACE_MD);
        page.setBorder(KitBorders.padding(Tokens.SPACE_MD));
        return page;
    }

    // ==================== 顶部：连接配置卡片 ====================

    /** 连接卡片：标准 Card.collapsible，状态徽章与连接/断开按钮置顶 Header */
    private Card buildConnectionCard() {
        profileCombo = Fields.combo(new String[0], 160);
        saveProfileBtn = Buttons.secondary("保存配置");
        delProfileBtn = Buttons.danger("删除配置");

        hostField = Fields.text("127.0.0.1");
        portField = Fields.text("6379");
        passField = Fields.password();

        Integer[] dbs = new Integer[16];
        for (int i = 0; i < 16; i++) dbs[i] = i;
        dbCombo = Fields.combo(dbs, 80);

        statusBadge = Badges.neutral(I18n.get("data.kit.disconnected"));
        connBtn = Buttons.primary("连接");
        connStatusLabel = new JLabel();
        connStatusLabel.setFont(Tokens.fontCaption());
        bindConnectionStatus();

        JPanel hostRow = Layouts.box(Tokens.SPACE_MD, 0);
        hostRow.add(hostField, BorderLayout.CENTER);
        hostRow.add(trailingField("端口:", portField), BorderLayout.EAST);

        JPanel passRow = Layouts.box(Tokens.SPACE_MD, 0);
        passRow.add(passField, BorderLayout.CENTER);
        passRow.add(trailingField("DB:", dbCombo), BorderLayout.EAST);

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
        form.row("主机:", hostRow);
        form.row("密码:", passRow);
        form.row("SSH 隧道:", sshRow);

        connectionCard = Card.titled(getLabel()).setCollapsible(true);
        connectionCard.addHeaderAction(statusBadge);
        connectionCard.addHeaderAction(connBtn);
        connectionCard.setContent(form);
        return connectionCard;
    }

    private static JButton keepWidth(JButton button) {
        button.setMinimumSize(button.getPreferredSize());
        return button;
    }

    private static JPanel trailingField(String label, JComponent field) {
        JPanel group = Layouts.box(Tokens.SPACE_SM, 0);
        group.add(Fields.label(label), BorderLayout.WEST);
        group.add(field, BorderLayout.EAST);
        return group;
    }

    private void bindConnectionStatus() {
        updateConnStatus();
        connBtn.addPropertyChangeListener("text", e -> updateConnStatus());
    }

    private void updateConnStatus() {
        String text = connBtn.getText();
        if ("断开".equals(text)) {
            connStatusLabel.setText("状态：已连接");
            connStatusLabel.setForeground(Tokens.success());
            if (statusBadge != null) {
                String info = connHost == null ? I18n.get("data.kit.connected")
                        : connHost + ":" + connPort + " · DB " + connDb;
                statusBadge.setBadge(info, Badges.Tone.SUCCESS);
            }
        } else if ("连接中...".equals(text)) {
            connStatusLabel.setText("状态：连接中");
            connStatusLabel.setForeground(Tokens.warning());
            if (statusBadge != null) {
                statusBadge.setBadge(text, Badges.Tone.WARNING);
            }
        } else {
            connStatusLabel.setText("状态：未连接");
            connStatusLabel.setForeground(Tokens.danger());
            if (statusBadge != null) {
                statusBadge.setBadge(I18n.get("data.kit.disconnected"), Badges.Tone.NEUTRAL);
            }
        }
    }

    // ==================== 左栏：键浏览器 ====================

    /** 左栏：匹配模式 + 列表/树两种视图 + 增删按钮，全部装进一张卡片 */
    private Card buildKeyBrowser() {
        searchField = Fields.text("*", "匹配模式, 如 *");
        refreshBtn = Buttons.secondary("刷新");

        JPanel searchRow = Layouts.box(Tokens.SPACE_SM, 0);
        searchRow.add(searchField, BorderLayout.CENTER);
        searchRow.add(refreshBtn, BorderLayout.EAST);

        int configuredBatchSize = ConfigManager.getInt(KEY_BATCH_SIZE_SETTING, RedisKeyScanner.DEFAULT_BATCH_SIZE);
        if (configuredBatchSize < 1 || configuredBatchSize > RedisKeyScanner.MAX_BATCH_SIZE)
            configuredBatchSize = RedisKeyScanner.DEFAULT_BATCH_SIZE;
        keyBatchSizeSpinner = new JSpinner(new SpinnerNumberModel(
                configuredBatchSize, 1, RedisKeyScanner.MAX_BATCH_SIZE, 100));
        keyBatchSizeSpinner.setEditor(new JSpinner.NumberEditor(keyBatchSizeSpinner, "0"));
        keyBatchSizeSpinner.setToolTipText(I18n.get("redis.keys.batchHint"));
        keyBatchSizeSpinner.addChangeListener(e -> ConfigManager.setInt(KEY_BATCH_SIZE_SETTING,
                ((Number) keyBatchSizeSpinner.getValue()).intValue()));
        JLabel batchLabel = Fields.label(I18n.get("redis.keys.batchSize"));
        batchLabel.setLabelFor(keyBatchSizeSpinner);
        JPanel batchRow = Layouts.box(Tokens.SPACE_SM, 0);
        batchRow.add(batchLabel, BorderLayout.WEST);
        batchRow.add(keyBatchSizeSpinner, BorderLayout.CENTER);

        moreKeysBtn = Buttons.secondary(I18n.get("redis.keys.more"));
        moreKeysBtn.setEnabled(false);
        keyStatus = Fields.caption(" ");
        JPanel scanRow = Layouts.box(Tokens.SPACE_SM, 0);
        scanRow.add(keyStatus, BorderLayout.CENTER);
        scanRow.add(moreKeysBtn, BorderLayout.EAST);

        treeCheck = Fields.check("树形展示", true);
        delimiterField = Fields.text(":");
        delimiterField.setToolTipText("命名空间分隔符");
        delimiterField.setEnabled(true);

        // 分隔符输入吃掉复选框之后的剩余宽度，窄栏下也不会把标签挤没
        JPanel treeRow = Layouts.box(Tokens.SPACE_MD, 0);
        treeRow.add(treeCheck, BorderLayout.WEST);
        JPanel delimiterGroup = Layouts.box(Tokens.SPACE_SM, 0);
        delimiterGroup.add(Fields.label("分隔符:"), BorderLayout.WEST);
        delimiterGroup.add(delimiterField, BorderLayout.CENTER);
        treeRow.add(delimiterGroup, BorderLayout.CENTER);

        listOrTreeLayout = new CardLayout();
        listOrTreeCardPanel = new JPanel(listOrTreeLayout);
        listOrTreeCardPanel.setOpaque(false);

        keyListModel = new DefaultListModel<>();
        keyList = new JList<>(keyListModel);
        keyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JPopupMenu keyMenu = new JPopupMenu();
        JMenuItem copyKeyItem = new JMenuItem(I18n.get("devtools.copy"));
        copyKeyItem.addActionListener(e -> {
            if (currentSelectedKey != null && !currentSelectedKey.isEmpty()) {
                UIUtils.copyToClipboard(currentSelectedKey);
                if (statusStrip != null) statusStrip.success(I18n.get("kit.editor.copied"));
            }
        });
        keyMenu.add(copyKeyItem);
        keyList.setComponentPopupMenu(keyMenu);
        // 卡片底色与列表底色相同，放进有内边距的卡片要靠细描边才看得出边界
        listOrTreeCardPanel.add(Fields.scrollBoxed(keyList), "LIST");

        treeModel = new DefaultTreeModel(new RedisKeyNode("Keys", null));
        keyTree = new JTree(treeModel);
        keyTree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        keyTree.setCellRenderer(new RedisTreeCellRenderer());
        keyTree.setComponentPopupMenu(keyMenu);
        listOrTreeCardPanel.add(Fields.scrollBoxed(keyTree), "TREE");
        listOrTreeLayout.show(listOrTreeCardPanel, "TREE");

        addKeyBtn = Buttons.secondary("添加 Key");
        delKeyBtn = Buttons.danger("删除 Key");

        JPanel body = Layouts.box(0, Tokens.SPACE_SM);
        body.add(Layouts.stack(Tokens.SPACE_SM, searchRow, batchRow, treeRow, scanRow), BorderLayout.NORTH);
        body.add(listOrTreeCardPanel, BorderLayout.CENTER);
        // 两个按钮等宽平分整行，与原来的 GridLayout(1,2) 一致
        body.add(Layouts.columns(Tokens.SPACE_SM, addKeyBtn, delKeyBtn), BorderLayout.SOUTH);

        Card card = Card.titled("键浏览器");
        card.setContent(body);
        return card;
    }

    // ==================== 右栏：值编辑与命令控制台 ====================

    private JComponent buildWorkspace() {
        JTabbedPane rightTabbedPane = new JTabbedPane();
        rightTabbedPane.setBorder(null);
        rightTabbedPane.addTab("数据编辑器", buildValueTab());
        rightTabbedPane.addTab("命令控制台", buildConsoleTab());
        return rightTabbedPane;
    }

    /** 数据编辑器：上面是键信息表单，下面按值类型切换的编辑区占满剩余空间 */
    private JComponent buildValueTab() {
        keyNameLabel = new JLabel("未选择");
        keyNameLabel.setFont(Tokens.fontBodyStrong());
        keyTypeLabel = new JLabel("none");
        keyTypeLabel.setFont(Tokens.fontBodyStrong());
        ttlField = Fields.text("");
        updateTtlBtn = keepWidth(Buttons.secondary("修改 TTL / 持续化"));

        FormGrid metaForm = new FormGrid();
        metaForm.row("名称:", keyNameLabel, trailingLabel("类型:", keyTypeLabel));
        metaForm.row("TTL (秒):", ttlField, updateTtlBtn);

        Card metaCard = Card.titled("键信息");
        metaCard.setContent(metaForm);

        // ----- 六种值类型共用一个 CardLayout，卡片外壳只画一次 -----
        valueCardLayout = new CardLayout();
        valueCardPanel = new JPanel(valueCardLayout);
        valueCardPanel.setOpaque(false);

        JPanel noneCard = new JPanel(new GridBagLayout());
        noneCard.setOpaque(false);
        noneCard.add(Fields.caption("请从左侧选择一个 Key 或连接到 Redis"));
        valueCardPanel.add(noneCard, "NONE");

        stringArea = new JTextArea();
        stringArea.setFont(Tokens.fontMono());
        stringArea.setBorder(KitBorders.padding(Tokens.SPACE_SM));
        valueCardPanel.add(CodeEditor.wrap(stringArea), "STRING");

        hashModel = new DefaultTableModel(new Object[]{"字段 (Field)", "值 (Value)"}, 0);
        hashTable = new JTable(hashModel);
        addHashRowBtn = Buttons.secondary("+ 添加字段");
        delHashRowBtn = Buttons.danger("- 删除字段");
        valueCardPanel.add(tableEditor(hashTable, addHashRowBtn, delHashRowBtn), "HASH");

        listModel = new DefaultTableModel(new Object[]{"索引 (Index)", "值 (Value)"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 1; // Index column is read-only
            }
        };
        listTable = new JTable(listModel);
        addListRowBtn = Buttons.secondary("+ 追加元素");
        delListRowBtn = Buttons.danger("- 删除所选");
        valueCardPanel.add(tableEditor(listTable, addListRowBtn, delListRowBtn), "LIST");

        setModel = new DefaultTableModel(new Object[]{"成员 (Member)"}, 0);
        setTable = new JTable(setModel);
        addSetRowBtn = Buttons.secondary("+ 添加成员");
        delSetRowBtn = Buttons.danger("- 删除所选");
        valueCardPanel.add(tableEditor(setTable, addSetRowBtn, delSetRowBtn), "SET");

        zsetModel = new DefaultTableModel(new Object[]{"分值 (Score)", "成员 (Member)"}, 0);
        zsetTable = new JTable(zsetModel);
        addZsetRowBtn = Buttons.secondary("+ 添加成员");
        delZsetRowBtn = Buttons.danger("- 删除所选");
        valueCardPanel.add(tableEditor(zsetTable, addZsetRowBtn, delZsetRowBtn), "ZSET");

        // 保存与 JSON 美化放卡片标题右侧
        JButton beautifyValueBtn = Buttons.secondary(I18n.get("network.kit.beautify"));
        beautifyValueBtn.addActionListener(e -> {
            if (!"string".equalsIgnoreCase(keyTypeLabel.getText())) return;
            try {
                stringArea.setText(JsonFormatter.pretty(stringArea.getText()));
            } catch (Exception ex) {
                if (statusStrip != null) statusStrip.warn(ex.getMessage());
            }
        });
        saveValueBtn = Buttons.primary("保存当前键的值");
        Card valueCard = Card.flush("当前键的值");
        valueCard.setContent(valueCardPanel);
        valueCard.addHeaderAction(beautifyValueBtn);
        valueCard.addHeaderAction(saveValueBtn);

        JPanel page = tabPage();
        page.add(metaCard, BorderLayout.NORTH);
        page.add(valueCard, BorderLayout.CENTER);
        return page;
    }

    /** 表格型值编辑器：统一样式、表格铺满，增删按钮压在底部并用细线与表格分开 */
    private static JComponent tableEditor(JTable table, JButton add, JButton remove) {
        Tables.style(table);
        ActionBar actions = new ActionBar();
        actions.left(add);
        actions.left(remove);
        actions.setBorder(BorderFactory.createCompoundBorder(
                KitBorders.lineSubtle(1, 0, 0, 0),
                KitBorders.padding(Tokens.SPACE_SM, Tokens.CARD_PADDING, Tokens.SPACE_SM, Tokens.CARD_PADDING)));

        JPanel panel = Layouts.box();
        panel.add(Fields.scroll(table), BorderLayout.CENTER);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    /** 行尾的「小标签 + 取值文字」组合，用于键信息里的类型显示 */
    private static JPanel trailingLabel(String label, JLabel value) {
        JPanel group = Layouts.box(Tokens.SPACE_SM, 0);
        group.add(Fields.label(label), BorderLayout.WEST);
        group.add(value, BorderLayout.CENTER);
        return group;
    }

    /** 命令控制台：输出铺满卡片，输入行固定在卡片底部状态条位置 */
    private JComponent buildConsoleTab() {
        consoleOutput = new JTextArea();
        consoleOutput.setEditable(false);
        consoleOutput.setFont(Tokens.fontMono().deriveFont(12f));
        consoleOutput.setBorder(KitBorders.padding(Tokens.SPACE_SM));
        consoleOutput.setText("=== Redis 命令终端 ===\n支持直接输入 Redis 常见命令，如: PING, INFO, KEYS *, GET key 等\n\n");

        consoleInput = Fields.mono("");
        consoleInput.addKeyListener(new java.awt.event.KeyAdapter() {
            @Override
            public void keyPressed(java.awt.event.KeyEvent e) {
                if (cmdHistory.isEmpty()) return;
                if (e.getKeyCode() == java.awt.event.KeyEvent.VK_UP) {
                    if (cmdHistoryIndex < 0) cmdHistoryIndex = cmdHistory.size();
                    if (cmdHistoryIndex > 0) {
                        cmdHistoryIndex--;
                        consoleInput.setText(cmdHistory.get(cmdHistoryIndex));
                    }
                    e.consume();
                } else if (e.getKeyCode() == java.awt.event.KeyEvent.VK_DOWN) {
                    if (cmdHistoryIndex >= 0 && cmdHistoryIndex < cmdHistory.size() - 1) {
                        cmdHistoryIndex++;
                        consoleInput.setText(cmdHistory.get(cmdHistoryIndex));
                    } else {
                        cmdHistoryIndex = cmdHistory.size();
                        consoleInput.setText("");
                    }
                    e.consume();
                }
            }
        });
        runCmdBtn = Buttons.primary("执行");

        JPanel cmdInputRow = Layouts.box(Tokens.SPACE_SM, 0);
        cmdInputRow.add(new JLabel(" Redis > "), BorderLayout.WEST);
        cmdInputRow.add(consoleInput, BorderLayout.CENTER);
        cmdInputRow.add(runCmdBtn, BorderLayout.EAST);

        Card card = Card.plain().setFlush(true);
        card.setContent(Fields.scroll(consoleOutput));
        card.setFooter(cmdInputRow);

        JPanel page = tabPage();
        page.add(card, BorderLayout.CENTER);
        return page;
    }

    private void toggleState(boolean connected) {
        this.isConnected = connected;
        connBtn.setText(connected ? "断开" : "连接");
        connBtn.setEnabled(true);
        profileCombo.setEnabled(!connected);
        saveProfileBtn.setEnabled(!connected);
        delProfileBtn.setEnabled(!connected);
        hostField.setEnabled(!connected);
        portField.setEnabled(!connected);
        passField.setEnabled(!connected);
        dbCombo.setEnabled(true);
        useSshCheck.setEnabled(!connected);
        sshCombo.setEnabled(!connected && useSshCheck.isSelected());

        searchField.setEnabled(connected);
        refreshBtn.setEnabled(connected);
        keyList.setEnabled(connected);
        keyTree.setEnabled(connected);
        treeCheck.setEnabled(connected);
        delimiterField.setEnabled(connected && treeCheck.isSelected());
        addKeyBtn.setEnabled(connected);
        delKeyBtn.setEnabled(connected);

        ttlField.setEnabled(connected);
        updateTtlBtn.setEnabled(connected);
        saveValueBtn.setEnabled(connected);
        consoleInput.setEnabled(connected);

        if (!connected) {
            keyGeneration.incrementAndGet();
            if (keyWorker != null) keyWorker.cancel(true);
            keyWorker = null;
            moreKeysBtn.setEnabled(false);
            keyStatus.setText(" ");
            keyListModel.clear();
            if (treeModel != null) {
                treeModel.setRoot(new RedisKeyNode("Keys", null));
            }
            currentSelectedKey = null;
            keyNameLabel.setText("未选择");
            keyTypeLabel.setText("none");
            ttlField.setText("");
            valueCardLayout.show(valueCardPanel, "NONE");
            closeJedis();
            releaseSshBridge();

            if (connectionCard != null && connectionCard.isCollapsed()) {
                connectionCard.setCollapsed(false);
            }
        }
        updateConnStatus();
    }

    private void applyProfile(RedisProfile p) {
        if (p == null) return;
        ignoreProfileEvents = true;
        try {
            hostField.setText(p.host);
            portField.setText(String.valueOf(p.port));
            secretUi.fill(passField, p, "password");
            dbCombo.setSelectedItem(p.db);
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
        } finally {
            ignoreProfileEvents = false;
        }
    }

    private void switchDbOnline() {
        if (ignoreProfileEvents || !isConnected || jedis == null) return;
        Integer selected = (Integer) dbCombo.getSelectedItem();
        if (selected == null || selected == connDb) return;
        final int targetDb = selected;
        final int previousDb = connDb;
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                synchronized (redisLock) {
                    if (!checkConnection()) throw new RuntimeException("Redis disconnected");
                    jedis.select(targetDb);
                }
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    connDb = targetDb;
                    updateConnStatus();
                    refreshKeys();
                    if (statusStrip != null) {
                        statusStrip.success(I18n.get("data.kit.switchDbOk", targetDb));
                    }
                } catch (Exception ex) {
                    ignoreProfileEvents = true;
                    dbCombo.setSelectedItem(previousDb);
                    ignoreProfileEvents = false;
                    if (statusStrip != null) {
                        statusStrip.error(Errors.describeRoot(ex));
                    }
                }
            }
        }.execute();
    }

    private void initActions(JButton runCmdBtn) {
        // Profile Management Actions
        profileCombo.addActionListener(e -> {
            if (ignoreProfileEvents) return;
            String selectedName = (String) profileCombo.getSelectedItem();
            if (selectedName != null && profiles.containsKey(selectedName)) {
                applyProfile(profiles.get(selectedName));
            }
        });
        dbCombo.addActionListener(e -> switchDbOnline());

        saveProfileBtn.addActionListener(e -> {
            String name = UIUtils.input(null, "请输入连接配置名称：", "本地Redis");
            if (name == null || name.trim().isEmpty()) return;
            name = name.trim();

            int port = 6379;
            try {
                port = Integer.parseInt(portField.getText().trim());
            } catch (NumberFormatException ex) {
                if (statusStrip != null) statusStrip.error(Errors.describeRoot(ex));
                return;
            }

            RedisProfile p = new RedisProfile(
                name,
                hostField.getText().trim(),
                port,
                new String(passField.getPassword()),
                (Integer) dbCombo.getSelectedItem()
            );
            p.useSsh = useSshCheck.isSelected();
            SshConnectionConfig ssh = (SshConnectionConfig) sshCombo.getSelectedItem();
            p.sshServerId = ssh != null ? ssh.getId() : null;
            final String savedName = name;
            secretUi.save(savedName, p, outcome -> {
                refreshProfilesCombo(savedName);
                if (statusStrip != null) statusStrip.success(I18n.get("data.kit.savedOk") + ": " + savedName);
            });
        });

        delProfileBtn.addActionListener(e -> {
            String selectedName = (String) profileCombo.getSelectedItem();
            if (selectedName == null || !profiles.containsKey(selectedName)) {
                UIUtils.info(null, "请先选择需要删除的配置项目。");
                return;
            }
            boolean opt = UIUtils.confirm(null, "确定要删除配置 \"" + selectedName + "\" 吗？", "提示");
            if (opt) {
                deleteProfile(selectedName);
                refreshProfilesCombo(null);
            }
        });

        // Connect / Disconnect
        connBtn.addActionListener(e -> {
            if (isConnected) {
                toggleState(false);
            } else {
                connectRedis();
            }
        });

        // Key List Actions
        refreshBtn.addActionListener(e -> refreshKeys());
        searchField.addActionListener(e -> refreshKeys());
        moreKeysBtn.addActionListener(e -> { if (keyScanner != null && keyWorker == null) loadKeyBatch(keyScanner); });

        keyList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                loadKeyDetail(keyList.getSelectedValue());
            }
        });

        keyTree.addTreeSelectionListener(e -> {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) keyTree.getLastSelectedPathComponent();
            if (node instanceof RedisKeyNode) {
                RedisKeyNode keyNode = (RedisKeyNode) node;
                if (keyNode.getFullName() != null) {
                    loadKeyDetail(keyNode.getFullName());
                } else {
                    loadKeyDetail(null);
                }
            } else {
                loadKeyDetail(null);
            }
        });

        treeCheck.addActionListener(e -> {
            boolean isTree = treeCheck.isSelected();
            delimiterField.setEnabled(isTree);
            listOrTreeLayout.show(listOrTreeCardPanel, isTree ? "TREE" : "LIST");
            refreshKeys();
        });

        delimiterField.addActionListener(e -> refreshKeys());

        addKeyBtn.addActionListener(e -> createNewKey());
        delKeyBtn.addActionListener(e -> deleteSelectedKey());

        // TTL and Value actions
        updateTtlBtn.addActionListener(e -> updateKeyTtl());
        saveValueBtn.addActionListener(e -> saveKeyValues());

        // Row adding / deleting for tables
        addHashRowBtn.addActionListener(e -> hashModel.addRow(new Object[]{"", ""}));
        delHashRowBtn.addActionListener(e -> removeSelectedRow(hashTable, hashModel));

        addListRowBtn.addActionListener(e -> listModel.addRow(new Object[]{listModel.getRowCount(), ""}));
        delListRowBtn.addActionListener(e -> removeSelectedRow(listTable, listModel));

        addSetRowBtn.addActionListener(e -> setModel.addRow(new Object[]{""}));
        delSetRowBtn.addActionListener(e -> removeSelectedRow(setTable, setModel));

        addZsetRowBtn.addActionListener(e -> zsetModel.addRow(new Object[]{"0", ""}));
        delZsetRowBtn.addActionListener(e -> removeSelectedRow(zsetTable, zsetModel));

        // Console Actions
        consoleInput.addActionListener(e -> executeConsoleCommand());
        runCmdBtn.addActionListener(e -> executeConsoleCommand());

        // Load profiles
        loadProfilesFromPrefs();
    }

    /** 检查连接是否有效，无效则自动重连 */
    private boolean checkConnection() {
        synchronized (redisLock) {
            if (jedis == null) return false;
            try {
                jedis.ping();
                return true;
            } catch (Exception e) {
                // 连接已断开，自动重连
                closeJedis();
                releaseSshBridge();
                try {
                    RedisResource resource = createRedisResource();
                    Jedis client = resource.client();
                    client.ping();
                    jedis = client;
                    redisResource = resource;
                    SwingUtilities.invokeLater(() -> consoleOutput.append("自动重连成功\n"));
                    return true;
                } catch (Exception ex) {
                    jedis = null;
                    return false;
                }
            }
        }
    }

    private void closeJedis() {
        RedisResource resource = redisResource;
        redisResource = null;
        jedis = null;
        if (resource == null) {
            return;
        }
        if (!closed && SwingUtilities.isEventDispatchThread()) {
            DaemonThreads.factory("redis-disconnect").newThread(resource::close).start();
        } else {
            resource.close();
        }
    }

    private RedisResource createRedisResource() throws Exception {
        synchronized (redisLock) {
            String targetHost = connHost;
            int targetPort = connPort;
            SshTunnelBridge.BridgeResult bridge = null;
            try {
                if (useSshCheck != null && useSshCheck.isSelected()) {
                    SshConnectionConfig sshCfg = (SshConnectionConfig) sshCombo.getSelectedItem();
                    if (sshCfg == null) throw new IllegalArgumentException("请选择用于隧道的 SSH 服务器配置");
                    bridge = SshTunnelBridge.bridge(sshCfg.getId(), connHost, connPort);
                    targetHost = bridge.getLocalHost();
                    targetPort = bridge.getLocalPort();
                }
                RedisResource resource = redisClient.open(
                        targetHost, targetPort, 5000, connPassword, connDb);
                activeSshBridge = bridge;
                return resource;
            } catch (Exception error) {
                if (bridge != null) bridge.close();
                throw error;
            }
        }
    }

    private void releaseSshBridge() {
        SshTunnelBridge.BridgeResult bridge = activeSshBridge;
        activeSshBridge = null;
        if (bridge == null) {
            return;
        }
        if (!closed && SwingUtilities.isEventDispatchThread()) {
            DaemonThreads.factory("redis-ssh-close").newThread(bridge::close).start();
        } else {
            bridge.close();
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

    private void connectRedis() {
        secretUi.ensureField(passField, selectedProfile(), "password", this::connectRedisNow);
    }

    private void connectRedisNow() {
        connHost = hostField.getText().trim();
        try {
            connPort = Integer.parseInt(portField.getText().trim());
        } catch (NumberFormatException ex) {
            UIUtils.error(connBtn, "端口格式不正确");
            return;
        }
        connPassword = new String(passField.getPassword());
        connDb = (Integer) dbCombo.getSelectedItem();

        connBtn.setEnabled(false);
        connBtn.setText("连接中...");

        new SwingWorker<RedisResource, Void>() {
            @Override
            protected RedisResource doInBackground() throws Exception {
                synchronized (redisLock) {
                    RedisResource resource = createRedisResource();
                    resource.client().ping(); // test connection
                    return resource;
                }
            }

            @Override
            protected void done() {
                try {
                    redisResource = get();
                    jedis = redisResource.client();
                    toggleState(true);
                    refreshKeys();
                    consoleOutput.append("成功连接至 Redis 服务器: " + connHost + ":" + connPort + ", DB: " + connDb + "\n");
                    if (connectionCard != null && !connectionCard.isCollapsed()) {
                        connectionCard.setCollapsed(true);
                    }
                    if (statusStrip != null) {
                        statusStrip.success(connHost + ":" + connPort + " · DB " + connDb);
                    }
                } catch (Exception ex) {
                    toggleState(false);
                    String err = Errors.describeRoot(ex);
                    if (statusStrip != null) statusStrip.error(err);
                }
            }
        }.execute();
    }

    /**
     * Releases the stateful Redis client and any temporary SSH forwarding.
     * This method is called by the desktop shell during shutdown.
     */
    @Override
    public void closeResources() {
        closed = true;
        SshConfigStore.getInstance().removeChangeListener(sshChanges);
        keyGeneration.incrementAndGet();
        if (keyWorker != null) keyWorker.cancel(true);
        closeJedis();
        releaseSshBridge();
    }

    private void refreshKeys() {
        if (closed || jedis == null) return;
        String pattern = searchField.getText().trim();
        if (pattern.isEmpty()) pattern = "*";
        loadKeyBatch(new RedisKeyScanner(pattern));
    }

    private void loadKeyBatch(RedisKeyScanner scanner) {
        if (closed || jedis == null) return;
        final int batchSize;
        try {
            keyBatchSizeSpinner.commitEdit();
            batchSize = ((Number) keyBatchSizeSpinner.getValue()).intValue();
        } catch (java.text.ParseException error) {
            UIUtils.error(refreshBtn, I18n.get("redis.keys.batchHint"));
            return;
        }
        long ticket = keyGeneration.incrementAndGet();
        if (keyWorker != null) keyWorker.cancel(true);
        keyScanner = scanner;
        String delimiter = delimiterField.getText();
        moreKeysBtn.setEnabled(false);
        keyStatus.setText(I18n.get("redis.keys.loading"));
        keyWorker = new SwingWorker<>() {
            @Override
            protected KeyBrowserResult doInBackground() {
                final Jedis client;
                synchronized (redisLock) {
                    if (!checkConnection()) throw new RuntimeException("Redis 连接已断开");
                    client = jedis;
                }
                RedisKeyScanner.Page page = scanner.load((cursor, params) -> {
                    synchronized (redisLock) {
                        if (isCancelled() || ticket != keyGeneration.get() || jedis != client)
                            throw new java.util.concurrent.CancellationException();
                        return client.scan(cursor, params);
                    }
                }, this::isCancelled, batchSize);
                return new KeyBrowserResult(page, buildTreeRoot(new LinkedHashSet<>(page.keys()), delimiter));
            }

            @Override
            protected void done() {
                if (closed || ticket != keyGeneration.get()) return;
                try {
                    if (isCancelled()) return;
                    KeyBrowserResult result = get();
                    RedisKeyScanner.Page page = result.page();
                    keyListModel.clear();
                    keyListModel.addAll(page.keys());
                    treeModel.setRoot(result.root());
                    keyTree.expandRow(0);
                    moreKeysBtn.setEnabled(page.hasMore());
                    keyStatus.setText(I18n.get(page.complete() ? "redis.keys.complete" : "redis.keys.partial", page.keys().size()));
                    if (page.keys().isEmpty()) {
                        valueCardLayout.show(valueCardPanel, "NONE");
                    }
                } catch (Exception ex) {
                    UIUtils.error(refreshBtn, "刷新键失败: " + ex.getMessage());
                    keyStatus.setText(I18n.get("redis.keys.failed"));
                } finally {
                    keyWorker = null;
                }
            }
        };
        keyWorker.execute();
    }

    private void loadKeyDetail(String key) {
        if (jedis == null || key == null) {
            currentSelectedKey = null;
            keyNameLabel.setText("未选择");
            keyTypeLabel.setText("none");
            ttlField.setText("");
            valueCardLayout.show(valueCardPanel, "NONE");
            return;
        }

        currentSelectedKey = key;
        keyNameLabel.setText(key);

        new SwingWorker<Map<String, Object>, Void>() {
            @Override
            protected Map<String, Object> doInBackground() {
                synchronized (redisLock) {
                    if (!checkConnection()) throw new RuntimeException("Redis 连接已断开");
                    Map<String, Object> res = new HashMap<>();
                    String type = jedis.type(key);
                    long ttl = jedis.ttl(key);
                    res.put("type", type);
                    res.put("ttl", ttl);

                    if ("string".equals(type)) {
                        res.put("value", jedis.get(key));
                    } else if ("hash".equals(type)) {
                        res.put("value", scanHashPreview(jedis, key));
                    } else if ("list".equals(type)) {
                        res.put("value", jedis.lrange(key, 0, MAX_COLLECTION_PREVIEW - 1));
                    } else if ("set".equals(type)) {
                        res.put("value", scanSetPreview(jedis, key));
                    } else if ("zset".equals(type)) {
                        res.put("value", jedis.zrangeWithScores(key, 0, MAX_COLLECTION_PREVIEW - 1));
                    }
                    return res;
                }
            }

            @Override
            protected void done() {
                // 用户已切到别的 key：丢弃这次结果，否则旧值会填进新 key 的编辑器，保存时写错对象。
                if (!key.equals(currentSelectedKey)) {
                    return;
                }
                try {
                    Map<String, Object> data = get();
                    String type = (String) data.get("type");
                    long ttl = (Long) data.get("ttl");
                    keyTypeLabel.setText(type);
                    ttlField.setText(String.valueOf(ttl));

                    if ("string".equals(type)) {
                        stringArea.setText((String) data.get("value"));
                        valueCardLayout.show(valueCardPanel, "STRING");
                    } else if ("hash".equals(type)) {
                        stopEditing(hashTable);
                        hashModel.setRowCount(0);
                        @SuppressWarnings("unchecked")
                        Map<String, String> hash = (Map<String, String>) data.get("value");
                        for (Map.Entry<String, String> entry : hash.entrySet()) {
                            hashModel.addRow(new Object[]{entry.getKey(), entry.getValue()});
                        }
                        valueCardLayout.show(valueCardPanel, "HASH");
                    } else if ("list".equals(type)) {
                        stopEditing(listTable);
                        listModel.setRowCount(0);
                        @SuppressWarnings("unchecked")
                        List<String> list = (List<String>) data.get("value");
                        for (int i = 0; i < list.size(); i++) {
                            listModel.addRow(new Object[]{i, list.get(i)});
                        }
                        valueCardLayout.show(valueCardPanel, "LIST");
                    } else if ("set".equals(type)) {
                        stopEditing(setTable);
                        setModel.setRowCount(0);
                        @SuppressWarnings("unchecked")
                        Set<String> set = (Set<String>) data.get("value");
                        for (String val : set) {
                            setModel.addRow(new Object[]{val});
                        }
                        valueCardLayout.show(valueCardPanel, "SET");
                    } else if ("zset".equals(type)) {
                        stopEditing(zsetTable);
                        zsetModel.setRowCount(0);
                        @SuppressWarnings("unchecked")
                        Set<Tuple> zset = (Set<Tuple>) data.get("value");
                        for (Tuple t : zset) {
                            zsetModel.addRow(new Object[]{t.getScore(), t.getElement()});
                        }
                        valueCardLayout.show(valueCardPanel, "ZSET");
                    } else {
                        valueCardLayout.show(valueCardPanel, "NONE");
                    }
                } catch (Exception ex) {
                    UIUtils.error(keyList, "加载键内容失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    private static Map<String, String> scanHashPreview(Jedis client, String key) {
        Map<String, String> result = new LinkedHashMap<>();
        String cursor = ScanParams.SCAN_POINTER_START;
        ScanParams params = new ScanParams().count(200);
        do {
            ScanResult<Map.Entry<String, String>> scanResult = client.hscan(key, cursor, params);
            if (scanResult == null) {
                break;
            }
            List<Map.Entry<String, String>> entries = scanResult.getResult();
            if (entries != null) {
                for (Map.Entry<String, String> entry : entries) {
                    result.put(entry.getKey(), entry.getValue());
                    if (result.size() >= MAX_COLLECTION_PREVIEW) {
                        return result;
                    }
                }
            }
            cursor = scanResult.getCursor();
        } while (cursor != null && !ScanParams.SCAN_POINTER_START.equals(cursor));
        return result;
    }

    private static Set<String> scanSetPreview(Jedis client, String key) {
        Set<String> result = new LinkedHashSet<>();
        String cursor = ScanParams.SCAN_POINTER_START;
        ScanParams params = new ScanParams().count(200);
        do {
            ScanResult<String> scanResult = client.sscan(key, cursor, params);
            if (scanResult == null) {
                break;
            }
            List<String> elements = scanResult.getResult();
            if (elements != null) {
                for (String element : elements) {
                    result.add(element);
                    if (result.size() >= MAX_COLLECTION_PREVIEW) {
                        return result;
                    }
                }
            }
            cursor = scanResult.getCursor();
        } while (cursor != null && !ScanParams.SCAN_POINTER_START.equals(cursor));
        return result;
    }

    private void createNewKey() {
        if (jedis == null) return;

        JPanel p = new JPanel(new GridLayout(3, 2, 6, 6));
        JTextField newKeyField = new JTextField();
        JComboBox<String> typeCombo = new JComboBox<>(new String[]{"string", "hash", "list", "set", "zset"});
        JTextField newValField = new JTextField();

        p.add(new JLabel("键名:"));
        p.add(newKeyField);
        p.add(new JLabel("类型:"));
        p.add(typeCombo);
        p.add(new JLabel("初始值 (Hash字段形如 k:v):"));
        p.add(newValField);

        int opt = JOptionPane.showConfirmDialog(null, p, "新建 Redis Key", JOptionPane.OK_CANCEL_OPTION);
        if (opt == JOptionPane.OK_OPTION) {
            String key = newKeyField.getText().trim();
            String type = (String) typeCombo.getSelectedItem();
            String val = newValField.getText().trim();

            if (key.isEmpty()) {
                UIUtils.error(addKeyBtn, "键名不能为空");
                return;
            }

            new SwingWorker<Void, Void>() {
                @Override
                protected Void doInBackground() {
                    synchronized (redisLock) {
                        if (!checkConnection()) throw new RuntimeException("Redis 连接已断开");
                        if (jedis.exists(key)) {
                            throw new RuntimeException("该键已存在");
                        }
                        if ("string".equals(type)) {
                            jedis.set(key, val);
                        } else if ("hash".equals(type)) {
                            if (val.contains(":")) {
                                String[] parts = val.split(":", 2);
                                jedis.hset(key, parts[0], parts[1]);
                            } else {
                                jedis.hset(key, "default", val);
                            }
                        } else if ("list".equals(type)) {
                            jedis.rpush(key, val);
                        } else if ("set".equals(type)) {
                            jedis.sadd(key, val);
                        } else if ("zset".equals(type)) {
                            jedis.zadd(key, 0.0, val);
                        }
                    }
                    return null;
                }

                @Override
                protected void done() {
                    try {
                        get();
                        refreshKeys();
                        keyList.setSelectedValue(key, true);
                    } catch (Exception ex) {
                        UIUtils.error(addKeyBtn, "创建键失败: " + ex.getCause().getMessage());
                    }
                }
            }.execute();
        }
    }

    private void deleteSelectedKey() {
        if (jedis == null || currentSelectedKey == null) return;
        String key = currentSelectedKey;
        boolean opt = UIUtils.confirm(null, "确定删除键: " + key + " 吗？", "提示");
        if (opt) {
            new SwingWorker<Void, Void>() {
                @Override
                protected Void doInBackground() {
                    synchronized (redisLock) {
                        if (!checkConnection()) throw new RuntimeException("Redis 连接已断开");
                        jedis.del(key);
                    }
                    return null;
                }

                @Override
                protected void done() {
                    try {
                        get();
                        refreshKeys();
                    } catch (Exception ex) {
                        UIUtils.error(delKeyBtn, "删除失败: " + ex.getMessage());
                    }
                }
            }.execute();
        }
    }

    private void updateKeyTtl() {
        if (jedis == null || currentSelectedKey == null) return;
        String ttlStr = ttlField.getText().trim();
        int ttl;
        try {
            ttl = Integer.parseInt(ttlStr);
        } catch (NumberFormatException ex) {
            UIUtils.error(ttlField, "TTL格式应为整数");
            return;
        }

        String key = currentSelectedKey;
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                synchronized (redisLock) {
                    if (!checkConnection()) throw new RuntimeException("Redis 连接已断开");
                    if (ttl < 0) {
                        jedis.persist(key);
                    } else {
                        jedis.expire(key, ttl);
                    }
                }
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    if (statusStrip != null) statusStrip.success(I18n.get("data.kit.savedOk"));
                    if (key.equals(currentSelectedKey)) {
                        loadKeyDetail(key);
                    }
                } catch (Exception ex) {
                    if (statusStrip != null) statusStrip.error(Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    private static void stopEditing(JTable table) {
        if (table != null && table.isEditing()) {
            javax.swing.table.TableCellEditor editor = table.getCellEditor();
            if (editor != null) {
                editor.cancelCellEditing();
            }
        }
    }

    private void removeSelectedRow(JTable table, DefaultTableModel model) {
        stopEditing(table);
        int idx = table.getSelectedRow();
        if (idx >= 0) {
            model.removeRow(idx);
        }
    }

    private void saveKeyValues() {
        if (jedis == null || currentSelectedKey == null) return;
        stopEditing(hashTable);
        stopEditing(listTable);
        stopEditing(setTable);
        stopEditing(zsetTable);
        // 在 EDT 上把 key 和编辑内容一起冻结：后台线程排队期间用户可能已经点了别的 key。
        RedisValueEdit edit;
        try {
            edit = snapshotEditor(currentSelectedKey, keyTypeLabel.getText());
        } catch (IllegalArgumentException invalid) {
            UIUtils.error(saveValueBtn, "保存失败: " + invalid.getMessage());
            return;
        }

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                synchronized (redisLock) {
                    if (!checkConnection()) throw new RuntimeException("Redis 连接已断开");
                    valueWriter.save(jedis, edit);
                }
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    if (statusStrip != null) statusStrip.success(I18n.get("data.kit.savedOk"));
                    if (edit.key().equals(currentSelectedKey)) {
                        loadKeyDetail(edit.key());
                    }
                } catch (Exception ex) {
                    if (statusStrip != null) statusStrip.error(Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    /** 把当前类型对应的编辑器内容转成不可变快照；分值等格式错误在这里就抛出，不会写到一半。 */
    private RedisValueEdit snapshotEditor(String key, String redisType) {
        switch (RedisValueEdit.Type.of(redisType)) {
            case STRING:
                return RedisValueEdit.string(key, stringArea.getText());
            case HASH:
                return RedisValueEdit.hash(key, tableRows(hashModel, 0, 1));
            case LIST: {
                List<String> values = new ArrayList<>();
                for (String[] row : tableRows(listModel, 1)) {
                    values.add(row[0]);
                }
                return RedisValueEdit.list(key, values);
            }
            case SET: {
                List<String> members = new ArrayList<>();
                for (String[] row : tableRows(setModel, 0)) {
                    members.add(row[0]);
                }
                return RedisValueEdit.set(key, members);
            }
            default:
                return RedisValueEdit.zset(key, tableRows(zsetModel, 0, 1));
        }
    }

    /** 按列取出表格内容；非字符串单元格（如分值列的 Double）转成文本，空单元格保持 null。 */
    private static List<String[]> tableRows(DefaultTableModel model, int... columns) {
        List<String[]> rows = new ArrayList<>();
        for (int row = 0; row < model.getRowCount(); row++) {
            String[] values = new String[columns.length];
            for (int i = 0; i < columns.length; i++) {
                Object cell = model.getValueAt(row, columns[i]);
                values[i] = cell == null ? null : String.valueOf(cell);
            }
            rows.add(values);
        }
        return rows;
    }

    private static String[] parseRedisArgs(String line) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        char quote = 0;
        boolean escaped = false;
        boolean hasToken = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (escaped) {
                current.append(c);
                escaped = false;
                hasToken = true;
            } else if (c == '\\' && quote != '\'') {
                escaped = true;
                hasToken = true;
            } else if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else {
                    current.append(c);
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                hasToken = true;
            } else if (Character.isWhitespace(c)) {
                if (hasToken) {
                    args.add(current.toString());
                    current.setLength(0);
                    hasToken = false;
                }
            } else {
                current.append(c);
                hasToken = true;
            }
        }
        if (hasToken) {
            args.add(current.toString());
        }
        return args.toArray(new String[0]);
    }

    private void executeConsoleCommand() {
        if (jedis == null) return;
        String line = consoleInput.getText().trim();
        if (line.isEmpty()) return;

        String[] args = parseRedisArgs(line);
        if (args.length == 0) return;
        String cmd = args[0].toUpperCase(Locale.ROOT);
        if (("FLUSHDB".equals(cmd) || "FLUSHALL".equals(cmd))
                && !UIUtils.confirm(getView(), I18n.get("data.kit.confirmFlush"), cmd)) {
            return;
        }

        if (cmdHistory.isEmpty() || !cmdHistory.get(cmdHistory.size() - 1).equals(line)) {
            cmdHistory.add(line);
            if (cmdHistory.size() > 200) cmdHistory.remove(0);
        }
        cmdHistoryIndex = cmdHistory.size();

        consoleOutput.append("> " + line + "\n");
        consoleInput.setText("");

        new SwingWorker<String, Void>() {
            private Integer switchedDb;

            @Override
            protected String doInBackground() {
                synchronized (redisLock) {
                    try {
                        if (!checkConnection()) return "ERROR: Redis 连接已断开";
                        if ("PING".equals(cmd)) {
                            return jedis.ping();
                        } else if ("SELECT".equals(cmd) && args.length >= 2) {
                            int targetDb = Integer.parseInt(args[1]);
                            String res = jedis.select(targetDb);
                            switchedDb = targetDb;
                            return res;
                        } else if ("SET".equals(cmd) && args.length >= 3) {
                            return jedis.set(args[1], args[2]);
                        } else if ("GET".equals(cmd) && args.length >= 2) {
                            return jedis.get(args[1]);
                        } else if ("DEL".equals(cmd) && args.length >= 2) {
                            return String.valueOf(jedis.del(args[1]));
                        } else if ("KEYS".equals(cmd) && args.length >= 2) {
                            return String.valueOf(jedis.keys(args[1]));
                        } else if ("EXISTS".equals(cmd) && args.length >= 2) {
                            return String.valueOf(jedis.exists(args[1]));
                        } else if ("TTL".equals(cmd) && args.length >= 2) {
                            return String.valueOf(jedis.ttl(args[1]));
                        } else if ("TYPE".equals(cmd) && args.length >= 2) {
                            return jedis.type(args[1]);
                        } else if ("HGETALL".equals(cmd) && args.length >= 2) {
                            return String.valueOf(jedis.hgetAll(args[1]));
                        } else if ("LRANGE".equals(cmd) && args.length >= 4) {
                            return String.valueOf(jedis.lrange(args[1], Long.parseLong(args[2]), Long.parseLong(args[3])));
                        } else if ("SMEMBERS".equals(cmd) && args.length >= 2) {
                            return String.valueOf(jedis.smembers(args[1]));
                        } else if ("ZRANGE".equals(cmd) && args.length >= 4) {
                            return String.valueOf(jedis.zrangeWithScores(args[1], Long.parseLong(args[2]), Long.parseLong(args[3])));
                        } else if ("DBSIZE".equals(cmd)) {
                            return String.valueOf(jedis.dbSize());
                        } else if ("FLUSHDB".equals(cmd)) {
                            return jedis.flushDB();
                        } else if ("FLUSHALL".equals(cmd)) {
                            return jedis.flushAll();
                        } else if ("INFO".equals(cmd)) {
                            return jedis.info();
                        } else {
                            return "Supported: PING/SELECT/SET/GET/DEL/EXISTS/TTL/TYPE/HGETALL/LRANGE/SMEMBERS/ZRANGE/DBSIZE/INFO";
                        }
                    } catch (Exception ex) {
                        return "ERROR: " + ex.getMessage();
                    }
                }
            }

            @Override
            protected void done() {
                try {
                    String res = get();
                    consoleOutput.append(res + "\n\n");
                    consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());
                    if (switchedDb != null) {
                        connDb = switchedDb;
                        ignoreProfileEvents = true;
                        dbCombo.setSelectedItem(switchedDb);
                        ignoreProfileEvents = false;
                        updateConnStatus();
                        refreshKeys();
                    }
                } catch (Exception ignored) {
                    Errors.ignored("读取 Redis 命令执行结果失败，控制台不追加输出", ignored);
                }
            }
        }.execute();
    }

    private static RedisKeyNode buildTreeRoot(Set<String> keys, String delim) {
        if (delim.isEmpty()) {
            delim = ":";
        }

        RedisKeyNode newRoot = new RedisKeyNode("Keys", null);

        for (String key : keys) {
            String[] parts = key.split(Pattern.quote(delim));
            RedisKeyNode current = newRoot;
            StringBuilder prefix = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                if (prefix.length() > 0) {
                    prefix.append(delim);
                }
                prefix.append(part);

                String fullPathForThisNode = (i == parts.length - 1) ? key : null;
                if (fullPathForThisNode == null && keys.contains(prefix.toString())) {
                    fullPathForThisNode = prefix.toString();
                }

                RedisKeyNode child = findChild(current, part);
                if (child == null) {
                    child = new RedisKeyNode(part, fullPathForThisNode);
                    current.add(child);
                    current.childrenByName.put(part, child);
                } else {
                    if (fullPathForThisNode != null && child.getFullName() == null) {
                        child.setFullName(fullPathForThisNode);
                    }
                }
                current = child;
            }
        }

        return newRoot;
    }

    private static RedisKeyNode findChild(RedisKeyNode parent, String name) {
        return parent.childrenByName.get(name);
    }

    static class RedisKeyNode extends DefaultMutableTreeNode {
        private final Map<String, RedisKeyNode> childrenByName = new HashMap<>();
        private String fullName; // null if not a real key
        private final String displayName;

        public RedisKeyNode(String displayName, String fullName) {
            super(displayName);
            this.displayName = displayName;
            this.fullName = fullName;
        }

        public String getFullName() {
            return fullName;
        }

        public void setFullName(String fullName) {
            this.fullName = fullName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    static class RedisTreeCellRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean sel, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);
            if (value instanceof RedisKeyNode) {
                RedisKeyNode node = (RedisKeyNode) value;
                if (node.getFullName() != null) {
                    setFont(getFont().deriveFont(Font.BOLD));
                    if (!sel) {
                        setForeground(UIManager.getColor("Component.accentColor"));
                    }
                } else {
                    setFont(getFont().deriveFont(Font.PLAIN));
                    if (!sel) {
                        setForeground(UIManager.getColor("Label.foreground"));
                    }
                }
            }
            return this;
        }
    }

    private void deleteProfile(String name) {
        try {
            secretManager.delete(name);
        } catch (Exception ex) {
            Errors.log("保存 Redis 连接配置失败", ex);
        }
    }

    private void loadProfilesFromPrefs() {
        try {
            secretManager.ensureLoaded();
            refreshProfilesCombo(null);
        } catch (Exception ex) {
            Errors.log("加载 Redis 连接配置失败", ex);
        }
    }

    private void refreshProfilesCombo(String selectName) {
        ignoreProfileEvents = true;
        profileCombo.removeAllItems();
        for (String name : profiles.keySet()) {
            profileCombo.addItem(name);
        }
        if (selectName != null) {
            profileCombo.setSelectedItem(selectName);
        } else if (profileCombo.getItemCount() > 0) {
            profileCombo.setSelectedIndex(0);
            String first = profileCombo.getItemAt(0);
            ignoreProfileEvents = false;
            applyProfile(profiles.get(first));
            return;
        }
        ignoreProfileEvents = false;
    }

}
