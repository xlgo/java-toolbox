package com.aqishi.toolbox.feature.cloud.ui;

import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;
import com.fasterxml.jackson.databind.JsonNode;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 资源 YAML 查看窗口：主题自适应折叠树视图与原始 YAML 文本并排成页签。
 */
final class K8sYamlViewer {

    private K8sYamlViewer() {
    }

    static void show(String resourceName, String yaml, JsonNode jsonNode) {
        show(null, resourceName, yaml, jsonNode);
    }

    static void show(Component parent, String resourceName, String yaml, JsonNode jsonNode) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, "YAML: " + resourceName, Dialog.ModalityType.MODELESS);
        dialog.setSize(780, 600);
        dialog.setLocationRelativeTo(owner != null ? owner : parent);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        StatusStrip statusStrip = new StatusStrip();
        JTabbedPane tabs = new JTabbedPane();
        tabs.setBorder(null);

        // Tab 1: 折叠树视图（使用 Tokens 语义色随深浅主题实时适配）
        JTree tree = new JTree(new DefaultMutableTreeNode("Resource"));
        tree.setFont(Tokens.fontMono());
        tree.putClientProperty("JTree.lineStyle", "None");
        tree.setRootVisible(true);
        tree.setShowsRootHandles(true);
        tree.setRowHeight(22);

        DefaultTreeCellRenderer renderer = new DefaultTreeCellRenderer() {
            @Override
            public Component getTreeCellRendererComponent(JTree t, Object value, boolean sel,
                                                          boolean expanded, boolean leaf, int r, boolean hasFocus) {
                super.getTreeCellRendererComponent(t, value, sel, expanded, leaf, r, hasFocus);
                if (value instanceof DefaultMutableTreeNode dm && dm.getUserObject() instanceof FolderNode node) {
                    setText(expanded ? node.openText : node.closeText);
                }
                if (sel) {
                    setBackground(UIManager.getColor("List.selectionBackground"));
                    setForeground(UIManager.getColor("List.selectionForeground"));
                } else {
                    setBackground(null);
                    setForeground(Tokens.foreground());
                }
                return this;
            }
        };
        renderer.setOpenIcon(null);
        renderer.setClosedIcon(null);
        renderer.setLeafIcon(null);
        tree.setCellRenderer(renderer);

        if (jsonNode != null) {
            DefaultMutableTreeNode rootTreeNode = toTreeNode(jsonNode, resourceName, true);
            tree.setModel(new DefaultTreeModel(rootTreeNode));
            for (int i = 0; i < Math.min(tree.getRowCount(), 25); i++) {
                tree.expandRow(i);
            }
        }

        tabs.addTab("Tree", Fields.scroll(tree));

        // Tab 2: 原始 YAML 文本
        JTextArea area = Fields.output(16, 60);
        area.setText(yaml == null ? "" : yaml);
        area.setCaretPosition(0);
        tabs.addTab("YAML", CodeEditor.wrap(area));

        JButton copyBtn = Buttons.secondary(I18n.get("devtools.copy"));
        Buttons.bindCopy(copyBtn, () -> yaml == null ? "" : yaml, statusStrip);
        JButton closeBtn = Buttons.ghost("×");
        closeBtn.addActionListener(e -> dialog.dispose());

        ActionBar bottom = new ActionBar();
        bottom.left(statusStrip);
        bottom.right(copyBtn);
        bottom.right(closeBtn);

        JPanel content = Layouts.page();
        content.add(tabs, BorderLayout.CENTER);
        content.add(bottom, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.setVisible(true);
    }

    private static String toHex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }

    private static DefaultMutableTreeNode toTreeNode(JsonNode node, String keyName, boolean isLast) {
        String keyColor = toHex(Tokens.accent());
        String valStrColor = toHex(Tokens.success());
        String valNumColor = toHex(Tokens.warning());
        String mutedColor = toHex(Tokens.mutedForeground());
        String bracketColor = toHex(Tokens.foreground());

        String keyHtml = keyName.isEmpty() ? "" : "<span style='color:" + keyColor + "'>\"" + escapeHtml(keyName) + "\"</span>: ";
        String comma = isLast ? "" : "<span style='color:" + mutedColor + "'>,</span>";

        if (node.isObject()) {
            String open = "<html>" + keyHtml + "<span style='color:" + bracketColor + "'><b>{</b></span></html>";
            String close = "<html>" + keyHtml + "<span style='color:" + bracketColor + "'><b>{ ... }</b></span>" + comma + "</html>";
            DefaultMutableTreeNode container = new DefaultMutableTreeNode(new FolderNode(open, close));

            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            List<Map.Entry<String, JsonNode>> list = new ArrayList<>();
            while (fields.hasNext()) {
                list.add(fields.next());
            }
            for (int i = 0; i < list.size(); i++) {
                Map.Entry<String, JsonNode> field = list.get(i);
                container.add(toTreeNode(field.getValue(), field.getKey(), i == list.size() - 1));
            }
            String endText = "<html><span style='color:" + bracketColor + "'><b>}</b></span>" + comma + "</html>";
            container.add(new DefaultMutableTreeNode(new FolderNode(endText, endText)));
            return container;
        } else if (node.isArray()) {
            String open = "<html>" + keyHtml + "<span style='color:" + bracketColor + "'><b>[</b></span></html>";
            String close = "<html>" + keyHtml + "<span style='color:" + bracketColor + "'><b>[ ... ]</b></span>" + comma + "</html>";
            DefaultMutableTreeNode container = new DefaultMutableTreeNode(new FolderNode(open, close));
            for (int i = 0; i < node.size(); i++) {
                container.add(toTreeNode(node.get(i), "", i == node.size() - 1));
            }
            String endText = "<html><span style='color:" + bracketColor + "'><b>]</b></span>" + comma + "</html>";
            container.add(new DefaultMutableTreeNode(new FolderNode(endText, endText)));
            return container;
        } else {
            String valHtml;
            if (node.isTextual()) {
                valHtml = "<span style='color:" + valStrColor + "'>\"" + escapeHtml(node.asText()) + "\"</span>";
            } else if (node.isNumber() || node.isBoolean()) {
                valHtml = "<span style='color:" + valNumColor + "'><b>" + node + "</b></span>";
            } else {
                valHtml = "<span style='color:" + mutedColor + "'>null</span>";
            }
            String text = "<html>" + keyHtml + valHtml + comma + "</html>";
            return new DefaultMutableTreeNode(new FolderNode(text, text));
        }
    }

    private static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static final class FolderNode {
        final String openText;
        final String closeText;

        FolderNode(String openText, String closeText) {
            this.openText = openText;
            this.closeText = closeText;
        }

        @Override
        public String toString() {
            return openText;
        }
    }
}
