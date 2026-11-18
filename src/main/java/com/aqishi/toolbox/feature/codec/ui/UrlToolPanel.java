package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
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
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * URL 编解码与 Query 参数解析工作台：
 * 使用标准 {@link Card} 与 {@link FormGrid} 组装、支持带启用复选框的 Query 参数表实时同步、保留 '+' 号路径解析与中文 URL 容错。
 */
public class UrlToolPanel extends ToolPanel {

    private JTextField rawUrlField;
    private JComboBox<String> charsetCombo;
    private StatusStrip statusStrip;

    // URL 结构分解字段
    private JTextField schemeField;
    private JTextField hostField;
    private JTextField portField;
    private JTextField pathField;
    private JTextField fragmentField;

    // Query 表格模型
    private DefaultTableModel queryTableModel;
    private JTable queryTable;
    private boolean syncingUrl;

    // 自由文本编解码
    private JTextArea inputArea;
    private JTextArea outputArea;

    public UrlToolPanel() {
        super(ToolCatalog.URL_TOOL);
    }

    @Override
    protected JComponent build() {
        JPanel mainPanel = Layouts.page();
        statusStrip = new StatusStrip();

        rawUrlField = Fields.mono("https://api.example.com/v1/search?q=Java+%E5%B7%A5%E5%85%B7%E7%AE%B1&category=dev&sort=desc#results");
        rawUrlField.addActionListener(e -> parseUrl());
        charsetCombo = Fields.combo(new String[]{"UTF-8", "GBK", "ISO-8859-1"}, 100);

        JButton parseBtn = Buttons.primary("解析 URL 结构与参数", WorkbenchIcons.play());
        JButton buildUrlBtn = Buttons.secondary("从表格参数重新合成 URL");
        JButton copyUrlBtn = Buttons.ghost("复制 URL", WorkbenchIcons.copy());
        parseBtn.addActionListener(e -> parseUrl());
        buildUrlBtn.addActionListener(e -> buildUrlFromComponents());
        Buttons.bindCopy(copyUrlBtn, rawUrlField::getText, statusStrip);

        ActionBar bar = new ActionBar();
        bar.left(Fields.label("字符集:"));
        bar.left(charsetCombo);
        bar.right(copyUrlBtn);
        bar.right(buildUrlBtn);
        bar.right(parseBtn);

        JPanel topBody = Layouts.box(0, Tokens.SPACE_SM);
        topBody.add(rawUrlField, BorderLayout.NORTH);
        topBody.add(bar, BorderLayout.SOUTH);

        Card topCard = Card.titled("完整 URL / 链接");
        topCard.setContent(topBody);

        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.setBorder(null);
        tabbedPane.addTab("Query 参数列表", buildQueryParamsPanel());
        tabbedPane.addTab("URL 组成结构分解", buildUrlStructurePanel());
        tabbedPane.addTab("自由文本 URL Encode / Decode", buildFreeEncoderPanel());

        mainPanel.add(topCard, BorderLayout.NORTH);
        mainPanel.add(tabbedPane, BorderLayout.CENTER);
        mainPanel.add(statusStrip, BorderLayout.SOUTH);

        parseUrl();
        return mainPanel;
    }

    private JPanel buildQueryParamsPanel() {
        String[] headers = {I18n.get("codec.kit.url.colEnable"),
                I18n.get("codec.kit.url.colKey"),
                I18n.get("codec.kit.url.colValue")};
        queryTableModel = new DefaultTableModel(headers, 0) {
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 0 ? Boolean.class : String.class;
            }
        };
        queryTableModel.addTableModelListener(e -> {
            if (!syncingUrl) {
                buildUrlFromComponents();
            }
        });

        queryTable = new JTable(queryTableModel);
        Tables.style(queryTable);
        queryTable.setFont(Tokens.fontMono());
        queryTable.getColumnModel().getColumn(0).setMaxWidth(60);

