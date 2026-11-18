package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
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
import com.aqishi.toolbox.util.Hex;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.math.BigInteger;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 进制转换与文本编码工作台：
 * <ul>
 *   <li>任意大整数 BigInteger 四进制实时双向联动 + 字节分组展示</li>
 *   <li>UTF-8 / GBK / ISO-8859-1 ↔ Hex、Base64 及 URL 双向互转与互换</li>
 * </ul>
 */
public class ConvertPanel extends ToolPanel {

    private StatusStrip statusStrip;
    private boolean updatingRadix;

    public ConvertPanel() {
        super(ToolCatalog.RADIX_ENCODING);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        JTabbedPane tabs = new JTabbedPane();
        tabs.setBorder(null);
        tabs.addTab("进制转换", buildRadixTab());
        tabs.addTab("编码转换", buildEncodingTab());
        root.add(tabs, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    private static JPanel tabPage() {
        JPanel page = Layouts.box(0, Tokens.SPACE_LG);
        page.setBorder(KitBorders.padding(Tokens.SPACE_MD));
        return page;
    }

    private JComponent buildRadixTab() {
        JPanel p = tabPage();

        JTextField dec = Fields.mono("");
        JTextField oct = Fields.mono("");
        JTextField hex = Fields.mono("");
        JTextField bin = Fields.mono("");
        JTextField byteView = Fields.mono("");
        byteView.setEditable(false);

        JButton copyDec = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        JButton copyOct = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        JButton copyHex = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        JButton copyBin = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        JButton clearBtn = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());

        Buttons.bindCopy(copyDec, dec::getText, statusStrip);
        Buttons.bindCopy(copyOct, oct::getText, statusStrip);
        Buttons.bindCopy(copyHex, hex::getText, statusStrip);
        Buttons.bindCopy(copyBin, () -> bin.getText().replace(" ", ""), statusStrip);

        FormGrid form = new FormGrid();
        form.row("十进制", dec, copyDec);
        form.row("八进制", oct, copyOct);
        form.row("十六进制", hex, copyHex);
        form.row("二进制", bin, copyBin);
        form.row(I18n.get("codec.kit.convert.byteGroup"), byteView);
        form.caption(I18n.get("codec.kit.convert.liveHint"));
        form.glue();

        installRadixSync(dec, 10, dec, oct, hex, bin, byteView);
        installRadixSync(oct, 8, dec, oct, hex, bin, byteView);
        installRadixSync(hex, 16, dec, oct, hex, bin, byteView);
        installRadixSync(bin, 2, dec, oct, hex, bin, byteView);

        clearBtn.addActionListener(e -> {
            updatingRadix = true;
            try {
                dec.setText("");
                oct.setText("");
                hex.setText("");
                bin.setText("");
                byteView.setText("");
                statusStrip.clear();
            } finally {
                updatingRadix = false;
            }
        });

        Card card = Card.titled("进制互转");
        card.setContent(form);
        card.addHeaderAction(clearBtn);
        p.add(card, BorderLayout.CENTER);
        return p;
    }

    private void installRadixSync(JTextField source, int radix,
                                  JTextField dec, JTextField oct, JTextField hex, JTextField bin, JTextField byteView) {
        source.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onEdit(); }
            @Override public void removeUpdate(DocumentEvent e) { onEdit(); }
            @Override public void changedUpdate(DocumentEvent e) { onEdit(); }

            private void onEdit() {
                if (updatingRadix) return;
                String raw = source.getText().replace(" ", "").trim();
                if (raw.isEmpty()) {
                    updatingRadix = true;
                    try {
                        for (JTextField f : new JTextField[]{dec, oct, hex, bin, byteView}) {
                            if (f != source) f.setText("");
                        }
                        statusStrip.clear();
                    } finally {
                        updatingRadix = false;
                    }
                    return;
                }
                if (radix == 16 && (raw.startsWith("0x") || raw.startsWith("0X"))) {
                    raw = raw.substring(2);
                } else if (radix == 2 && (raw.startsWith("0b") || raw.startsWith("0B"))) {
                    raw = raw.substring(2);
                }
                try {
                    BigInteger val = new BigInteger(raw, radix);
                    updatingRadix = true;
                    try {
                        if (source != dec) dec.setText(val.toString(10));
                        if (source != oct) oct.setText(val.toString(8));
                        if (source != hex) hex.setText(val.toString(16).toUpperCase());
                        if (source != bin) bin.setText(formatBinary(val.toString(2)));
                        byteView.setText(formatByteHex(val));
                        statusStrip.clear();
                    } finally {
                        updatingRadix = false;
                    }
                } catch (Exception ex) {
                    statusStrip.error(Errors.describeRoot(ex));
                }
            }
        });
    }

    private static String formatBinary(String binStr) {
        String sign = "";
        String clean = binStr.replace(" ", "");
        if (clean.startsWith("-")) {
            sign = "-";
            clean = clean.substring(1);
        }
        StringBuilder sb = new StringBuilder();
        int len = clean.length();
        for (int i = 0; i < len; i++) {
            sb.append(clean.charAt(i));
            int distToRight = len - 1 - i;
            if (distToRight > 0 && distToRight % 4 == 0) {
                sb.append(' ');
            }
        }
        return sign + sb;
    }

    private static String formatByteHex(BigInteger value) {
        String h = value.abs().toString(16).toUpperCase();
        if (h.length() % 2 != 0) h = "0" + h;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < h.length(); i += 2) {
            if (i > 0) sb.append(' ');
            sb.append(h, i, i + 2);
        }
        return (value.signum() < 0 ? "- " : "") + sb + " (" + (h.length() / 2) + " B)";
    }

    private JComponent buildEncodingTab() {
        JPanel p = tabPage();

        JTextArea input = Fields.area(6, 30);
        JTextArea out = Fields.output(6, 30);

        JComboBox<String> charsetCombo = Fields.combo(new String[]{"UTF-8", "GBK", "ISO-8859-1"}, 110);
        JButton toHexBtn = Buttons.primary("→ Hex");
        JButton hexToTextBtn = Buttons.secondary("Hex →");
        JButton toB64Btn = Buttons.secondary("→ Base64");
        JButton b64ToTextBtn = Buttons.secondary("Base64 →");
        JButton urlEncBtn = Buttons.secondary("URL");
        JButton urlDecBtn = Buttons.secondary("反转义URL");
        JButton swapBtn = Buttons.snug(I18n.get("codec.kit.convert.swap"), WorkbenchIcons.swap());
        JButton copyOutBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyOutBtn, out::getText, statusStrip);

        JPanel bar = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                Fields.label(I18n.get("codec.kit.convert.charset")), charsetCombo,
                toHexBtn, hexToTextBtn, toB64Btn, b64ToTextBtn, urlEncBtn, urlDecBtn, swapBtn);

        Card config = Card.titled("编码方式", "支持双向 Hex / Base64 / URL 互转及常见字符集");
        config.setContent(bar);

        Card inputCard = Card.flush("原始文本");
        inputCard.setContent(CodeEditor.wrap(input, true).enableFileDrop(1_000_000, statusStrip::error));
        Card outCard = Card.flush("结果");
        outCard.addHeaderAction(copyOutBtn);
        outCard.setContent(CodeEditor.wrap(out, true));

        p.add(config, BorderLayout.NORTH);
        p.add(Layouts.splitHorizontal(inputCard, outCard, 0.5), BorderLayout.CENTER);

        toHexBtn.addActionListener(e -> {
            Charset cs = Charset.forName((String) charsetCombo.getSelectedItem());
            out.setText(hexString(input.getText().getBytes(cs)));
            statusStrip.success(cs.name());
        });
        hexToTextBtn.addActionListener(e -> {
            try {
                Charset cs = Charset.forName((String) charsetCombo.getSelectedItem());
                byte[] bytes = parseHexBytes(input.getText());
                out.setText(new String(bytes, cs));
                statusStrip.success(cs.name());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        });
        toB64Btn.addActionListener(e -> {
            Charset cs = Charset.forName((String) charsetCombo.getSelectedItem());
            out.setText(Base64.getEncoder().encodeToString(input.getText().getBytes(cs)));
            statusStrip.success("Base64");
        });
        b64ToTextBtn.addActionListener(e -> {
            try {
                Charset cs = Charset.forName((String) charsetCombo.getSelectedItem());
                byte[] bytes = Base64.getDecoder().decode(input.getText().trim());
                out.setText(new String(bytes, cs));
                statusStrip.success("Base64");
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        });
        urlEncBtn.addActionListener(e -> {
            Charset cs = Charset.forName((String) charsetCombo.getSelectedItem());
            out.setText(URLEncoder.encode(input.getText(), cs));
            statusStrip.success("URL");
        });
        urlDecBtn.addActionListener(e -> {
            try {
                Charset cs = Charset.forName((String) charsetCombo.getSelectedItem());
                out.setText(URLDecoder.decode(input.getText(), cs));
                statusStrip.success("URL");
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        });
        swapBtn.addActionListener(e -> {
            String result = out.getText();
            if (!result.isEmpty()) {
                input.setText(result);
                input.setCaretPosition(0);
            }
        });
        return p;
    }

    private static byte[] parseHexBytes(String text) {
        String clean = text.replaceAll("(?i)0x|\\\\x|\\s+", "");
        if (clean.length() % 2 != 0) {
            throw new IllegalArgumentException("Hex length must be even");
        }
        byte[] data = new byte[clean.length() / 2];
        for (int i = 0; i < data.length; i++) {
            int hi = Character.digit(clean.charAt(i * 2), 16);
            int lo = Character.digit(clean.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("Invalid hex character");
            data[i] = (byte) ((hi << 4) | lo);
        }
        return data;
    }

    private static String hexString(byte[] bytes) {
        String hex = Hex.toHexUpper(bytes);
        StringBuilder sb = new StringBuilder(hex.length() + bytes.length);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(hex, i * 2, i * 2 + 2);
        }
        return sb.toString();
    }
}
