package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.security.domain.CertUtils;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.feature.security.infra.acme.AcmeChallengeHelper;
import com.aqishi.toolbox.feature.security.infra.acme.AcmeClient;
import com.aqishi.toolbox.feature.security.infra.acme.AcmeException;
import com.aqishi.toolbox.feature.security.infra.acme.AcmeIssuance;
import com.aqishi.toolbox.feature.security.infra.acme.AcmePoller;
import com.aqishi.toolbox.feature.security.infra.acme.AcmeProblem;
import com.aqishi.toolbox.feature.security.infra.acme.ChallengeProvisioner;
import com.aqishi.toolbox.feature.security.infra.acme.ChallengeProvisioners;
import com.aqishi.toolbox.feature.security.infra.acme.CloudflareDnsProvider;
import com.aqishi.toolbox.feature.security.infra.acme.DnsTxtLookup;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 证书管理面板：根证书创建、证书签发、证书解析、免费证书自动申请。
 */
public class CertPanel extends ToolPanel implements ManagedResourceOwner {

    // ==================== 通用组件 ====================
    private static final String[] KEY_ALG_ITEMS = CertUtils.KEY_ALGORITHMS;

    private JTabbedPane mainTabs;
    private StatusStrip statusStrip;

    // ==================== Tab 1: 创建根证书 ====================
    private JComboBox<String> rootAlgCombo;
    private JTextField rootCnField, rootOField, rootOuField, rootLField, rootStField, rootCField;
    private JSpinner rootYearsSpinner;
    private JTextArea rootCertOut, rootKeyOut;

    // ==================== Tab 2: 签发证书 ====================
    private JTextArea signCaCertArea, signCaKeyArea;
    private JComboBox<String> signAlgCombo;
    private JTextField signCnField, signOField, signOuField, signLField, signStField, signCField;
    private JTextField signSanField;
    private JSpinner signYearsSpinner;
    private JTextArea signCertOut, signKeyOut;
    /** 国密双证书：勾选后多签发一张 SM2 加密证书，输出区多出一行。 */
    private JCheckBox signDualCheck;
    private JTextArea encCertOut, encKeyOut;
    private Card outCertCard, outKeyCard;
    private JPanel signGrid, caRow, outRow, encRow;

    // ==================== Tab 3: 证书解析 ====================
    private JTextArea parseInputArea;
    private JTextArea parseOutputArea;

    // ==================== Tab 4: 免费证书申请 ====================
    private JComboBox<String> acmeCaCombo;
    private JTextField acmeCustomCaUrlField;
    private JTextField acmeEmailField;
    private JTextField acmeDomainsField;
    private JComboBox<String> acmeChallengeCombo;
    private JTextField acmeCfTokenField;
    private JTextField acmeHttpPortField;
    private JTextField acmeWebDirField;
    private JComboBox<String> acmeKeyAlgCombo;

    private JButton step1Btn;
    private JButton step2Btn;
    /** Cancels a running validation, or abandons a prepared order (and removes its records). */
    private JButton acmeCancelBtn;
    private javax.swing.Timer step2Timer;
    private int step2CountdownSeconds;

    private JTextArea acmeLogArea;
    private JTextArea acmeCertOut, acmeKeyOut;

    // ACME 运行过程中的状态数据
    private KeyPair currentAccountKeyPair;
    private KeyPair currentDomainKeyPair;
    private AcmeClient currentAcmeClient;
    private AcmeClient.AcmeOrder currentOrder;
    private List<AcmeClient.AcmeChallenge> currentChallenges;
    private List<String> currentDomainList;
    /** Prepared order whose provisioned records/files still have to be cleaned up; {@code null} when none. */
    private volatile AcmeIssuance currentIssuance;
    private final AtomicBoolean acmeCancelRequested = new AtomicBoolean();
    private volatile Thread acmeWorker;

