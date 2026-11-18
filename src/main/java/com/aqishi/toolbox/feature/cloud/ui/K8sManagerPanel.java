package com.aqishi.toolbox.feature.cloud.ui;

import com.aqishi.toolbox.catalog.LazyToolPanel;
import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;

import com.aqishi.toolbox.feature.cloud.application.KubernetesService;
import com.aqishi.toolbox.feature.cloud.application.KubernetesServiceFactory;
import com.aqishi.toolbox.feature.cloud.application.KubernetesResourceApplyService;
import com.aqishi.toolbox.feature.cloud.domain.KubernetesManifestText;
import com.aqishi.toolbox.feature.cloud.domain.KubernetesResourceRows;
import com.aqishi.toolbox.domain.KubernetesProfile;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.kubernetes.KubeconfigParser;
import com.aqishi.toolbox.infra.kubernetes.KubernetesTls;
import com.aqishi.toolbox.infra.kubernetes.KubeconfigStore;
import com.aqishi.toolbox.infra.kubernetes.KubernetesEndpoint;
import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.infra.secrets.ProfileSecretManager;
import com.aqishi.toolbox.infra.secrets.SecretStore;
import com.aqishi.toolbox.ui.MainFrame;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.secrets.ProfileSecretUi;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.UIUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.List;
import com.jediterm.terminal.TtyConnector;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;
import java.io.PipedReader;
import java.io.PipedWriter;
import java.io.IOException;

/**
 * Kubernetes 服务器集群管理工具：
 * 支持多集群配置管理、Kubeconfig导入、命名空间切换，
 * 以及 Pods, Deployments, Services, ConfigMaps, Nodes 的列表展示、查看 YAML、查看日志、修改副本数、删除资源等。
 */
public class K8sManagerPanel extends ToolPanel implements ManagedResourceOwner, K8sClusterContext {
    private final List<K8sPortForwardDialog> portForwardDialogs = new ArrayList<>();

    private JComboBox<String> profileCombo;
    private JButton saveProfileBtn;
    private JButton delProfileBtn;
    private JButton importKubeconfigBtn;

    private JTextField serverField;
    private JPasswordField tokenField;
    private JCheckBox skipTlsCheck;
    private JCheckBox useSshCheck;
    private JComboBox<SshConnectionConfig> sshCombo;
    private JTextField tlsServerNameField;
    private volatile KubernetesEndpoint activeEndpoint;
    private volatile boolean resourcesClosed;
    private boolean connecting;
    private final Runnable sshChanges = this::refreshSshConfigs;
    private JButton pickCaCertBtn;
    private JLabel caCertStatusLabel;
    private JButton connBtn;

    private JComboBox<String> nsCombo;
    private JButton refreshNsBtn;
    private JButton applyYamlBtn;
    private JTextField searchField;

    private javax.swing.table.TableRowSorter<DefaultTableModel> podSorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> deploySorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> statefulSetSorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> daemonSetSorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> cronJobSorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> svcSorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> cmSorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> secretSorter;
    private javax.swing.table.TableRowSorter<DefaultTableModel> nodeSorter;

    private JTabbedPane resourceTabs;

    // 每个资源页签的操作按钮：在 buildResourceTabs() 里创建，再交给 initActions() 挂监听
    private JButton refreshPodBtn, yamlPodBtn, logPodBtn, execPodBtn, eventsPodBtn;
    private JButton downloadPodFileBtn, uploadPodFileBtn, delPodBtn;
    private JButton refreshDeployBtn, yamlDeployBtn, scaleDeployBtn, restartDeployBtn, delDeployBtn;
    private JButton refreshStatefulSetBtn, yamlStatefulSetBtn, scaleStatefulSetBtn, restartStatefulSetBtn, delStatefulSetBtn;
    private JButton refreshDaemonSetBtn, yamlDaemonSetBtn, restartDaemonSetBtn, delDaemonSetBtn;
    private JButton refreshCronJobBtn, yamlCronJobBtn, delCronJobBtn;
    private JButton refreshSvcBtn, yamlSvcBtn, delSvcBtn;
    private JButton refreshCmBtn, yamlCmBtn, delCmBtn;
    private JButton refreshSecretBtn, yamlSecretBtn, delSecretBtn;
    private JButton refreshNodeBtn, yamlNodeBtn;
    
    // Tables and Models
    private JTable podTable;
    private DefaultTableModel podModel;
    private JTable deployTable;
    private DefaultTableModel deployModel;
    private JTable statefulSetTable;
    private DefaultTableModel statefulSetModel;
    private JTable daemonSetTable;
    private DefaultTableModel daemonSetModel;
    private JTable cronJobTable;
    private DefaultTableModel cronJobModel;
    private JTable svcTable;
    private DefaultTableModel svcModel;
    private JTable cmTable;
    private DefaultTableModel cmModel;
    private JTable secretTable;
    private DefaultTableModel secretModel;
    private JTable nodeTable;
    private DefaultTableModel nodeModel;

    // State
    private Card connectionCard;
    private Badges.BadgeLabel connStatusBadge;
    private StatusStrip statusStrip;
    private volatile boolean isConnected = false;
    private String activeServerUrl = "";
    private String activeToken = "";
    private boolean activeSkipTls = false;
    private String activeClientCert = null;
    private String activeClientKey = null;
    private String activeCaCert = null;
    // 以下连接状态在后台任务里读、在其他后台任务或界面线程里写，必须 volatile 才能保证可见性。
    private volatile javax.net.ssl.SSLSocketFactory activeSocketFactory = null;
    private volatile javax.net.ssl.HostnameVerifier activeHostnameVerifier = null;
    private volatile KubernetesService kubernetesService;
    private final KubernetesServiceFactory kubernetesServiceFactory;
    private final KubernetesResourceApplyService resourceApplyService = new KubernetesResourceApplyService();
    /** Pod 文件传输的在途资源登记表：应用关闭时统一取消，见 closeResources()。 */
    private final TransferRegistry transfers = new TransferRegistry();
    private final KubeconfigStore profileStore = new KubeconfigStore(
            java.util.prefs.Preferences.userNodeForPackage(K8sManagerPanel.class));
    /** Owns the live profile map; bearer tokens and client keys live in the vault. */
    private final ProfileSecretManager<KubernetesProfile> secretManager;
    private final ProfileSecretUi<KubernetesProfile> secretUi;
    private final Map<String, KubernetesProfile> profiles;
    /** True while {@link #activeClientKey} came from the vault and must go when it locks. */
    private boolean clientKeyFromVault;
    private final KubeconfigParser kubeconfigParser = new KubeconfigParser();
    private final ObjectMapper mapper = Json.mapper();
    private boolean ignoreProfileEvents = false;

    public K8sManagerPanel() {
        this(KubernetesServiceFactory.standard());
    }

    public K8sManagerPanel(KubernetesServiceFactory kubernetesServiceFactory) {
        this(kubernetesServiceFactory, SecretStore.disabled());
    }

    /** @param secrets vault-backed store for tokens and client keys; {@link SecretStore#disabled()} keeps none */
    public K8sManagerPanel(KubernetesServiceFactory kubernetesServiceFactory, SecretStore secrets) {
        super(ToolCatalog.K8S_MANAGER);
        this.kubernetesServiceFactory = java.util.Objects.requireNonNull(
                kubernetesServiceFactory, "kubernetesServiceFactory");
        secretManager = new ProfileSecretManager<>(KubeconfigStore.SECRET_NAMESPACE,
                profileStore, secrets, SwingUtilities::invokeLater);
        profiles = secretManager.profiles();
        secretUi = new ProfileSecretUi<>(secretManager, this::getView);
        secretManager.addListener(new ProfileSecretManager.Listener() {
            @Override
            public void onSecretsLocked() {
                // The live connection keeps its socket factory; only the cached key goes.
                if (clientKeyFromVault) {
                    activeClientKey = null;
                    clientKeyFromVault = false;
                }
            }

            @Override
            public void onSecretsUnlocked() {
                KubernetesProfile selected = selectedProfile();
                if (selected != null && activeClientKey == null) applyClientKey(selected);
            }
        });
    }

    private KubernetesProfile selectedProfile() {
        Object name = profileCombo == null ? null : profileCombo.getSelectedItem();
        return name == null ? null : profiles.get(name.toString());
    }

