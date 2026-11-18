package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.security.domain.SymmetricUtils;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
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
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 对称加密工作台（支持 AES / DES / 3DES / SM4，含 GCM AAD、IV/输出编码显式控制及非阻塞状态反馈）。
 */
public class SymmetricPanel extends ToolPanel {

    private static final int UTF8_ENCODING_INDEX = 2;

    private JComboBox<String> algoCombo;
    private JComboBox<String> modeCombo;
    private JComboBox<String> paddingCombo;
    private JComboBox<Integer> keySizeCombo;
    private JComboBox<String> encodingCombo;
    private JComboBox<String> ivEncodingCombo;
    private JComboBox<String> outEncodingCombo;
    private JTextArea keyArea;
    private JTextField ivField;
    private JTextField aadField;
    private JCheckBox customIvCheckbox;
    private JTextArea inputArea;
    private JTextArea outputArea;
    private StatusStrip statusStrip;

    public SymmetricPanel() {
        super(ToolCatalog.SYMMETRIC_CRYPTO);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        algoCombo = Fields.combo(new String[]{"AES", "DES", "3DES", "SM4"});
        modeCombo = Fields.combo(SymmetricUtils.MODES);
        paddingCombo = Fields.combo(SymmetricUtils.PADDINGS);
        keySizeCombo = Fields.combo(new Integer[0]);
        String utf8Label = I18n.get("tool.symmetric.encoding.utf8");
        encodingCombo = Fields.combo(new String[]{"Base64", "Hex", utf8Label});
        ivEncodingCombo = Fields.combo(new String[]{"Base64", "Hex", utf8Label});
        outEncodingCombo = Fields.combo(new String[]{"Base64", "Hex"});

        FormGrid leftParams = new FormGrid();
        leftParams.row(I18n.get("tool.symmetric.label.algorithm"), algoCombo);
        leftParams.row(I18n.get("tool.symmetric.label.padding"), paddingCombo);
        leftParams.row(I18n.get("security.symmetric.ivEncoding"), ivEncodingCombo);

        FormGrid rightParams = new FormGrid();
        rightParams.row(I18n.get("tool.symmetric.label.mode"), modeCombo);
        rightParams.row(I18n.get("tool.symmetric.label.keySize"), keySizeCombo);
        rightParams.row(I18n.get("security.symmetric.outEncoding"), outEncodingCombo);

        keyArea = Fields.area(2, 40);
        ivField = Fields.mono("");
        ivField.setEnabled(false);
        aadField = Fields.mono("");
        aadField.setToolTipText(I18n.get("security.symmetric.aadTip"));
        customIvCheckbox = Fields.check(I18n.get("tool.symmetric.label.customIv"), false);

        FormGrid keyForm = new FormGrid();
        keyForm.row(I18n.get("tool.symmetric.label.keyFormat"), encodingCombo);
        keyForm.row(I18n.get("tool.symmetric.label.key"), boxedScroll(keyArea));
        keyForm.row(I18n.get("tool.symmetric.label.iv"), ivField, customIvCheckbox);
        keyForm.row(I18n.get("security.symmetric.aad"), aadField);

        JButton genKeyBtn = Buttons.secondary(I18n.get("tool.symmetric.button.generateKey"), WorkbenchIcons.refresh());
        JButton copyKeyBtn = Buttons.ghost(I18n.get("tool.symmetric.button.copyKey"), WorkbenchIcons.copy());

        Card configCard = Card.collapsible(I18n.get("tool.symmetric.card.config"));
        JPanel configBody = Layouts.box(0, Tokens.SPACE_SM);
        configBody.add(Layouts.columns(Tokens.SPACE_XL, leftParams, rightParams), BorderLayout.NORTH);
        configBody.add(keyForm, BorderLayout.CENTER);
        configCard.setContent(configBody);
        configCard.addHeaderAction(genKeyBtn);
        configCard.addHeaderAction(copyKeyBtn);

        inputArea = Fields.area(5, 45);
        outputArea = Fields.output(6, 45);
        CodeEditor inputEditor = CodeEditor.wrap(inputArea, true)
                .enableFileDrop(2_000_000, statusStrip::error);
        CodeEditor outputEditor = CodeEditor.wrap(outputArea, false);

        JButton encryptBtn = Buttons.primary(I18n.get("tool.symmetric.button.encrypt"), WorkbenchIcons.play());
        JButton decryptBtn = Buttons.secondary(I18n.get("tool.symmetric.button.decrypt"));
        JButton clearBtn = Buttons.ghost(I18n.get("tool.symmetric.button.clear"), WorkbenchIcons.clear());

        Card inputCard = Card.flush(I18n.get("tool.symmetric.card.input"));
        inputCard.setContent(inputEditor);
        inputCard.addHeaderAction(encryptBtn);
        inputCard.addHeaderAction(decryptBtn);
        inputCard.addHeaderAction(clearBtn);

        JButton copyOutBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyOutBtn, outputArea::getText, statusStrip);
        JButton swapBtn = Buttons.snug(I18n.get("security.crypto.swap"), WorkbenchIcons.swap());
        swapBtn.setToolTipText(I18n.get("security.symmetric.swapTip"));

