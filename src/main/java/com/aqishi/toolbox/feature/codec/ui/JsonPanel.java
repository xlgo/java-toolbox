package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.LazyToolPanel;
import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.ui.MainFrame;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.util.UIUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JSON 格式化 / 压缩工作台：
 * 自适应深浅色折叠语法树（带 Key 转义与防 XSS 渲染）、美化/压缩视图、键排序、去转义、Unicode↔中文互转及 DTO 生成联动。
 */
public class JsonPanel extends AbstractTreeFormatPanel {

    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u([0-9a-fA-F]{4})");

    public JsonPanel() {
        super(ToolCatalog.JSON_FORMAT);
    }

    @Override
    protected String treeRootLabel() {
        return "JSON";
    }

    @Override
    protected String defaultInput() {
        return "{\n  \"projectName\": \"JavaToolbox\",\n  \"version\": \"1.2.0\",\n  \"active\": true,\n  \"server\": {\n    \"port\": 8080,\n    \"host\": \"localhost\",\n    \"enableTls\": false,\n    \"sslConfig\": null\n  },\n  \"modules\": [\n    {\n      \"id\": \"bpmn\",\n      \"name\": \"BPMN 2.0 Designer\",\n      \"tags\": [\"workflow\", \"editor\", \"xml\"]\n    },\n    {\n      \"id\": \"k8s\",\n      \"name\": \"Kubernetes Generator\",\n      \"tags\": [\"yaml\", \"k8s\", \"deploy\"]\n    }\n  ],\n  \"systemMetrics\": {\n    \"cpu\": {\n      \"cores\": 8,\n      \"loadPercent\": 24.5\n    },\n    \"memory\": {\n      \"totalGb\": 16,\n      \"usedGb\": 6.2\n    }\n  }\n}";
    }

    @Override
    protected void addExtraActions(ActionBar bar) {
        JButton sortBtn = Buttons.snug(I18n.get("codec.kit.json.sortKeys"));
        sortBtn.addActionListener(e -> sortKeys());
        JButton unescapeBtn = Buttons.snug(I18n.get("codec.kit.json.unescape"));
        unescapeBtn.addActionListener(e -> unescapeJson());
        JButton unicodeBtn = Buttons.snug(I18n.get("codec.kit.json.unicodeToCn"));
        unicodeBtn.addActionListener(e -> toggleUnicode());
        JButton generate = Buttons.snug("", WorkbenchIcons.menuArrow());
        generate.setHorizontalTextPosition(SwingConstants.LEFT);
        for (JButton transform : List.of(sortBtn, unescapeBtn, unicodeBtn)) {
            transform.setMargin(new Insets(2, 5, 2, 5));
        }
        generate.addActionListener(event -> {
            JPopupMenu menu = new JPopupMenu();
            menu.add(I18n.get("codec.kit.json.java")).addActionListener(e -> generateCode("JAVA"));
            menu.add(I18n.get("codec.kit.json.typescript")).addActionListener(e -> generateCode("TS"));
            menu.addSeparator();
            menu.add(I18n.get("codec.kit.json.toDto")).addActionListener(e -> openInDtoTool());
            menu.show(generate, generate.getWidth() - menu.getPreferredSize().width, generate.getHeight());
        });
        localize(() -> {
            sortBtn.setText(I18n.get("codec.kit.json.sortKeys"));
            unescapeBtn.setText(I18n.get("codec.kit.json.unescape"));
            unicodeBtn.setText(I18n.get("codec.kit.json.unicodeToCn"));
            generate.setText(I18n.get("codec.kit.json.generate"));
        });
        bar.left(sortBtn).left(unescapeBtn).left(unicodeBtn).right(generate);
    }

    @Override
    protected DefaultMutableTreeNode buildTreeRoot(String json) throws Exception {
        JsonNode rootNode = Json.mapper().readTree(json);
        return convertJsonNodeToTreeNode(rootNode, "", 0, true);
    }

    @Override
    protected void buildTree(String json) throws Exception {
        prettyTree.setModel(new DefaultTreeModel(buildTreeRoot(json)));
        for (int i = 0; i < prettyTree.getRowCount(); i++) {
            prettyTree.expandRow(i);
        }
    }

    @Override
    protected String prettyText(String json) throws Exception {
        return JsonFormatter.pretty(json);
    }

    @Override
    protected String compactText(String json) throws Exception {
        return JsonFormatter.compact(json);
    }

    private void sortKeys() {
        String raw = inputArea.getText().trim();
        if (raw.isEmpty()) return;
        try {
            JsonNode sorted = sortNode(Json.mapper().readTree(raw));
            inputArea.setText(Json.prettyMapper().writeValueAsString(sorted));
            runFormatAsync(false);
        } catch (Exception ex) {
            statusStrip.error(parseErrorPrefix() + Errors.describeRoot(ex));
        }
    }