    public CertPanel() {
        super(ToolCatalog.CERT_MANAGEMENT);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        // 四类工作差别很大，保留标签页；标签外观交给全局主题，这里只去掉自带描边
        mainTabs = new JTabbedPane();
        mainTabs.setBorder(null);
        mainTabs.addTab("创建根证书", buildRootCaTab());
        mainTabs.addTab("签发证书", buildSignTab());
        mainTabs.addTab("证书解析", buildParseTab());
        mainTabs.addTab("免费证书申请", buildAcmeTab());

        root.add(mainTabs, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    /** 标签页内容容器：补一层比 page() 更薄的内边距，纵向留出卡片间距 */
    private static JPanel tabBody() {
        JPanel body = Layouts.box(0, Tokens.SPACE_LG);
        body.setBorder(KitBorders.padding(Tokens.SPACE_MD));
        return body;
    }

    // ================================================================
    //  Tab 1: 创建根证书
    // ================================================================
    private JComponent buildRootCaTab() {
        JPanel p = tabBody();

        rootAlgCombo = Fields.combo(KEY_ALG_ITEMS, 160);
        rootCnField = Fields.text("My Root CA");
        rootOField = Fields.text("My Org");
        rootOuField = Fields.text("Security");
        rootLField = Fields.text("");
        rootStField = Fields.text("");
        rootCField = Fields.text("CN");
        rootYearsSpinner = Fields.spinner(10, 1, 100, 1);

        // 主体信息共 8 项，排成两列：单列 8 行会把下面的证书 / 私钥输出挤到看不见，
        // 而卡片横向是富余的。下拉框与微调器用 rowCompact，不拉满整列。
        FormGrid left = new FormGrid();
        left.rowCompact("密钥算法：", rootAlgCombo);
        left.row("通用名称", rootCnField);
        left.row("组织", rootOField);
        left.row("部门", rootOuField);
        left.glue();

        FormGrid right = new FormGrid();
        right.row("城市", rootLField);
        right.row("省份", rootStField);
        right.row("国家代码", rootCField);
        right.rowCompact("有效期", Layouts.wrapRow(Tokens.SPACE_SM, 0, rootYearsSpinner, Fields.caption("年")));
        right.glue();

        JButton createBtn = Buttons.primary("生成根证书");
        JButton clearBtn = Buttons.ghost("清空");

        JPanel rootConfigBody = Layouts.box(0, Tokens.SPACE_SM);
        rootConfigBody.add(Layouts.columns(Tokens.SPACE_XL, left, right), BorderLayout.CENTER);
        rootConfigBody.add(sm2Hint(rootAlgCombo), BorderLayout.SOUTH);

        Card config = Card.collapsible("根证书配置");
        config.setContent(rootConfigBody);
        config.addHeaderAction(clearBtn);
        config.addHeaderAction(createBtn);

        // ===== 输出：证书与私钥等宽并排，下载与复制动作放各自卡片标题右侧 =====
        rootCertOut = Fields.output(8, 30);
        rootKeyOut = Fields.output(8, 30);

        JButton useAsCaBtn = Buttons.snug(I18n.get("security.cert.useAsCa"), WorkbenchIcons.swap());
        useAsCaBtn.setToolTipText(I18n.get("security.cert.useAsCaTip"));
        useAsCaBtn.addActionListener(e -> copyRootToSignCa());

        JButton rootCertCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(rootCertCopyBtn, rootCertOut::getText, statusStrip);
        JButton rootCertDlBtn = Buttons.secondary("下载证书");
        rootCertDlBtn.addActionListener(e -> downloadPem(rootCertOut.getText(), "root-ca.crt"));

        JButton rootKeyCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(rootKeyCopyBtn, rootKeyOut::getText, statusStrip);
        JButton rootKeyDlBtn = Buttons.secondary("下载私钥");
        rootKeyDlBtn.addActionListener(e -> downloadPem(rootKeyOut.getText(), "root-ca.key"));

        Card certCard = Card.flush("证书");
        certCard.setContent(Fields.scroll(rootCertOut));
        certCard.addHeaderAction(useAsCaBtn);
        certCard.addHeaderAction(rootCertCopyBtn);
        certCard.addHeaderAction(rootCertDlBtn);

        Card keyCard = Card.flush("私钥");
        keyCard.setContent(Fields.scroll(rootKeyOut));
        keyCard.addHeaderAction(rootKeyCopyBtn);
        keyCard.addHeaderAction(rootKeyDlBtn);

        p.add(config, BorderLayout.NORTH);
        p.add(Layouts.columns(Tokens.SPACE_LG, certCard, keyCard), BorderLayout.CENTER);

        createBtn.addActionListener(e -> doCreateRootCa());
        clearBtn.addActionListener(e -> {
            rootCertOut.setText("");
            rootKeyOut.setText("");
        });

        return p;
    }

    // ================================================================
    //  Tab 2: 签发证书
    // ================================================================
    private JComponent buildSignTab() {
        JPanel p = tabBody();

        signAlgCombo = Fields.combo(KEY_ALG_ITEMS, 160);
        signCnField = Fields.text("myserver.example.com");
        signOField = Fields.text("My Org");
        signOuField = Fields.text("IT");
        signLField = Fields.text("");
        signStField = Fields.text("");
        signCField = Fields.text("CN");
        signSanField = Fields.text("DNS:example.com, DNS:*.example.com, IP:192.168.1.1");
        signYearsSpinner = Fields.spinner(2, 1, 50, 1);

        FormGrid left = new FormGrid();
        signDualCheck = Fields.check(I18n.get("tool.cert.sm2.dual"), false);
        signDualCheck.setToolTipText(I18n.get("tool.cert.sm2.dual.tip"));
        signDualCheck.setEnabled(false);
        left.rowCompact("密钥算法：", Layouts.wrapRow(Tokens.SPACE_SM, 0, signAlgCombo, signDualCheck));
        left.row("通用名称：", signCnField);
        left.row("组织：", signOField);
        left.row("部门：", signOuField);
        left.glue();

        FormGrid right = new FormGrid();
        right.row("城市：", signLField);
        right.row("省份：", signStField);
        right.row("国家代码：", signCField);
        right.rowCompact("有效期：", Layouts.wrapRow(Tokens.SPACE_SM, 0, signYearsSpinner, Fields.caption("年")));
        right.glue();

        // 主题备用名往往是一长串，横跨整行而不是挤在半列里
        FormGrid sanForm = new FormGrid();
        sanForm.row("主题备用名：", signSanField);

        JPanel configBody = Layouts.box(0, Tokens.SPACE_SM);
        configBody.add(Layouts.columns(Tokens.SPACE_XL, left, right), BorderLayout.NORTH);
        JPanel sanAndHint = Layouts.box(0, Tokens.SPACE_SM);
        sanAndHint.add(sanForm, BorderLayout.CENTER);
        sanAndHint.add(sm2Hint(signAlgCombo), BorderLayout.SOUTH);
        configBody.add(sanAndHint, BorderLayout.SOUTH);

        JButton signBtn = Buttons.primary("签发证书");

        Card config = Card.collapsible("新证书配置");
        config.setContent(configBody);
        config.addHeaderAction(signBtn);

        // ===== CA 凭证（输入）与签发结果（输出）：四块 PEM 排成 2×2，等宽等高 =====
        signCaCertArea = Fields.area(6, 30);
        signCaKeyArea = Fields.area(6, 30);
        DropZones.installSingleFileDrop(signCaCertArea, path -> loadPemFile(path, signCaCertArea));
        DropZones.installSingleFileDrop(signCaKeyArea, path -> loadPemFile(path, signCaKeyArea));

        Card caCertCard = Card.flush("CA 证书");
        caCertCard.setContent(Fields.scroll(signCaCertArea));

        Card caKeyCard = Card.flush("CA 私钥");
        caKeyCard.setContent(Fields.scroll(signCaKeyArea));

        signCertOut = Fields.output(6, 30);
        signKeyOut = Fields.output(6, 30);

        JButton signCertCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(signCertCopyBtn, signCertOut::getText, statusStrip);
        JButton signCertDlBtn = Buttons.secondary("下载证书");
        signCertDlBtn.addActionListener(e -> downloadPem(signCertOut.getText(), "server.crt"));

        JButton signKeyCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(signKeyCopyBtn, signKeyOut::getText, statusStrip);
        JButton signKeyDlBtn = Buttons.secondary("下载私钥");
        signKeyDlBtn.addActionListener(e -> downloadPem(signKeyOut.getText(), "server.key"));

        outCertCard = Card.flush(I18n.get("tool.cert.out.cert"));
        outCertCard.setContent(Fields.scroll(signCertOut));
        outCertCard.addHeaderAction(signCertCopyBtn);
        outCertCard.addHeaderAction(signCertDlBtn);

        outKeyCard = Card.flush(I18n.get("tool.cert.out.key"));
        outKeyCard.setContent(Fields.scroll(signKeyOut));
        outKeyCard.addHeaderAction(signKeyCopyBtn);
        outKeyCard.addHeaderAction(signKeyDlBtn);

        encCertOut = Fields.output(6, 30);
        encKeyOut = Fields.output(6, 30);
        JButton encCertCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(encCertCopyBtn, encCertOut::getText, statusStrip);
        JButton encCertDlBtn = Buttons.secondary(I18n.get("tool.cert.btn.downloadCert"));
        encCertDlBtn.addActionListener(e -> downloadPem(encCertOut.getText(), "server_enc.crt"));
        JButton encKeyCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(encKeyCopyBtn, encKeyOut::getText, statusStrip);
        JButton encKeyDlBtn = Buttons.secondary(I18n.get("tool.cert.btn.downloadKey"));
        encKeyDlBtn.addActionListener(e -> downloadPem(encKeyOut.getText(), "server_enc.key"));

        Card encCertCard = Card.flush(I18n.get("tool.cert.out.encCert"));
        encCertCard.setContent(Fields.scroll(encCertOut));
        encCertCard.addHeaderAction(encCertCopyBtn);
        encCertCard.addHeaderAction(encCertDlBtn);
        Card encKeyCard = Card.flush(I18n.get("tool.cert.out.encKey"));
        encKeyCard.setContent(Fields.scroll(encKeyOut));
        encKeyCard.addHeaderAction(encKeyCopyBtn);
        encKeyCard.addHeaderAction(encKeyDlBtn);

        caRow = Layouts.columns(Tokens.SPACE_LG, caCertCard, caKeyCard);
        outRow = Layouts.columns(Tokens.SPACE_LG, outCertCard, outKeyCard);
        encRow = Layouts.columns(Tokens.SPACE_LG, encCertCard, encKeyCard);
        signGrid = Layouts.box();
        layoutSignOutputs(false);

        p.add(config, BorderLayout.NORTH);
        p.add(signGrid, BorderLayout.CENTER);

        signBtn.addActionListener(e -> doSignCertificate());
        // 双证书只对 SM2 叶子有意义：切到其它算法时取消勾选并收起加密证书一行
        signAlgCombo.addActionListener(e -> {
            boolean sm2 = isSm2Selected();
            signDualCheck.setEnabled(sm2);
            if (!sm2 && signDualCheck.isSelected()) {
                signDualCheck.setSelected(false);
                layoutSignOutputs(false);
            }
        });
        signDualCheck.addActionListener(e -> layoutSignOutputs(signDualCheck.isSelected()));

        return p;
    }

    // ================================================================
    //  Tab 3: 证书解析
    // ================================================================
    private JComponent buildParseTab() {
        JPanel p = tabBody();

        parseInputArea = Fields.area(10, 50);
        CodeEditor parseInputEditor = CodeEditor.wrap(parseInputArea, true)
                .enableFileDrop(2_000_000, statusStrip::error);

        JButton parseBtn = Buttons.primary("解析证书");
        JButton loadExampleBtn = Buttons.secondary("载入示例");
        JButton clearBtn2 = Buttons.ghost("清空");

        Card inputCard = Card.flush("粘贴证书内容");
        inputCard.setContent(parseInputEditor);
        inputCard.addHeaderAction(clearBtn2);
        inputCard.addHeaderAction(loadExampleBtn);
        inputCard.addHeaderAction(parseBtn);

        parseOutputArea = Fields.output(12, 50);
        parseOutputArea.setText(I18n.get("security.cert.parseHint"));

        JButton parseCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(parseCopyBtn, parseOutputArea::getText, statusStrip);
        JButton parseDlBtn = Buttons.secondary("下载报告");
        parseDlBtn.addActionListener(e -> downloadText(parseOutputArea.getText(), "cert-report.txt"));

        Card outputCard = Card.flush("解析结果");
        outputCard.setContent(Fields.scroll(parseOutputArea));
        outputCard.addHeaderAction(parseCopyBtn);
        outputCard.addHeaderAction(parseDlBtn);

        p.add(inputCard, BorderLayout.NORTH);
        p.add(outputCard, BorderLayout.CENTER);

        parseBtn.addActionListener(e -> doParse());
        loadExampleBtn.addActionListener(e -> loadExampleCert());
        clearBtn2.addActionListener(e -> {
            parseInputArea.setText("");
            parseOutputArea.setText("");
        });

        return p;
    }

    // ================================================================
    //  Tab 4: 免费证书申请
    // ================================================================
    private JComponent buildAcmeTab() {
        JPanel p = tabBody();

        String[] caOptions = {"Let's Encrypt 生产环境", "Let's Encrypt 测试环境", "ZeroSSL", "自定义 Directory URL"};
        acmeCaCombo = Fields.combo(caOptions, 200);

        acmeCustomCaUrlField = Fields.text("https://acme-v02.api.letsencrypt.org/directory");
        acmeCustomCaUrlField.setEnabled(false);

        acmeEmailField = Fields.text("admin@example.com");
        acmeDomainsField = Fields.text("example.com, *.example.com");

        String[] challengeOptions = {
                "DNS-01 自动验证",
                "DNS-01 手动验证",
                "HTTP-01 内置服务",
                "HTTP-01 目录写入"
        };
        acmeChallengeCombo = Fields.combo(challengeOptions, 200);

        JPasswordField tokenInput = new JPasswordField();
        tokenInput.setFont(Tokens.fontMono());
        tokenInput.setToolTipText("请提供具有 Zone.DNS 权限的 Cloudflare API Token");
        acmeCfTokenField = tokenInput;
        char defaultEcho = tokenInput.getEchoChar();
        JToggleButton showTokenBtn = new JToggleButton(WorkbenchIcons.eye(false));
        showTokenBtn.setToolTipText(I18n.get("security.cert.tokenShowHide"));
        showTokenBtn.addActionListener(e -> tokenInput.setEchoChar(showTokenBtn.isSelected() ? (char) 0 : defaultEcho));
        JPanel tokenRow = Layouts.box(Tokens.SPACE_XS, 0);
        tokenRow.add(acmeCfTokenField, BorderLayout.CENTER);
        tokenRow.add(showTokenBtn, BorderLayout.EAST);

        acmeHttpPortField = Fields.text("80");
        acmeHttpPortField.setEnabled(false);
        acmeWebDirField = Fields.text("/var/www/html");
        acmeWebDirField.setEnabled(false);

        acmeKeyAlgCombo = Fields.combo(new String[]{"RSA 2048", "RSA 4096", "EC P-256"}, 160);

        // 配置项排成两列，左列是「选什么」，右列是「填什么」
        FormGrid caCol = new FormGrid();
        caCol.rowCompact("CA 机构服务：", acmeCaCombo);
        caCol.row("联系 Email：", acmeEmailField);
        caCol.rowCompact("域名验证方式：", acmeChallengeCombo);
        caCol.rowCompact("域名密钥算法：", acmeKeyAlgCombo);
        caCol.glue();

        FormGrid domainCol = new FormGrid();
        domainCol.row("自定义 Directory：", acmeCustomCaUrlField);
        domainCol.row("申请域名：", acmeDomainsField);
        domainCol.row("Cloudflare Token：", tokenRow);
        domainCol.glue();

        // 两个 HTTP-01 参数同属一项，横跨整行放得下，不必挤进半列
        FormGrid httpForm = new FormGrid();
        // 显式给 wrapRow 传 vgap=0：它回报的首选高度没把 FlowLayout 上下两道 vgap 算进去，
        // 用默认间距时单行会比实际需要矮一截，行内输入框的底边会被卡片裁掉
        httpForm.row("HTTP-01 参数：", Layouts.wrapRow(Tokens.SPACE_SM, 0,
                Fields.label("内置端口:"), acmeHttpPortField,
                Fields.label("Web根目录:"), acmeWebDirField));

        JPanel configBody = Layouts.box(0, Tokens.SPACE_SM);
        configBody.add(Layouts.columns(Tokens.SPACE_XL, caCol, domainCol), BorderLayout.NORTH);
        configBody.add(httpForm, BorderLayout.SOUTH);

        step1Btn = Buttons.primary(I18n.get("tool.cert.acme.step1"));
        // 先按倒计时文案定宽再换回正式文案，否则计时中的 "(15s)" 会把按钮文字挤掉
        step2Btn = Buttons.primary(I18n.get("tool.cert.acme.step2.counting", 15));
        step2Btn.setText(I18n.get("tool.cert.acme.step2"));
        acmeCancelBtn = Buttons.ghost(I18n.get("tool.cert.acme.cancel"));
        acmeCancelBtn.setEnabled(false);
        acmeCancelBtn.setToolTipText(I18n.get("tool.cert.acme.cancel.tip"));
        JButton clearAcmeBtn = Buttons.ghost(I18n.get("tool.cert.acme.clear"));
        step2Btn.setEnabled(false);

        Card step2Card = Card.titled(I18n.get("tool.cert.acme.step2.card"));
        step2Card.setContent(Fields.caption(I18n.get("tool.cert.acme.step2.hint")));
        step2Card.addHeaderAction(acmeCancelBtn);
        step2Card.addHeaderAction(step2Btn);

        Card step1Card = Card.collapsible("第 1 步：自动化申请配置",
                "填好 CA、域名与验证方式后提交，随后按日志里的指引完成域名验证部署");
        step1Card.setContent(configBody);
        step1Card.addHeaderAction(step1Btn);

        // ===== 日志：铺满型卡片吃掉剩余空间，整个流程都靠它反馈 =====
        acmeLogArea = Fields.output(10, 60);
        Card logCard = Card.flush("申请流程与日志控制台");
        logCard.setContent(Fields.scroll(acmeLogArea));
        logCard.addHeaderAction(clearAcmeBtn);

        // ===== 签发结果 =====
        acmeCertOut = Fields.output(3, 30);
        acmeKeyOut = Fields.output(3, 30);

        JButton acmeCertCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(acmeCertCopyBtn, acmeCertOut::getText, statusStrip);
        JButton acmeCertDlBtn = Buttons.secondary("下载证书");
        acmeCertDlBtn.addActionListener(e -> {
            String prefix = buildDefaultCertFileNamePrefix();
            downloadPem(acmeCertOut.getText(), prefix + ".pem");
        });

        JButton acmeKeyCopyBtn = Buttons.snug(I18n.get("security.cert.copyPem"), WorkbenchIcons.copy());
        Buttons.bindCopy(acmeKeyCopyBtn, acmeKeyOut::getText, statusStrip);
        JButton acmeKeyDlBtn = Buttons.secondary("下载私钥");
        acmeKeyDlBtn.addActionListener(e -> {
            String prefix = buildDefaultCertFileNamePrefix();
            downloadPem(acmeKeyOut.getText(), prefix + ".key");
        });

        JButton acmeZipDlBtn = Buttons.secondary("一键打包下载");
        acmeZipDlBtn.addActionListener(e -> {
            String prefix = buildDefaultCertFileNamePrefix();
            downloadCertZip(acmeCertOut.getText(), acmeKeyOut.getText(), prefix + ".zip");
        });

        Card acmeCertCard = Card.flush("证书");
        acmeCertCard.setContent(Fields.scroll(acmeCertOut));
        acmeCertCard.addHeaderAction(acmeZipDlBtn);
        acmeCertCard.addHeaderAction(acmeCertCopyBtn);
        acmeCertCard.addHeaderAction(acmeCertDlBtn);

        Card acmeKeyCard = Card.flush("私钥");
        acmeKeyCard.setContent(Fields.scroll(acmeKeyOut));
        acmeKeyCard.addHeaderAction(acmeKeyCopyBtn);
        acmeKeyCard.addHeaderAction(acmeKeyDlBtn);

        JPanel acmeResults = Layouts.columns(Tokens.SPACE_LG, acmeCertCard, acmeKeyCard);
        // 结果区允许收得很矮：流程进行中真正要盯的是日志，证书内容随时可以往上拖开
        acmeResults.setMinimumSize(new Dimension(0, Tokens.CONTROL_HEIGHT * 2));

        // 两张步骤卡片放进滚动区：窗口矮的时候它们可以让出高度给日志，
        // 否则「配置永远按首选高度铺满」会把日志和结果一起顶出可视区域。
        final JScrollPane stepsScroll = Fields.scrollTransparent(
                new WidthTrackingBody(Layouts.stack(Tokens.SPACE_LG, step1Card, step2Card)));
        stepsScroll.setMinimumSize(new Dimension(0, Tokens.CONTROL_HEIGHT * 3));

        final JComponent logAndResults = Layouts.splitVertical(logCard, acmeResults, 0.7);
        // 权重 0：窗口变高时多出来的空间全部给日志与结果，步骤卡片保持自身高度
        final JSplitPane acmeSplit = Layouts.splitVertical(stepsScroll, logAndResults, 0.0);

        // JSplitPane 的初始分隔位置是按权重瓜分整块高度算的，不看首选尺寸：
        // 不干预的话步骤区要么被压成一条缝、要么留出大片空白。等它第一次拿到真实高度后，
        // 把分隔条放到「两张步骤卡片刚好完整显示」的位置，并保证日志与结果至少留出最小高度。
        acmeSplit.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                acmeSplit.removeComponentListener(this);
                int wanted = stepsScroll.getPreferredSize().height;
                int room = acmeSplit.getHeight() - acmeSplit.getDividerSize()
                        - logAndResults.getMinimumSize().height;
                acmeSplit.setDividerLocation(Math.max(0, Math.min(wanted, room)));
            }
        });
        p.add(acmeSplit, BorderLayout.CENTER);