        Card outputCard = Card.flush(I18n.get("tool.symmetric.card.output"));
        outputCard.setContent(outputEditor);
        outputCard.addHeaderAction(swapBtn);
        outputCard.addHeaderAction(copyOutBtn);

        root.add(configCard, BorderLayout.NORTH);
        root.add(Layouts.splitVertical(inputCard, outputCard, 0.45), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        updateKeySizeOptions();
        updateIvStatus();

        algoCombo.addActionListener(e -> {
            updateKeySizeOptions();
            updateIvStatus();
        });
        modeCombo.addActionListener(e -> updateIvStatus());
        customIvCheckbox.addActionListener(e -> updateIvStatus());

        genKeyBtn.addActionListener(e -> generateKey());
        Buttons.bindCopy(copyKeyBtn, () -> keyArea.getText().trim(), statusStrip);

        encryptBtn.addActionListener(e -> runEncrypt());
        decryptBtn.addActionListener(e -> runDecrypt());

        swapBtn.addActionListener(e -> {
            String out = outputArea.getText();
            if (!out.isEmpty()) {
                inputArea.setText(out);
                inputArea.setCaretPosition(0);
            }
        });

        clearBtn.addActionListener(e -> {
            inputArea.setText("");
            outputArea.setText("");
            statusStrip.clear();
        });

        return root;
    }

    private void generateKey() {
        try {
            String algo = getSelectedAlgo();
            Integer selectedSize = (Integer) keySizeCombo.getSelectedItem();
            int size = selectedSize == null ? 128 : selectedSize;
            String encoding = (String) encodingCombo.getSelectedItem();

            if (encodingCombo.getSelectedIndex() == UTF8_ENCODING_INDEX) {
                String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
                SecureRandom random = new SecureRandom();
                int count = size / 8;
                StringBuilder sb = new StringBuilder(count);
                for (int i = 0; i < count; i++) {
                    sb.append(chars.charAt(random.nextInt(chars.length())));
                }
                keyArea.setText(sb.toString());
            } else {
                String keyStr = SymmetricUtils.generateKey(algo, size);
                byte[] raw = Base64.getDecoder().decode(keyStr);
                keyArea.setText("Hex".equals(encoding) ? SymmetricUtils.bytesToHex(raw) : keyStr);
            }
            statusStrip.success(I18n.get("tool.symmetric.status.keyGenerated", algo, size));
        } catch (Exception ex) {
            statusStrip.error(I18n.get("tool.symmetric.error.keyGenerate", Errors.describeRoot(ex)));
        }
    }

    private void runEncrypt() {
        try {
            String text = inputArea.getText();
            if (text.isEmpty()) {
                statusStrip.warn(I18n.get("tool.symmetric.error.encryptInput"));
                return;
            }
            byte[] keyBytes = getKeyBytes();
            if (keyBytes == null) {
                statusStrip.error(I18n.get("tool.symmetric.error.invalidKey"));
                return;
            }
            String algo = getSelectedAlgo();
            String mode = (String) modeCombo.getSelectedItem();
            String padding = (String) paddingCombo.getSelectedItem();
            byte[] ivBytes = getIvBytes();
            boolean useHex = "Hex".equals(outEncodingCombo.getSelectedItem());
            byte[] aad = getAadBytes(mode);

            String cipher = SymmetricUtils.encrypt(algo, mode, padding, text, keyBytes, ivBytes, useHex, aad);
            outputArea.setText(cipher);
            outputArea.setCaretPosition(0);

            String effectivePad = SymmetricUtils.isAuthenticated(mode) ? "NoPadding" : padding;
            if ("ECB".equalsIgnoreCase(mode)) {
                statusStrip.warn(I18n.get("tool.symmetric.warning.ecb"));
            } else {
                statusStrip.success(I18n.get("tool.symmetric.status.encryptSuccess", algo, mode, effectivePad));
            }
        } catch (Exception ex) {
            statusStrip.error(I18n.get("tool.symmetric.error.encrypt", Errors.describeRoot(ex)));
        }
    }

