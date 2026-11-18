package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.security.domain.RSAUtils;
import com.aqishi.toolbox.feature.security.domain.SM2Utils;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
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

import javax.swing.*;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * 非对称加密与签名工作台（支持 RSA / SM2，异步生成密钥对、算法切换密钥缓存、OAEP 填充与 PEM 文件拖放）。
 */
public class AsymmetricPanel extends ToolPanel {

    private static final String PADDING_PKCS1 = "RSA/ECB/PKCS1Padding";
    private static final String PADDING_OAEP = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";

    private final Map<String, String[]> keyCache = new HashMap<>();
    private String activeAlgo = "RSA";

    private JComboBox<String> algoCombo;
    private JComboBox<Integer> keySizeCombo;
    private JComboBox<String> rsaPaddingCombo;
    private JComboBox<String> sigAlgoCombo;
    private JLabel keySizeLabel;
    private JLabel rsaPaddingLabel;
    private JLabel sigAlgoLabel;

    private JTextArea pubKeyArea;
    private JTextArea priKeyArea;
    private JTextArea encryptInput;
    private JTextArea decryptInput;
    private JTextArea output;
    private JButton genKeyBtn;
    private StatusStrip statusStrip;

    public AsymmetricPanel() {
        super(ToolCatalog.ASYMMETRIC_CRYPTO);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        algoCombo = Fields.combo(new String[]{"RSA", "SM2"});
        pubKeyArea = Fields.area(2, 40);
        priKeyArea = Fields.area(2, 40);

        DropZones.installSingleFileDrop(pubKeyArea, path -> loadPemIntoArea(path, pubKeyArea));
        DropZones.installSingleFileDrop(priKeyArea, path -> loadPemIntoArea(path, priKeyArea));

        keySizeCombo = Fields.combo(new Integer[]{1024, 2048, 4096}, 96);
        keySizeCombo.setSelectedItem(2048);
        keySizeLabel = Fields.label("密钥长度：");
        rsaPaddingCombo = Fields.combo(new String[]{"PKCS#1 v1.5", "OAEP SHA-256"}, 130);
        rsaPaddingLabel = Fields.label(I18n.get("security.asymmetric.padding"));

        genKeyBtn = Buttons.secondary("生成密钥对", WorkbenchIcons.refresh());
        JButton copyPubBtn = Buttons.ghost(I18n.get("security.asymmetric.copyPub"), WorkbenchIcons.copy());
        JButton copyPriBtn = Buttons.ghost(I18n.get("security.asymmetric.copyPri"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyPubBtn, () -> pubKeyArea.getText().trim(), statusStrip);
        Buttons.bindCopy(copyPriBtn, () -> priKeyArea.getText().trim(), statusStrip);

        FormGrid keyForm = new FormGrid();
        keyForm.row("算法：", algoCombo);
        keyForm.row("公钥：", boxedScroll(pubKeyArea), copyPubBtn);
        keyForm.row("私钥：", boxedScroll(priKeyArea), copyPriBtn);

        Card keyCard = Card.collapsible(I18n.get("security.asymmetric.keyConfigTitle"));
        keyCard.setContent(keyForm);
        keyCard.addHeaderAction(keySizeLabel);
        keyCard.addHeaderAction(keySizeCombo);
        keyCard.addHeaderAction(rsaPaddingLabel);
        keyCard.addHeaderAction(rsaPaddingCombo);
        keyCard.addHeaderAction(genKeyBtn);

        encryptInput = Fields.area(3, 40);
        decryptInput = Fields.area(3, 40);

        sigAlgoCombo = Fields.combo(
                new String[]{"SHA256withRSA", "SHA1withRSA", "MD5withRSA"}, 150);
        sigAlgoLabel = Fields.label("签名算法：");

        JButton encryptBtn = Buttons.primary("公钥加密", WorkbenchIcons.play());
        JButton decryptBtn = Buttons.secondary("私钥解密");
        JButton signBtn = Buttons.secondary("私钥签名");
        JButton verifyBtn = Buttons.secondary("公钥验签");
        JButton clearBtn = Buttons.ghost("清空", WorkbenchIcons.clear());

        ActionBar actions = new ActionBar();
        actions.right(encryptBtn);
        actions.right(decryptBtn);
        actions.right(signBtn);
        actions.right(verifyBtn);
        actions.right(clearBtn);

        JPanel sigGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_SM, 0));
        sigGroup.setOpaque(false);
        sigGroup.add(sigAlgoLabel);
        sigGroup.add(sigAlgoCombo);

