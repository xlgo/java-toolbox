package com.aqishi.toolbox.feature.data.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.SqlFormatter;
import com.aqishi.toolbox.feature.data.domain.SelectQueryBuilder;
import com.aqishi.toolbox.feature.data.application.DatabaseMetadataService;
import com.aqishi.toolbox.feature.data.application.SqlExecutionService;
import com.aqishi.toolbox.domain.DatabaseProfile;
import com.aqishi.toolbox.feature.data.domain.DatabaseObjects;
import com.aqishi.toolbox.feature.data.domain.JdbcUrlSupport;
import com.aqishi.toolbox.feature.data.domain.QueryResult;
import com.aqishi.toolbox.feature.data.domain.SqlTextSupport;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshTunnelBridge;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.infra.database.DatabaseConnectionFactory;
import com.aqishi.toolbox.infra.database.JdbcConnectionResource;
import com.aqishi.toolbox.infra.database.DatabaseProfileStore;
import com.aqishi.toolbox.infra.secrets.ProfileSecretManager;
import com.aqishi.toolbox.infra.secrets.SecretStore;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.secrets.ProfileSecretUi;
import com.aqishi.toolbox.domain.JdbcUrlSecrets;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.sql.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * 数据库客户端面板：支持 MySQL、PostgreSQL、Oracle 及自定义驱动链接自定义数据库。
 * 支持连接折叠、函数/视图/表树形浏览、数据库/Schema切换、SQL 智能提示及可视化条件编辑器。
 */
public class DatabasePanel extends ToolPanel implements ManagedResourceOwner {

    /** 可视化查询最多取回的行数。 */
    private static final int VISUAL_QUERY_LIMIT = 100;

    private final SqlExecutionService sqlExecutionService = new SqlExecutionService();
    private final DatabaseConnectionFactory connectionFactory = new DatabaseConnectionFactory();

    private JComboBox<String> profileCombo;
    private JButton saveProfileBtn;
    private JButton delProfileBtn;
    private final DatabaseProfileStore profileStore = new DatabaseProfileStore(
            java.util.prefs.Preferences.userNodeForPackage(DatabasePanel.class));
    /** Owns the live profile map; passwords live in the vault, never in preferences. */
    private final ProfileSecretManager<DatabaseProfile> secretManager;
    private final ProfileSecretUi<DatabaseProfile> secretUi;
    private final Map<String, DatabaseProfile> profiles;
    private boolean ignoreProfileEvents = false;
    private boolean ignoreUrlUpdate = false;

    // Collapsible Connection Panel
    private Card connectionCard;
    private JPanel customDriverPanel;
    private Badges.BadgeLabel statusBadge;
    private StatusStrip statusStrip;

    private JComboBox<String> dbTypeCombo;
    private JTextField hostField;
    private JTextField portField;
    private JTextField databaseField;
    private JTextField userField;
    private JPasswordField passField;
    private JTextField driverClassField;
    private JTextField jarPathField;
    private JButton browseJarBtn;
    private JTextField urlField;

    private JCheckBox useSshCheck;
    private JComboBox<SshConnectionConfig> sshCombo;

    private JButton testBtn;
    private JButton connBtn;
    private volatile boolean isConnected = false;
    private volatile Connection connection = null;
    private volatile JdbcConnectionResource connectionResource;
    private volatile DatabaseMetadataService metadataService;
    private volatile SshTunnelBridge.BridgeResult activeSshBridge;
    private final java.util.concurrent.atomic.AtomicLong connectGeneration = new java.util.concurrent.atomic.AtomicLong();
    private ExecutorService metadataExecutor;
    private final Runnable sshChanges = this::refreshSshConfigs;

    // Database & Schema Switchers in Workspace
    private JComboBox<String> dbSwitchCombo;
    private JComboBox<String> schemaSwitchCombo;
    private boolean ignoreSwitchEvents = false;

    // Left Panel: Metadata Tree Browser
    private JTextField tableSearchField;
    private JTree metadataTree;
    private DefaultTreeModel treeModel;
    private DefaultMutableTreeNode treeRoot;
    private final List<String> allTablesList = new ArrayList<>();
    private final List<String> allViewsList = new ArrayList<>();
    private final List<String> allFuncsList = new ArrayList<>();
    private JButton refreshTablesBtn;

    // SQL Autocomplete Support
    private JWindow suggestionWindow;
    private JList<String> suggestionList;
    private DefaultListModel<String> suggestionListModel;
    private final List<String> autocompleteKeywords = Arrays.asList(
            "SELECT", "FROM", "WHERE", "AND", "OR", "INSERT", "INTO", "VALUES", "UPDATE", "SET",
            "DELETE", "JOIN", "LEFT JOIN", "RIGHT JOIN", "INNER JOIN", "ON", "GROUP BY", "ORDER BY",
            "LIMIT", "HAVING", "COUNT", "SUM", "AVG", "MIN", "MAX", "DISTINCT", "AS", "IN", "LIKE", "IS NULL", "IS NOT NULL"
    );
    private final List<String> currentTableColumns = new ArrayList<>();
    private final Map<String, List<String>> tableColumnsCache = new ConcurrentHashMap<>();

    // Right Panel Tabs
    private JTabbedPane editorTabbedPane;

    // SQL Editor
    private JTextArea sqlEditor;
    private JButton runBtn;
    private JButton cancelSqlBtn;
    private SwingWorker<QueryResult, Void> sqlWorker;
    private volatile SqlExecutionService.Cancellation sqlCancellation;
    private ExecutorService cancellationExecutor;
    private volatile boolean closed;
    private final java.util.concurrent.atomic.AtomicBoolean closeStarted = new java.util.concurrent.atomic.AtomicBoolean();
    private JButton formatBtn;
    private JButton clearSqlBtn;

    // Visual Condition Editor (Query Builder)
    private JComboBox<String> visualTableCombo;
    private JPanel visualConditionsContainer;
    private final List<ConditionRow> conditionRowsList = new ArrayList<>();
    private List<String> currentVisualColumnsList = new ArrayList<>();

    // Results panel
    private JTabbedPane rightTabbedPane;
    private JTable resultTable;
    private QueryResult lastQueryResult;
    private JLabel resultStatusLabel;
    private JTextArea consoleOutput;

    public DatabasePanel() {
        this(SecretStore.disabled());
    }

    /** @param secrets vault-backed store for saved passwords; {@link SecretStore#disabled()} keeps none */
    public DatabasePanel(SecretStore secrets) {
        super(ToolCatalog.DATABASE_CONNECTOR);
        secretManager = new ProfileSecretManager<>(DatabaseProfileStore.SECRET_NAMESPACE,
                profileStore, secrets, SwingUtilities::invokeLater);
        profiles = secretManager.profiles();
        secretUi = new ProfileSecretUi<>(secretManager, this::getView);
        secretManager.addListener(urlVaultListener);
    }

    /**
     * URL 输入框里由保险库填回的密码：锁定时换回占位符，解锁时再填回。
     * 只处理"从保险库填进来的那一份"，用户自己改过的 URL 不动。
     */
    private String urlFilledFromVault;
    /** 当前连接实际使用的 URL（已还原密码），切换 PostgreSQL 库时据此重连。 */
    private volatile String activeUrl;

    private final ProfileSecretManager.Listener urlVaultListener = new ProfileSecretManager.Listener() {
        @Override
        public void onSecretsLocked() {
            if (urlField != null && urlFilledFromVault != null && urlFilledFromVault.equals(urlField.getText())) {
                urlField.setText(JdbcUrlSecrets.split(urlFilledFromVault).maskedUrl());
            }
            urlFilledFromVault = null;
        }

        @Override
        public void onSecretsUnlocked() {
            DatabaseProfile p = selectedProfile();
            if (urlField != null && p != null && JdbcUrlSecrets.hasPlaceholders(urlField.getText())) {
                fillUrl(p);
            }
        }
    };

    private void fillUrl(DatabaseProfile p) {
        String shown = JdbcUrlSecrets.restore(p.url, secretManager.knownSecrets(p));
        urlField.setText(shown);
        urlFilledFromVault = shown != null && !shown.equals(p.url) ? shown : null;
    }

    /**
     * 拿到可直接交给驱动的 URL：占位符先用已知密钥还原，还原不了就请用户解锁保险库；
     * 仍有占位符时报错并放弃，绝不把 {@code {{vault:...}}} 当成密码发给数据库。
     */
    private void withResolvedUrl(java.util.function.Consumer<String> action) {
        String raw = urlField.getText().trim();
        if (!JdbcUrlSecrets.hasPlaceholders(raw)) {
            action.accept(raw);
            return;
        }
        DatabaseProfile p = selectedProfile();
        String known = p == null ? raw : JdbcUrlSecrets.restore(raw, secretManager.knownSecrets(p));
        if (!JdbcUrlSecrets.hasPlaceholders(known)) {
            action.accept(known);
            return;
        }
        if (p == null) {
            UIUtils.error(getView(), I18n.get("tool.database.url.vaultLocked"));
            return;
        }
        secretUi.withSecrets(p, false, resolution -> {
            String resolved = JdbcUrlSecrets.restore(raw, resolution.fields());
            if (JdbcUrlSecrets.hasPlaceholders(resolved)) {
                UIUtils.error(getView(), I18n.get("tool.database.url.vaultLocked"));
                return;
            }
            action.accept(resolved);
        });
    }

