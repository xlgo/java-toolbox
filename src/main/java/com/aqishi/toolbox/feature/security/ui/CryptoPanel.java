package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.security.domain.SM3Utils;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.Hex;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 摘要、HMAC 与 Base64 编解码工作台：
 * 支持实时多算法对比、HMAC 共享密钥摘要、字符集/Hex大小写/URL-Safe 选项、文件拖放与输入输出互换。
 */
public class CryptoPanel extends ToolPanel {

    private static final String[] DIGEST_ALGORITHMS = {"MD5", "SHA-1", "SHA-256", "SHA-384", "SHA-512", "SM3"};
    private static final String[] HMAC_ALGORITHMS = {"HmacMD5", "HmacSHA1", "HmacSHA256", "HmacSHA512"};

    private JTextArea inputArea;
    private JTextArea outputArea;
    private JComboBox<String> charsetCombo;
    private JCheckBox uppercaseHexCheck;
    private JCheckBox urlSafeCheck;
    private JTextField hmacKeyField;
    private DefaultTableModel liveModel;
    private JTable liveTable;
    private StatusStrip statusStrip;
    private Timers.Debouncer liveDebouncer;

    public CryptoPanel() {
        super(ToolCatalog.HASH_CODEC);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        inputArea = Fields.area(2, 45);
        outputArea = Fields.output(2, 45);
        inputArea.getAccessibleContext().setAccessibleName(I18n.get("devtools.input"));
        outputArea.getAccessibleContext().setAccessibleName(I18n.get("devtools.output"));

        charsetCombo = Fields.combo(new String[]{"UTF-8", "GBK", "ISO-8859-1"}, 120);
        uppercaseHexCheck = Fields.check(I18n.get("security.crypto.uppercaseHex"), false);
        urlSafeCheck = Fields.check(I18n.get("security.crypto.urlSafeBase64"), false);
        hmacKeyField = Fields.mono("");
        hmacKeyField.setToolTipText(I18n.get("security.crypto.hmacKeyTip"));

        JButton md5Btn = Buttons.primary("MD5");
        JButton sha1Btn = Buttons.snug("SHA-1");
        JButton sha256Btn = Buttons.snug("SHA-256");
        JButton sha512Btn = Buttons.snug("SHA-512");
        JButton sm3Btn = Buttons.snug("SM3");
        JButton hmacBtn = Buttons.secondary("HmacSHA256");
        JButton b64EncBtn = Buttons.snug("Base64+");
        JButton b64DecBtn = Buttons.snug("Base64-");
        JButton swapBtn = Buttons.snug(I18n.get("security.crypto.swap"), WorkbenchIcons.swap());
        swapBtn.setToolTipText(I18n.get("security.crypto.swapTip"));
        JButton clearBtn = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());

        // 参数与操作独立于可拖动的编辑区，折行后也不会侵占输入框。
        ActionBar encoding = new ActionBar()
                .left(FormGrid.inline(I18n.get("security.crypto.charset"), charsetCombo))
                .left(b64EncBtn).left(b64DecBtn).left(urlSafeCheck);
        ActionBar digest = new ActionBar().left(md5Btn).left(sha1Btn).left(sha256Btn)
                .left(sha512Btn).left(sm3Btn).left(uppercaseHexCheck);
        FormGrid controls = new FormGrid();
        controls.fullRow(Layouts.wrapRow(Tokens.SPACE_XL, Tokens.SPACE_SM, encoding, digest));
        controls.row(I18n.get("security.crypto.hmacKey"), hmacKeyField, hmacBtn);
        root.add(Card.plain().setContent(controls), BorderLayout.NORTH);

        CodeEditor inputEditor = CodeEditor.wrap(inputArea, true)
                .enableFileDrop(2_000_000, statusStrip::error);
        inputEditor.getScrollPane().setMinimumSize(new Dimension(0, Tokens.CONTROL_HEIGHT * 2));
        Card inputCard = Card.flush(I18n.get("devtools.input"));
        inputCard.addHeaderAction(clearBtn);
        inputCard.setContent(inputEditor);