        // 事件监听
        acmeCaCombo.addActionListener(e -> {
            boolean isCustom = acmeCaCombo.getSelectedIndex() == 3;
            acmeCustomCaUrlField.setEnabled(isCustom);
        });

        acmeChallengeCombo.addActionListener(e -> {
            int idx = acmeChallengeCombo.getSelectedIndex();
            acmeCfTokenField.setEnabled(idx == 0);
            acmeHttpPortField.setEnabled(idx == 2);
            acmeWebDirField.setEnabled(idx == 3);
        });

        step1Btn.addActionListener(e -> {
            step1Btn.setEnabled(false);
            stopStep2Countdown();
            acmeCancelBtn.setEnabled(false);
            Thread step1Worker = new Thread(() -> {
                try {
                    boolean ok = doAcmeStep1();
                    SwingUtilities.invokeLater(() -> {
                        step1Btn.setEnabled(true);
                        if (ok) {
                            acmeCancelBtn.setEnabled(true);
                            startStep2Countdown();
                        }
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> step1Btn.setEnabled(true));
                }
            }, "acme-step1");
            step1Worker.setDaemon(true);
            step1Worker.start();
        });

        step2Btn.addActionListener(e -> {
            stopStep2Countdown();
            step1Btn.setEnabled(false);
            acmeCancelBtn.setEnabled(true);
            acmeCancelRequested.set(false);
            Thread worker = new Thread(() -> {
                try {
                    doAcmeStep2();
                } finally {
                    acmeWorker = null;
                    // 订单已用完（成功、失败或取消都一样），需重新从第 1 步开始
                    SwingUtilities.invokeLater(() -> {
                        step1Btn.setEnabled(true);
                        acmeCancelBtn.setEnabled(false);
                    });
                }
            }, "acme-step2");
            worker.setDaemon(true);
            acmeWorker = worker;
            worker.start();
        });

        acmeCancelBtn.addActionListener(e -> requestAcmeCancel());

        clearAcmeBtn.addActionListener(e -> {
            acmeLogArea.setText("");
            acmeCertOut.setText("");
            acmeKeyOut.setText("");
            requestAcmeCancel();
        });

        return p;
    }