    /** Client key of {@code p} as known right now (vault, legacy plaintext or none). */
    private void applyClientKey(KubernetesProfile p) {
        String key = secretManager.knownSecrets(p).get("clientKeyData");
        activeClientKey = key;
        clientKeyFromVault = key != null && !p.plaintextPending;
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        root.add(buildConnectionCard(), BorderLayout.NORTH);
        root.add(buildResourceCard(), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        // Actions registration
        initActions(refreshPodBtn, yamlPodBtn, logPodBtn, delPodBtn, execPodBtn,
                refreshDeployBtn, yamlDeployBtn, scaleDeployBtn, delDeployBtn,
                refreshStatefulSetBtn, yamlStatefulSetBtn, scaleStatefulSetBtn, delStatefulSetBtn,
                refreshDaemonSetBtn, yamlDaemonSetBtn, delDaemonSetBtn,
                refreshCronJobBtn, yamlCronJobBtn, delCronJobBtn,
                refreshSvcBtn, yamlSvcBtn, delSvcBtn,
                refreshCmBtn, yamlCmBtn, delCmBtn,
                refreshSecretBtn, yamlSecretBtn, delSecretBtn,
                refreshNodeBtn, yamlNodeBtn,
                downloadPodFileBtn, uploadPodFileBtn);

        toggleState(false);
        loadProfilesFromPrefs();

        secretUi.bind(tokenField, this::selectedProfile, "token");
        return secretUi.wrap(root);
    }

    @Override
    public void receivePayload(String payload, String sourceToolId) {
        if (payload == null || payload.isBlank()) {
            return;
        }
        if (!isConnected && statusStrip != null) {
            statusStrip.warn(I18n.get("k8s.forward.connectFirst"));
        }
        showApplyYamlDialog(payload);
    }

    /**
     * 集群连接卡片：配置档案一行，API Server 与 Token 分两列，安全设置独占一行。
     *
     * <p>「连接集群 / 断开连接」是这张卡片唯一的主操作，放在标题右侧，
     * 表单下面就不会再多出一整行只有一个按钮的空行。</p>
     */
    private Card buildConnectionCard() {
        profileCombo = Fields.combo(new String[0], 180);
        saveProfileBtn = Buttons.secondary("保存配置");
        delProfileBtn = Buttons.danger("删除配置");
        importKubeconfigBtn = Buttons.secondary("导入 Kubeconfig");
        ActionBar profileActions = new ActionBar();
        profileActions.left(saveProfileBtn);
        profileActions.left(delProfileBtn);
        profileActions.left(importKubeconfigBtn);

        serverField = Fields.text("https://127.0.0.1:6443");
        tokenField = Fields.password();
        useSshCheck = Fields.check(I18n.get("k8s.ssh.enable"), false);
        sshCombo = Fields.combo(new SshConnectionConfig[0]);
        tlsServerNameField = Fields.text("");
        useSshCheck.addActionListener(e -> sshCombo.setEnabled(useSshCheck.isSelected() && !isConnected && !connecting));
        SshConfigStore.getInstance().addChangeListener(sshChanges);
        refreshSshConfigs();
        skipTlsCheck = Fields.check("跳过 TLS 证书验证 (不推荐，仅限内网自签集群)", false);
        pickCaCertBtn = Buttons.secondary("选择 CA 证书");
        caCertStatusLabel = new JLabel("未设置，使用系统信任库");
        caCertStatusLabel.setFont(caCertStatusLabel.getFont().deriveFont(11f));
        pickCaCertBtn.addActionListener(e -> chooseCertificateAuthority());

        // 地址与凭据都是等长输入框，并成两列后卡片少占一行高度
        FormGrid endpoint = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        endpoint.row("API Server", serverField);

        FormGrid credential = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        credential.row("Token", tokenField);

        FormGrid form = new FormGrid(Tokens.SPACE_MD, Tokens.SPACE_XS);
        form.rowCompact("集群配置", profileCombo, profileActions);
        form.fullRow(Layouts.columns(Tokens.SPACE_XL, endpoint, credential));
        form.row("集群 CA 证书", Layouts.columns(Tokens.SPACE_SM, pickCaCertBtn, caCertStatusLabel));
        form.row("安全设置", skipTlsCheck);
        form.row(I18n.get("k8s.ssh.label"), Layouts.columns(Tokens.SPACE_SM, useSshCheck, sshCombo));
        form.row(I18n.get("k8s.ssh.tlsName"), tlsServerNameField);
        form.fullRow(Fields.note(I18n.get("k8s.ssh.hint")));

        connStatusBadge = Badges.neutral(I18n.get("cloud.kit.disconnected"));
        connBtn = Buttons.primary("连接集群");

        connectionCard = Card.titled("Kubernetes 集群配置").setCollapsible(true);
        connectionCard.setContent(form);
        connectionCard.addHeaderStatus(connStatusBadge);
        connectionCard.addHeaderAction(connBtn);
        return connectionCard;
    }

    /**
     * Lets the caller pin the cluster's CA instead of disabling verification.
     * The certificate is read once and kept in memory for the session.
     */
    private void chooseCertificateAuthority() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择集群 CA 证书 (PEM/CRT)");
        if (chooser.showOpenDialog(getView()) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        try {
            String pem = new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (pem.trim().isEmpty()) {
                UIUtils.error(getView(), "所选文件为空。");
                return;
            }
            // Fail fast on a malformed file rather than at connect time.
            KubernetesTls.socketFactory(false, pem, null, null);
            activeCaCert = pem;
            caCertStatusLabel.setText(file.getName());
            caCertStatusLabel.setToolTipText(file.getAbsolutePath());
            skipTlsCheck.setSelected(false);
        } catch (Exception ex) {
            UIUtils.error(getView(), "CA 证书解析失败: " + Errors.describeRoot(ex));
        }
    }

    /** Updates the CA caption after a profile import or profile switch. */
    private void refreshCaCertLabel() {
        if (activeCaCert == null || activeCaCert.trim().isEmpty()) {
            caCertStatusLabel.setText("未设置，使用系统信任库");
            caCertStatusLabel.setToolTipText(null);
            return;
        }
        int count = activeCaCert.split("BEGIN CERTIFICATE", -1).length - 1;
        caCertStatusLabel.setText(count > 1 ? ("已加载 " + count + " 张证书") : "已加载 1 张证书");
    }

    /**
     * 资源浏览器卡片：命名空间与过滤条在上，九类资源用左置页签当导航。
     *
     * <p>页签仍是 {@code JTabbedPane}（索引与切换监听是刷新逻辑的入口），
     * 只把标签条挪到左侧，读起来就是一列资源类型导航。</p>
     */
    private Card buildResourceCard() {
        nsCombo = Fields.combo(new String[0], 180);
        refreshNsBtn = Buttons.secondary("刷新空间列表");
        applyYamlBtn = Buttons.primary("发布资源 (Apply YAML)");
        applyYamlBtn.addActionListener(e -> {
            if (!isConnected) {
                statusStrip.warn("请先连接 K8s 集群！");
                return;
            }
            showApplyYamlDialog(null);
        });

        searchField = Fields.text("", "过滤检索当前列表...");
        searchField.putClientProperty("JTextField.showClearButton", true);
        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filter(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filter(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filter(); }
            private void filter() {
                String text = searchField.getText().trim();
                javax.swing.RowFilter<Object, Object> filter = null;
                if (!text.isEmpty()) {
                    // 按字面文本过滤：输入里的 [ ( + 等字符不能当正则解释，否则每次按键都抛异常。
                    filter = javax.swing.RowFilter.regexFilter("(?i)" + java.util.regex.Pattern.quote(text));
                }
                if (podSorter != null) podSorter.setRowFilter(filter);
                if (deploySorter != null) deploySorter.setRowFilter(filter);
                if (statefulSetSorter != null) statefulSetSorter.setRowFilter(filter);
                if (daemonSetSorter != null) daemonSetSorter.setRowFilter(filter);
                if (cronJobSorter != null) cronJobSorter.setRowFilter(filter);
                if (svcSorter != null) svcSorter.setRowFilter(filter);
                if (cmSorter != null) cmSorter.setRowFilter(filter);
                if (secretSorter != null) secretSorter.setRowFilter(filter);
                if (nodeSorter != null) nodeSorter.setRowFilter(filter);
            }
        });

        // 命名空间选择与检索框同属「当前视图范围」，并成一条工具栏；
        // 检索框放 CENTER 吃掉剩余宽度，窄窗口下先被压缩的是它而不是按钮
        JPanel scope = Layouts.box(Tokens.SPACE_SM, 0);
        ActionBar nsGroup = new ActionBar();
        nsGroup.left(Fields.label("命名空间 (Namespace)"));
        nsGroup.left(nsCombo);
        nsGroup.left(refreshNsBtn);
        nsGroup.left(Fields.label("检索 (Filter)"));
        scope.add(nsGroup, BorderLayout.WEST);
        scope.add(searchField, BorderLayout.CENTER);

        JPanel scopeBox = Layouts.box();
        scopeBox.setBorder(KitBorders.padding(
                Tokens.SPACE_MD, Tokens.CARD_PADDING, Tokens.SPACE_MD, Tokens.CARD_PADDING));
        scopeBox.add(scope, BorderLayout.CENTER);

        JPanel head = Layouts.box();
        head.add(scopeBox, BorderLayout.CENTER);
        head.add(new Card.Hairline(), BorderLayout.SOUTH);

        resourceTabs = new JTabbedPane(JTabbedPane.LEFT);
        resourceTabs.setBorder(null);
        buildResourceTabs();

        JPanel body = Layouts.box();
        body.add(head, BorderLayout.NORTH);
        body.add(resourceTabs, BorderLayout.CENTER);

        Card card = Card.flush("集群资源");
        JButton openGenBtn = Buttons.secondary(I18n.get("cloud.kit.openGenerator"));
        openGenBtn.addActionListener(e -> openYamlGenerator());
        JButton forward = Buttons.secondary(I18n.get("k8s.forward.title"));
        forward.addActionListener(e -> showPortForward());
        card.addHeaderAction(openGenBtn);
        card.addHeaderAction(forward);
        card.addHeaderAction(applyYamlBtn);
        card.setContent(body);
        return card;
    }