    private void runDecrypt() {
        try {
            String text = inputArea.getText().trim();
            if (text.isEmpty()) {
                statusStrip.warn(I18n.get("tool.symmetric.error.decryptInput"));
                return;
            }
            byte[] keyBytes = getKeyBytes();
            if (keyBytes == null) {
                statusStrip.error(I18n.get("tool.symmetric.error.invalidKey"));
                return;
            }
            String algo = getSelectedAlgo();
            String mode = (String) modeCombo.getSelectedItem();
            String padding = (String) paddingCombo.getSelectedItem();
            byte[] ivBytes = getIvBytes();
            boolean isHex = "Hex".equals(outEncodingCombo.getSelectedItem());
            byte[] aad = getAadBytes(mode);

            String plain = SymmetricUtils.decrypt(algo, mode, padding, text, keyBytes, ivBytes, isHex, aad);
            outputArea.setText(plain);
            outputArea.setCaretPosition(0);
            statusStrip.success(I18n.get("tool.symmetric.status.decryptSuccess"));
        } catch (Exception ex) {
            statusStrip.error(I18n.get("tool.symmetric.error.decrypt", Errors.describeRoot(ex)));
        }
    }

    private static JScrollPane boxedScroll(JTextArea area) {
        JScrollPane scroll = Fields.scroll(area);
        scroll.setBorder(KitBorders.lineSubtle(1, 1, 1, 1));
        return scroll;
    }

    private String getSelectedAlgo() {
        String sel = (String) algoCombo.getSelectedItem();
        return "3DES".equals(sel) ? "DESede" : sel;
    }

    private void updateKeySizeOptions() {
        keySizeCombo.removeAllItems();
        String algo = (String) algoCombo.getSelectedItem();
        if ("AES".equals(algo)) {
            keySizeCombo.addItem(128);
            keySizeCombo.addItem(192);
            keySizeCombo.addItem(256);
        } else if ("DES".equals(algo)) {
            keySizeCombo.addItem(64);
        } else if ("3DES".equals(algo)) {
            keySizeCombo.addItem(192);
        } else if ("SM4".equals(algo)) {
            keySizeCombo.addItem(128);
        }
    }

    private void updateIvStatus() {
        String mode = (String) modeCombo.getSelectedItem();
        boolean needsIv = SymmetricUtils.requiresIv(mode);
        boolean authenticated = SymmetricUtils.isAuthenticated(mode);

        paddingCombo.setEnabled(!authenticated);
        paddingCombo.setToolTipText(authenticated ? I18n.get("tool.symmetric.tooltip.gcmPadding") : null);

        aadField.setEnabled(authenticated);
        customIvCheckbox.setEnabled(needsIv);
        if (!needsIv) {
            customIvCheckbox.setSelected(false);
            ivField.setText("");
        }
        ivField.setEnabled(needsIv && customIvCheckbox.isSelected());
        ivEncodingCombo.setEnabled(needsIv && customIvCheckbox.isSelected());
    }

    private byte[] getAadBytes(String mode) {
        if (!SymmetricUtils.isAuthenticated(mode)) {
            return null;
        }
        String aad = aadField.getText();
        return aad == null || aad.isEmpty() ? null : aad.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] getKeyBytes() {
        String keyText = keyArea.getText().trim();
        if (keyText.isEmpty()) {
            return null;
        }
        try {
            int idx = encodingCombo.getSelectedIndex();
            if (idx == 1) {
                return SymmetricUtils.hexToBytes(keyText);
            }
            if (idx == UTF8_ENCODING_INDEX) {
                return keyText.getBytes(StandardCharsets.UTF_8);
            }
            return Base64.getDecoder().decode(keyText);
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] getIvBytes() {
        if (!customIvCheckbox.isSelected() || !customIvCheckbox.isEnabled()) {
            return null;
        }
        String ivText = ivField.getText().trim();
        if (ivText.isEmpty()) {
            return null;
        }
        int idx = ivEncodingCombo.getSelectedIndex();
        if (idx == 1) {
            return SymmetricUtils.hexToBytes(ivText);
        }
        if (idx == UTF8_ENCODING_INDEX) {
            return ivText.getBytes(StandardCharsets.UTF_8);
        }
        return Base64.getDecoder().decode(ivText);
    }
}