    /**
     * 宽度跟随视口的滚动内容容器。
     *
     * <p>默认的 {@link JScrollPane} 会按内容首选宽度铺开并弹出横向滚动条，
     * 但卡片里的表单本来就能自适应宽度，横向滚动纯属打扰；这里让内容宽度跟着视口走，
     * 只在纵向不够时滚动。内容挂在 NORTH，卡片被拉高时也不会跟着抻长。</p>
     */
    private static final class WidthTrackingBody extends JPanel implements Scrollable {

        WidthTrackingBody(Component content) {
            super(new BorderLayout());
            setOpaque(false);
            add(content, BorderLayout.NORTH);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return 64;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    private void startStep2Countdown() {
        if (step2Timer != null && step2Timer.isRunning()) {
            step2Timer.stop();
        }
        step2CountdownSeconds = 15;
        step2Btn.setEnabled(false);
        step2Btn.setText(I18n.get("tool.cert.acme.step2.counting", step2CountdownSeconds));

        step2Timer = new javax.swing.Timer(1000, e -> {
            step2CountdownSeconds--;
            if (step2CountdownSeconds > 0) {
                step2Btn.setText(I18n.get("tool.cert.acme.step2.counting", step2CountdownSeconds));
            } else {
                step2Timer.stop();
                step2Btn.setEnabled(true);
                step2Btn.setText(I18n.get("tool.cert.acme.step2"));
            }
        });
        step2Timer.start();
    }

    /** Stops the countdown and leaves step 2 disabled (EDT only). */
    private void stopStep2Countdown() {
        if (step2Timer != null && step2Timer.isRunning()) {
            step2Timer.stop();
        }
        step2Btn.setEnabled(false);
        step2Btn.setText(I18n.get("tool.cert.acme.step2"));
    }

    /**
     * Cancel button / clear: stops a running step 2 (the worker cleans up itself), or
     * abandons a prepared order and removes its TXT records / challenge files in the background.
     */
    private void requestAcmeCancel() {
        stopStep2Countdown();
        acmeCancelBtn.setEnabled(false);
        acmeCancelRequested.set(true);
        Thread worker = acmeWorker;
        if (worker != null && worker.isAlive()) {
            appendAcmeLog(I18n.get("tool.cert.acme.log.cancelling"));
            worker.interrupt();
            return;
        }
        AcmeIssuance abandoned = currentIssuance;
        currentIssuance = null;
        if (abandoned != null && abandoned.isOpen()) {
            appendAcmeLog(I18n.get("tool.cert.acme.log.abandoned"));
            Thread cleanupThread = new Thread(abandoned::cleanup, "acme-cleanup");
            cleanupThread.setDaemon(true);
            cleanupThread.start();
        }
    }

    // ================================================================
    //  ACME 操作步骤实现
    // ================================================================

    private void appendAcmeLog(String msg) {
        SwingUtilities.invokeLater(() -> {
            acmeLogArea.append(msg + "\n");
            acmeLogArea.setCaretPosition(acmeLogArea.getDocument().getLength());
        });
    }

    private static void runOnEdt(Runnable action) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeAndWait(action);
        }
    }