    /** 九个资源页签的表格、排序器与操作按钮 */
    private void buildResourceTabs() {
        // Tab A: Pods
        podModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "状态 (Status)", "重启次数 (Restarts)", "Pod IP", "节点 (Node)", "存活时间 (Age)"});
        podTable = resourceTable(podModel);
        podSorter = new javax.swing.table.TableRowSorter<>(podModel);
        podTable.setRowSorter(podSorter);
        refreshPodBtn = Buttons.secondary("刷新");
        yamlPodBtn = Buttons.secondary("查看 YAML");
        logPodBtn = Buttons.secondary("查看日志");
        execPodBtn = Buttons.secondary("控制台 (Exec)");
        eventsPodBtn = Buttons.secondary(I18n.get("cloud.kit.viewEvents"));
        downloadPodFileBtn = Buttons.secondary("下载文件");
        uploadPodFileBtn = Buttons.secondary("上传文件");
        delPodBtn = Buttons.danger("删除 Pod");
        resourceTabs.addTab("Pods", resourceTab(podTable,
                refreshPodBtn, yamlPodBtn, logPodBtn, execPodBtn, eventsPodBtn,
                downloadPodFileBtn, uploadPodFileBtn, delPodBtn));

        // Tab B: Deployments
        deployModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "就绪状态 (Ready)", "最新副本 (Up-to-date)", "可用副本 (Available)", "存活时间 (Age)"});
        deployTable = resourceTable(deployModel);
        deploySorter = new javax.swing.table.TableRowSorter<>(deployModel);
        deployTable.setRowSorter(deploySorter);
        refreshDeployBtn = Buttons.secondary("刷新");
        yamlDeployBtn = Buttons.secondary("查看 YAML");
        scaleDeployBtn = Buttons.secondary("修改副本数 (Scale)");
        restartDeployBtn = Buttons.secondary(I18n.get("cloud.kit.rolloutRestart"));
        delDeployBtn = Buttons.danger("删除 Deployment");
        resourceTabs.addTab("Deployments", resourceTab(deployTable,
                refreshDeployBtn, yamlDeployBtn, scaleDeployBtn, restartDeployBtn, delDeployBtn));

        // Tab C: StatefulSets
        statefulSetModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "就绪状态 (Ready)", "当前副本 (Current)", "存活时间 (Age)"});
        statefulSetTable = resourceTable(statefulSetModel);
        statefulSetSorter = new javax.swing.table.TableRowSorter<>(statefulSetModel);
        statefulSetTable.setRowSorter(statefulSetSorter);
        refreshStatefulSetBtn = Buttons.secondary("刷新");
        yamlStatefulSetBtn = Buttons.secondary("查看 YAML");
        scaleStatefulSetBtn = Buttons.secondary("修改副本数 (Scale)");
        restartStatefulSetBtn = Buttons.secondary(I18n.get("cloud.kit.rolloutRestart"));
        delStatefulSetBtn = Buttons.danger("删除 StatefulSet");
        resourceTabs.addTab("StatefulSets", resourceTab(statefulSetTable,
                refreshStatefulSetBtn, yamlStatefulSetBtn, scaleStatefulSetBtn, restartStatefulSetBtn, delStatefulSetBtn));

        // Tab D: DaemonSets
        daemonSetModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "期望副本 (Desired)", "当前副本 (Current)", "就绪副本 (Ready)", "最新副本 (Up-to-date)", "存活时间 (Age)"});
        daemonSetTable = resourceTable(daemonSetModel);
        daemonSetSorter = new javax.swing.table.TableRowSorter<>(daemonSetModel);
        daemonSetTable.setRowSorter(daemonSetSorter);
        refreshDaemonSetBtn = Buttons.secondary("刷新");
        yamlDaemonSetBtn = Buttons.secondary("查看 YAML");
        restartDaemonSetBtn = Buttons.secondary(I18n.get("cloud.kit.rolloutRestart"));
        delDaemonSetBtn = Buttons.danger("删除 DaemonSet");
        resourceTabs.addTab("DaemonSets", resourceTab(daemonSetTable,
                refreshDaemonSetBtn, yamlDaemonSetBtn, restartDaemonSetBtn, delDaemonSetBtn));

        // Tab E: CronJobs
        cronJobModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "调度计划 (Schedule)", "暂停 (Suspend)", "活跃数 (Active)", "上次执行时间 (Last Schedule)", "存活时间 (Age)"});
        cronJobTable = resourceTable(cronJobModel);
        cronJobSorter = new javax.swing.table.TableRowSorter<>(cronJobModel);
        cronJobTable.setRowSorter(cronJobSorter);
        refreshCronJobBtn = Buttons.secondary("刷新");
        yamlCronJobBtn = Buttons.secondary("查看 YAML");
        delCronJobBtn = Buttons.danger("删除 CronJob");
        resourceTabs.addTab("CronJobs", resourceTab(cronJobTable,
                refreshCronJobBtn, yamlCronJobBtn, delCronJobBtn));

        // Tab F: Services
        svcModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "类型 (Type)", "集群 IP (Cluster-IP)", "外部 IP (External-IP)", "端口 (Ports)", "存活时间 (Age)"});
        svcTable = resourceTable(svcModel);
        svcSorter = new javax.swing.table.TableRowSorter<>(svcModel);
        svcTable.setRowSorter(svcSorter);
        refreshSvcBtn = Buttons.secondary("刷新");
        yamlSvcBtn = Buttons.secondary("查看 YAML");
        delSvcBtn = Buttons.danger("删除 Service");
        resourceTabs.addTab("Services", resourceTab(svcTable,
                refreshSvcBtn, yamlSvcBtn, delSvcBtn));

        // Tab G: ConfigMaps
        cmModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "键数量 (Keys)", "存活时间 (Age)"});
        cmTable = resourceTable(cmModel);
        cmSorter = new javax.swing.table.TableRowSorter<>(cmModel);
        cmTable.setRowSorter(cmSorter);
        refreshCmBtn = Buttons.secondary("刷新");
        yamlCmBtn = Buttons.secondary("查看 YAML");
        delCmBtn = Buttons.danger("删除 ConfigMap");
        resourceTabs.addTab("ConfigMaps", resourceTab(cmTable,
                refreshCmBtn, yamlCmBtn, delCmBtn));

        // Tab H: Secrets
        secretModel = readOnlyModel(new Object[]{"命名空间 (Namespace)", "名称 (Name)", "类型 (Type)", "数据键数 (Data)", "存活时间 (Age)"});
        secretTable = resourceTable(secretModel);
        secretSorter = new javax.swing.table.TableRowSorter<>(secretModel);
        secretTable.setRowSorter(secretSorter);
        refreshSecretBtn = Buttons.secondary("刷新");
        yamlSecretBtn = Buttons.secondary("查看 YAML");
        delSecretBtn = Buttons.danger("删除 Secret");
        resourceTabs.addTab("Secrets", resourceTab(secretTable,
                refreshSecretBtn, yamlSecretBtn, delSecretBtn));

        // Tab I: Nodes
        nodeModel = readOnlyModel(new Object[]{"节点名称 (Name)", "状态 (Status)", "角色 (Roles)", "版本 (Version)", "系统版本 (OS)", "运行时间 (Age)"});
        nodeTable = resourceTable(nodeModel);
        nodeSorter = new javax.swing.table.TableRowSorter<>(nodeModel);
        nodeTable.setRowSorter(nodeSorter);
        refreshNodeBtn = Buttons.secondary("刷新");
        yamlNodeBtn = Buttons.secondary("查看 YAML");
        resourceTabs.addTab("Nodes (集群节点)", resourceTab(nodeTable,
                refreshNodeBtn, yamlNodeBtn));
    }

    /** 资源列表统一为只读表格模型 */
    private static DefaultTableModel readOnlyModel(Object[] columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int r, int c) { return false; }
        };
    }

    /** 资源列表表格：统一应用现代化表格样式，单选 */
    private static JTable resourceTable(DefaultTableModel model) {
        JTable table = new JTable(model);
        Tables.style(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        return table;
    }

    /**
     * 单个资源页签：表格铺满，操作按钮排在底部。
     *
     * <p>按钮行用 {@link Layouts#wrapRow} 而不是 {@code ActionBar}：Pods 一行有七个按钮，
     * 放进不换行的 {@code ActionBar} 后窄窗口会把每个按钮压到最小宽度、文案被截断；
     * {@code wrapRow} 折行后的高度会计入首选高度，折下去的一排不会被裁掉。</p>
     */
    private static JPanel resourceTab(JTable table, Component... actions) {
        JPanel tab = Layouts.box(Tokens.SPACE_MD, Tokens.SPACE_MD);
        tab.setBorder(KitBorders.padding(Tokens.SPACE_MD));
        // 表格底色与卡片底色相同，放进有内边距的容器要用带细描边的滚动区才看得出边界
        tab.add(Fields.scrollBoxed(table), BorderLayout.CENTER);
        // 纵向间距取 0：wrapRow 只有一行时不会把 FlowLayout 的 vgap 计进首选高度，
        // 传非零值会让按钮底边被裁掉一截；行与行之间的呼吸由外层 BorderLayout 的 vgap 负责
        tab.add(Layouts.wrapRow(Tokens.SPACE_SM, 0, actions), BorderLayout.SOUTH);
        return tab;
    }

    private void toggleState(boolean connected) {
        connecting = false;
        if (connected && connectionCard != null && !connectionCard.isCollapsed()) {
            connectionCard.setCollapsed(true);
        }
        this.isConnected = connected;
        connBtn.setText(connected ? "断开连接" : "连接集群");
        connBtn.setEnabled(true);
        if (connStatusBadge != null) {
            connStatusBadge.setBadge(
                    I18n.get(connected ? "cloud.kit.connected" : "cloud.kit.disconnected"),
                    connected ? Badges.Tone.SUCCESS : Badges.Tone.NEUTRAL);
        }
        if (statusStrip != null) {
            if (connected) {
                statusStrip.success(I18n.get("cloud.kit.connected"));
            } else {
                statusStrip.neutral(I18n.get("cloud.kit.disconnected"));
            }
        }

        profileCombo.setEnabled(!connected);
        saveProfileBtn.setEnabled(!connected);
        delProfileBtn.setEnabled(!connected);
        importKubeconfigBtn.setEnabled(!connected);

        serverField.setEnabled(!connected);
        tokenField.setEnabled(!connected);
        skipTlsCheck.setEnabled(!connected);
        pickCaCertBtn.setEnabled(!connected);
        useSshCheck.setEnabled(!connected);
        sshCombo.setEnabled(!connected && useSshCheck.isSelected());
        tlsServerNameField.setEnabled(!connected);

        nsCombo.setEnabled(connected);
        refreshNsBtn.setEnabled(connected);
        applyYamlBtn.setEnabled(connected);
        searchField.setEnabled(connected);
        resourceTabs.setEnabled(connected);

        if (!connected) {
            transfers.cancelAll();
            closePortForwards();
            closeKubernetesService();
            nsCombo.removeAllItems();
            clearAllTables();
            activeSocketFactory = null;
            activeHostnameVerifier = null;
        }
    }

    private void refreshSshConfigs() {
        if (!SwingUtilities.isEventDispatchThread()) { SwingUtilities.invokeLater(this::refreshSshConfigs); return; }
        if (resourcesClosed || sshCombo == null) return;
        SshConnectionConfig selected = (SshConnectionConfig) sshCombo.getSelectedItem();
        String id = selected == null ? null : selected.getId();
        sshCombo.removeAllItems();
        for (SshConnectionConfig config : SshConfigStore.getInstance().getAll()) sshCombo.addItem(config);
        if (id != null) {
            sshCombo.setSelectedItem(null);
            for (int i = 0; i < sshCombo.getItemCount(); i++) if (id.equals(sshCombo.getItemAt(i).getId())) sshCombo.setSelectedIndex(i);
        }
        sshCombo.setEnabled(useSshCheck.isSelected() && !isConnected && !connecting);
    }

    private void applySshProfile(KubernetesProfile profile) {
        useSshCheck.setSelected(profile.useSsh);
        tlsServerNameField.setText(profile.tlsServerName == null ? "" : profile.tlsServerName);
        sshCombo.setSelectedItem(null);
        for (int i = 0; i < sshCombo.getItemCount(); i++)
            if (sshCombo.getItemAt(i).getId().equals(profile.sshConfigId)) sshCombo.setSelectedIndex(i);
        sshCombo.setEnabled(profile.useSsh && !isConnected && !connecting);
    }

    private void clearAllTables() {
        podModel.setRowCount(0);
        deployModel.setRowCount(0);
        statefulSetModel.setRowCount(0);
        daemonSetModel.setRowCount(0);
        cronJobModel.setRowCount(0);
        svcModel.setRowCount(0);
        cmModel.setRowCount(0);
        secretModel.setRowCount(0);
        nodeModel.setRowCount(0);
    }

    private void initActions(JButton refreshPodBtn, JButton yamlPodBtn, JButton logPodBtn, JButton delPodBtn, JButton execPodBtn,
                             JButton refreshDeployBtn, JButton yamlDeployBtn, JButton scaleDeployBtn, JButton delDeployBtn,
                             JButton refreshStatefulSetBtn, JButton yamlStatefulSetBtn, JButton scaleStatefulSetBtn, JButton delStatefulSetBtn,
                             JButton refreshDaemonSetBtn, JButton yamlDaemonSetBtn, JButton delDaemonSetBtn,
                             JButton refreshCronJobBtn, JButton yamlCronJobBtn, JButton delCronJobBtn,
                             JButton refreshSvcBtn, JButton yamlSvcBtn, JButton delSvcBtn,
                             JButton refreshCmBtn, JButton yamlCmBtn, JButton delCmBtn,
                             JButton refreshSecretBtn, JButton yamlSecretBtn, JButton delSecretBtn,
                             JButton refreshNodeBtn, JButton yamlNodeBtn,
                             JButton downloadPodFileBtn, JButton uploadPodFileBtn) {

        // Profile Selection
        profileCombo.addActionListener(e -> {
            if (ignoreProfileEvents) return;
            String selected = (String) profileCombo.getSelectedItem();
            if (selected != null && profiles.containsKey(selected)) {
                KubernetesProfile p = profiles.get(selected);
                serverField.setText(p.serverUrl);
                secretUi.fill(tokenField, p, "token");
                skipTlsCheck.setSelected(p.skipTls);
                applySshProfile(p);
                activeClientCert = p.clientCertData;
                applyClientKey(p);
                activeCaCert = p.caCertData;
                refreshCaCertLabel();
            }
        });

        // Profile Save
        saveProfileBtn.addActionListener(e -> {
            String name = UIUtils.input(getView(), "请输入集群配置名称:", "我的K8s服务器");
            if (name == null || name.trim().isEmpty()) return;
            name = name.trim();
            KubernetesProfile p = new KubernetesProfile(
                    name,
                    serverField.getText().trim(),
                    new String(tokenField.getPassword()),
                    skipTlsCheck.isSelected(),
                    activeClientCert,
                    activeClientKey,
                    activeCaCert
            );
            final String savedName = name;
            p.useSsh = useSshCheck.isSelected();
            p.sshConfigId = sshCombo.getSelectedItem() instanceof SshConnectionConfig ssh ? ssh.getId() : null;
            p.tlsServerName = tlsServerNameField.getText().trim();
            secretUi.save(savedName, p, outcome -> {
                clientKeyFromVault = outcome == ProfileSecretManager.SaveOutcome.SAVED_WITH_SECRET
                        && activeClientKey != null;
                refreshProfilesCombo(savedName);
            });
        });

        // Profile Delete
        delProfileBtn.addActionListener(e -> {
            String selected = (String) profileCombo.getSelectedItem();
            if (selected == null || !profiles.containsKey(selected)) {
                statusStrip.warn("请选择要删除的配置");
                return;
            }
            boolean opt = UIUtils.confirm(getView(), "确认删除配置 \"" + selected + "\"?", "提示");
            if (opt) {
                try {
                    secretManager.delete(selected);
                } catch (Exception ex) {
                    Errors.log("保存 K8s 连接配置失败", ex);
                }
                refreshProfilesCombo(null);
            }
        });

        // Kubeconfig Import
        importKubeconfigBtn.addActionListener(e -> importKubeconfig());

        // Connect
        connBtn.addActionListener(e -> {
            if (isConnected) {
                toggleState(false);
            } else {
                connectCluster();
            }
        });

        // Namespace switch
        nsCombo.addActionListener(e -> {
            if (isConnected && nsCombo.getSelectedItem() != null) {
                refreshActiveTab();
            }
        });

        refreshNsBtn.addActionListener(e -> loadNamespaces());

        // Resource Tab Listeners
        resourceTabs.addChangeListener(e -> {
            if (isConnected) {
                refreshActiveTab();
            }
        });

        // Pod Buttons
        refreshPodBtn.addActionListener(e -> loadPods());
        yamlPodBtn.addActionListener(e -> viewResourceYaml("pods", podTable));
        logPodBtn.addActionListener(e -> viewPodLogs());
        execPodBtn.addActionListener(e -> execPod());
        eventsPodBtn.addActionListener(e -> viewResourceEvents(podTable));
        downloadPodFileBtn.addActionListener(e -> startFileDownload());
        uploadPodFileBtn.addActionListener(e -> startFileUpload());
        delPodBtn.addActionListener(e -> deleteResource("pods", podTable, () -> loadPods()));

        // Deployment Buttons
        refreshDeployBtn.addActionListener(e -> loadDeployments());
        yamlDeployBtn.addActionListener(e -> viewResourceYaml("deployments", deployTable));
        scaleDeployBtn.addActionListener(e -> scaleDeployment("deployments", deployTable));
        restartDeployBtn.addActionListener(e -> rolloutRestart("deployments", deployTable, this::loadDeployments));
        delDeployBtn.addActionListener(e -> deleteResource("deployments", deployTable, () -> loadDeployments()));

        // StatefulSet Buttons
        refreshStatefulSetBtn.addActionListener(e -> loadStatefulSets());
        yamlStatefulSetBtn.addActionListener(e -> viewResourceYaml("statefulsets", statefulSetTable));
        scaleStatefulSetBtn.addActionListener(e -> scaleDeployment("statefulsets", statefulSetTable));
        restartStatefulSetBtn.addActionListener(e -> rolloutRestart("statefulsets", statefulSetTable, this::loadStatefulSets));
        delStatefulSetBtn.addActionListener(e -> deleteResource("statefulsets", statefulSetTable, () -> loadStatefulSets()));

        // DaemonSet Buttons
        refreshDaemonSetBtn.addActionListener(e -> loadDaemonSets());
        yamlDaemonSetBtn.addActionListener(e -> viewResourceYaml("daemonsets", daemonSetTable));
        restartDaemonSetBtn.addActionListener(e -> rolloutRestart("daemonsets", daemonSetTable, this::loadDaemonSets));
        delDaemonSetBtn.addActionListener(e -> deleteResource("daemonsets", daemonSetTable, () -> loadDaemonSets()));

        // CronJob Buttons
        refreshCronJobBtn.addActionListener(e -> loadCronJobs());
        yamlCronJobBtn.addActionListener(e -> viewResourceYaml("cronjobs", cronJobTable));
        delCronJobBtn.addActionListener(e -> deleteResource("cronjobs", cronJobTable, () -> loadCronJobs()));

        // Service Buttons
        refreshSvcBtn.addActionListener(e -> loadServices());
        yamlSvcBtn.addActionListener(e -> viewResourceYaml("services", svcTable));
        delSvcBtn.addActionListener(e -> deleteResource("services", svcTable, () -> loadServices()));

        // ConfigMap Buttons
        refreshCmBtn.addActionListener(e -> loadConfigMaps());
        yamlCmBtn.addActionListener(e -> viewResourceYaml("configmaps", cmTable));
        delCmBtn.addActionListener(e -> deleteResource("configmaps", cmTable, () -> loadConfigMaps()));

        // Secret Buttons
        refreshSecretBtn.addActionListener(e -> loadSecrets());
        yamlSecretBtn.addActionListener(e -> viewResourceYaml("secrets", secretTable));
        delSecretBtn.addActionListener(e -> deleteResource("secrets", secretTable, () -> loadSecrets()));

        // Node Buttons
        refreshNodeBtn.addActionListener(e -> loadNodes());
        yamlNodeBtn.addActionListener(e -> viewResourceYaml("nodes", nodeTable));

        installResourceMenus();
    }

    private void refreshActiveTab() {
        int idx = resourceTabs.getSelectedIndex();
        switch (idx) {
            case 0: loadPods(); break;
            case 1: loadDeployments(); break;
            case 2: loadStatefulSets(); break;
            case 3: loadDaemonSets(); break;
            case 4: loadCronJobs(); break;
            case 5: loadServices(); break;
            case 6: loadConfigMaps(); break;
            case 7: loadSecrets(); break;
            case 8: loadNodes(); break;
        }
    }

    private void connectCluster() {
        KubernetesProfile selected = selectedProfile();
        // A client certificate without its key means the key is still in the locked vault.
        boolean missingKey = selected != null && activeClientKey == null
                && selected.clientCertData != null && !selected.clientCertData.isEmpty();
        boolean missingToken = tokenField.getPassword().length == 0;
        if (selected == null || !secretManager.needsUnlock(selected) || (!missingKey && !missingToken)) {
            if (selected != null && activeClientKey == null) applyClientKey(selected);
            connectClusterNow();
            return;
        }
        secretUi.withSecrets(selected, true, resolution -> {
            String token = resolution.field("token");
            if (token != null && tokenField.getPassword().length == 0) tokenField.setText(token);
            String key = resolution.field("clientKeyData");
            if (key != null) {
                activeClientKey = key;
                clientKeyFromVault = true;
            }
            connectClusterNow();
        });
    }

    private void connectClusterNow() {
        if (connecting || resourcesClosed) return;
        closePortForwards();
        activeServerUrl = serverField.getText().trim();
        activeToken = new String(tokenField.getPassword());
        activeSkipTls = skipTlsCheck.isSelected();

        if (activeServerUrl.isEmpty()) {
            statusStrip.error("API Server 地址不能为空！");
            return;
        }
        if (activeSkipTls && !confirmSkipTlsVerification()) {
            return;
        }

        final String originalServer = activeServerUrl;
        final String serverName = tlsServerNameField.getText().trim();
        SshConnectionConfig ssh = (SshConnectionConfig) sshCombo.getSelectedItem();
        if (useSshCheck.isSelected() && ssh == null) { statusStrip.error(I18n.get("k8s.ssh.select")); return; }
        final String sshId = useSshCheck.isSelected() ? ssh.getId() : "";
        final boolean skip = activeSkipTls;
        final String ca = activeCaCert, cert = activeClientCert, key = activeClientKey;
        connecting = true;
        for (JComponent control : new JComponent[] {serverField, tokenField, skipTlsCheck, pickCaCertBtn,
                profileCombo, saveProfileBtn, delProfileBtn, importKubeconfigBtn, useSshCheck, sshCombo, tlsServerNameField}) control.setEnabled(false);

        connBtn.setEnabled(false);
        connBtn.setText("连接中...");
        if (connStatusBadge != null) {
            connStatusBadge.setBadge(I18n.get("network.kit.connecting"), Badges.Tone.ACCENT);
        }
        statusStrip.info(I18n.get("network.kit.connecting"));

        new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() throws Exception {
                closeKubernetesService();
                KubernetesEndpoint route = KubernetesEndpoint.open(originalServer, sshId, serverName, skip, ca, cert, key);
                synchronized (K8sManagerPanel.this) {
                    if (resourcesClosed) { route.close(); throw new java.util.concurrent.CancellationException(); }
                    activeEndpoint = route;
                    activeServerUrl = route.server();
                    activeSocketFactory = route.socketFactory();
                    activeHostnameVerifier = KubernetesTls.hostnameVerifier(skip);
                    kubernetesService = kubernetesServiceFactory.create(
                            activeServerUrl, activeToken, activeSocketFactory, activeHostnameVerifier);
                }
                // Test connectivity by querying API version info or namespaces
                executeRequest("GET", "/api/v1/namespaces", null, activeSkipTls);
                return true;
            }

            @Override
            protected void done() {
                if (resourcesClosed) { closeKubernetesService(); return; }
                try {
                    get();
                    toggleState(true);
                    loadNamespaces();
                } catch (Exception ex) {
                    toggleState(false);
                    activeSocketFactory = null;
                    activeHostnameVerifier = null;
                    String msg = "连接失败: " + Errors.describeRoot(ex);
                    statusStrip.error(msg);
                    UIUtils.error(getView(), msg);
                }
            }
        }.execute();
    }

    /**
     * Verification is a security boundary, so turning it off must be a
     * deliberate act rather than a checkbox left over from a previous session.
     */
    private boolean confirmSkipTlsVerification() {
        String message = "<html><b>跳过 TLS 证书验证会让你暴露在中间人攻击之下。</b><br>"
                + "该连接将不校验服务器证书链与主机名，Token 可能被窃取。<br><br>"
                + "如果集群使用自签证书，请改为「选择 CA 证书」指定集群 CA。<br><br>"
                + "确定要继续吗？</html>";
        return UIUtils.confirm(getView(), message, "安全确认");
    }

    private void loadNamespaces() {
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                String resp = executeRequest("GET", "/api/v1/namespaces", null, activeSkipTls);
                JsonNode root = mapper.readTree(resp);
                List<String> list = new ArrayList<>();
                list.add("全部命名空间 (All)");
                JsonNode items = root.path("items");
                if (items.isArray()) {
                    for (JsonNode item : items) {
                        list.add(item.path("metadata").path("name").asText());
                    }
                }
                return list;
            }

            @Override
            protected void done() {
                try {
                    List<String> list = get();
                    nsCombo.removeAllItems();
                    for (String ns : list) {
                        nsCombo.addItem(ns);
                    }
                    if (list.size() > 1) {
                        nsCombo.setSelectedIndex(0);
                    }
                } catch (Exception ex) {
                    Errors.log("加载 K8s 命名空间列表失败", ex);
                }
            }
        }.execute();
    }

    private String getSelectedNamespace() {
        Object item = nsCombo.getSelectedItem();
        if (item == null) return "default";
        String s = item.toString();
        if (s.startsWith("全部命名空间")) {
            return "all";
        }
        return s;
    }

    // ===== 资源列表加载 =====
    /**
     * 九类资源的加载流程完全一致：后台拉取 items、逐条映射成表格行、回写表格。
     * 差异只在 API 路径与行映射，因此统一走 {@link #loadResourceTable}，
     * 各资源只保留自己的映射逻辑。
     */
    private void loadPods() {
        loadResourceTable(podModel, listPath("/api/v1", "pods"), "Pods",
                item -> KubernetesResourceRows.podRow(item, Instant.now()));
    }

    private void loadDeployments() {
        loadResourceTable(deployModel, listPath("/apis/apps/v1", "deployments"), "Deployments",
                item -> KubernetesResourceRows.deploymentRow(item, Instant.now()));
    }

    private void loadStatefulSets() {
        loadResourceTable(statefulSetModel, listPath("/apis/apps/v1", "statefulsets"), "StatefulSets",
                item -> KubernetesResourceRows.statefulSetRow(item, Instant.now()));
    }

    private void loadDaemonSets() {
        loadResourceTable(daemonSetModel, listPath("/apis/apps/v1", "daemonsets"), "DaemonSets",
                item -> KubernetesResourceRows.daemonSetRow(item, Instant.now()));
    }

    private void loadCronJobs() {
        loadResourceTable(cronJobModel, listPath("/apis/batch/v1", "cronjobs"), "CronJobs",
                item -> KubernetesResourceRows.cronJobRow(item, Instant.now()));
    }

    private void loadServices() {
        loadResourceTable(svcModel, listPath("/api/v1", "services"), "Services",
                item -> KubernetesResourceRows.serviceRow(item, Instant.now()));
    }

    private void loadConfigMaps() {
        loadResourceTable(cmModel, listPath("/api/v1", "configmaps"), "ConfigMaps",
                item -> KubernetesResourceRows.configMapRow(item, Instant.now()));
    }

    private void loadSecrets() {
        loadResourceTable(secretModel, listPath("/api/v1", "secrets"), "Secrets",
                item -> KubernetesResourceRows.secretRow(item, Instant.now()));
    }

    private void loadNodes() {
        loadResourceTable(nodeModel, "/api/v1/nodes", "Nodes",
                item -> KubernetesResourceRows.nodeRow(item, Instant.now()));
    }

    /**
     * 拉取资源列表并整体替换表格内容。
     *
     * <p>行数据写入模型后只广播一次变更：逐个 {@code addRow} 会让上千个 Pod
     * 触发上千次表格事件，刷新期间界面明显卡顿。</p>
     */
    private void loadResourceTable(DefaultTableModel model, String path, String resourceLabel,
                                   Function<JsonNode, Object[]> rowMapper) {
        model.setRowCount(0);
        new SwingWorker<List<Object[]>, Void>() {
            @Override
            protected List<Object[]> doInBackground() throws Exception {
                String response = executeRequest("GET", path, null, activeSkipTls);
                return KubernetesResourceRows.rowsOf(response, rowMapper);
            }

            @Override
            protected void done() {
                List<Object[]> rows;
                try {
                    rows = get();
                } catch (Exception ex) {
                    String msg = "加载 " + resourceLabel + " 失败: " + Errors.describeRoot(ex);
                    statusStrip.error(msg);
                    UIUtils.error(getView(), msg);
                    return;
                }
                replaceRows(model, rows);
                if (statusStrip != null) {
                    statusStrip.clear();
                }
            }
        }.execute();
    }

    /** 批量替换行：清空后一次性写入，只广播一次数据变更。 */
    private static void replaceRows(DefaultTableModel model, List<Object[]> rows) {
        Vector<Vector<Object>> data = new Vector<>(rows.size());
        for (Object[] row : rows) {
            data.add(new Vector<>(Arrays.asList(row)));
        }
        model.getDataVector().clear();
        model.getDataVector().addAll(data);
        model.fireTableDataChanged();
    }

    /** 按当前命名空间拼资源列表路径；"all" 表示跨命名空间查询。 */
    private String listPath(String apiGroup, String resource) {
        return KubernetesResourceRows.listPath(apiGroup, resource, getSelectedNamespace());
    }

    private void viewResourceYaml(String resourceType, JTable table) {
        int row = table.getSelectedRow();
        if (row == -1) {
            statusStrip.warn("请先选择需要查看的一行。");
            return;
        }
        
        String name;
        String ns;
        if (resourceType.equals("nodes")) {
            name = table.getValueAt(row, 0).toString();
            ns = "all";
        } else {
            ns = table.getValueAt(row, 0).toString();
            name = table.getValueAt(row, 1).toString();
        }

        String path = "";
        if (resourceType.equals("deployments") || resourceType.equals("statefulsets") || resourceType.equals("daemonsets")) {
            path = "/apis/apps/v1/namespaces/" + ns + "/" + resourceType + "/" + name;
        } else if (resourceType.equals("cronjobs")) {
            path = "/apis/batch/v1/namespaces/" + ns + "/cronjobs/" + name;
        } else if (resourceType.equals("nodes")) {
            path = "/api/v1/nodes/" + name;
        } else {
            // pods, services, configmaps, secrets
            path = "/api/v1/namespaces/" + ns + "/" + resourceType + "/" + name;
        }

        final String reqPath = path;
        new SwingWorker<Object[], Void>() {
            @Override
            protected Object[] doInBackground() throws Exception {
                String resp = executeRequest("GET", reqPath, null, activeSkipTls);
                String yaml = convertJsonToYaml(resp);
                JsonNode jsonNode = mapper.readTree(resp);
                return new Object[]{yaml, jsonNode};
            }

            @Override
            protected void done() {
                try {
                    Object[] res = get();
                    String yaml = (String) res[0];
                    JsonNode jsonNode = (JsonNode) res[1];
                    showYamlDialog(name, yaml, jsonNode);
                } catch (Exception ex) {
                    String msg = "获取 YAML 失败: " + ex.getMessage();
                    statusStrip.error(msg);
                    UIUtils.error(getView(), msg);
                }
            }
        }.execute();
    }

    private void showYamlDialog(String resourceName, String yaml, JsonNode jsonNode) {
        K8sYamlViewer.show(getView(), resourceName, yaml, jsonNode);
    }

    private void execPod() {
        int row = podTable.getSelectedRow();
        if (row == -1) {
            statusStrip.warn("请先选择需要打开控制台的 Pod");
            return;
        }
        String ns = podTable.getValueAt(row, 0).toString();
        String name = podTable.getValueAt(row, 1).toString();
        K8sPodOperations.pickContainer(getView(), this, ns, name,
                container -> K8sExecTerminal.open(getView(), this, ns, name, container));
    }

    private void startFileDownload() {
        int row = podTable.getSelectedRow();
        if (row == -1) {
            statusStrip.warn("请先选择需要下载文件的 Pod");
            return;
        }
        String ns = podTable.getValueAt(row, 0).toString();
        String name = podTable.getValueAt(row, 1).toString();
        K8sPodOperations.pickContainer(getView(), this, ns, name,
                container -> K8sPodFileTransfer.download(getView(), this, ns, name, container));
    }

    private void startFileUpload() {
        int row = podTable.getSelectedRow();
        if (row == -1) {
            statusStrip.warn("请先选择需要上传文件的 Pod");
            return;
        }
        String ns = podTable.getValueAt(row, 0).toString();
        String name = podTable.getValueAt(row, 1).toString();
        K8sPodOperations.pickContainer(getView(), this, ns, name,
                container -> K8sPodFileTransfer.upload(getView(), this, ns, name, container));
    }

    private void viewPodLogs() {
        int row = podTable.getSelectedRow();
        if (row == -1) {
            statusStrip.warn("请先选择需要查看日志的 Pod");
            return;
        }
        String ns = podTable.getValueAt(row, 0).toString();
        String name = podTable.getValueAt(row, 1).toString();
        K8sLogViewer.open(getView(), this, ns, name);
    }

    private void scaleDeployment(String resourceType, JTable table) {
        int row = table.getSelectedRow();
        if (row == -1) {
            statusStrip.warn("请先选择需要修改副本数的 " + resourceType);
            return;
        }
        String ns = table.getValueAt(row, 0).toString();
        String name = table.getValueAt(row, 1).toString();

        String input = UIUtils.input(getView(), "请输入目标 Replicas 副本数：", "2");
        if (input == null || input.trim().isEmpty()) return;
        
        int replicas = 0;
        try {
            replicas = Integer.parseInt(input.trim());
        } catch (NumberFormatException ex) {
            statusStrip.error("请输入正确的整数！");
            return;
        }

        final int targetReplicas = replicas;
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                String path = "/apis/apps/v1/namespaces/" + ns + "/" + resourceType + "/" + name + "/scale";
                String scaleJson = String.format("{\"metadata\":{\"name\":\"%s\",\"namespace\":\"%s\"},\"spec\":{\"replicas\":%d}}", name, ns, targetReplicas);
                executeRequest("PUT", path, scaleJson, activeSkipTls);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    statusStrip.success("副本数已成功更新为 " + targetReplicas);
                    if (resourceType.equals("deployments")) {
                        loadDeployments();
                    } else if (resourceType.equals("statefulsets")) {
                        loadStatefulSets();
                    }
                } catch (Exception ex) {
                    String msg = "更新副本数失败: " + ex.getMessage();
                    statusStrip.error(msg);
                    UIUtils.error(getView(), msg);
                }
            }
        }.execute();
    }

    private void deleteResource(String resourceType, JTable table, Runnable onFinished) {
        int row = table.getSelectedRow();
        if (row == -1) {
            statusStrip.warn("请选择要删除的资源");
            return;
        }
        String ns = table.getValueAt(row, 0).toString();
        String name = table.getValueAt(row, 1).toString();

        boolean opt = UIUtils.confirm(getView(), "确认要从集群中删除 " + resourceType + " \"" + name + "\"? 此操作无法撤销！", "安全警告");
        if (opt) {
            new SwingWorker<Void, Void>() {
                @Override
                protected Void doInBackground() throws Exception {
                    String path = "";
                    if (resourceType.equals("deployments") || resourceType.equals("statefulsets") || resourceType.equals("daemonsets")) {
                        path = "/apis/apps/v1/namespaces/" + ns + "/" + resourceType + "/" + name;
                    } else if (resourceType.equals("cronjobs")) {
                        path = "/apis/batch/v1/namespaces/" + ns + "/cronjobs/" + name;
                    } else {
                        path = "/api/v1/namespaces/" + ns + "/" + resourceType + "/" + name;
                    }
                    executeRequest("DELETE", path, null, activeSkipTls);
                    return null;
                }

                @Override
                protected void done() {
                    try {
                        get();
                        statusStrip.success("已成功发送删除请求！");
                        onFinished.run();
                    } catch (Exception ex) {
                        String msg = "删除失败: " + ex.getMessage();
                        statusStrip.error(msg);
                        UIUtils.error(getView(), msg);
                    }
                }
            }.execute();
        }
    }

    private void importKubeconfig() {
        String[] options = {"从文件导入", "粘贴文本导入", "取消"};
        int choice = JOptionPane.showOptionDialog(
                getView(),
                "请选择导入 Kubeconfig 的方式：",
                "导入 Kubeconfig",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE,
                null,
                options,
                options[0]
        );

        if (choice == 0) {
            importKubeconfigFromFile();
        } else if (choice == 1) {
            importKubeconfigFromText();
        }
    }

    private void handleImportSuccess(KubernetesProfile p) {
        applySshProfile(p);
        serverField.setText(p.serverUrl);
        tokenField.setText(p.token);
        skipTlsCheck.setSelected(p.skipTls);

        activeClientCert = p.clientCertData;
        activeClientKey = p.clientKeyData;
        activeCaCert = p.caCertData;
        refreshCaCertLabel();

        String baseName = p.name;
        String finalName = baseName;
        int count = 1;
        while (profiles.containsKey(finalName)) {
            finalName = baseName + "_" + count;
            count++;
        }
        p.name = finalName;
        final String savedName = finalName;
        // Imported tokens / client keys go to the vault, never into preferences.
        secretUi.save(savedName, p, outcome -> {
            clientKeyFromVault = outcome == ProfileSecretManager.SaveOutcome.SAVED_WITH_SECRET
                    && activeClientKey != null;
            refreshProfilesCombo(savedName);
        });
    }

    private KubernetesProfile parseKubeconfig(String yamlText, File baseDir, String sourceName) throws Exception {
        return kubeconfigParser.parse(yamlText, baseDir);
    }

    private void importKubeconfigFromFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择 Kubeconfig 配置文件");
        
        String userHome = System.getProperty("user.home");
        if (userHome != null) {
            File kubeDir = new File(userHome, ".kube");
            if (kubeDir.exists()) {
                chooser.setCurrentDirectory(kubeDir);
            }
        }

        int ret = chooser.showOpenDialog(getView());
        if (ret == JFileChooser.APPROVE_OPTION) {
            File selectedFile = chooser.getSelectedFile();
            new SwingWorker<KubernetesProfile, Void>() {
                @Override
                protected KubernetesProfile doInBackground() throws Exception {
                    String content = new String(java.nio.file.Files.readAllBytes(selectedFile.toPath()), StandardCharsets.UTF_8);
                    return parseKubeconfig(content, selectedFile.getParentFile(), selectedFile.getName());
                }

                @Override
                protected void done() {
                    try {
                        KubernetesProfile p = get();
                        handleImportSuccess(p);
                        statusStrip.success("解析并导入 Kubeconfig 成功！配置已自动保存并选中。");
                    } catch (Exception ex) {
                        String msg = "解析 Kubeconfig 失败: " + ex.getMessage();
                        statusStrip.error(msg);
                        UIUtils.error(getView(), msg);
                    }
                }
            }.execute();
        }
    }

    private void importKubeconfigFromText() {
        JDialog dialog = new JDialog(ownerWindow(), "粘贴 Kubeconfig 配置文本", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setSize(660, 480);
        dialog.setLocationRelativeTo(getView());

        JTextArea area = Fields.area(16, 60);
        area.setLineWrap(false);
        CodeEditor editor = CodeEditor.wrap(area, true);

        JButton importBtn = Buttons.primary("确认导入");
        importBtn.addActionListener(e -> {
            String text = area.getText().trim();
            if (text.isEmpty()) {
                UIUtils.info(dialog, "配置内容不能为空！");
                return;
            }
            importBtn.setEnabled(false);
            new SwingWorker<KubernetesProfile, Void>() {
                @Override
                protected KubernetesProfile doInBackground() throws Exception {
                    String timeStr = String.valueOf(System.currentTimeMillis() % 100000);
                    return parseKubeconfig(text, null, "Text_" + timeStr);
                }

                @Override
                protected void done() {
                    try {
                        KubernetesProfile p = get();
                        handleImportSuccess(p);
                        statusStrip.success("解析并导入 Kubeconfig 成功！配置已自动保存。");
                        dialog.dispose();
                    } catch (Exception ex) {
                        importBtn.setEnabled(true);
                        UIUtils.error(dialog, "解析 Kubeconfig 失败: " + ex.getMessage());
                    }
                }
            }.execute();
        });

        JButton closeBtn = Buttons.ghost("关闭");
        closeBtn.addActionListener(e -> dialog.dispose());

        ActionBar bottom = new ActionBar();
        bottom.right(importBtn);
        bottom.right(closeBtn);

        JPanel content = Layouts.page();
        content.add(editor, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.setVisible(true);
    }


    private void loadProfilesFromPrefs() {
        try {
            secretManager.ensureLoaded();
            refreshProfilesCombo(null);
        } catch (Exception ex) {
            Errors.log("加载 K8s 连接配置失败", ex);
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
            KubernetesProfile p = profiles.get(selectName);
            if (p != null) {
                applySshProfile(p);
                activeClientCert = p.clientCertData;
                applyClientKey(p);
                activeCaCert = p.caCertData;
                refreshCaCertLabel();
            }
        } else if (profileCombo.getItemCount() > 0) {
            profileCombo.setSelectedIndex(0);
            String first = profileCombo.getItemAt(0);
            KubernetesProfile p = profiles.get(first);
            if (p != null) {
                serverField.setText(p.serverUrl);
                secretUi.fill(tokenField, p, "token");
                skipTlsCheck.setSelected(p.skipTls);
                applySshProfile(p);
                activeClientCert = p.clientCertData;
                applyClientKey(p);
                activeCaCert = p.caCertData;
                refreshCaCertLabel();
            }
        } else {
            activeClientCert = null;
            activeClientKey = null;
            activeCaCert = null;
            refreshCaCertLabel();
        }
        ignoreProfileEvents = false;
    }

    private String convertJsonToYaml(String json) {
        return KubernetesManifestText.jsonToYaml(json);
    }

    /**
     * Applies the active cluster's TLS material to a WebSocket transport.
     *
     * <p>The factory is built once per connection in {@link #connectCluster()};
     * rebuilding it here would only happen for a console opened outside that
     * flow, and it still reflects the user's current verification choice.</p>
     */
    private String executeRequest(String method, String apiPath, String body, boolean skipTls) throws Exception {
        KubernetesService service = kubernetesService;
        if (service == null || !service.isOpen()) {
            throw new IllegalStateException("Kubernetes 集群连接未建立");
        }
        return service.request(method, apiPath, body);
    }

    private synchronized void closeKubernetesService() {
        KubernetesService service = kubernetesService;
        kubernetesService = null;
        if (service != null) service.close();
        KubernetesEndpoint route = activeEndpoint;
        activeEndpoint = null;
        if (route != null) route.close();
    }

    /** Releases the HTTP transport used by all non-streaming cluster actions. */
    @Override
    public void closeResources() {
        resourcesClosed = true;
        SshConfigStore.getInstance().removeChangeListener(sshChanges);
        if (SwingUtilities.isEventDispatchThread()) closePortForwards();
        else SwingUtilities.invokeLater(this::closePortForwards);
        transfers.cancelAll();
        closeKubernetesService();
        activeSocketFactory = null;
    }

    // ===== K8sClusterContext：供拆出的子对话框读取当前连接参数 =====
    private void showPortForward() {
        if (!isConnected) { UIUtils.info(getView(), I18n.get("k8s.forward.connectFirst")); return; }
        String kind = "pod"; JTable table = podTable;
        String tab = resourceTabs.getTitleAt(resourceTabs.getSelectedIndex());
        if (tab.equals("Deployments")) { kind = "deployment"; table = deployTable; }
        if (tab.equals("Services")) { kind = "service"; table = svcTable; }
        String ns = getSelectedNamespace(); if (ns.equals("all")) ns = "default";
        String name = "";
        if (table.getSelectedRow() >= 0) {
            int row = table.convertRowIndexToModel(table.getSelectedRow());
            ns = String.valueOf(table.getModel().getValueAt(row, 0)); name = String.valueOf(table.getModel().getValueAt(row, 1));
        }
        try {
            var credentials = new com.aqishi.toolbox.feature.cloud.application.PortForwardConfig.Credentials(
                    activeServerUrl, activeToken, activeSkipTls, activeCaCert, activeClientCert, activeClientKey,
                    activeEndpoint == null ? "" : activeEndpoint.identity());
            portForwardDialogs.removeIf(K8sPortForwardDialog::isClosed);
            K8sPortForwardDialog dialog = new K8sPortForwardDialog(getView(), credentials, ns, kind, name);
            portForwardDialogs.add(dialog); dialog.show();
        } catch (Exception error) { UIUtils.error(getView(), Errors.describeRoot(error)); }
    }

    private void closePortForwards() {
        for (K8sPortForwardDialog dialog : portForwardDialogs) dialog.close();
        portForwardDialogs.clear();
    }

    @Override
    public String serverUrl() {
        return activeServerUrl;
    }

    @Override
    public String token() {
        return activeToken;
    }

    @Override
    public boolean skipTls() {
        return activeSkipTls;
    }

    @Override
    public String caCert() {
        return activeCaCert;
    }

    @Override
    public String clientCert() {
        return activeClientCert;
    }

    @Override
    public String clientKey() {
        return activeClientKey;
    }

    /**
     * 返回当前连接的 TLS 套接字工厂。
     *
     * <p>连接成功后由 {@link #connectCluster()} 缓存；若尚未建立（例如控制台在连接流程之外打开），
     * 按当前 TLS 选项惰性构建，保证 https 端点总能拿到非空工厂。</p>
     */
    @Override
    public javax.net.ssl.SSLSocketFactory socketFactory() {
        if (activeSocketFactory == null && activeServerUrl.startsWith("https://")) {
            activeSocketFactory = KubernetesTls.socketFactory(
                    activeSkipTls, activeCaCert, activeClientCert, activeClientKey);
        }
        return activeSocketFactory;
    }

    @Override
    public javax.net.ssl.HostnameVerifier hostnameVerifier() {
        return activeHostnameVerifier;
    }

    @Override
    public String request(String method, String apiPath, String body) throws Exception {
        return executeRequest(method, apiPath, body, activeSkipTls);
    }

    @Override
    public TransferRegistry transfers() {
        return transfers;
    }

    private void showApplyYamlDialog(String initialYaml) {
        JDialog dialog = new JDialog(ownerWindow(), "发布 K8s 资源 (Apply YAML)", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setSize(720, 560);
        dialog.setLocationRelativeTo(getView());

        JTextArea area = Fields.area(20, 70);
        area.setLineWrap(false);
        if (initialYaml != null) {
            area.setText(initialYaml);
            area.setCaretPosition(0);
        }
        CodeEditor editor = CodeEditor.wrap(area, true);

        JButton deployBtn = Buttons.primary("确认发布");
        deployBtn.addActionListener(e -> {
            if (!isConnected) {
                UIUtils.info(dialog, I18n.get("k8s.forward.connectFirst"));
                return;
            }
            String yaml = area.getText().trim();
            if (yaml.isEmpty()) {
                UIUtils.info(dialog, "内容不能为空！");
                return;
            }
            deployBtn.setEnabled(false);
            String namespace = getSelectedNamespace();
            new SwingWorker<Integer, Void>() {
                @Override
                protected Integer doInBackground() throws Exception {
                    return applyResourceYaml(yaml, namespace);
                }

                @Override
                protected void done() {
                    try {
                        int applied = get();
                        statusStrip.success(I18n.get("tool.k8s.apply.success", applied));
                        dialog.dispose();
                        // 刷新当前列表
                        loadPods();
                        loadDeployments();
                        loadServices();
                        loadConfigMaps();
                    } catch (Exception ex) {
                        deployBtn.setEnabled(true);
                        UIUtils.error(dialog, "发布失败: " + ex.getMessage());
                    }
                }
            }.execute();
        });

        JButton closeBtn = Buttons.ghost("关闭");
        closeBtn.addActionListener(e -> dialog.dispose());

        ActionBar bottom = new ActionBar();
        bottom.right(deployBtn);
        bottom.right(closeBtn);

        JPanel content = Layouts.page();
        content.add(editor, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.setVisible(true);
    }

    private Window ownerWindow() {
        return SwingUtilities.getWindowAncestor(getView());
    }

    private void openYamlGenerator() {
        MainFrame frame = MainFrame.getMainFrame(getView());
        if (frame != null) {
            ToolPanel target = frame.findTool(ToolCatalog.K8S_DEPLOYMENT.getId());
            if (target instanceof LazyToolPanel lazy) {
                target = lazy.resolveDelegate();
            }
            if (target != null) {
                target.getView();
                frame.selectTool(ToolCatalog.K8S_DEPLOYMENT.getId());
                return;
            }
        }
        K8sPanel fallback = new K8sPanel();
        JDialog dialog = new JDialog(ownerWindow(), fallback.getLabel(), Dialog.ModalityType.MODELESS);
        dialog.setSize(1040, 740);
        dialog.setLocationRelativeTo(getView());
        dialog.setContentPane(fallback.getView());
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                fallback.closeResources();
            }
        });
        dialog.setVisible(true);
    }

    private void viewResourceEvents(JTable table) {
        int row = table.getSelectedRow();
        if (row == -1) {
            statusStrip.warn(I18n.get("cloud.kit.viewEvents"));
            return;
        }
        String ns = table.getValueAt(row, 0).toString();
        String name = table.getValueAt(row, 1).toString();
        statusStrip.info(I18n.get("devtools.working"));
        new SwingWorker<List<Object[]>, Void>() {
            @Override
            protected List<Object[]> doInBackground() throws Exception {
                String selector = java.net.URLEncoder.encode("involvedObject.name=" + name, StandardCharsets.UTF_8);
                String path = "/api/v1/namespaces/" + java.net.URLEncoder.encode(ns, StandardCharsets.UTF_8).replace("+", "%20")
                        + "/events?fieldSelector=" + selector;
                String resp = executeRequest("GET", path, null, activeSkipTls);
                JsonNode items = mapper.readTree(resp).path("items");
                List<Object[]> rows = new ArrayList<>();
                if (items.isArray()) {
                    for (JsonNode ev : items) {
                        String type = ev.path("type").asText("-");
                        String reason = ev.path("reason").asText("-");
                        String count = String.valueOf(ev.path("count").asInt(1));
                        String source = ev.path("source").path("component").asText(
                                ev.path("reportingComponent").asText("-"));
                        String ts = ev.path("lastTimestamp").asText(ev.path("eventTime").asText(""));
                        String msg = ev.path("message").asText("");
                        rows.add(new Object[]{type, reason, ts, count, source, msg});
                    }
                }
                return rows;
            }

            @Override
            protected void done() {
                try {
                    List<Object[]> rows = get();
                    statusStrip.clear();
                    showEventsDialog(ns, name, rows);
                } catch (Exception ex) {
                    String err = Errors.describeRoot(ex);
                    statusStrip.error(err);
                    UIUtils.error(getView(), err);
                }
            }
        }.execute();
    }

    private void showEventsDialog(String ns, String resourceName, List<Object[]> rows) {
        JDialog dialog = new JDialog(ownerWindow(), ns + "/" + resourceName + " - Events", Dialog.ModalityType.MODELESS);
        dialog.setSize(860, 440);
        dialog.setLocationRelativeTo(getView());

        DefaultTableModel model = readOnlyModel(new Object[]{"Type", "Reason", "Time", "Count", "Source", "Message"});
        for (Object[] r : rows) {
            model.addRow(r);
        }
        JTable table = resourceTable(model);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        if (table.getColumnModel().getColumnCount() >= 6) {
            table.getColumnModel().getColumn(0).setPreferredWidth(70);
            table.getColumnModel().getColumn(1).setPreferredWidth(120);
            table.getColumnModel().getColumn(2).setPreferredWidth(150);
            table.getColumnModel().getColumn(3).setPreferredWidth(55);
            table.getColumnModel().getColumn(4).setPreferredWidth(120);
            table.getColumnModel().getColumn(5).setPreferredWidth(320);
        }
        JTextArea detailArea = Fields.output(4, 60);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && table.getSelectedRow() >= 0) {
                detailArea.setText(String.valueOf(table.getValueAt(table.getSelectedRow(), 5)));
                detailArea.setCaretPosition(0);
            }
        });
        if (model.getRowCount() > 0) {
            table.setRowSelectionInterval(0, 0);
        }

        StatusStrip dlgStatus = new StatusStrip();
        if (rows.isEmpty()) {
            dlgStatus.neutral("0 Events");
        }
        JButton copyBtn = Buttons.secondary(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, detailArea::getText, dlgStatus);
        JButton closeBtn = Buttons.ghost("关闭");
        closeBtn.addActionListener(e -> dialog.dispose());

        JPanel bottom = Layouts.box(Tokens.SPACE_MD, 0);
        bottom.add(dlgStatus, BorderLayout.CENTER);
        bottom.add(Layouts.wrapRow(copyBtn, closeBtn), BorderLayout.EAST);

        JPanel content = Layouts.page();
        content.add(Layouts.splitVertical(Fields.scrollBoxed(table), CodeEditor.wrap(detailArea, false), 0.72), BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.setVisible(true);
    }

    private void rolloutRestart(String resourceType, JTable table, Runnable onFinished) {
        int row = table.getSelectedRow();
        if (row == -1) {
            statusStrip.warn(I18n.get("cloud.kit.rolloutRestart"));
            return;
        }
        String ns = table.getValueAt(row, 0).toString();
        String name = table.getValueAt(row, 1).toString();
        if (!UIUtils.confirm(getView(), I18n.get("cloud.kit.rolloutRestart") + ": " + ns + "/" + name + " ?",
                I18n.get("cloud.kit.rolloutRestart"))) {
            return;
        }
        statusStrip.info(I18n.get("devtools.working"));
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                // 使用 GET + 更新 template annotations + PUT，兼容 JDK HttpURLConnection 不支持原生 PATCH 方法的问题
                String path = "/apis/apps/v1/namespaces/" + ns + "/" + resourceType + "/" + name;
                String currentJson = executeRequest("GET", path, null, activeSkipTls);
                JsonNode rootNode = mapper.readTree(currentJson);
                if (!(rootNode instanceof ObjectNode obj)) {
                    throw new IllegalStateException("Unexpected resource payload");
                }
                ObjectNode spec = obj.withObject("/spec");
                ObjectNode template = spec.withObject("/template");
                ObjectNode meta = template.withObject("/metadata");
                ObjectNode annotations = meta.withObject("/annotations");
                annotations.put("kubectl.kubernetes.io/restartedAt", Instant.now().toString());
                executeRequest("PUT", path, mapper.writeValueAsString(obj), activeSkipTls);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    statusStrip.success(I18n.get("devtools.done"));
                    onFinished.run();
                } catch (Exception ex) {
                    String err = Errors.describeRoot(ex);
                    statusStrip.error(err);
                    UIUtils.error(getView(), err);
                }
            }
        }.execute();
    }

    private void installResourceMenus() {
        attachTablePopup(podTable, () -> viewResourceYaml("pods", podTable),
                item(yamlPodBtn.getText(), () -> viewResourceYaml("pods", podTable)),
                item(logPodBtn.getText(), this::viewPodLogs),
                item(execPodBtn.getText(), this::execPod),
                item(eventsPodBtn.getText(), () -> viewResourceEvents(podTable)),
                item(delPodBtn.getText(), () -> deleteResource("pods", podTable, this::loadPods)));
        attachTablePopup(deployTable, () -> viewResourceYaml("deployments", deployTable),
                item(yamlDeployBtn.getText(), () -> viewResourceYaml("deployments", deployTable)),
                item(scaleDeployBtn.getText(), () -> scaleDeployment("deployments", deployTable)),
                item(restartDeployBtn.getText(), () -> rolloutRestart("deployments", deployTable, this::loadDeployments)),
                item(delDeployBtn.getText(), () -> deleteResource("deployments", deployTable, this::loadDeployments)));
        attachTablePopup(statefulSetTable, () -> viewResourceYaml("statefulsets", statefulSetTable),
                item(yamlStatefulSetBtn.getText(), () -> viewResourceYaml("statefulsets", statefulSetTable)),
                item(scaleStatefulSetBtn.getText(), () -> scaleDeployment("statefulsets", statefulSetTable)),
                item(restartStatefulSetBtn.getText(), () -> rolloutRestart("statefulsets", statefulSetTable, this::loadStatefulSets)),
                item(delStatefulSetBtn.getText(), () -> deleteResource("statefulsets", statefulSetTable, this::loadStatefulSets)));
        attachTablePopup(daemonSetTable, () -> viewResourceYaml("daemonsets", daemonSetTable),
                item(yamlDaemonSetBtn.getText(), () -> viewResourceYaml("daemonsets", daemonSetTable)),
                item(restartDaemonSetBtn.getText(), () -> rolloutRestart("daemonsets", daemonSetTable, this::loadDaemonSets)),
                item(delDaemonSetBtn.getText(), () -> deleteResource("daemonsets", daemonSetTable, this::loadDaemonSets)));
        attachTablePopup(cronJobTable, () -> viewResourceYaml("cronjobs", cronJobTable),
                item(yamlCronJobBtn.getText(), () -> viewResourceYaml("cronjobs", cronJobTable)),
                item(delCronJobBtn.getText(), () -> deleteResource("cronjobs", cronJobTable, this::loadCronJobs)));
        attachTablePopup(svcTable, () -> viewResourceYaml("services", svcTable),
                item(yamlSvcBtn.getText(), () -> viewResourceYaml("services", svcTable)),
                item(delSvcBtn.getText(), () -> deleteResource("services", svcTable, this::loadServices)));
        attachTablePopup(cmTable, () -> viewResourceYaml("configmaps", cmTable),
                item(yamlCmBtn.getText(), () -> viewResourceYaml("configmaps", cmTable)),
                item(delCmBtn.getText(), () -> deleteResource("configmaps", cmTable, this::loadConfigMaps)));
        attachTablePopup(secretTable, () -> viewResourceYaml("secrets", secretTable),
                item(yamlSecretBtn.getText(), () -> viewResourceYaml("secrets", secretTable)),
                item(delSecretBtn.getText(), () -> deleteResource("secrets", secretTable, this::loadSecrets)));
        attachTablePopup(nodeTable, () -> viewResourceYaml("nodes", nodeTable),
                item(yamlNodeBtn.getText(), () -> viewResourceYaml("nodes", nodeTable)));
    }

    private static JMenuItem item(String title, Runnable action) {
        JMenuItem mi = new JMenuItem(title);
        mi.addActionListener(e -> action.run());
        return mi;
    }

    private static void attachTablePopup(JTable table, Runnable onDoubleClick, JMenuItem... items) {
        JPopupMenu menu = new JPopupMenu();
        for (JMenuItem it : items) {
            menu.add(it);
        }
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int row = table.rowAtPoint(e.getPoint());
                    if (row >= 0) {
                        table.setRowSelectionInterval(row, row);
                        onDoubleClick.run();
                    }
                }
            }

            @Override
            public void mousePressed(java.awt.event.MouseEvent e) { showIfPopup(e); }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) { showIfPopup(e); }

            private void showIfPopup(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = table.rowAtPoint(e.getPoint());
                if (row >= 0) {
                    table.setRowSelectionInterval(row, row);
                    menu.show(e.getComponent(), e.getX(), e.getY());
                }
            }
        });
    }

    /**
     * 按文档顺序应用多文档清单，返回成功应用的资源数。所有文档在发出第一个请求前就已校验完毕；
     * 某个资源应用失败时，异常信息会指出是第几个、哪个资源，此前的资源已经生效。
     *
     * @param namespace 在 EDT 上读取的当前命名空间；后台线程不再读取界面控件
     */
    private int applyResourceYaml(String yamlText, String namespace) throws Exception {
        List<KubernetesResourceApplyService.ApplyPlan> plans = resourceApplyService.prepareAll(yamlText, namespace);
        for (int i = 0; i < plans.size(); i++) {
            KubernetesResourceApplyService.ApplyPlan plan = plans.get(i);
            try {
                applyPlan(plan);
            } catch (Exception error) {
                throw new IllegalStateException(I18n.get("tool.k8s.apply.partialFailure",
                        i + 1, plans.size(), plan.resourceName(), i, Errors.describeRoot(error)), error);
            }
        }
        return plans.size();
    }

    private void applyPlan(KubernetesResourceApplyService.ApplyPlan plan) throws Exception {
        String resourcePath = plan.resourcePath();
        String collectionPath = plan.collectionPath();

        boolean exists = false;
        try {
            executeRequest("GET", resourcePath, null, activeSkipTls);
            exists = true;
        } catch (Exception ex) {
            if (ex.getMessage() != null && ex.getMessage().contains("HTTP 404")) {
                exists = false;
            } else {
                throw ex;
            }
        }

        if (exists) {
            String existingJson = executeRequest("GET", resourcePath, null, activeSkipTls);
            String putBody = resourceApplyService.updateResourceVersion(plan, existingJson);
            
            executeRequest("PUT", resourcePath, putBody, activeSkipTls);
        } else {
            executeRequest("POST", collectionPath, plan.jsonBody(), activeSkipTls);
        }
    }
}