        CodeEditor outputEditor = CodeEditor.wrap(outputArea, false);
        outputEditor.getScrollPane().setMinimumSize(new Dimension(0, Tokens.CONTROL_HEIGHT * 2));
        JButton copyOutBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyOutBtn, outputArea::getText, statusStrip);
        copyOutBtn.setEnabled(false);
        swapBtn.setEnabled(false);

        liveModel = new DefaultTableModel(
                new String[]{I18n.get("security.crypto.colAlg"), I18n.get("security.crypto.colDigest")}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        liveTable = new JTable(liveModel);
        Tables.style(liveTable);
        liveTable.getColumnModel().getColumn(0).setPreferredWidth(120);
        liveTable.getColumnModel().getColumn(0).setMaxWidth(160);
        liveTable.getColumnModel().getColumn(1).setPreferredWidth(540);
        liveTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    copySelectedLiveRow();
                }
            }
        });

        JButton copyLiveBtn = Buttons.snug(I18n.get("security.crypto.copyDigest"), WorkbenchIcons.copy());
        copyLiveBtn.setEnabled(false);
        copyLiveBtn.setVisible(false);
        liveModel.addTableModelListener(e -> copyLiveBtn.setEnabled(liveModel.getRowCount() > 0));
        copyLiveBtn.addActionListener(e -> copySelectedLiveRow());
        CardLayout resultLayout = new CardLayout();
        JPanel results = new JPanel(resultLayout);
        results.add(outputEditor, "output");
        results.add(Tables.wrap(liveTable), "live");
        JToggleButton compare = Buttons.toggle(I18n.get("security.crypto.liveTableTitle"), false);
        compare.addItemListener(e -> {
            boolean live = compare.isSelected();
            resultLayout.show(results, live ? "live" : "output");
            swapBtn.setVisible(!live);
            copyOutBtn.setVisible(!live);
            copyLiveBtn.setVisible(live);
        });
        Card outputCard = Card.flush(I18n.get("devtools.output"));
        outputCard.addHeaderAction(compare);
        outputCard.addHeaderAction(swapBtn);
        outputCard.addHeaderAction(copyOutBtn);
        outputCard.addHeaderAction(copyLiveBtn);
        outputCard.setContent(results);
        root.add(Layouts.adaptiveSplit(inputCard, outputCard, 840, 0.45, 0.55), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        liveDebouncer = new Timers.Debouncer(120, this::refreshLiveTable);
        DocumentListener syncListener = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { liveDebouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { liveDebouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { liveDebouncer.trigger(); }
        };
        inputArea.getDocument().addDocumentListener(syncListener);
        hmacKeyField.getDocument().addDocumentListener(syncListener);
        charsetCombo.addActionListener(e -> refreshLiveTable());
        uppercaseHexCheck.addActionListener(e -> refreshLiveTable());

        Consumer<String> showOutput = value -> {
            outputArea.setText(value);
            outputArea.setCaretPosition(0);
            compare.setSelected(false);
            copyOutBtn.setEnabled(!value.isEmpty());
            swapBtn.setEnabled(!value.isEmpty());
        };
        md5Btn.addActionListener(e -> computeSingle("MD5", showOutput));
        sha1Btn.addActionListener(e -> computeSingle("SHA-1", showOutput));
        sha256Btn.addActionListener(e -> computeSingle("SHA-256", showOutput));
        sha512Btn.addActionListener(e -> computeSingle("SHA-512", showOutput));
        sm3Btn.addActionListener(e -> computeSingle("SM3", showOutput));
        hmacBtn.addActionListener(e -> computeHmac("HmacSHA256", showOutput));

        b64EncBtn.addActionListener(e -> {
            byte[] bytes = inputArea.getText().getBytes(selectedCharset());
            Base64.Encoder encoder = urlSafeCheck.isSelected()
                    ? Base64.getUrlEncoder().withoutPadding()
                    : Base64.getEncoder();
            showOutput.accept(encoder.encodeToString(bytes));
            statusStrip.success("Base64");
        });

        b64DecBtn.addActionListener(e -> {
            String raw = inputArea.getText().trim();
            if (raw.isEmpty()) {
                statusStrip.warn(I18n.get("devtools.input"));
                return;
            }
            try {
                byte[] decoded = (urlSafeCheck.isSelected() || raw.indexOf('-') >= 0 || raw.indexOf('_') >= 0)
                        ? Base64.getUrlDecoder().decode(raw)
                        : Base64.getDecoder().decode(raw);
                showOutput.accept(new String(decoded, selectedCharset()));
                statusStrip.success("Base64");
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        });

        swapBtn.addActionListener(e -> {
            String out = outputArea.getText();
            if (!out.isEmpty()) {
                inputArea.setText(out);
                inputArea.setCaretPosition(0);
                inputArea.requestFocusInWindow();
            }
        });

        clearBtn.addActionListener(e -> {
            inputArea.setText("");
            showOutput.accept("");
            liveModel.setRowCount(0);
            statusStrip.clear();
            inputArea.requestFocusInWindow();
        });

        return root;
    }

    private void computeSingle(String algorithm, Consumer<String> showOutput) {
        String text = inputArea.getText();
        if (text.isEmpty()) {
            statusStrip.warn(I18n.get("devtools.input"));
            return;
        }
        try {
            showOutput.accept(digestValue(text.getBytes(selectedCharset()), algorithm));
            statusStrip.success(algorithm);
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void computeHmac(String hmacAlgo, Consumer<String> showOutput) {
        String text = inputArea.getText();
        if (text.isEmpty()) {
            statusStrip.warn(I18n.get("devtools.input"));
            return;
        }
        String secret = hmacKeyField.getText();
        if (secret.isEmpty()) {
            statusStrip.warn(I18n.get("security.crypto.hmacKeyTip"));
            hmacKeyField.requestFocusInWindow();
            return;
        }
        try {
            String mac = hmacValue(text.getBytes(selectedCharset()), secret.getBytes(StandardCharsets.UTF_8), hmacAlgo);
            showOutput.accept(mac);
            statusStrip.success(hmacAlgo);
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void refreshLiveTable() {
        String text = inputArea.getText();
        if (text.isEmpty()) {
            liveModel.setRowCount(0);
            return;
        }
        byte[] bytes = text.getBytes(selectedCharset());
        List<String[]> rows = new ArrayList<>();
        for (String algo : DIGEST_ALGORITHMS) {
            try {
                rows.add(new String[]{algo, digestValue(bytes, algo)});
            } catch (Exception ex) {
                rows.add(new String[]{algo, Errors.describeRoot(ex)});
            }
        }
        String secret = hmacKeyField.getText();
        if (!secret.isEmpty()) {
            byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
            for (String hmacAlgo : HMAC_ALGORITHMS) {
                try {
                    rows.add(new String[]{hmacAlgo, hmacValue(bytes, keyBytes, hmacAlgo)});
                } catch (Exception ex) {
                    rows.add(new String[]{hmacAlgo, Errors.describeRoot(ex)});
                }
            }
        }
        liveModel.setRowCount(0);
        for (String[] row : rows) {
            liveModel.addRow(row);
        }
    }

    private void copySelectedLiveRow() {
        int row = liveTable.getSelectedRow();
        if (row < 0 && liveModel.getRowCount() > 0) {
            row = 0;
        }
        if (row >= 0) {
            Object value = liveModel.getValueAt(row, 1);
            if (value != null) {
                UIUtils.copyToClipboard(value.toString());
                statusStrip.success(I18n.get("kit.editor.copied"));
            }
        }
    }

    private String digestValue(byte[] data, String algorithm) throws Exception {
        String hex;
        if ("SM3".equals(algorithm)) {
            hex = SM3Utils.hash(new String(data, selectedCharset()));
        } else {
            byte[] d = MessageDigest.getInstance(algorithm).digest(data);
            hex = Hex.toHex(d);
        }
        return formatHex(hex);
    }

    private String hmacValue(byte[] data, byte[] keyBytes, String hmacAlgo) throws Exception {
        Mac mac = Mac.getInstance(hmacAlgo);
        mac.init(new SecretKeySpec(keyBytes, hmacAlgo));
        return formatHex(Hex.toHex(mac.doFinal(data)));
    }

    private String formatHex(String hex) {
        return uppercaseHexCheck.isSelected() ? hex.toUpperCase(Locale.ROOT) : hex.toLowerCase(Locale.ROOT);
    }

    private Charset selectedCharset() {
        String name = (String) charsetCombo.getSelectedItem();
        return Charset.forName(name == null ? "UTF-8" : name);
    }
}