    private boolean doAcmeStep1() {
        try {
            AtomicReference<String> directoryUrlRef = new AtomicReference<>();
            AtomicReference<String> emailRef = new AtomicReference<>();
            AtomicReference<String> rawDomainsRef = new AtomicReference<>();
            AtomicReference<String> domainKeyAlgRef = new AtomicReference<>();
            AtomicReference<Integer> challengeTypeIdxRef = new AtomicReference<>();
            AtomicReference<String> cfTokenRef = new AtomicReference<>();
            AtomicReference<String> httpPortRef = new AtomicReference<>();
            AtomicReference<String> webDirRef = new AtomicReference<>();

            runOnEdt(() -> {
                acmeLogArea.setText("");
                acmeCertOut.setText("");
                acmeKeyOut.setText("");

                int caIdx = acmeCaCombo.getSelectedIndex();
                if (caIdx == 0) directoryUrlRef.set(AcmeClient.LETSENCRYPT_PROD);
                else if (caIdx == 1) directoryUrlRef.set(AcmeClient.LETSENCRYPT_STAGE);
                else if (caIdx == 2) directoryUrlRef.set(AcmeClient.ZEROSSL_PROD);
                else directoryUrlRef.set(acmeCustomCaUrlField.getText().trim());

                emailRef.set(acmeEmailField.getText().trim());
                rawDomainsRef.set(acmeDomainsField.getText().trim());
                domainKeyAlgRef.set((String) acmeKeyAlgCombo.getSelectedItem());
                challengeTypeIdxRef.set(acmeChallengeCombo.getSelectedIndex());
                cfTokenRef.set(acmeCfTokenField.getText().trim());
                httpPortRef.set(acmeHttpPortField.getText().trim());
                webDirRef.set(acmeWebDirField.getText().trim());
            });

            // A previous order that was never validated still owns TXT records / files: remove them first.
            AcmeIssuance previous = currentIssuance;
            currentIssuance = null;
            if (previous != null) {
                previous.cleanup();
            }

            String directoryUrl = directoryUrlRef.get();
            String email = emailRef.get();
            String rawDomains = rawDomainsRef.get();
            if (rawDomains.isEmpty()) {
                appendAcmeLog("❌ 错误：申请域名不能为空！");
                return false;
            }

            String[] domainArr = rawDomains.split("[,\\s]+");
            currentDomainList = new ArrayList<>(Arrays.asList(domainArr));

            appendAcmeLog("=== 步骤 1: 开始准备申请免费证书 ===");
            appendAcmeLog("CA 接口地址: " + directoryUrl);
            appendAcmeLog("目标域名列表: " + currentDomainList);

            appendAcmeLog("生成 RSA 2048 账户密钥与域名私钥...");
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            currentAccountKeyPair = kpg.generateKeyPair();

            String domainKeyAlg = domainKeyAlgRef.get();
            int idxAlg = CertUtils.indexOfKeyAlg(domainKeyAlg);
            currentDomainKeyPair = CertUtils.generateKeyPair(idxAlg < 0 ? 0 : idxAlg);

            currentAcmeClient = new AcmeClient(directoryUrl);
            currentAcmeClient.setLogger(this::appendAcmeLog);

            currentAcmeClient.init();
            currentAcmeClient.registerAccount(currentAccountKeyPair, email);

            currentOrder = currentAcmeClient.createOrder(currentAccountKeyPair, currentDomainList);

            int challengeTypeIdx = challengeTypeIdxRef.get();
            String preferType = (challengeTypeIdx == 0 || challengeTypeIdx == 1) ? "dns-01" : "http-01";

            ChallengeProvisioner provisioner;
            if (challengeTypeIdx == 0) {
                String cfToken = cfTokenRef.get();
                if (cfToken.isEmpty()) {
                    appendAcmeLog(I18n.get("tool.cert.acme.error.noToken"));
                    return false;
                }
                appendAcmeLog(I18n.get("tool.cert.acme.log.dnsAdd"));
                provisioner = ChallengeProvisioners.dnsApi(CloudflareDnsProvider.forToken(cfToken),
                        DnsTxtLookup.system(), AcmePoller.propagationDefaults());
            } else if (challengeTypeIdx == 1) {
                provisioner = ChallengeProvisioners.manualDns(DnsTxtLookup.system(), AcmePoller.propagationDefaults());
            } else if (challengeTypeIdx == 2) {
                int port = Integer.parseInt(httpPortRef.get());
                appendAcmeLog(I18n.get("tool.cert.acme.log.httpServer", String.valueOf(port)));
                provisioner = ChallengeProvisioners.builtinHttp(port);
            } else {
                provisioner = ChallengeProvisioners.webRoot(webDirRef.get());
            }

            AcmeIssuance issuance = new AcmeIssuance(currentAcmeClient, currentAccountKeyPair,
                    provisioner, this::appendAcmeLog);
            currentIssuance = issuance;
            try {
                currentChallenges = issuance.prepare(currentOrder, preferType);
            } catch (Exception ex) {
                currentIssuance = null;
                throw ex;
            }

            if (challengeTypeIdx == 1) { // 手动验证：这里才拿得到 CA 给出的 TXT 值
                appendAcmeLog("\n=======================================================");
                appendAcmeLog(I18n.get("tool.cert.acme.log.manualHeader"));
                appendAcmeLog("=======================================================");
                for (AcmeClient.AcmeChallenge ch : currentChallenges) {
                    appendAcmeLog(I18n.get("tool.cert.acme.log.manualDomain", ch.domain));
                    appendAcmeLog(I18n.get("tool.cert.acme.log.manualHost", ch.dnsTxtRecordName));
                    appendAcmeLog(I18n.get("tool.cert.acme.log.manualValue", ch.dnsTxtRecordValue));
                }
                appendAcmeLog(I18n.get("tool.cert.acme.log.manualHint"));
            } else {
                appendAcmeLog(I18n.get("tool.cert.acme.log.step1Done"));
            }

            return true;
        } catch (Exception ex) {
            appendAcmeLog("\n" + I18n.get("tool.cert.acme.error.step1", describeAcmeError(ex)));
            return false;
        }
    }

