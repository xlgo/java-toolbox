package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.ui.kit.Tokens;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import java.awt.*;

/**
 * 折叠树行内渲染器：根据展开状态切换 {@link CodeFolderNode} 文本，并根据当前浅/深色主题动态映射代码语法配色。
 */
class CodeTreeCellRenderer extends DefaultTreeCellRenderer {

    static final String C_KEY = "__C_KEY__";
    static final String C_STR = "__C_STR__";
    static final String C_NUM = "__C_NUM__";
    static final String C_MUTED = "__C_MUTED__";
    static final String C_B0 = "__C_B0__";
    static final String C_B1 = "__C_B1__";
    static final String C_B2 = "__C_B2__";
    static final String C_B3 = "__C_B3__";

    CodeTreeCellRenderer() {
        setOpenIcon(null);
        setClosedIcon(null);
        setLeafIcon(null);
        setBackgroundNonSelectionColor(new Color(0, 0, 0, 0));
        setBorderSelectionColor(new Color(0, 0, 0, 0));
    }

    @Override
    public Component getTreeCellRendererComponent(JTree tree, Object value, boolean sel,
                                                  boolean expanded, boolean leaf, int row, boolean hasFocus) {
        super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);

        if (value instanceof DefaultMutableTreeNode) {
            Object userObj = ((DefaultMutableTreeNode) value).getUserObject();
            if (userObj instanceof CodeFolderNode) {
                CodeFolderNode node = (CodeFolderNode) userObj;
                String raw = expanded ? node.openText : node.closeText;
                setText(applyThemeColors(raw, sel));
            }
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

    private static String applyThemeColors(String raw, boolean selected) {
        if (raw == null || raw.indexOf("__C_") < 0) {
            return raw;
        }
        boolean dark = Tokens.isDark();
        if (selected) {
            String selFg = toHex(UIManager.getColor("List.selectionForeground"), dark ? "#FFFFFF" : "#111111");
            return raw.replace(C_KEY, selFg)
                    .replace(C_STR, selFg)
                    .replace(C_NUM, selFg)
                    .replace(C_MUTED, selFg)
                    .replace(C_B0, selFg)
                    .replace(C_B1, selFg)
                    .replace(C_B2, selFg)
                    .replace(C_B3, selFg);
        }
        return raw.replace(C_KEY, dark ? "#a9c9ff" : "#234f98")
                .replace(C_STR, dark ? "#85d8ba" : "#08765b")
                .replace(C_NUM, dark ? "#f0af81" : "#99430b")
                .replace(C_MUTED, dark ? "#abb2bf" : "#6e7781")
                .replace(C_B0, dark ? "#c678dd" : "#8250df")
                .replace(C_B1, dark ? "#61afef" : "#0969da")
                .replace(C_B2, dark ? "#e5c07b" : "#9a6700")
                .replace(C_B3, dark ? "#56b6c2" : "#0f766e");
    }

    private static String toHex(Color color, String fallback) {
        if (color == null) {
            return fallback;
        }
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }

    static String bracketPlaceholder(int depth) {
        switch (Math.floorMod(depth, 4)) {
            case 0: return C_B0;
            case 1: return C_B1;
            case 2: return C_B2;
            default: return C_B3;
        }
    }
}