    private DatabaseProfile selectedProfile() {
        Object name = profileCombo == null ? null : profileCombo.getSelectedItem();
        return name == null ? null : profiles.get(name.toString());
    }

    private synchronized ExecutorService metadataExecutor() {
        if (metadataExecutor == null) {
            metadataExecutor = DaemonThreads.single("db-metadata");
        }
        return metadataExecutor;
    }

    private synchronized ExecutorService cancellationExecutor() {
        if (cancellationExecutor == null) {
            cancellationExecutor = DaemonThreads.single("jdbc-cancel");
        }
        return cancellationExecutor;
    }

    @Override
    protected JComponent build() {
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("data.kit.disconnected"));
        JPanel root = Layouts.page();

        // 数据库客户端的三段式：可折叠连接卡放页首，下方工作区吸收剩余空间，底部状态条提供轻量反馈。
        root.add(buildConnectionCard(), BorderLayout.NORTH);
        root.add(initialSplit(Layouts.splitHorizontal(
                buildBrowserCard(),
                initialSplit(Layouts.splitVertical(buildEditorCard(), buildResultCard(), 0.35), 0.48),
                0.22), 0.22), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        // --- Hook Listeners ---
        setupListeners();

        // --- Init SQL Autocomplete ---
        initAutocomplete();

        // --- Load Profiles ---
        loadProfilesFromPrefs();

        // Initial setup for default selection
        if (dbTypeCombo.getItemCount() > 0 && profileCombo.getItemCount() == 0) {
            dbTypeCombo.setSelectedIndex(0);
        }

        // 保险库锁定时清掉自动填入的密码，解锁后再补上；已建立的连接不受影响。
        secretUi.bind(passField, this::selectedProfile, "password");
        return secretUi.wrap(root);
    }