    private void doAcmeStep2() {
        AcmeIssuance issuance = currentIssuance;
        if (issuance == null) {
            appendAcmeLog(I18n.get("tool.cert.acme.error.noOrder"));
            return;
        }
        try {
            appendAcmeLog("\n" + I18n.get("tool.cert.acme.log.step2Start"));
            String certPemChain = issuance.complete(currentDomainKeyPair, currentDomainList, acmeCancelRequested::get);

            String domainKeyPem = CertUtils.toPemPrivateKey(currentDomainKeyPair.getPrivate());

            SwingUtilities.invokeLater(() -> {
                acmeCertOut.setText(certPemChain);
                acmeKeyOut.setText(domainKeyPem);
            });

            appendAcmeLog("\n" + I18n.get("tool.cert.acme.log.issued"));
        } catch (Exception ex) {
            if (ex instanceof AcmeException ae && ae.reason() == AcmeException.Reason.CANCELLED) {
                appendAcmeLog("\n" + I18n.get("tool.cert.acme.error.cancelled"));
            } else {
                appendAcmeLog("\n" + I18n.get("tool.cert.acme.error.step2", describeAcmeError(ex)));
            }
        } finally {
            // 订单已终结（成功 / 失败 / 取消）：清理已在内部完成，这里只重置状态
            currentIssuance = null;
        }
    }

    /**
     * Localized, readable text for an ACME failure. ACME problem types map to
     * {@code tool.cert.acme.problem.<type>}; the server detail is always appended in brackets.
     */
    static String describeAcmeError(Throwable error) {
        if (!(error instanceof AcmeException acme)) {
            String message = error.getMessage();
            return message == null || message.isEmpty() ? error.getClass().getSimpleName() : message;
        }
        AcmeProblem problem = acme.problem();
        String cause = problem == null ? " [" + acme.getMessage() + "]" : ": " + describeProblem(acme, problem);
        switch (acme.reason()) {
            case SERVER_PROBLEM:
                return describeProblem(acme, problem);
            case AUTHORIZATION_INVALID:
                return I18n.get("tool.cert.acme.problem.authzInvalid", acme.subject()) + cause;
            case ORDER_INVALID:
                return I18n.get("tool.cert.acme.problem.orderInvalid") + cause;
            case TIMEOUT:
                return I18n.get("tool.cert.acme.problem.timeout") + cause;
            case CANCELLED:
                return I18n.get("tool.cert.acme.problem.cancelled");
            case CHALLENGE_UNAVAILABLE:
                return I18n.get("tool.cert.acme.problem.challengeUnavailable", acme.subject());
            case PROTOCOL:
                return I18n.get("tool.cert.acme.problem.protocol") + cause;
            default:
                return acme.getMessage();
        }
    }

