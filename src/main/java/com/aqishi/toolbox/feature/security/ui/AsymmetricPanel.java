package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.security.domain.RSAUtils;
import com.aqishi.toolbox.feature.security.domain.SM2Utils;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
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
    private FormGrid keySizeOption;
    private FormGrid rsaPaddingOption;
    private FormGrid signatureOption;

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

        algoCombo = Fields.combo(new String[]{"RSA", "SM2"}, 88);
        pubKeyArea = Fields.area(2, 40);
        priKeyArea = Fields.area(2, 40);

        DropZones.installSingleFileDrop(pubKeyArea, path -> loadPemIntoArea(path, pubKeyArea));
        DropZones.installSingleFileDrop(priKeyArea, path -> loadPemIntoArea(path, priKeyArea));

        keySizeCombo = Fields.combo(new Integer[]{1024, 2048, 4096}, 88);
        keySizeCombo.setSelectedItem(2048);
        rsaPaddingCombo = Fields.combo(new String[]{"PKCS#1 v1.5", "OAEP SHA-256"}, 144);
        sigAlgoCombo = Fields.combo(new String[]{"SHA256withRSA", "SHA1withRSA", "MD5withRSA"}, 156);
        keySizeOption = FormGrid.inline(I18n.get("tool.symmetric.label.keySize"), keySizeCombo);
        rsaPaddingOption = FormGrid.inline(I18n.get("security.asymmetric.padding"), rsaPaddingCombo);
        signatureOption = FormGrid.inline(I18n.get("security.asymmetric.signatureAlgorithm"), sigAlgoCombo);
        JPanel options = Layouts.wrapRow(Tokens.SPACE_LG, Tokens.SPACE_SM,
                FormGrid.inline(I18n.get("tool.symmetric.label.algorithm"), algoCombo),
                keySizeOption, rsaPaddingOption, signatureOption);

        JPanel keyForm = Layouts.box(0, Tokens.SPACE_SM);
        keyForm.add(options, BorderLayout.NORTH);
        keyForm.add(Layouts.columns(Tokens.SPACE_LG,
                keyField("security.asymmetric.publicKey", "security.asymmetric.copyPub", pubKeyArea),
                keyField("security.asymmetric.privateKey", "security.asymmetric.copyPri", priKeyArea)));

        Card keyCard = Card.collapsible(I18n.get("security.asymmetric.keyConfigTitle"));
        keyCard.setContent(keyForm);
        genKeyBtn = Buttons.secondary(I18n.get("security.asymmetric.generate"), WorkbenchIcons.refresh());
        keyCard.addHeaderAction(genKeyBtn);

        encryptInput = Fields.area(2, 40);
        decryptInput = Fields.area(2, 40);

        JButton encryptBtn = Buttons.primary(I18n.get("tool.symmetric.button.encrypt"), WorkbenchIcons.play());
        JButton decryptBtn = Buttons.snug(I18n.get("tool.symmetric.button.decrypt"));
        JButton signBtn = Buttons.snug(I18n.get("security.asymmetric.sign"));
        JButton verifyBtn = Buttons.snug(I18n.get("security.asymmetric.verify"));
        encryptBtn.setToolTipText(I18n.get("security.asymmetric.encryptTip"));
        decryptBtn.setToolTipText(I18n.get("security.asymmetric.decryptTip"));
        signBtn.setToolTipText(I18n.get("security.asymmetric.signTip"));
        verifyBtn.setToolTipText(I18n.get("security.asymmetric.verifyTip"));
        JButton clearBtn = Buttons.ghost(I18n.get("tool.symmetric.button.clear"), WorkbenchIcons.clear());
        clearBtn.setToolTipText(I18n.get("security.asymmetric.clearText"));
        Card plainCard = inputCard("security.asymmetric.plaintext", encryptInput, signBtn, encryptBtn);
        Card cipherCard = inputCard("security.asymmetric.ciphertext", decryptInput, verifyBtn, decryptBtn);

        output = Fields.output(2, 40);
        CodeEditor outputEditor = CodeEditor.wrap(output, false);
        outputEditor.getScrollPane().setMinimumSize(new Dimension(0, Tokens.CONTROL_HEIGHT * 2));
        output.getAccessibleContext().setAccessibleName(I18n.get("tool.symmetric.card.output"));
        Card outputCard = Card.flush(I18n.get("tool.symmetric.card.output"));
        JButton swapOutBtn = Buttons.snug(I18n.get("security.crypto.swap"), WorkbenchIcons.swap());
        swapOutBtn.setToolTipText(I18n.get("security.asymmetric.swapTip"));
        JButton copyOutBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyOutBtn, output::getText, statusStrip);
        outputCard.addHeaderAction(clearBtn);
        outputCard.addHeaderAction(swapOutBtn);
        outputCard.addHeaderAction(copyOutBtn);
        outputCard.setContent(outputEditor);

        root.add(keyCard, BorderLayout.NORTH);
        root.add(Layouts.splitVertical(Layouts.columns(Tokens.SPACE_MD, plainCard, cipherCard),
                outputCard, 0.5, 0.5), BorderLayout.CENTER);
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
                decryptInput.requestFocusInWindow();
            }
        });

        clearBtn.addActionListener(e -> {
            encryptInput.setText("");
            decryptInput.setText("");
            output.setText("");
            statusStrip.clear();
            encryptInput.requestFocusInWindow();
        });

        return root;
    }

    private void onAlgorithmChanged() {
        keyCache.put(activeAlgo, new String[]{pubKeyArea.getText(), priKeyArea.getText()});
        activeAlgo = (String) algoCombo.getSelectedItem();
        boolean isRsa = "RSA".equals(activeAlgo);
        keySizeOption.setVisible(isRsa);
        rsaPaddingOption.setVisible(isRsa);
        signatureOption.setVisible(isRsa);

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
        if (pub.isEmpty()) { statusStrip.warn(I18n.get("security.asymmetric.needPublicKey")); return; }
        if (text.isEmpty()) { statusStrip.warn(I18n.get("tool.symmetric.error.encryptInput")); return; }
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
        if (pri.isEmpty()) { statusStrip.warn(I18n.get("security.asymmetric.needPrivateKey")); return; }
        if (text.isEmpty()) { statusStrip.warn(I18n.get("tool.symmetric.error.decryptInput")); return; }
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
        if (pri.isEmpty()) { statusStrip.warn(I18n.get("security.asymmetric.needPrivateKey")); return; }
        if (text.isEmpty()) { statusStrip.warn(I18n.get("security.asymmetric.needPlaintext")); return; }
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
        if (pub.isEmpty()) { statusStrip.warn(I18n.get("security.asymmetric.needPublicKey")); return; }
        if (text.isEmpty()) { statusStrip.warn(I18n.get("security.asymmetric.needPlaintext")); return; }
        if (sig.isEmpty()) { statusStrip.warn(I18n.get("security.asymmetric.needSignature")); return; }
        try {
            boolean ok = "RSA".equals(algo)
                    ? RSAUtils.verify(text, sig, pub, (String) sigAlgoCombo.getSelectedItem())
                    : SM2Utils.verify(text, sig, pub);
            if (ok) {
                statusStrip.success(I18n.get("security.asymmetric.valid"));
            } else {
                statusStrip.error(I18n.get("security.asymmetric.invalid"));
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

    private FormGrid keyField(String title, String copyHint, JTextArea area) {
        JButton copy = Buttons.compact("", WorkbenchIcons.copy());
        copy.setToolTipText(I18n.get(copyHint));
        copy.getAccessibleContext().setAccessibleName(copy.getToolTipText());
        Buttons.bindCopy(copy, () -> area.getText().trim(), statusStrip);
        return new FormGrid(Tokens.SPACE_SM, 0).row(I18n.get(title), Fields.scrollBoxed(area), copy);
    }

    private static Card inputCard(String title, JTextArea area, JButton first, JButton second) {
        String text = I18n.get(title);
        area.getAccessibleContext().setAccessibleName(text);
        JScrollPane scroll = Fields.scroll(area);
        scroll.setMinimumSize(new Dimension(0, Tokens.CONTROL_HEIGHT * 2));
        return Card.flush(text).addHeaderAction(first).addHeaderAction(second)
                .setContent(scroll);
    }
}