    /**
     * 首次拿到尺寸时把分隔条按比例摆一次，之后交回 {@code resizeWeight}。
     *
     * <p>{@code JSplitPane} 的初始分隔位置取自子组件首选尺寸：可视化查询页签的首选高度
     * 比 SQL 编辑器大得多，不校正的话结果区一上来只剩一条缝。比例值还要跟第一个子组件的
     * 最小尺寸取大，否则窄窗口下左侧树栏会被压到标签都放不下。</p>
     */
    private static JSplitPane initialSplit(final JSplitPane split, final double location) {
        split.addComponentListener(new java.awt.event.ComponentAdapter() {
            private boolean applied;

            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                if (applied || split.getWidth() <= 0 || split.getHeight() <= 0) {
                    return;
                }
                applied = true;
                boolean horizontal = split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT;
                int size = horizontal ? split.getWidth() : split.getHeight();
                Component first = split.getLeftComponent();
                Dimension min = first == null ? new Dimension(0, 0) : first.getMinimumSize();
                // 最小尺寸最多只能占到一半，否则窗口很矮时第一个子组件会把第二个整个顶出去
                int floor = Math.min(horizontal ? min.width : min.height, size / 2);
                split.setDividerLocation(Math.max((int) (size * location), floor));
            }
        });
        return split;
    }

    /** 连接配置卡片：连接状态徽章与测试/连接/断开置顶 Header，自定义驱动参数按需显示。 */
    private Card buildConnectionCard() {
        profileCombo = Fields.combo(new String[0], 180);
        profileCombo.addActionListener(e -> onProfileSelected());
        saveProfileBtn = Buttons.secondary("保存配置");
        delProfileBtn = Buttons.danger("删除配置");

        statusBadge = Badges.neutral(I18n.get("data.kit.disconnected"));
        testBtn = Buttons.secondary("测试连接");
        connBtn = Buttons.primary("连接");

        dbTypeCombo = Fields.combo(new String[]{"MySQL", "PostgreSQL", "Oracle", "Custom"}, 160);
        hostField = Fields.text("127.0.0.1");
        portField = Fields.text("3306");
        databaseField = Fields.text("test");
        userField = Fields.text("root");
        passField = Fields.password();
        driverClassField = Fields.text("com.mysql.cj.jdbc.Driver");
        jarPathField = Fields.text("");
        jarPathField.setToolTipText("对于非内置的数据库，可在此指定其 JDBC 驱动的 JAR 包路径");
        browseJarBtn = Buttons.secondary("浏览...");
        browseJarBtn.addActionListener(e -> browseJar());
        urlField = Fields.text("");
        urlField.setText("jdbc:mysql://127.0.0.1:3306/test?useSSL=false&serverTimezone=UTC&characterEncoding=utf-8");

        FormGrid target = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        target.rowCompact("数据库类型", dbTypeCombo);
        target.row("主机", hostField);
        target.row("端口", portField);

        FormGrid credential = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        credential.row("库名/服务名", databaseField);
        credential.row("用户名", userField);
        credential.row("密码", passField);

        useSshCheck = new JCheckBox("启用 SSH 隧道");
        java.util.List<SshConnectionConfig> sshList = SshConfigStore.getInstance().getAll();
        sshCombo = Fields.combo(sshList.toArray(new SshConnectionConfig[0]));
        sshCombo.setEnabled(false);
        useSshCheck.addActionListener(e -> sshCombo.setEnabled(useSshCheck.isSelected() && !isConnected));
        SshConfigStore.getInstance().addChangeListener(sshChanges);

        JPanel sshRow = Layouts.box(Tokens.SPACE_MD, 0);
        sshRow.add(useSshCheck, BorderLayout.WEST);
        sshRow.add(sshCombo, BorderLayout.CENTER);

        FormGrid customGrid = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        customGrid.row("驱动类名", driverClassField);
        customGrid.row("驱动 JAR 路径", jarPathField, browseJarBtn);
        customDriverPanel = customGrid;
        customDriverPanel.setVisible(false);

        FormGrid form = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        form.row("已存配置", Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                profileCombo, saveProfileBtn, delProfileBtn));
        form.fullRow(Layouts.columns(Tokens.SPACE_XL, target, credential));
        form.row("SSH 隧道", sshRow);
        form.fullRow(customDriverPanel);
        form.row("JDBC URL", urlField);

        connectionCard = Card.titled(getLabel()).setCollapsible(true);
        connectionCard.addHeaderAction(statusBadge);
        connectionCard.addHeaderAction(testBtn);
        connectionCard.addHeaderAction(connBtn);
        connectionCard.setContent(form);
        return connectionCard;
    }

    /** 左栏：库 / 模式切换 + 过滤框在上，元数据树铺满剩余高度 */
    private Card buildBrowserCard() {
        dbSwitchCombo = Fields.combo(new String[0], 140);
        schemaSwitchCombo = Fields.combo(new String[0], 140);
        tableSearchField = Fields.text("", "过滤元数据...");
        refreshTablesBtn = Buttons.ghost("刷新");

        FormGrid nav = new FormGrid(Tokens.SPACE_SM, Tokens.SPACE_SM);
        nav.row("数据库", dbSwitchCombo);
        nav.row("模式/Schema", schemaSwitchCombo);
        nav.fullRow(tableSearchField);

        JPanel navBox = Layouts.box();
        navBox.setBorder(KitBorders.padding(
                Tokens.SPACE_MD, Tokens.CARD_PADDING, Tokens.SPACE_MD, Tokens.CARD_PADDING));
        navBox.add(nav, BorderLayout.CENTER);

        JPanel head = Layouts.box();
        head.add(navBox, BorderLayout.CENTER);
        head.add(new Card.Hairline(), BorderLayout.SOUTH);

        treeRoot = new DefaultMutableTreeNode("未连接");
        treeModel = new DefaultTreeModel(treeRoot);
        metadataTree = new JTree(treeModel);
        metadataTree.setCellRenderer(new MetadataTreeCellRenderer());

        JPanel body = Layouts.box();
        body.add(head, BorderLayout.NORTH);
        body.add(Fields.scroll(metadataTree), BorderLayout.CENTER);

        Card card = Card.flush("数据源浏览器");
        card.addHeaderAction(refreshTablesBtn);
        card.setContent(body);
        return card;
    }

    /** 右上：SQL 编辑器 / 可视化查询两个页签，三个编辑动作提到卡片标题右侧 */
    private Card buildEditorCard() {
        sqlEditor = new JTextArea();
        sqlEditor.setFont(Tokens.fontMono());
        sqlEditor.setRows(5);
        sqlEditor.setBorder(KitBorders.padding(
                Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM));
        sqlEditor.setText("SELECT * FROM test LIMIT 100;");

        editorTabbedPane = new JTabbedPane();
        editorTabbedPane.setBorder(null);
        editorTabbedPane.addTab("SQL 编辑器", CodeEditor.wrap(sqlEditor));
        editorTabbedPane.addTab("可视化查询 (条件编辑器)", buildVisualQueryTab());

        runBtn = Buttons.primary("运行 SQL");
        runBtn.setToolTipText(I18n.get("data.kit.runSelected"));
        cancelSqlBtn = Buttons.secondary(I18n.get("devtools.cancel"));
        cancelSqlBtn.setEnabled(false);
        formatBtn = Buttons.secondary(I18n.get("data.kit.formatSql"));
        clearSqlBtn = Buttons.ghost("清空");

        Card card = Card.flush("SQL 工作区");
        // addHeaderAction 从左往右排，主操作最后加才会落在最右
        card.addHeaderAction(clearSqlBtn);
        card.addHeaderAction(formatBtn);
        card.addHeaderAction(runBtn);
        card.addHeaderAction(cancelSqlBtn);
        card.setContent(editorTabbedPane);
        return card;
    }

    /** 右下：结果表格 / 控制台日志，支持 [NULL] 区分显示、单元格复制及大字段查看 */
    private Card buildResultCard() {
        resultTable = new JTable();
        Tables.style(resultTable);
        resultTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF); // allow horizontal scroll bar
        resultTable.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value,
                                                           boolean isSelected, boolean hasFocus, int row, int col) {
                if (value == null) {
                    Component comp = super.getTableCellRendererComponent(table, "[NULL]", isSelected, hasFocus, row, col);
                    if (!isSelected) {
                        comp.setForeground(Tokens.mutedForeground());
                    }
                    return comp;
                }
                Component comp = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, col);
                if (!isSelected) {
                    comp.setForeground(Tokens.foreground());
                }
                return comp;
            }
        });
        installResultTableMenu();

        consoleOutput = new JTextArea();
        consoleOutput.setFont(Tokens.fontMono());
        consoleOutput.setEditable(false);
        consoleOutput.setBorder(KitBorders.padding(
                Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM));

        rightTabbedPane = new JTabbedPane();
        rightTabbedPane.setBorder(null);
        rightTabbedPane.addTab("查询数据", Fields.scroll(resultTable));
        rightTabbedPane.addTab("控制台日志", Fields.scroll(consoleOutput));

        resultStatusLabel = new JLabel("未执行任何查询。");
        resultStatusLabel.setFont(Tokens.fontCaption());
        resultStatusLabel.setForeground(Tokens.mutedForeground());

        Card card = Card.flush("执行结果");
        JButton exportResult = Buttons.secondary(I18n.get("data.export.title"));
        exportResult.addActionListener(e -> QueryExportDialog.show(getView(), lastQueryResult));
        card.addHeaderAction(exportResult);
        card.setContent(rightTabbedPane);
        card.setFooter(resultStatusLabel);
        return card;
    }

    private void installResultTableMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copyCellItem = new JMenuItem(I18n.get("data.kit.copyCell"));
        copyCellItem.addActionListener(e -> {
            String val = selectedCellText();
            if (val != null) {
                UIUtils.copyToClipboard(val);
                if (statusStrip != null) statusStrip.success(I18n.get("kit.editor.copied"));
            }
        });
        JMenuItem viewCellItem = new JMenuItem(I18n.get("data.kit.viewCell"));
        viewCellItem.addActionListener(e -> showSelectedCellDialog());
        menu.add(copyCellItem);
        menu.add(viewCellItem);
        resultTable.setComponentPopupMenu(menu);
        resultTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                int r = resultTable.rowAtPoint(e.getPoint());
                int c = resultTable.columnAtPoint(e.getPoint());
                if (r >= 0 && c >= 0) {
                    resultTable.setRowSelectionInterval(r, r);
                    resultTable.setColumnSelectionInterval(c, c);
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    showSelectedCellDialog();
                }
            }
        });
    }

    private String selectedCellText() {
        int r = resultTable.getSelectedRow();
        int c = resultTable.getSelectedColumn();
        if (r < 0 || c < 0) return null;
        Object val = resultTable.getValueAt(r, c);
        return val == null ? "" : String.valueOf(val);
    }

    private void showSelectedCellDialog() {
        String text = selectedCellText();
        if (text == null) return;
        String display = text;
        String trimmed = text.trim();
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            try {
                display = JsonFormatter.pretty(trimmed);
            } catch (RuntimeException ignored) {
            }
        }
        JTextArea area = Fields.output(16, 64);
        area.setText(display);
        area.setCaretPosition(0);
        JOptionPane.showMessageDialog(getView(), CodeEditor.wrap(area),
                I18n.get("data.kit.viewCell"), JOptionPane.PLAIN_MESSAGE);
    }

    private void setupListeners() {
        // Automatically update ports, visibility of custom driver fields, and URLs on DB Type change
        dbTypeCombo.addActionListener(e -> {
            if (ignoreProfileEvents) return;
            String type = (String) dbTypeCombo.getSelectedItem();
            boolean isCustom = "Custom".equals(type);

            driverClassField.setEditable(isCustom);
            jarPathField.setEnabled(isCustom);
            browseJarBtn.setEnabled(isCustom);
            if (customDriverPanel != null) {
                customDriverPanel.setVisible(isCustom);
                if (connectionCard != null) connectionCard.revalidate();
            }

            if ("MySQL".equals(type)) {
                portField.setText("3306");
                driverClassField.setText("com.mysql.cj.jdbc.Driver");
            } else if ("PostgreSQL".equals(type)) {
                portField.setText("5432");
                driverClassField.setText("org.postgresql.Driver");
            } else if ("Oracle".equals(type)) {
                portField.setText("1521");
                driverClassField.setText("oracle.jdbc.OracleDriver");
            } else {
                portField.setText("");
                driverClassField.setText("");
            }
            updateJdbcUrl();
        });

        // Trigger URL update on field edits
        addUrlUpdateListener(hostField);
        addUrlUpdateListener(portField);
        addUrlUpdateListener(databaseField);

        // Profiles Save & Delete
        saveProfileBtn.addActionListener(e -> saveProfile());
        delProfileBtn.addActionListener(e -> deleteProfile());

        // Test & Connection Actions
        testBtn.addActionListener(e -> testConnection());
        connBtn.addActionListener(e -> toggleConnection());

        // SQL Buttons & Shortcuts (Ctrl+Enter / F5)
        runBtn.addActionListener(e -> executeSql());
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        KeyStroke f5 = KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0);
        sqlEditor.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "db.execSql");
        sqlEditor.getInputMap(JComponent.WHEN_FOCUSED).put(f5, "db.execSql");
        sqlEditor.getActionMap().put("db.execSql", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                executeSql();
            }
        });
        cancelSqlBtn.addActionListener(e -> {
            cancelSqlBtn.setEnabled(false);
            resultStatusLabel.setText(I18n.get("data.query.cancelling"));
            cancelSqlExecution();
        });
        formatBtn.addActionListener(e -> {
            sqlEditor.setText(SqlFormatter.format(sqlEditor.getText()));
        });
        clearSqlBtn.addActionListener(e -> sqlEditor.setText(""));

        // Database Switching dropdown listener
        dbSwitchCombo.addActionListener(e -> {
            if (ignoreSwitchEvents) return;
            String db = (String) dbSwitchCombo.getSelectedItem();
            if (db == null || db.isEmpty()) return;
            switchDatabase(db);
        });

        // Schema Switching dropdown listener
        schemaSwitchCombo.addActionListener(e -> {
            if (ignoreSwitchEvents) return;
            String schema = (String) schemaSwitchCombo.getSelectedItem();
            if (schema == null || schema.isEmpty()) return;
            switchSchema(schema);
        });

        // 单击节点仅按需加载当前表列（不覆盖 SQL 草稿），双击或右键菜单才生成查询模板
        metadataTree.addTreeSelectionListener(e -> {
            TreePath path = metadataTree.getSelectionPath();
            if (path != null && path.getLastPathComponent() instanceof MetadataNode node) {
                if (node.getType() == MetadataType.TABLE || node.getType() == MetadataType.VIEW) {
                    updateConditionEditorColumns(node.getName());
                }
            }
        });
        metadataTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    TreePath path = metadataTree.getPathForLocation(e.getX(), e.getY());
                    if (path != null && path.getLastPathComponent() instanceof MetadataNode node) {
                        applyTemplateSqlForNode(node);
                    }
                }
            }
        });
        JPopupMenu treeMenu = new JPopupMenu();
        JMenuItem genSelectItem = new JMenuItem(I18n.get("data.kit.genSelect"));
        genSelectItem.addActionListener(e -> {
            TreePath path = metadataTree.getSelectionPath();
            if (path != null && path.getLastPathComponent() instanceof MetadataNode node) {
                applyTemplateSqlForNode(node);
            }
        });
        treeMenu.add(genSelectItem);
        metadataTree.setComponentPopupMenu(treeMenu);

        // Refresh Tables Manual Action
        refreshTablesBtn.addActionListener(e -> loadMetadataTree());

        // Table List Search
        tableSearchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filterMetadataTree(); }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filterMetadataTree(); }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filterMetadataTree(); }
        });
    }

    private void applyTemplateSqlForNode(MetadataNode node) {
        if (node == null) return;
        String name = node.getName();
        String dbType = (String) dbTypeCombo.getSelectedItem();
        if (node.getType() == MetadataType.TABLE || node.getType() == MetadataType.VIEW) {
            sqlEditor.setText("Oracle".equals(dbType)
                    ? "SELECT * FROM " + name + " WHERE ROWNUM <= 100"
                    : "SELECT * FROM " + name + " LIMIT 100");
        } else if (node.getType() == MetadataType.FUNCTION) {
            sqlEditor.setText("Oracle".equals(dbType)
                    ? "SELECT " + name + "() FROM DUAL"
                    : "SELECT " + name + "()");
        }
        editorTabbedPane.setSelectedIndex(0);
    }

    private void addUrlUpdateListener(JTextField field) {
        field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) { updateJdbcUrl(); }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) { updateJdbcUrl(); }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) { updateJdbcUrl(); }
        });
    }

    private void updateJdbcUrl() {
        if (ignoreUrlUpdate) return;
        String type = (String) dbTypeCombo.getSelectedItem();

        String host = hostField.getText().trim();
        String port = portField.getText().trim();
        String db = databaseField.getText().trim();

        String url = JdbcUrlSupport.buildJdbcUrl(type, host, port, db);
        if (url != null) {
            urlField.setText(url);
        }
    }

    private void browseJar() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("JDBC Driver JAR (*.jar)", "jar"));
        int ret = chooser.showOpenDialog(getView());
        if (ret == JFileChooser.APPROVE_OPTION) {
            jarPathField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void consoleLog(String msg) {
        SwingUtilities.invokeLater(() -> {
            consoleOutput.append(JdbcUrlSecrets.redact(msg) + "\n\n");
            consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());
        });
    }

    // Dynamic Connection Factory
    private JdbcConnectionResource createConnection(
            String url, String user, String pwd, String driverClass, String jarPath) throws Exception {
        String finalUrl = url.trim();
        SshTunnelBridge.BridgeResult bridge = null;
        try {
            if (useSshCheck != null && useSshCheck.isSelected()) {
                SshConnectionConfig sshCfg = (SshConnectionConfig) sshCombo.getSelectedItem();
                if (sshCfg == null) {
                    throw new IllegalArgumentException("请选择用于隧道的 SSH 服务器配置");
                }
                String rawHost = hostField.getText().trim();
                int rawPort = JdbcUrlSupport.parsePort(portField.getText());
                bridge = SshTunnelBridge.bridge(sshCfg.getId(), rawHost, rawPort);
                finalUrl = JdbcUrlSupport.replaceJdbcEndpoint(finalUrl, rawHost, rawPort, bridge.getLocalPort());
            }

            JdbcConnectionResource result = connectionFactory.open(
                    finalUrl, user, pwd, driverClass, jarPath);
            if (bridge != null) activeSshBridge = bridge;
            return result;
        } catch (Exception error) {
            if (bridge != null) bridge.close();
            throw error;
        }
    }

    private void releaseSshBridge() {
        SshTunnelBridge.BridgeResult bridge = activeSshBridge;
        activeSshBridge = null;
        if (bridge != null) {
            if (!closed && SwingUtilities.isEventDispatchThread()) {
                DaemonThreads.factory("jdbc-ssh-close").newThread(bridge::close).start();
            } else {
                bridge.close();
            }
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

    private void testConnection() {
        secretUi.ensureField(passField, selectedProfile(), "password", this::testConnectionNow);
    }

    private void testConnectionNow() {
        withResolvedUrl(this::testConnectionWith);
    }

    private void testConnectionWith(String url) {
        String user = userField.getText().trim();
        String pwd = new String(passField.getPassword());
        String driverClass = driverClassField.getText().trim();
        String jarPath = jarPathField.getText().trim();

        // 测试与正式连接共用 SSH 隧道字段，测试期间禁止点"连接"，否则测试结束时会关掉正式连接的隧道。
        testBtn.setEnabled(false);
        connBtn.setEnabled(false);
        consoleLog("正在测试连接：" + url);
        new SwingWorker<Void, Void>() {
            private String error = null;
            @Override
            protected Void doInBackground() throws Exception {
                JdbcConnectionResource resource = null;
                try {
                    resource = createConnection(url, user, pwd, driverClass, jarPath);
                } catch (Exception ex) {
                    error = Errors.describeRoot(ex);
                } finally {
                    if (resource != null) resource.close();
                    releaseSshBridge();
                }
                return null;
            }

            @Override
            protected void done() {
                testBtn.setEnabled(true);
                connBtn.setEnabled(true);
                if (error == null) {
                    if (statusStrip != null) statusStrip.success(I18n.get("data.kit.connected"));
                    consoleLog("连接测试成功。");
                } else {
                    String safeErr = JdbcUrlSecrets.redact(error);
                    if (statusStrip != null) statusStrip.error(safeErr);
                    consoleLog("连接测试失败：" + error);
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
        secretUi.ensureField(passField, selectedProfile(), "password", this::connectNow);
    }

    private void connectNow() {
        withResolvedUrl(this::connectWith);
    }

    private void connectWith(String url) {
        String user = userField.getText().trim();
        String pwd = new String(passField.getPassword());
        String driverClass = driverClassField.getText().trim();
        String jarPath = jarPathField.getText().trim();

        connBtn.setEnabled(false);
        testBtn.setEnabled(false);
        consoleLog("正在建立连接：" + url);
        final long gen = connectGeneration.incrementAndGet();

        new SwingWorker<JdbcConnectionResource, Void>() {
            private String error = null;

            @Override
            protected JdbcConnectionResource doInBackground() throws Exception {
                return createConnection(url, user, pwd, driverClass, jarPath);
            }

            @Override
            protected void done() {
                try {
                    JdbcConnectionResource opened = get();
                    if (closed || gen != connectGeneration.get()) {
                        DaemonThreads.factory("jdbc-discard").newThread(opened::close).start();
                        releaseSshBridge();
                        return;
                    }
                    connectionResource = opened;
                    connection = connectionResource.connection();
                    activeUrl = url;
                    isConnected = true;
                    metadataService = new DatabaseMetadataService(() -> connection,
                            DatabasePanel.this::consoleLog);
                    connBtn.setText("断开");
                    connBtn.setEnabled(true);
                    if (statusBadge != null) {
                        statusBadge.setBadge(I18n.get("data.kit.connected"), Badges.Tone.SUCCESS);
                    }
                    if (statusStrip != null) {
                        statusStrip.success(I18n.get("data.kit.connected"));
                    }

                    // Disable inputs while connected
                    profileCombo.setEnabled(false);
                    saveProfileBtn.setEnabled(false);
                    delProfileBtn.setEnabled(false);
                    dbTypeCombo.setEnabled(false);
                    hostField.setEnabled(false);
                    portField.setEnabled(false);
                    databaseField.setEnabled(false);
                    userField.setEnabled(false);
                    passField.setEnabled(false);
                    useSshCheck.setEnabled(false);
                    sshCombo.setEnabled(false);
                    driverClassField.setEnabled(false);
                    jarPathField.setEnabled(false);
                    browseJarBtn.setEnabled(false);
                    urlField.setEnabled(false);

                    consoleLog("成功连接到数据库！");

                    // Collapse panel upon success
                    if (connectionCard != null && !connectionCard.isCollapsed()) {
                        connectionCard.setCollapsed(true);
                    }

                    // Load database & schema lists
                    loadDatabaseNames();
                } catch (Exception ex) {
                    if (closed || gen != connectGeneration.get()) {
                        return;
                    }
                    error = Errors.describeRoot(ex);
                    connBtn.setEnabled(true);
                    testBtn.setEnabled(true);
                    if (statusBadge != null) {
                        statusBadge.setBadge(I18n.get("data.kit.disconnected"), Badges.Tone.DANGER);
                    }
                    if (statusStrip != null) {
                        statusStrip.error(JdbcUrlSecrets.redact(error));
                    }
                    consoleLog("连接建立失败：" + error);
                }
            }
        }.execute();
    }

    private void disconnect() {
        connectGeneration.incrementAndGet();
        cancelSqlExecution();
        lastQueryResult = null;
        activeUrl = null;
        JdbcConnectionResource resource = connectionResource;
        connectionResource = null;
        connection = null;
        metadataService = null;
        SshTunnelBridge.BridgeResult bridge = activeSshBridge;
        activeSshBridge = null;
        if (resource != null || bridge != null) {
            Runnable closeTask = () -> {
                if (resource != null) {
                    resource.close();
                    consoleLog("数据库连接已关闭。");
                }
                if (bridge != null) {
                    bridge.close();
                }
            };
            if (!closed && SwingUtilities.isEventDispatchThread()) {
                DaemonThreads.factory("jdbc-disconnect").newThread(closeTask).start();
            } else {
                closeTask.run();
            }
        }
        isConnected = false;
        connBtn.setText("连接");
        testBtn.setEnabled(true);
        if (statusBadge != null) {
            statusBadge.setBadge(I18n.get("data.kit.disconnected"), Badges.Tone.NEUTRAL);
        }
        if (statusStrip != null) {
            statusStrip.neutral(I18n.get("data.kit.disconnected"));
        }

        // Re-enable inputs
        profileCombo.setEnabled(true);
        saveProfileBtn.setEnabled(true);
        delProfileBtn.setEnabled(true);
        dbTypeCombo.setEnabled(true);
        hostField.setEnabled(true);
        portField.setEnabled(true);
        databaseField.setEnabled(true);
        userField.setEnabled(true);
        passField.setEnabled(true);
        useSshCheck.setEnabled(true);
        sshCombo.setEnabled(useSshCheck.isSelected());

        String type = (String) dbTypeCombo.getSelectedItem();
        boolean isCustom = "Custom".equals(type);
        driverClassField.setEnabled(true);
        driverClassField.setEditable(isCustom);
        jarPathField.setEnabled(isCustom);
        browseJarBtn.setEnabled(isCustom);
        if (customDriverPanel != null) {
            customDriverPanel.setVisible(isCustom);
        }
        urlField.setEnabled(true);

        // Expand panel upon disconnect
        if (connectionCard != null && connectionCard.isCollapsed()) {
            connectionCard.setCollapsed(false);
        }

        // Clear Switcher Combos
        ignoreSwitchEvents = true;
        dbSwitchCombo.removeAllItems();
        schemaSwitchCombo.removeAllItems();
        ignoreSwitchEvents = false;

        // Clear metadata tree & cache
        allTablesList.clear();
        allViewsList.clear();
        allFuncsList.clear();
        tableColumnsCache.clear();
        treeRoot = new DefaultMutableTreeNode("未连接");
        treeModel.setRoot(treeRoot);
        
        visualTableCombo.removeAllItems();
        
        resultTable.setModel(new DefaultTableModel());
        resultStatusLabel.setText("连接断开。");
    }

    private void loadDatabaseNames() {
        if (!isConnected || connection == null) return;
        String dbType = (String) dbTypeCombo.getSelectedItem();
        String urlDb = databaseField.getText().trim();
        final DatabaseMetadataService service = metadataService;
        final long gen = connectGeneration.get();
        if (service == null) return;
        new SwingWorker<List<String>, Void>() {
            private String activeDb;

            @Override
            protected List<String> doInBackground() throws Exception {
                List<String> dbs = service.listDatabases(dbType, urlDb);
                activeDb = service.activeCatalog();
                return dbs;
            }

            @Override
            protected void done() {
                if (closed || !isConnected || gen != connectGeneration.get()) return;
                try {
                    List<String> dbs = get();
                    ignoreSwitchEvents = true;
                    dbSwitchCombo.removeAllItems();
                    for (String db : dbs) {
                        dbSwitchCombo.addItem(db);
                    }

                    if (activeDb != null && !activeDb.isEmpty()) {
                        dbSwitchCombo.setSelectedItem(activeDb);
                    }
                    ignoreSwitchEvents = false;

                    // Load schemas next
                    loadSchemaNames();
                } catch (Exception ex) {
                    consoleLog("加载数据库切换列表失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    private void loadSchemaNames() {
        if (!isConnected || connection == null) return;
        final DatabaseMetadataService service = metadataService;
        final long gen = connectGeneration.get();
        if (service == null) return;
        new SwingWorker<List<String>, Void>() {
            private String activeSchema;

            @Override
            protected List<String> doInBackground() throws Exception {
                List<String> schemas = service.listSchemas();
                activeSchema = service.activeSchema();
                return schemas;
            }

            @Override
            protected void done() {
                if (closed || !isConnected || gen != connectGeneration.get()) return;
                try {
                    List<String> schemas = get();
                    ignoreSwitchEvents = true;
                    schemaSwitchCombo.removeAllItems();
                    for (String s : schemas) {
                        schemaSwitchCombo.addItem(s);
                    }

                    // Try auto selecting active schema
                    if (activeSchema != null && !activeSchema.isEmpty()) {
                        schemaSwitchCombo.setSelectedItem(activeSchema);
                    } else {
                        // Fallbacks
                        String dbType = (String) dbTypeCombo.getSelectedItem();
                        if ("PostgreSQL".equals(dbType) && schemas.contains("public")) {
                            schemaSwitchCombo.setSelectedItem("public");
                        } else if ("Oracle".equals(dbType) && !userField.getText().trim().isEmpty()) {
                            String oracleUser = userField.getText().trim().toUpperCase();
                            if (schemas.contains(oracleUser)) {
                                schemaSwitchCombo.setSelectedItem(oracleUser);
                            }
                        }
                    }
                    ignoreSwitchEvents = false;

                    // Finally load tree
                    loadMetadataTree();
                } catch (Exception ex) {
                    consoleLog("加载模式/Schema切换列表失败: " + ex.getMessage());
                }
            }
        }.execute();
    }

    private void switchDatabase(String dbName) {
        if (sqlWorker != null) return;
        if (!isConnected || connection == null) return;
        String dbType = (String) dbTypeCombo.getSelectedItem();

        consoleLog("正在切换当前数据库为: " + dbName);
        new SwingWorker<Void, Void>() {
            private String err = null;
            @Override
            protected Void doInBackground() throws Exception {
                if ("PostgreSQL".equals(dbType)) {
                    // PostgreSQL does not support switching catalogs inside session; must reconnect!
                    String shownUrl = urlField.getText().trim();
                    String currentUrl = activeUrl != null ? activeUrl : shownUrl;
                    String newUrl = currentUrl.replaceAll("(?i)(postgresql://[^/]+/)([^?#/]+)", "$1" + dbName);
                    
                    consoleLog("PostgreSQL 需要重新建立物理连接。新 URL: " + newUrl);
                    JdbcConnectionResource oldResource = connectionResource;
                    connectionResource = null;
                    connection = null;
                    if (oldResource != null) oldResource.close();

                    String user = userField.getText().trim();
                    String pwd = new String(passField.getPassword());
                    String driverClass = driverClassField.getText().trim();
                    String jarPath = jarPathField.getText().trim();
                    connectionResource = createConnection(newUrl, user, pwd, driverClass, jarPath);
                    connection = connectionResource.connection();
                    
                    activeUrl = newUrl;
                    String display = JdbcUrlSecrets.hasPlaceholders(shownUrl)
                            ? JdbcUrlSecrets.split(newUrl).maskedUrl() : newUrl;
                    SwingUtilities.invokeLater(() -> urlField.setText(display));
                } else {
                    // 其余类型（MySQL、Oracle、自定义驱动）在同一连接上切换 catalog
                    connection.setCatalog(dbName);
                }
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    consoleLog("数据库切换成功！");
                    loadSchemaNames();
                } catch (Exception ex) {
                    err = Errors.describeRoot(ex);
                    UIUtils.error(getView(), "切换数据库失败:\n" + err);
                    consoleLog("切换数据库失败：" + err);
                }
            }
        }.execute();
    }

    private void switchSchema(String schemaName) {
        if (sqlWorker != null) return;
        if (!isConnected || connection == null) return;
        String dbType = (String) dbTypeCombo.getSelectedItem();
        consoleLog("正在切换当前模式为: " + schemaName);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                metadataService.switchSchema(dbType, schemaName);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    consoleLog("模式切换成功！");
                    loadMetadataTree();
                } catch (Exception ex) {
                    consoleLog("切换模式警告（已继续刷新树）：" + Errors.describeRoot(ex));
                    loadMetadataTree();
                }
            }
        }.execute();
    }

    private void loadMetadataTree() {
        if (!isConnected || connection == null) return;
        
        String selectedDb = (String) dbSwitchCombo.getSelectedItem();
        String selectedSchema = (String) schemaSwitchCombo.getSelectedItem();

        String rootName = (selectedDb != null ? selectedDb : "") + 
                         (selectedSchema != null ? " / " + selectedSchema : "");
        if (rootName.isEmpty()) rootName = "Database";

        treeRoot = new DefaultMutableTreeNode(rootName);
        treeModel.setRoot(treeRoot);
        
        DefaultMutableTreeNode tablesNode = new DefaultMutableTreeNode("表 (Tables)");
        DefaultMutableTreeNode viewsNode = new DefaultMutableTreeNode("视图 (Views)");
        DefaultMutableTreeNode funcsNode = new DefaultMutableTreeNode("函数/过程 (Functions)");
        
        treeRoot.add(tablesNode);
        treeRoot.add(viewsNode);
        treeRoot.add(funcsNode);

        consoleLog("正在加载元数据列表...");
        new SwingWorker<DatabaseObjects, Void>() {
            @Override
            protected DatabaseObjects doInBackground() throws Exception {
                return metadataService.loadObjects(selectedDb, selectedSchema);
            }

            @Override
            protected void done() {
                try {
                    DatabaseObjects objects = get();
                    List<String> tables = objects.tables();
                    List<String> views = objects.views();
                    List<String> funcs = objects.functions();

                    for (String t : tables) {
                        tablesNode.add(new MetadataNode(t, MetadataType.TABLE));
                    }
                    for (String v : views) {
                        viewsNode.add(new MetadataNode(v, MetadataType.VIEW));
                    }
                    for (String f : funcs) {
                        funcsNode.add(new MetadataNode(f, MetadataType.FUNCTION));
                    }

                    treeModel.reload();
                    metadataTree.expandPath(new TreePath(tablesNode.getPath()));
                    metadataTree.expandPath(new TreePath(viewsNode.getPath()));

                    allTablesList.clear();
                    allTablesList.addAll(tables);
                    allViewsList.clear();
                    allViewsList.addAll(views);
                    allFuncsList.clear();
                    allFuncsList.addAll(funcs);

                    // Sync Visual Query table dropdown
                    visualTableCombo.removeAllItems();
                    for (String table : tables) {
                        visualTableCombo.addItem(table);
                    }

                    // 列元数据改为单击选表时按需懒拉取，避免千表生产库连接时发起全库扫描风暴
                    tableColumnsCache.clear();

                    consoleLog("元数据加载成功，表共计 " + tables.size() + " 个，视图 " + views.size() + " 个，函数 " + funcs.size() + " 个。");
                } catch (Exception ex) {
                    consoleLog("加载元数据树失败: " + Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    private void filterMetadataTree() {
        String query = tableSearchField.getText().trim().toLowerCase();
        if (treeRoot == null || treeRoot.getChildCount() < 3) return;

        DefaultMutableTreeNode tablesNode = (DefaultMutableTreeNode) treeRoot.getChildAt(0);
        DefaultMutableTreeNode viewsNode = (DefaultMutableTreeNode) treeRoot.getChildAt(1);
        DefaultMutableTreeNode funcsNode = (DefaultMutableTreeNode) treeRoot.getChildAt(2);

        tablesNode.removeAllChildren();
        viewsNode.removeAllChildren();
        funcsNode.removeAllChildren();

        for (String t : allTablesList) {
            if (query.isEmpty() || t.toLowerCase().contains(query)) {
                tablesNode.add(new MetadataNode(t, MetadataType.TABLE));
            }
        }
        for (String v : allViewsList) {
            if (query.isEmpty() || v.toLowerCase().contains(query)) {
                viewsNode.add(new MetadataNode(v, MetadataType.VIEW));
            }
        }
        for (String f : allFuncsList) {
            if (query.isEmpty() || f.toLowerCase().contains(query)) {
                funcsNode.add(new MetadataNode(f, MetadataType.FUNCTION));
            }
        }

        treeModel.reload();
        metadataTree.expandPath(new TreePath(tablesNode.getPath()));
        metadataTree.expandPath(new TreePath(viewsNode.getPath()));
    }

    // --- Autocomplete Implementation ---
    private void initAutocomplete() {
        suggestionListModel = new DefaultListModel<>();
        suggestionList = new JList<>(suggestionListModel);
        suggestionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        suggestionList.setBackground(UIManager.getColor("List.background"));
        suggestionList.setForeground(UIManager.getColor("List.foreground"));

        suggestionList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    insertSelectedSuggestion();
                }
            }
        });

        sqlEditor.addKeyListener(new java.awt.event.KeyAdapter() {
            @Override
            public void keyPressed(java.awt.event.KeyEvent e) {
                if (suggestionWindow != null && suggestionWindow.isVisible()) {
                    int code = e.getKeyCode();
                    if (code == java.awt.event.KeyEvent.VK_UP) {
                        int index = suggestionList.getSelectedIndex();
                        if (index > 0) {
                            suggestionList.setSelectedIndex(index - 1);
                            suggestionList.ensureIndexIsVisible(index - 1);
                        }
                        e.consume();
                    } else if (code == java.awt.event.KeyEvent.VK_DOWN) {
                        int index = suggestionList.getSelectedIndex();
                        if (index < suggestionListModel.getSize() - 1) {
                            suggestionList.setSelectedIndex(index + 1);
                            suggestionList.ensureIndexIsVisible(index + 1);
                        }
                        e.consume();
                    } else if (code == java.awt.event.KeyEvent.VK_ENTER || code == java.awt.event.KeyEvent.VK_TAB) {
                        insertSelectedSuggestion();
                        e.consume();
                    } else if (code == java.awt.event.KeyEvent.VK_ESCAPE) {
                        suggestionWindow.setVisible(false);
                        e.consume();
                    }
                }
            }
        });

        sqlEditor.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                SwingUtilities.invokeLater(() -> showSuggestionsLater());
            }
            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                SwingUtilities.invokeLater(() -> showSuggestionsLater());
            }
            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {}
        });

        sqlEditor.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                SwingUtilities.invokeLater(() -> {
                    if (suggestionWindow != null && e.getOppositeComponent() != suggestionList) {
                        suggestionWindow.setVisible(false);
                    }
                });
            }
        });
    }

    private void showSuggestionsLater() {
        if (!sqlEditor.isFocusOwner()) {
            if (suggestionWindow != null) {
                suggestionWindow.setVisible(false);
            }
            return;
        }

        int caretPos = sqlEditor.getCaretPosition();
        if (caretPos == 0) {
            if (suggestionWindow != null) {
                suggestionWindow.setVisible(false);
            }
            return;
        }

        try {
            String text = sqlEditor.getText(0, caretPos);
            int start = caretPos - 1;
            while (start >= 0) {
                char ch = text.charAt(start);
                if (Character.isWhitespace(ch) || ch == ',' || ch == '(' || ch == ')' || ch == '.' || ch == ';') {
                    break;
                }
                start--;
            }
            String prefix = text.substring(start + 1).trim();
            if (prefix.isEmpty()) {
                if (suggestionWindow != null) {
                    suggestionWindow.setVisible(false);
                }
                return;
            }

            // --- Context Parser ---
            String textBeforePrefix = text.substring(0, Math.max(0, start + 1)).trim();
            String textBeforePrefixUpper = textBeforePrefix.toUpperCase();

            boolean isTableContext = false;
            boolean isColumnContext = false;

            if (textBeforePrefixUpper.endsWith("FROM") || textBeforePrefixUpper.endsWith("JOIN") 
                || textBeforePrefixUpper.endsWith("INTO") || textBeforePrefixUpper.endsWith("UPDATE")) {
                isTableContext = true;
            } else if (textBeforePrefixUpper.contains("WHERE") || textBeforePrefixUpper.contains(" ON ") 
                       || textBeforePrefixUpper.contains(" SET ") || textBeforePrefixUpper.contains("SELECT")) {
                if (textBeforePrefixUpper.contains("WHERE") || textBeforePrefixUpper.contains(" ON ") || textBeforePrefixUpper.contains(" SET ")) {
                    isColumnContext = true;
                } else if (textBeforePrefixUpper.contains("SELECT") && !textBeforePrefixUpper.contains("FROM")) {
                    isColumnContext = true;
                }
            }

            List<String> candidates = new ArrayList<>();

            if (isTableContext) {
                // Table context: Tables & views only
                for (String tbl : allTablesList) {
                    if (tbl.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(tbl);
                    }
                }
                for (String view : allViewsList) {
                    if (view.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(view);
                    }
                }
            } else if (isColumnContext) {
                // Column context: columns of the active table
                String activeTable = extractTableNameFromSql(text);
                List<String> cols = null;
                if (activeTable != null) {
                    cols = tableColumnsCache.get(activeTable.toLowerCase());
                }
                if (cols == null) {
                    cols = currentTableColumns;
                }
                for (String col : cols) {
                    if (col.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(col);
                    }
                }
            } else {
                // General context
                for (String kw : autocompleteKeywords) {
                    if (kw.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(kw);
                    }
                }
                for (String tbl : allTablesList) {
                    if (tbl.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(tbl);
                    }
                }
                for (String view : allViewsList) {
                    if (view.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(view);
                    }
                }
                for (String fn : allFuncsList) {
                    if (fn.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(fn);
                    }
                }
                for (String col : currentTableColumns) {
                    if (col.toLowerCase().startsWith(prefix.toLowerCase())) {
                        candidates.add(col);
                    }
                }
            }

            if (candidates.isEmpty()) {
                if (suggestionWindow != null) {
                    suggestionWindow.setVisible(false);
                }
                return;
            }

            suggestionListModel.clear();
            for (String c : candidates) {
                suggestionListModel.addElement(c);
            }
            suggestionList.setSelectedIndex(0);

            // Lazy initialization of JWindow
            if (suggestionWindow == null) {
                Window parent = SwingUtilities.getWindowAncestor(sqlEditor);
                suggestionWindow = new JWindow(parent);
                suggestionWindow.setFocusableWindowState(false); // Focus-free window to allow typing
                JScrollPane sp = new JScrollPane(suggestionList);
                sp.setBorder(BorderFactory.createLineBorder(UIManager.getColor("Component.borderColor"), 1));
                suggestionWindow.setContentPane(sp);
                suggestionWindow.setSize(220, 150);
            }

            // Locate editor caret screen coords
            Rectangle caretRect = sqlEditor.modelToView(caretPos);
            if (caretRect != null) {
                Point screenPos = sqlEditor.getLocationOnScreen();
                int x = screenPos.x + caretRect.x;
                int y = screenPos.y + caretRect.y + caretRect.height + 4;
                suggestionWindow.setLocation(x, y);
                suggestionWindow.setVisible(true);
            }
        } catch (Exception ex) {
            if (suggestionWindow != null) {
                suggestionWindow.setVisible(false);
            }
        }
    }

    private String extractTableNameFromSql(String sql) {
        String tbl = SqlTextSupport.extractTableName(sql);
        if (tbl == null && visualTableCombo != null) {
            tbl = (String) visualTableCombo.getSelectedItem();
        }
        return tbl;
    }

    private void insertSelectedSuggestion() {
        String selected = suggestionList.getSelectedValue();
        if (selected == null) return;

        int caretPos = sqlEditor.getCaretPosition();
        try {
            String text = sqlEditor.getText(0, caretPos);
            int start = caretPos - 1;
            while (start >= 0) {
                char ch = text.charAt(start);
                if (Character.isWhitespace(ch) || ch == ',' || ch == '(' || ch == ')' || ch == '.' || ch == ';') {
                    break;
                }
                start--;
            }
            sqlEditor.replaceRange(selected + " ", start + 1, caretPos);
            if (suggestionWindow != null) {
                suggestionWindow.setVisible(false);
            }
        } catch (Exception ex) {
            Errors.ignored("隐藏 SQL 补全提示窗失败，不影响继续编辑", ex);
        }
    }

    // --- Condition Editor Tab ---
    private JComponent buildVisualQueryTab() {
        // 页签内高度很紧张（上面还有卡片标题带和页签条），所以用比 Layouts.page() 更小的
        // 内边距与行距，保证条件卡片在默认分隔比例下仍然完整可见
        JPanel panel = Layouts.box(Tokens.SPACE_SM, Tokens.SPACE_SM);
        panel.setBorder(KitBorders.padding(Tokens.SPACE_SM));

        visualTableCombo = Fields.combo(new String[0], 200);
        visualTableCombo.addActionListener(e -> onVisualTableSelected());
        JButton addCondBtn = Buttons.secondary("+ 新增条件");
        addCondBtn.addActionListener(e -> addVisualConditionRow());

        // 条件列表用铺满型卡片而不是 TitledBorder：卡片自己画背景，
        // 透明滚动区里的条件行才不会露出一块 LAF 控件底色。
        // 目标表与「新增条件」都是这张卡片的操作，一并提到标题右侧——页签里就只剩
        // 「一张卡片 + 一行动作」，上半区高度被压缩时卡片也不会被挤成一条缝。
        visualConditionsContainer = new JPanel();
        visualConditionsContainer.setOpaque(false);
        visualConditionsContainer.setLayout(new BoxLayout(visualConditionsContainer, BoxLayout.Y_AXIS));
        Card condCard = Card.flush("过滤条件 (AND 拼接)");
        condCard.addHeaderAction(Fields.label("目标表"));
        condCard.addHeaderAction(visualTableCombo);
        condCard.addHeaderAction(addCondBtn);
        condCard.setContent(Fields.scrollTransparent(visualConditionsContainer));

        JButton genSqlBtn = Buttons.secondary("生成 SQL");
        JButton execVisualBtn = Buttons.primary("立即查询");
        ActionBar bottomBar = new ActionBar();
        bottomBar.right(genSqlBtn);
        bottomBar.right(execVisualBtn);

        panel.add(condCard, BorderLayout.CENTER);
        panel.add(bottomBar, BorderLayout.SOUTH);

        genSqlBtn.addActionListener(e -> generateVisualSql(true));
        execVisualBtn.addActionListener(e -> executeVisualSql());

        return panel;
    }

    private void onVisualTableSelected() {
        String tableName = (String) visualTableCombo.getSelectedItem();
        if (tableName == null) return;

        visualConditionsContainer.removeAll();
        conditionRowsList.clear();
        visualConditionsContainer.revalidate();
        visualConditionsContainer.repaint();

        String selectedDb = (String) dbSwitchCombo.getSelectedItem();
        String selectedSchema = (String) schemaSwitchCombo.getSelectedItem();
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                return metadataService.columnsOf(selectedDb, selectedSchema, tableName);
            }

            @Override
            protected void done() {
                try {
                    List<String> cols = get();
                    currentVisualColumnsList = cols;
                    currentTableColumns.clear();
                    currentTableColumns.addAll(cols);
                } catch (Exception ex) {
                    Errors.log("加载表字段列表失败", ex);
                }
            }
        }.execute();
    }

    private void addVisualConditionRow() {
        String tableName = (String) visualTableCombo.getSelectedItem();
        if (tableName == null) {
            UIUtils.info(getView(), "请先选择目标表！");
            return;
        }

        ConditionRow row = new ConditionRow(currentVisualColumnsList, r -> {
            visualConditionsContainer.remove(r.panel);
            conditionRowsList.remove(r);
            visualConditionsContainer.revalidate();
            visualConditionsContainer.repaint();
        });
        conditionRowsList.add(row);
        visualConditionsContainer.add(row.panel);
        visualConditionsContainer.revalidate();
        visualConditionsContainer.repaint();
    }

    private void populateVisualConditionColumns(List<String> cols) {
        currentVisualColumnsList = cols;
        for (ConditionRow r : conditionRowsList) {
            r.updateColumns(cols);
        }
    }

    private void updateConditionEditorColumns(String tableName) {
        if (!isConnected || connection == null || tableName == null) return;
        String selectedDb = (String) dbSwitchCombo.getSelectedItem();
        String selectedSchema = (String) schemaSwitchCombo.getSelectedItem();
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                return metadataService.columnsOf(selectedDb, selectedSchema, tableName);
            }

            @Override
            protected void done() {
                try {
                    List<String> cols = get();
                    tableColumnsCache.put(tableName.toLowerCase(Locale.ROOT), cols);
                    currentTableColumns.clear();
                    currentTableColumns.addAll(cols);

                    if (visualTableCombo.getSelectedItem() != null && visualTableCombo.getSelectedItem().equals(tableName)) {
                        populateVisualConditionColumns(cols);
                    } else {
                        visualTableCombo.setSelectedItem(tableName);
                    }
                } catch (Exception ex) {
                    Errors.log("切换可视化视图的目标表失败", ex);
                }
            }
        }.execute();
    }

    private String generateVisualSql(boolean switchToEditor) {
        String tableName = (String) visualTableCombo.getSelectedItem();
        if (tableName == null || tableName.isEmpty()) {
            UIUtils.info(getView(), "请先选择数据表！");
            return "";
        }

        List<SelectQueryBuilder.Condition> conditions = new ArrayList<>();
        for (ConditionRow row : conditionRowsList) {
            conditions.add(new SelectQueryBuilder.Condition(
                    (String) row.colCombo.getSelectedItem(),
                    (String) row.opCombo.getSelectedItem(),
                    row.valField.getText()));
        }
        boolean oracle = "Oracle".equals(dbTypeCombo.getSelectedItem());
        String sql = SelectQueryBuilder.build(tableName, conditions, oracle, VISUAL_QUERY_LIMIT);
        if (switchToEditor) {
            sqlEditor.setText(sql);
            editorTabbedPane.setSelectedIndex(0);
        }
        return sql;
    }

    private void executeVisualSql() {
        String sql = generateVisualSql(false);
        if (sql == null || sql.isEmpty()) return;

        sqlEditor.setText(sql);
        executeSql();
    }

    // --- Core Operations ---
    private void executeSql() {
        if (closed || sqlWorker != null) return;
        if (!isConnected || connection == null) {
            if (statusStrip != null) statusStrip.warn(I18n.get("data.kit.disconnected"));
            return;
        }
        String selectedSql = sqlEditor.getSelectedText();
        String sql = (selectedSql != null && !selectedSql.isBlank())
                ? selectedSql.trim()
                : sqlEditor.getText().trim();
        if (sql.isEmpty()) return;

        runBtn.setEnabled(false);
        dbSwitchCombo.setEnabled(false);
        schemaSwitchCombo.setEnabled(false);
        cancelSqlBtn.setEnabled(true);
        lastQueryResult = null;
        resultStatusLabel.setText("正在执行中...");
        resultTable.setModel(new DefaultTableModel());
        consoleLog("执行 SQL: " + sql);

        Connection queryConnection = connection;
        SqlExecutionService.Cancellation cancellation = new SqlExecutionService.Cancellation();
        sqlCancellation = cancellation;
        sqlWorker = new SwingWorker<>() {
            @Override
            protected QueryResult doInBackground() throws Exception {
                return sqlExecutionService.execute(queryConnection, sql, cancellation);
            }

            @Override
            protected void done() {
                sqlWorker = null;
                sqlCancellation = null;
                if (closed) return;
                runBtn.setEnabled(true);
                cancelSqlBtn.setEnabled(false);
                dbSwitchCombo.setEnabled(isConnected);
                schemaSwitchCombo.setEnabled(isConnected);
                if (connection != queryConnection || !isConnected) return;
                try {
                    QueryResult res = get();
                    if (cancellation.isRequested()) {
                        resultStatusLabel.setText(I18n.get("data.query.cancelled"));
                        return;
                    }
                    lastQueryResult = res;
                    String statusText = "执行成功，耗时: " + res.getDurationMillis() + " ms. ";
                    if (res.isUpdate()) {
                        statusText += "影响行数: " + res.getUpdateCount();
                        resultStatusLabel.setText("影响行数: " + res.getUpdateCount()
                                + " | 耗时: " + res.getDurationMillis() + " ms");
                        rightTabbedPane.setSelectedIndex(1);
                    } else {
                        statusText += "返回记录数: " + res.getRows().size();
                        if (res.getWarning() != null) {
                            statusText += " (" + res.getWarning() + ")";
                        }
                        DefaultTableModel model = new DefaultTableModel(
                                toTableRows(res), res.getColumnNames().toArray()) {
                            @Override
                            public boolean isCellEditable(int row, int column) {
                                return false;
                            }
                        };
                        resultTable.setModel(model);
                        String sText = "返回行数: " + res.getRows().size()
                                + " | 耗时: " + res.getDurationMillis() + " ms";
                        if (res.getWarning() != null) {
                            sText += " [" + res.getWarning() + "]";
                        }
                        resultStatusLabel.setText(sText);
                        rightTabbedPane.setSelectedIndex(0);
                    }
                    consoleLog(statusText);
                } catch (Exception ex) {
                    if (ex instanceof java.util.concurrent.CancellationException
                            || ex.getCause() instanceof java.util.concurrent.CancellationException) {
                        resultStatusLabel.setText(I18n.get("data.query.cancelled"));
                        return;
                    }
                    String err = Errors.describeRoot(ex);
                    consoleLog("SQL 执行错误: " + err);
                    resultStatusLabel.setText("执行出错，请查看日志。");
                    rightTabbedPane.setSelectedIndex(1);
                }
            }
        };
        sqlWorker.execute();
    }

    private void cancelSqlExecution() {
        SqlExecutionService.Cancellation cancellation = sqlCancellation;
        if (cancellation == null) return;
        cancellation.request();
        cancellationExecutor().submit(() -> {
            try { cancellation.cancelStatement(); }
            catch (Exception error) { Errors.ignored("JDBC cancellation failed", error); }
        });
    }

    @Override
    public void receivePayload(String payload, String sourceToolId) {
        if (sqlEditor == null || payload == null || payload.isBlank()) {
            return;
        }
        sqlEditor.setText(payload);
        sqlEditor.setCaretPosition(0);
        if (editorTabbedPane != null) {
            editorTabbedPane.setSelectedIndex(0);
        }
        if (statusStrip != null) {
            statusStrip.info(I18n.get("data.kit.sentOk"));
        }
    }

    /**
     * Releases the JDBC connection and temporary SSH forwarding without
     * touching lazy Swing controls. The desktop shell calls this at shutdown.
     */
    @Override
    public void closeResources() {
        if (!closeStarted.compareAndSet(false, true)) return;
        closed = true;
        connectGeneration.incrementAndGet();
        SshConfigStore.getInstance().removeChangeListener(sshChanges);
        cancelSqlExecution();
        ExecutorService cancelExec = cancellationExecutor;
        if (cancelExec != null) cancelExec.shutdown();
        ExecutorService metaExec = metadataExecutor;
        if (metaExec != null) DaemonThreads.shutdownQuietly(metaExec);
        activeUrl = null;
        secretManager.removeListener(urlVaultListener);
        JdbcConnectionResource resource = connectionResource;
        connectionResource = null;
        connection = null;
        metadataService = null;
        if (resource != null) resource.close();
        releaseSshBridge();
        if (suggestionWindow != null) {
            SwingUtilities.invokeLater(() -> {
                if (suggestionWindow != null) {
                    suggestionWindow.dispose();
                }
            });
        }
    }

    private static Object[][] toTableRows(QueryResult result) {
        Object[][] rows = new Object[result.getRows().size()][];
        for (int index = 0; index < rows.length; index++) {
            rows[index] = result.getRows().get(index).toArray();
        }
        return rows;
    }

    private void saveProfile() {
        // URL 仍是占位符（保险库锁着）时先还原：否则保存会用空值覆盖保险库里的 URL 密码
        withResolvedUrl(this::saveProfileWith);
    }

    private void saveProfileWith(String resolvedUrl) {
        String name = UIUtils.input(getView(), "请输入要保存的配置名称:", "");
        if (name == null || name.trim().isEmpty()) return;
        name = name.trim();

        DatabaseProfile p = new DatabaseProfile(
                name,
                (String) dbTypeCombo.getSelectedItem(),
                hostField.getText().trim(),
                portField.getText().trim(),
                databaseField.getText().trim(),
                userField.getText().trim(),
                new String(passField.getPassword()),
                driverClassField.getText().trim(),
                resolvedUrl,
                jarPathField.getText().trim()
        );
        p.useSsh = useSshCheck != null && useSshCheck.isSelected();
        SshConnectionConfig selectedSsh = sshCombo == null ? null : (SshConnectionConfig) sshCombo.getSelectedItem();
        p.sshServerId = selectedSsh != null ? selectedSsh.getId() : null;
        final String savedName = name;
        // 密码交给保险库（锁定时会询问解锁或不保存密码），偏好里只留 secretStored 标记。
        secretUi.save(savedName, p, outcome -> {
            refreshProfilesCombo(savedName);
            if (statusStrip != null) statusStrip.success(I18n.get("data.kit.savedOk") + ": " + savedName);
        });
    }

    private void deleteProfile() {
        String name = (String) profileCombo.getSelectedItem();
        if (name == null) return;
        boolean opt = UIUtils.confirm(getView(), "确定要删除配置 '" + name + "' 吗？", "确认删除");
        if (opt) {
            try {
                secretManager.delete(name);
            } catch (Exception ex) {
                Errors.log("保存数据库连接配置失败", ex);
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
            Errors.log("加载数据库连接配置失败", ex);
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
        // 必须在恢复事件之后再应用，否则 onProfileSelected 直接返回，首个配置从未被自动填入。
        if (applyFirst) {
            onProfileSelected();
        }
    }

    private void onProfileSelected() {
        if (ignoreProfileEvents) return;
        String name = (String) profileCombo.getSelectedItem();
        if (name == null) return;
        DatabaseProfile p = profiles.get(name);
        if (p == null) return;

        ignoreProfileEvents = true;
        ignoreUrlUpdate = true;
        try {
            dbTypeCombo.setSelectedItem(p.dbType);
            hostField.setText(p.host);
            portField.setText(p.port);
            databaseField.setText(p.database);
            userField.setText(p.username);
            secretUi.fill(passField, p, "password");
            driverClassField.setText(p.driverClass);
            fillUrl(p);
            jarPathField.setText(p.jarPath);

            String type = p.dbType;
            boolean isCustom = "Custom".equals(type);
            driverClassField.setEditable(isCustom);
            jarPathField.setEnabled(isCustom);
            browseJarBtn.setEnabled(isCustom);
            if (customDriverPanel != null) {
                customDriverPanel.setVisible(isCustom);
                if (connectionCard != null) connectionCard.revalidate();
            }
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
        } finally {
            ignoreProfileEvents = false;
            ignoreUrlUpdate = false;
        }
    }

    // Tree Node Types
    private enum MetadataType {
        TABLE, VIEW, FUNCTION
    }

    // Custom Node class for database metadata JTree
    private static class MetadataNode extends DefaultMutableTreeNode {
        private final String name;
        private final MetadataType type;

        public MetadataNode(String name, MetadataType type) {
            super(name);
            this.name = name;
            this.type = type;
        }

        public String getName() {
            return name;
        }

        public MetadataType getType() {
            return type;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    // Custom Cell Renderer to represent Tables, Views, Functions distinctively
    private static class MetadataTreeCellRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean sel, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);
            if (value instanceof MetadataNode) {
                MetadataNode node = (MetadataNode) value;
                setText(node.getName()); // Clean name display (no type prefixes)
                if (node.getType() == MetadataType.TABLE) {
                    setFont(getFont().deriveFont(Font.BOLD));
                    if (!sel) setForeground(UIManager.getColor("Component.accentColor"));
                } else if (node.getType() == MetadataType.VIEW) {
                    setFont(getFont().deriveFont(Font.PLAIN));
                    if (!sel) setForeground(UIManager.getColor("Label.foreground"));
                } else if (node.getType() == MetadataType.FUNCTION) {
                    setFont(getFont().deriveFont(Font.ITALIC));
                    if (!sel) setForeground(UIManager.getColor("Label.disabledForeground"));
                }
            } else {
                setFont(getFont().deriveFont(Font.BOLD));
            }
            return this;
        }
    }

    // Visual Condition Row representation
    private static class ConditionRow {
        public JPanel panel;
        public JComboBox<String> colCombo;
        public JComboBox<String> opCombo;
        public JTextField valField;

        public ConditionRow(List<String> cols, java.util.function.Consumer<ConditionRow> onDelete) {
            colCombo = Fields.combo(new String[0], 150);
            updateColumns(cols);

            opCombo = Fields.combo(SelectQueryBuilder.OPERATORS.toArray(new String[0]), 120);

            valField = Fields.text("");

            JButton delBtn = Buttons.danger("删除");
            delBtn.addActionListener(e -> onDelete.accept(this));

            opCombo.addActionListener(e -> {
                String op = (String) opCombo.getSelectedItem();
                boolean needsVal = !"IS NULL".equals(op) && !"IS NOT NULL".equals(op);
                valField.setEnabled(needsVal);
                if (!needsVal) {
                    valField.setText("");
                }
            });

            // ActionBar 会把下拉框卡在固定宽度、只让取值输入框吃掉多余空间，
            // 并把自身最大高度收到一行，堆进 BoxLayout 才不会被拉高
            ActionBar bar = new ActionBar();
            bar.left(colCombo);
            bar.left(opCombo);
            bar.left(valField);
            bar.right(delBtn);
            bar.setBorder(KitBorders.padding(
                    Tokens.SPACE_XS, Tokens.SPACE_SM, Tokens.SPACE_XS, Tokens.SPACE_SM));
            panel = bar;
        }

        public void updateColumns(List<String> cols) {
            colCombo.removeAllItems();
            for (String col : cols) {
                colCombo.addItem(col);
            }
        }
    }

}