    private static String describeProblem(AcmeException acme, AcmeProblem problem) {
        if (problem == null) {
            return acme.getMessage();
        }
        String key = "tool.cert.acme.problem." + problem.shortType();
        String localized = problem.isAcmeError() ? I18n.get(key) : key;
        StringBuilder text = new StringBuilder(localized.equals(key) ? problem.shortType() : localized);
        if (problem.is("rateLimited") && acme.retryAfter() != null) {
            text.append(' ').append(I18n.get("tool.cert.acme.problem.retryAfter",
                    String.valueOf(acme.retryAfter().getSeconds())));
        }
        return text.append(" [").append(problem.describe()).append(']').toString();
    }

    // ================================================================
    //  其它辅助操作实现
    // ================================================================

    private void runCertWorker(Callable<Runnable> backgroundTask,
                               Runnable onSuccess,
                               Consumer<Exception> onError) {
        if (SwingUtilities.isEventDispatchThread() && getView().isShowing()) {
            new SwingWorker<Runnable, Void>() {
                @Override
                protected Runnable doInBackground() throws Exception {
                    return backgroundTask.call();
                }

                @Override
                protected void done() {
                    try {
                        get().run();
                        if (onSuccess != null) onSuccess.run();
                    } catch (Exception ex) {
                        Throwable cause = ex instanceof ExecutionException && ex.getCause() != null
                                ? ex.getCause() : ex;
                        onError.accept(cause instanceof Exception e ? e : new RuntimeException(cause));
                    }
                }
            }.execute();
        } else {
            try {
                backgroundTask.call().run();
                if (onSuccess != null) onSuccess.run();
            } catch (Exception ex) {
                onError.accept(ex);
            }
        }
    }

    private void doCreateRootCa() {
        String alg = (String) rootAlgCombo.getSelectedItem();
        String cn = rootCnField.getText().trim();
        String o = rootOField.getText().trim();
        String ou = rootOuField.getText().trim();
        String l = rootLField.getText().trim();
        String st = rootStField.getText().trim();
        String c = rootCField.getText().trim();
        int years = (Integer) rootYearsSpinner.getValue();

        if (cn.isEmpty()) {
            UIUtils.error(rootCertOut, "通用名称不能为空");
            return;
        }

        runCertWorker(() -> {
            CertUtils.CertResult result = CertUtils.createRootCA(alg, cn, o, ou, l, st, c, years);
            String certPem = result.getCertificatePem();
            String keyPem = result.getPrivateKeyPem();
            return () -> {
                rootCertOut.setText(certPem);
                rootKeyOut.setText(keyPem);
            };
        }, () -> UIUtils.info(rootCertOut, "✅ 根证书创建成功！"), ex -> {
            rootCertOut.setText("");
            rootKeyOut.setText("");
            UIUtils.error(rootCertOut, "创建根证书失败：" + ex.getMessage());
        });
    }

    /**
     * 选中 SM2 时才出现的说明：本工具按国标使用默认用户 ID，而上游 OpenSSL 默认用空 ID，
     * 不加参数去验证会报签名失败，用户很容易误以为证书签坏了。
     */
    private static JComponent sm2Hint(JComboBox<String> algorithmCombo) {
        JLabel hint = Fields.caption("<html>" + I18n.get("tool.cert.sm2.opensslHint") + "</html>");
        hint.setVisible("SM2".equals(algorithmCombo.getSelectedItem()));
        algorithmCombo.addActionListener(e -> {
            hint.setVisible("SM2".equals(algorithmCombo.getSelectedItem()));
            hint.revalidate();
        });
        return hint;
    }

    private boolean isSm2Selected() {
        return "SM2".equals(signAlgCombo.getSelectedItem());
    }

    /**
     * 重建签发页的 PEM 网格。GridLayout 会给隐藏组件照样留出格子，
     * 所以双证书的第三行只能增删，不能靠 setVisible 切换。
     */
    private void layoutSignOutputs(boolean dual) {
        outCertCard.setTitle(I18n.get(dual ? "tool.cert.out.signCert" : "tool.cert.out.cert"));
        outKeyCard.setTitle(I18n.get(dual ? "tool.cert.out.signKey" : "tool.cert.out.key"));
        signGrid.removeAll();
        signGrid.add(dual
                ? Layouts.rows(Tokens.SPACE_LG, caRow, outRow, encRow)
                : Layouts.rows(Tokens.SPACE_LG, caRow, outRow), BorderLayout.CENTER);
        signGrid.revalidate();
        signGrid.repaint();
    }

    private void doSignCertificate() {
        String caCertPem = signCaCertArea.getText().trim();
        String caKeyPem = signCaKeyArea.getText().trim();

        if (caCertPem.isEmpty() || caKeyPem.isEmpty()) {
            UIUtils.error(signCertOut, "请先填入 CA 证书和 CA 私钥");
            return;
        }

        String alg = (String) signAlgCombo.getSelectedItem();
        String cn = signCnField.getText().trim();
        String o = signOField.getText().trim();
        String ou = signOuField.getText().trim();
        String l = signLField.getText().trim();
        String st = signStField.getText().trim();
        String c = signCField.getText().trim();
        String san = signSanField.getText().trim();
        int years = (Integer) signYearsSpinner.getValue();

        if (cn.isEmpty()) {
            UIUtils.error(signCertOut, "通用名称不能为空");
            return;
        }

        encCertOut.setText("");
        encKeyOut.setText("");
        boolean dualSelected = signDualCheck.isSelected() && isSm2Selected();
        runCertWorker(() -> {
            if (dualSelected) {
                CertUtils.Sm2DualCertResult dual = CertUtils.signSm2DualCertificates(
                        caCertPem, caKeyPem, cn, o, ou, l, st, c, san, years);
                String signCertPem = dual.getSigning().getCertificatePem();
                String signKeyPem = dual.getSigning().getPrivateKeyPem();
                String encCertPem = dual.getEncryption().getCertificatePem();
                String encKeyPem = dual.getEncryption().getPrivateKeyPem();
                return () -> {
                    signCertOut.setText(signCertPem);
                    signKeyOut.setText(signKeyPem);
                    encCertOut.setText(encCertPem);
                    encKeyOut.setText(encKeyPem);
                };
            } else {
                CertUtils.CertResult result = CertUtils.signCertificate(
                        caCertPem, caKeyPem, alg, cn, o, ou, l, st, c, san, years);
                String certPem = result.getCertificatePem();
                String keyPem = result.getPrivateKeyPem();
                return () -> {
                    signCertOut.setText(certPem);
                    signKeyOut.setText(keyPem);
                };
            }
        }, () -> UIUtils.info(signCertOut, "✅ 证书签发成功！"), ex -> {
            signCertOut.setText("");
            signKeyOut.setText("");
            UIUtils.error(signCertOut, "签发证书失败：" + ex.getMessage());
        });
    }