    private static JsonNode sortNode(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> map = new TreeMap<>();
            node.fields().forEachRemaining(e -> map.put(e.getKey(), sortNode(e.getValue())));
            ObjectNode out = Json.mapper().createObjectNode();
            map.forEach(out::set);
            return out;
        }
        if (node.isArray()) {
            ArrayNode arr = Json.mapper().createArrayNode();
            node.forEach(child -> arr.add(sortNode(child)));
            return arr;
        }
        return node;
    }

    private void unescapeJson() {
        String raw = inputArea.getText().trim();
        if (raw.isEmpty()) return;
        try {
            String unescaped = raw;
            if (unescaped.startsWith("\"") && unescaped.endsWith("\"")) {
                unescaped = Json.mapper().readValue(unescaped, String.class);
            } else {
                unescaped = unescaped.replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                        .replace("\\n", "\n")
                        .replace("\\r", "\r")
                        .replace("\\t", "\t");
            }
            inputArea.setText(unescaped);
            runFormatAsync(false);
        } catch (Exception ex) {
            statusStrip.error(parseErrorPrefix() + Errors.describeRoot(ex));
        }
    }

    private void toggleUnicode() {
        String raw = inputArea.getText();
        if (raw.isEmpty()) return;
        Matcher m = UNICODE_ESCAPE.matcher(raw);
        if (m.find()) {
            m.reset();
            StringBuilder out = new StringBuilder();
            while (m.find()) {
                char ch = (char) Integer.parseInt(m.group(1), 16);
                m.appendReplacement(out, Matcher.quoteReplacement(String.valueOf(ch)));
            }
            m.appendTail(out);
            inputArea.setText(out.toString());
        } else {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c > 0x7F) {
                    out.append(String.format("\\u%04x", (int) c));
                } else {
                    out.append(c);
                }
            }
            inputArea.setText(out.toString());
        }
        runFormatAsync(false);
    }

    private void openInDtoTool() {
        MainFrame mainFrame = MainFrame.getMainFrame(inputArea);
        if (mainFrame == null) return;
        String payload = inputArea.getText();
        mainFrame.selectTool(ToolCatalog.JSON_DTO.getId());
        ToolPanel target = mainFrame.findTool(ToolCatalog.JSON_DTO.getId());
        if (target instanceof LazyToolPanel lazy) {
            target = lazy.resolveDelegate();
        }
        if (target != null) {
            target.receivePayload(payload, getName());
        }
    }

    private DefaultMutableTreeNode convertJsonNodeToTreeNode(JsonNode node, String keyName, int depth, boolean isLast) {
        String keyHtml = keyName.isEmpty() ? ""
                : "<span style='color:" + CodeTreeCellRenderer.C_KEY + "'>\"" + escapeHtml(keyName) + "\"</span>: ";
        String comma = isLast ? "" : "<span style='color:" + CodeTreeCellRenderer.C_MUTED + "'>,</span>";
        String color = CodeTreeCellRenderer.bracketPlaceholder(depth);

        if (node.isObject()) {
            String open = "<html>" + keyHtml + "<span style='color:" + color + "'><b>{</b></span></html>";
            String close = "<html>" + keyHtml + "<span style='color:" + color + "'><b>{ ... }</b></span>" + comma + "</html>";

            DefaultMutableTreeNode container = new DefaultMutableTreeNode(new CodeFolderNode(open, close));
            List<Map.Entry<String, JsonNode>> list = new ArrayList<>();
            node.fields().forEachRemaining(list::add);

            for (int i = 0; i < list.size(); i++) {
                Map.Entry<String, JsonNode> field = list.get(i);
                container.add(convertJsonNodeToTreeNode(field.getValue(), field.getKey(), depth + 1, i == list.size() - 1));
            }
            String endText = "<html><span style='color:" + color + "'><b>}</b></span>" + comma + "</html>";
            container.add(new DefaultMutableTreeNode(new CodeFolderNode(endText, endText)));
            return container;
        }
        if (node.isArray()) {
            String open = "<html>" + keyHtml + "<span style='color:" + color + "'><b>[</b></span></html>";
            String close = "<html>" + keyHtml + "<span style='color:" + color + "'><b>[ ... ]</b></span>" + comma + "</html>";

            DefaultMutableTreeNode container = new DefaultMutableTreeNode(new CodeFolderNode(open, close));
            for (int i = 0; i < node.size(); i++) {
                container.add(convertJsonNodeToTreeNode(node.get(i), "", depth + 1, i == node.size() - 1));
            }
            String endText = "<html><span style='color:" + color + "'><b>]</b></span>" + comma + "</html>";
            container.add(new DefaultMutableTreeNode(new CodeFolderNode(endText, endText)));
            return container;
        }

        String valHtml;
        if (node.isTextual()) {
            valHtml = "<span style='color:" + CodeTreeCellRenderer.C_STR + "'>\"" + escapeHtml(node.asText()) + "\"</span>";
        } else if (node.isNumber()) {
            valHtml = "<span style='color:" + CodeTreeCellRenderer.C_NUM + "'>" + node + "</span>";
        } else if (node.isBoolean()) {
            valHtml = "<span style='color:" + CodeTreeCellRenderer.C_NUM + "'><b>" + node + "</b></span>";
        } else {
            valHtml = "<span style='color:" + CodeTreeCellRenderer.C_MUTED + "'>null</span>";
        }
        String text = "<html>" + keyHtml + valHtml + comma + "</html>";
        return new DefaultMutableTreeNode(new CodeFolderNode(text, text));
    }

    private void generateCode(String lang) {
        String jsonText = inputArea.getText().trim();
        if (jsonText.isEmpty()) {
            statusStrip.warn(I18n.get("devtools.inputRequired"));
            return;
        }
        try {
            JsonNode rootNode = Json.mapper().readTree(jsonText);
            StringBuilder codeSb = new StringBuilder();
            if ("JAVA".equalsIgnoreCase(lang)) {
                buildJavaClass(rootNode, "RootDto", codeSb);
            } else {
                buildTsInterface(rootNode, "RootDto", codeSb);
            }

            JTextArea area = new JTextArea(codeSb.toString(), 18, 60);
            area.setEditable(false);
            JPanel dialogPanel = new JPanel(new BorderLayout(0, 8));
            dialogPanel.add(new JLabel(I18n.get("codec.kit.json.generated", lang)), BorderLayout.NORTH);
            dialogPanel.add(CodeEditor.wrap(area, false), BorderLayout.CENTER);

            JButton copyBtn = Buttons.primary(I18n.get("devtools.copy"), WorkbenchIcons.copy());
            copyBtn.addActionListener(e -> Buttons.copyWithFeedback(copyBtn, area.getText(), statusStrip));
            dialogPanel.add(copyBtn, BorderLayout.SOUTH);

            UIUtils.dialog(getView(), dialogPanel, I18n.get("codec.kit.json.dialog", lang));
        } catch (Exception ex) {
            statusStrip.error(parseErrorPrefix() + Errors.describeRoot(ex));
        }
    }

    private void buildJavaClass(JsonNode node, String className, StringBuilder sb) {
        if (!node.isObject()) return;
        sb.append("public class ").append(className).append(" {\n");
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        List<String> gettersAndSetters = new ArrayList<>();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String name = field.getKey();
            String type = getJavaType(field.getValue(), capitalize(name));
            sb.append("    private ").append(type).append(" ").append(name).append(";\n");
            String capName = capitalize(name);
            gettersAndSetters.add("    public " + type + " get" + capName + "() { return " + name + "; }\n"
                    + "    public void set" + capName + "(" + type + " " + name + ") { this." + name + " = " + name + "; }\n");
        }
        sb.append("\n");
        for (String gs : gettersAndSetters) {
            sb.append(gs);
        }
        sb.append("}\n\n");
    }

    private String getJavaType(JsonNode node, String fieldNameCap) {
        if (node.isTextual()) return "String";
        if (node.isInt() || node.isLong()) return "Integer";
        if (node.isFloat() || node.isDouble()) return "Double";
        if (node.isBoolean()) return "Boolean";
        if (node.isArray()) {
            return node.size() > 0 ? "List<" + getJavaType(node.get(0), fieldNameCap + "Item") + ">" : "List<Object>";
        }
        if (node.isObject()) return fieldNameCap + "Dto";
        return "Object";
    }

    private void buildTsInterface(JsonNode node, String interfaceName, StringBuilder sb) {
        if (!node.isObject()) return;
        sb.append("export interface ").append(interfaceName).append(" {\n");
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            sb.append("  ").append(field.getKey()).append("?: ").append(getTsType(field.getValue(), capitalize(field.getKey()))).append(";\n");
        }
        sb.append("}\n\n");
    }

    private String getTsType(JsonNode node, String fieldNameCap) {
        if (node.isTextual()) return "string";
        if (node.isNumber()) return "number";
        if (node.isBoolean()) return "boolean";
        if (node.isArray()) {
            return node.size() > 0 ? getTsType(node.get(0), fieldNameCap + "Item") + "[]" : "any[]";
        }
        if (node.isObject()) return fieldNameCap;
        return "any";
    }

    private static String capitalize(String str) {
        if (str == null || str.isEmpty()) return str;
        return Character.toUpperCase(str.charAt(0)) + str.substring(1);
    }
}