        JButton addRowBtn = Buttons.snug(I18n.get("codec.kit.url.addParam"));
        addRowBtn.addActionListener(e -> queryTableModel.addRow(new Object[]{Boolean.TRUE, "new_key", "value"}));
        JButton delRowBtn = Buttons.snug(I18n.get("codec.kit.url.removeParam"));
        delRowBtn.addActionListener(e -> {
            if (queryTable.isEditing() && queryTable.getCellEditor() != null) {
                queryTable.getCellEditor().stopCellEditing();
            }
            int selected = queryTable.getSelectedRow();
            if (selected >= 0) {
                queryTableModel.removeRow(selected);
            }
        });
        JButton clearBtn = Buttons.ghost("清空参数", WorkbenchIcons.clear());
        clearBtn.addActionListener(e -> queryTableModel.setRowCount(0));

        Card card = Card.flush("Query 参数");
        card.addHeaderAction(addRowBtn);
        card.addHeaderAction(delRowBtn);
        card.addHeaderAction(clearBtn);
        card.setContent(Fields.scroll(queryTable));

        JPanel panel = Layouts.box(0, Tokens.SPACE_SM);
        panel.add(card, BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildUrlStructurePanel() {
        schemeField = Fields.mono("");
        hostField = Fields.mono("");
        portField = Fields.mono("");
        pathField = Fields.mono("");
        fragmentField = Fields.mono("");

        FormGrid form = new FormGrid();
        form.row("协议 (Scheme/Protocol):", schemeField);
        form.row("主机名 (Host):", hostField);
        form.row("端口号 (Port):", portField);
        form.row("路径 (Path):", pathField);
        form.row("片段/锚点 (Fragment/Anchor):", fragmentField);
        form.glue();

        Card card = Card.titled("URL 组成结构分解");
        card.setContent(form);

        JPanel wrapper = Layouts.box();
        wrapper.add(card, BorderLayout.NORTH);
        return wrapper;
    }

    private JPanel buildFreeEncoderPanel() {
        inputArea = Fields.area(6, 30);
        outputArea = Fields.output(6, 30);

        JButton encodeBtn = Buttons.primary("URL 编码 (Encode) ->", WorkbenchIcons.play());
        JButton decodeBtn = Buttons.secondary("URL 解码 (Decode) ->");
        encodeBtn.addActionListener(e -> encodeInputText());
        decodeBtn.addActionListener(e -> decodeInputText());

        Card inCard = Card.flush("原始 / 输入文本");
        inCard.addHeaderAction(encodeBtn);
        inCard.addHeaderAction(decodeBtn);
        inCard.setContent(CodeEditor.wrap(inputArea, true).enableFileDrop(512_000, statusStrip::error));

        JButton copyOutputBtn = Buttons.snug("复制结果", WorkbenchIcons.copy());
        Buttons.bindCopy(copyOutputBtn, outputArea::getText, statusStrip);
        Card outCard = Card.flush("转换结果");
        outCard.addHeaderAction(copyOutputBtn);
        outCard.setContent(CodeEditor.wrap(outputArea, true));

        JPanel panel = Layouts.box();
        panel.add(Layouts.splitHorizontal(inCard, outCard, 0.5, 0.5), BorderLayout.CENTER);
        return panel;
    }

    private void parseUrl() {
        String raw = rawUrlField.getText().trim();
        if (raw.isEmpty()) return;

        syncingUrl = true;
        try {
            // 兼容包含未编码空格或中文的 URL
            int hashIdx = raw.indexOf('#');
            String beforeHash = hashIdx >= 0 ? raw.substring(0, hashIdx) : raw;
            String rawFragment = hashIdx >= 0 ? raw.substring(hashIdx + 1) : "";
            int qIdx = beforeHash.indexOf('?');
            String basePart = qIdx >= 0 ? beforeHash.substring(0, qIdx) : beforeHash;
            String rawQuery = qIdx >= 0 ? beforeHash.substring(qIdx + 1) : "";

            String safeBase = basePart.replace(" ", "%20");
            URI uri = tryParseUri(safeBase);
            if (uri != null && (uri.getScheme() != null || uri.getHost() != null)) {
                schemeField.setText(nonNull(uri.getScheme()));
                hostField.setText(nonNull(uri.getHost()));
                portField.setText(uri.getPort() != -1 ? String.valueOf(uri.getPort()) : "");
                pathField.setText(percentDecodeOnly(uri.getRawPath(), selectedCharset()));
            } else {
                schemeField.setText("");
                hostField.setText("");
                portField.setText("");
                pathField.setText(percentDecodeOnly(basePart, selectedCharset()));
            }
            fragmentField.setText(percentDecodeOnly(rawFragment, selectedCharset()));

            queryTableModel.setRowCount(0);
            if (!rawQuery.isEmpty()) {
                String enc = selectedCharset().name();
                for (String pair : rawQuery.split("&")) {
                    if (pair.isEmpty()) continue;
                    int eq = pair.indexOf('=');
                    if (eq >= 0) {
                        String key = URLDecoder.decode(pair.substring(0, eq), enc);
                        String val = URLDecoder.decode(pair.substring(eq + 1), enc);
                        queryTableModel.addRow(new Object[]{Boolean.TRUE, key, val});
                    } else {
                        String key = URLDecoder.decode(pair, enc);
                        queryTableModel.addRow(new Object[]{Boolean.TRUE, key, ""});
                    }
                }
            }
            statusStrip.clear();
        } catch (Exception e) {
            statusStrip.error(Errors.describeRoot(e));
        } finally {
            syncingUrl = false;
        }
    }

    private static URI tryParseUri(String safeBase) {
        try {
            return new URI(safeBase);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void buildUrlFromComponents() {
        String scheme = schemeField.getText().trim();
        String host = hostField.getText().trim();
        String port = portField.getText().trim();
        String path = pathField.getText().trim();
        String fragment = fragmentField.getText().trim();
        String enc = selectedCharset().name();

        StringBuilder sb = new StringBuilder();
        if (!scheme.isEmpty()) sb.append(scheme).append("://");
        if (!host.isEmpty()) sb.append(host);
        if (!port.isEmpty()) sb.append(':').append(port);
        if (!path.isEmpty()) {
            if (!path.startsWith("/") && sb.length() > 0) sb.append('/');
            sb.append(path);
        }

        List<String> params = new ArrayList<>();
        try {
            for (int i = 0; i < queryTableModel.getRowCount(); i++) {
                boolean enabled = !Boolean.FALSE.equals(queryTableModel.getValueAt(i, 0));
                if (!enabled) continue;
                String k = nonNull(queryTableModel.getValueAt(i, 1));
                String v = nonNull(queryTableModel.getValueAt(i, 2));
                params.add(URLEncoder.encode(k, enc) + "=" + URLEncoder.encode(v, enc));
            }
            if (!params.isEmpty()) {
                sb.append('?').append(String.join("&", params));
            }
            if (!fragment.isEmpty()) {
                sb.append('#').append(fragment);
            }
            rawUrlField.setText(sb.toString());
            statusStrip.clear();
        } catch (Exception e) {
            statusStrip.error(Errors.describeRoot(e));
        }
    }

    /** 仅解码百分号 %XX 序列，绝不把 '+' 错误替换为空格 */
    private static String percentDecodeOnly(String s, Charset charset) {
        if (s == null || s.isEmpty() || s.indexOf('%') < 0) {
            return s == null ? "" : s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        byte[] utf = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < utf.length; i++) {
            if (utf[i] == '%' && i + 2 < utf.length) {
                int hi = Character.digit((char) utf[i + 1], 16);
                int lo = Character.digit((char) utf[i + 2], 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            out.write(utf[i]);
        }
        return out.toString(charset);
    }

    private Charset selectedCharset() {
        String name = (String) charsetCombo.getSelectedItem();
        return Charset.forName(name == null ? "UTF-8" : name);
    }

    private static String nonNull(Object value) {
        return value == null ? "" : value.toString();
    }

    private void encodeInputText() {
        String input = inputArea.getText();
        if (input.isEmpty()) return;
        try {
            outputArea.setText(URLEncoder.encode(input, selectedCharset()));
            statusStrip.success("Encode");
        } catch (Exception e) {
            statusStrip.error(Errors.describeRoot(e));
        }
    }

    private void decodeInputText() {
        String input = inputArea.getText();
        if (input.isEmpty()) return;
        try {
            outputArea.setText(URLDecoder.decode(input, selectedCharset()));
            statusStrip.success("Decode");
        } catch (Exception e) {
            statusStrip.error(Errors.describeRoot(e));
        }
    }
}