    private void doParse() {
        String pem = parseInputArea.getText().trim();
        if (pem.isEmpty()) {
            parseOutputArea.setText("请粘贴证书内容。");
            return;
        }

        try {
            CertUtils.CertInfo info = CertUtils.parseCertificate(pem);
            parseOutputArea.setText(info.toReport());
        } catch (Exception ex) {
            parseOutputArea.setText("解析失败：" + ex.getMessage());
        }
    }

    private void copyRootToSignCa() {
        String cert = rootCertOut.getText().trim();
        String key = rootKeyOut.getText().trim();
        if (cert.isEmpty() || key.isEmpty()) {
            statusStrip.warn(I18n.get("security.cert.useAsCaTip"));
            return;
        }
        signCaCertArea.setText(cert);
        signCaKeyArea.setText(key);
        mainTabs.setSelectedIndex(1);
        statusStrip.success(I18n.get("security.cert.loadedCa"));
    }

    private void loadPemFile(java.nio.file.Path path, JTextArea target) {
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            target.setText(content.trim());
            statusStrip.success(path.getFileName().toString());
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void loadExampleCert() {
        statusStrip.info(I18n.get("security.cert.sampleGenerating"));
        runCertWorker(() -> {
            CertUtils.CertResult result = CertUtils.createRootCA(0, "Example CA",
                    "Example Inc", "Security", "", "", "CN", 10);
            String pem = result.getCertificatePem();
            return () -> {
                parseInputArea.setText(pem);
                doParse();
                statusStrip.success(I18n.get("security.cert.loadSampleAsync"));
            };
        }, null, ex -> {
            parseInputArea.setText("// 无法自动生成示例");
            statusStrip.error(Errors.describeRoot(ex));
        });
    }

    private String buildDefaultCertFileNamePrefix() {
        long days = java.time.temporal.ChronoUnit.DAYS.between(
                java.time.LocalDate.of(1900, 1, 1),
                java.time.LocalDate.now());
        String domain = "domain";
        if (currentDomainList != null && !currentDomainList.isEmpty()) {
            domain = currentDomainList.get(0).replaceAll("^\\*\\.", "").replaceAll("[^a-zA-Z0-9.-]", "_");
        } else if (acmeDomainsField != null) {
            String raw = acmeDomainsField.getText().trim();
            if (!raw.isEmpty()) {
                domain = raw.split("[,\\s]+")[0].replaceAll("^\\*\\.", "").replaceAll("[^a-zA-Z0-9.-]", "_");
            }
        }
        return days + "_" + domain;
    }

    private void downloadCertZip(String certPem, String keyPem, String defaultName) {
        if (certPem == null || certPem.trim().isEmpty() || keyPem == null || keyPem.trim().isEmpty()) {
            UIUtils.error(getView(), "没有可打包下载的内容，请先完成证书签发");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File(defaultName));
        chooser.setDialogTitle("保存证书压缩包");
        chooser.setFileFilter(new FileNameExtensionFilter("ZIP 压缩文件 (*.zip)", "zip"));
        if (chooser.showSaveDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            File zipFile = chooser.getSelectedFile();
            String prefix = buildDefaultCertFileNamePrefix();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(zipFile.toPath()))) {
                zos.putNextEntry(new java.util.zip.ZipEntry(prefix + ".pem"));
                zos.write(certPem.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();

                zos.putNextEntry(new java.util.zip.ZipEntry(prefix + ".crt"));
                zos.write(certPem.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();

                zos.putNextEntry(new java.util.zip.ZipEntry(prefix + ".key"));
                zos.write(keyPem.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();

                UIUtils.info(getView(), "打包下载成功：" + zipFile.getName());
            } catch (Exception ex) {
                UIUtils.error(getView(), "打包下载失败：" + ex.getMessage());
            }
        }
    }

    private void downloadPem(String content, String defaultName) {
        if (content == null || content.trim().isEmpty()) {
            UIUtils.error(getView(), "没有可下载的内容，请先生成证书");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File(defaultName));
        chooser.setDialogTitle("下载证书文件");
        chooser.setFileFilter(new FileNameExtensionFilter(
                "PEM 文件 (*.pem, *.crt, *.key)", "pem", "crt", "key"));
        if (chooser.showSaveDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            saveToFile(chooser.getSelectedFile(), content);
        }
    }

    private void downloadText(String content, String defaultName) {
        if (content == null || content.trim().isEmpty()) {
            UIUtils.error(getView(), "没有可下载的内容");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File(defaultName));
        chooser.setDialogTitle("下载报告");
        chooser.setFileFilter(new FileNameExtensionFilter(
                "文本文件 (*.txt)", "txt"));
        if (chooser.showSaveDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            saveToFile(chooser.getSelectedFile(), content);
        }
    }

    private void saveToFile(File file, String content) {
        try {
            Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
            UIUtils.info(getView(), "下载成功：" + file.getName());
        } catch (Exception ex) {
            UIUtils.error(getView(), "下载失败：" + ex.getMessage());
        }
    }

    /**
     * Stops the ACME countdown and tears down the built-in challenge server.
     *
     * <p>The countdown runs on the EDT and the challenge server binds a port,
     * so both outlive the panel unless the shell releases them here.</p>
     */
    @Override
    public void closeResources() {
        javax.swing.Timer timer = step2Timer;
        step2Timer = null;
        if (timer != null && timer.isRunning()) {
            timer.stop();
        }
        // A running validation stops at its next poll and cleans up itself; a prepared but
        // never validated order still owns DNS records / challenge files, so remove them.
        acmeCancelRequested.set(true);
        Thread worker = acmeWorker;
        if (worker != null) {
            worker.interrupt();
        }
        AcmeIssuance abandoned = currentIssuance;
        currentIssuance = null;
        if (abandoned != null && (worker == null || !worker.isAlive())) {
            Thread cleanupThread = new Thread(abandoned::cleanup, "acme-cleanup");
            cleanupThread.setDaemon(true);
            cleanupThread.start();
        }
        try {
            AcmeChallengeHelper.stopHttpServer();
        } catch (RuntimeException ignored) {
            // Shutdown continues even if the challenge server refuses to stop.
        }
    }
}