        JPanel opBar = Layouts.box(Tokens.SPACE_SM, 0);
        opBar.add(sigGroup, BorderLayout.WEST);
        opBar.add(actions, BorderLayout.CENTER);

        JPanel opBody = Layouts.box(0, Tokens.SPACE_MD);
        opBody.add(Layouts.columns(Tokens.SPACE_LG,
                titledArea("输入文本/明文：", encryptInput),
                titledArea("输入密文/签名：", decryptInput)), BorderLayout.CENTER);
        opBody.add(opBar, BorderLayout.SOUTH);

        Card opCard = Card.titled("加解密与签名验签");
        opCard.setContent(opBody);

        output = Fields.output(6, 40);
        CodeEditor outputEditor = CodeEditor.wrap(output, false);
        Card outputCard = Card.flush("输出结果");
        JButton swapOutBtn = Buttons.snug(I18n.get("security.crypto.swap"), WorkbenchIcons.swap());
        swapOutBtn.setToolTipText(I18n.get("security.asymmetric.swapTip"));
        JButton copyOutBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyOutBtn, output::getText, statusStrip);
        outputCard.addHeaderAction(swapOutBtn);
        outputCard.addHeaderAction(copyOutBtn);
        outputCard.setContent(outputEditor);

        root.add(Layouts.stack(Tokens.SPACE_MD, keyCard, opCard), BorderLayout.NORTH);
        root.add(outputCard, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        algoCombo.addActionListener(e -> onAlgorithmChanged());
        genKeyBtn.addActionListener(e -> generateKeyAsync());
        encryptBtn.addActionListener(e -> runEncrypt());
        decryptBtn.addActionListener(e -> runDecrypt());
        signBtn.addActionListener(e -> runSign());
        verifyBtn.addActionListener(e -> runVerify());

        swapOutBtn.addActionListener(e -> {
            String out = output.getText();
            if (!out.isEmpty()) {
                decryptInput.setText(out);
                decryptInput.setCaretPosition(0);
            }
        });

        clearBtn.addActionListener(e -> {
            encryptInput.setText("");
            decryptInput.setText("");
            output.setText("");
            statusStrip.clear();
        });

        return root;
    }

    private void onAlgorithmChanged() {
        keyCache.put(activeAlgo, new String[]{pubKeyArea.getText(), priKeyArea.getText()});
        activeAlgo = (String) algoCombo.getSelectedItem();
        boolean isRsa = "RSA".equals(activeAlgo);
        keySizeCombo.setVisible(isRsa);
        keySizeLabel.setVisible(isRsa);
        rsaPaddingCombo.setVisible(isRsa);
        rsaPaddingLabel.setVisible(isRsa);
        sigAlgoCombo.setVisible(isRsa);
        sigAlgoLabel.setVisible(isRsa);

        String[] cached = keyCache.get(activeAlgo);
        pubKeyArea.setText(cached == null ? "" : cached[0]);
        priKeyArea.setText(cached == null ? "" : cached[1]);
        output.setText("");
        statusStrip.clear();
    }

    private void generateKeyAsync() {
        String algo = (String) algoCombo.getSelectedItem();
        int size = keySizeCombo.getSelectedItem() == null ? 2048 : (int) keySizeCombo.getSelectedItem();
        genKeyBtn.setEnabled(false);
        statusStrip.info(I18n.get("security.asymmetric.generating"));

        new SwingWorker<String[], Void>() {
            @Override
            protected String[] doInBackground() throws Exception {
                if ("RSA".equals(algo)) {
                    RSAUtils.RSAKeyPair kp = RSAUtils.generateKeyPair(size);
                    return new String[]{kp.publicKey, kp.privateKey};
                }
                SM2Utils.SM2KeyPair kp = SM2Utils.generateKeyPair();
                return new String[]{kp.publicKey, kp.privateKey};
            }

            @Override
            protected void done() {
                genKeyBtn.setEnabled(true);
                try {
                    String[] pair = get();
                    pubKeyArea.setText(pair[0]);
                    priKeyArea.setText(pair[1]);
                    keyCache.put(algo, pair);
                    statusStrip.success(algo + ("RSA".equals(algo) ? " (" + size + ")" : " (256)"));
                } catch (Exception ex) {
                    statusStrip.error(Errors.describeRoot(ex));
                }
            }
        }.execute();
    }

    private void runEncrypt() {
        String algo = (String) algoCombo.getSelectedItem();
        String pub = normalizeKeyText(pubKeyArea.getText());
        String text = encryptInput.getText();
        if (pub.isEmpty()) { statusStrip.warn("请先生成或输入公钥"); return; }
        if (text.isEmpty()) { statusStrip.warn("请输入要加密的文本"); return; }
        try {
            String cipher = "RSA".equals(algo)
                    ? RSAUtils.encrypt(text, pub, selectedRsaPadding())
                    : SM2Utils.encrypt(text, pub);
            output.setText(cipher);
            decryptInput.setText(cipher);
            statusStrip.success(algo);
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void runDecrypt() {
        String algo = (String) algoCombo.getSelectedItem();
        String pri = normalizeKeyText(priKeyArea.getText());
        String text = decryptInput.getText().trim();
        if (pri.isEmpty()) { statusStrip.warn("请先生成或输入私钥"); return; }
        if (text.isEmpty()) { statusStrip.warn("请输入要解密的密文"); return; }
        try {
            String plain = "RSA".equals(algo)
                    ? RSAUtils.decrypt(text, pri, selectedRsaPadding())
                    : SM2Utils.decrypt(text, pri);
            output.setText(plain);
            statusStrip.success(algo);
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void runSign() {
        String algo = (String) algoCombo.getSelectedItem();
        String pri = normalizeKeyText(priKeyArea.getText());
        String text = encryptInput.getText();
        if (pri.isEmpty()) { statusStrip.warn("请先生成或输入私钥"); return; }
        if (text.isEmpty()) { statusStrip.warn("请在上方输入要签名的明文"); return; }
        try {
            String sig = "RSA".equals(algo)
                    ? RSAUtils.sign(text, pri, (String) sigAlgoCombo.getSelectedItem())
                    : SM2Utils.sign(text, pri);
            output.setText(sig);
            decryptInput.setText(sig);
            statusStrip.success(algo);
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void runVerify() {
        String algo = (String) algoCombo.getSelectedItem();
        String pub = normalizeKeyText(pubKeyArea.getText());
        String text = encryptInput.getText();
        String sig = decryptInput.getText().trim();
        if (pub.isEmpty()) { statusStrip.warn("请先生成或输入公钥"); return; }
        if (text.isEmpty()) { statusStrip.warn("请输入原始明文"); return; }
        if (sig.isEmpty()) { statusStrip.warn("请在下方输入签名值 (Base64)"); return; }
        try {
            boolean ok = "RSA".equals(algo)
                    ? RSAUtils.verify(text, sig, pub, (String) sigAlgoCombo.getSelectedItem())
                    : SM2Utils.verify(text, sig, pub);
            if (ok) {
                statusStrip.success("✓ 验签通过 — 签名有效");
            } else {
                statusStrip.error("✗ 验签失败 — 签名无效或消息已被篡改");
            }
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private String selectedRsaPadding() {
        return rsaPaddingCombo.getSelectedIndex() == 1 ? PADDING_OAEP : PADDING_PKCS1;
    }

    private void loadPemIntoArea(java.nio.file.Path path, JTextArea target) {
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            target.setText(normalizeKeyText(content));
            statusStrip.success(path.getFileName().toString());
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private static String normalizeKeyText(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.contains("-----BEGIN ")) {
            return trimmed.replaceAll("-----BEGIN [^-]+-----", "")
                    .replaceAll("-----END [^-]+-----", "")
                    .replaceAll("\\s+", "");
        }
        return trimmed;
    }

    private static JScrollPane boxedScroll(JTextArea area) {
        JScrollPane scroll = Fields.scroll(area);
        scroll.setBorder(KitBorders.lineSubtle(1, 1, 1, 1));
        return scroll;
    }

    private static JPanel titledArea(String title, JTextArea area) {
        JPanel box = Layouts.box(0, Tokens.SPACE_XS);
        box.add(Fields.caption(title), BorderLayout.NORTH);
        box.add(boxedScroll(area), BorderLayout.CENTER);
        return box;
    }
}
