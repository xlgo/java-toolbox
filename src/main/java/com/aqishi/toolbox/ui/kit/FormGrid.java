package com.aqishi.toolbox.ui.kit;

import javax.swing.Box;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.util.ArrayList;
import java.util.List;

/**
 * 表单网格：标签列右对齐、输入列拉伸、行距统一。
 *
 * <p>解决各面板用 {@code FlowLayout} 手工拼行导致的标签不对齐、行距不一致问题。</p>
 *
 * <pre>{@code
 * FormGrid form = new FormGrid();
 * form.row("IP/CIDR", input, Buttons.primary("计算"));
 * form.row("掩码", maskCombo);
 * form.caption("例如 192.168.1.100/24");
 * }</pre>
 */
public class FormGrid extends JPanel {

    private final List<Row> rows = new ArrayList<>();
    private final int labelGap;
    private final int rowGap;

    public FormGrid() {
        this(Tokens.SPACE_MD, Tokens.SPACE_SM);
    }

    public FormGrid(int labelGap, int rowGap) {
        setLayout(new FormLayout());
        setOpaque(false);
        this.labelGap = labelGap;
        this.rowGap = rowGap;
    }

    /** 在可换行的参数组中让标签与控件作为一个整体移动。 */
    public static FormGrid inline(String label, Component field) {
        return new FormGrid(Tokens.SPACE_XS, 0).rowCompact(label, field);
    }

    /** 一行：标签 + 输入控件 */
    public FormGrid row(String label, Component field) {
        return row(label, field, null);
    }

    /**
     * 一行：标签 + 输入控件 + 行尾控件（按钮、单位、复选框等）。
     *
     * @param trailing 可为 null
     */
    public FormGrid row(String label, Component field, Component trailing) {
        return row(Fields.label(label == null ? "" : label), field, trailing, true);
    }

    /**
     * 一行，但输入控件保持自身首选宽度、左对齐，不拉满整列。
     *
     * <p>下拉框、微调器这类控件拉满一整行会显得松散，用这个重载。</p>
     */
    public FormGrid rowCompact(String label, Component field) {
        return rowCompact(label, field, null);
    }

    /** 不拉伸的一行，带行尾控件 */
    public FormGrid rowCompact(String label, Component field, Component trailing) {
        return row(Fields.label(label == null ? "" : label), field, trailing, false);
    }

    /**
     * 一行，标签由调用方提供。
     *
     * <p>标签需要跟随输入控件一起显示 / 隐藏，或者标签文本是动态的（例如「速度：15 次/秒」）时使用。</p>
     */
    public FormGrid row(JLabel label, Component field, Component trailing, boolean stretch) {
        label.setFont(Tokens.fontBody());
        label.setHorizontalAlignment(SwingConstants.RIGHT);
        if (label.getLabelFor() == null) {
            label.setLabelFor(field instanceof JScrollPane scroll ? scroll.getViewport().getView() : field);
        }
        return append(new Row(label, field, trailing, stretch, false, rowGap));
    }

    /** 整行控件（跨标签列），用于复选框组、分段控制等 */
    public FormGrid fullRow(Component component) {
        return append(new Row(null, component, null, true, true, rowGap));
    }

    /** 与输入列左边缘对齐的说明文字 */
    public FormGrid caption(String text) {
        return append(new Row(null, Fields.note(text), null, true, false, Tokens.SPACE_XS));
    }

    /** 让最后一行之下的空白由网格吸收，避免控件被垂直居中拉开 */
    public FormGrid glue() {
        return append(new Row(null, Box.createGlue(), null, true, true, 0));
    }

    /** 当前已添加的行数 */
    public int getRowCount() {
        return rows.size();
    }

    private record Row(JLabel label, Component field, Component trailing, boolean stretch,
                       boolean fullWidth, int gap) {}

    private FormGrid append(Row row) {
        if (row.label != null) add(row.label);
        add(row.field);
        if (row.trailing != null) add(row.trailing);
        rows.add(row);
        return this;
    }

    private static Dimension preferred(Component c) {
        return c != null && c.isVisible() ? c.getPreferredSize() : new Dimension();
    }

    /**
     * GridBagLayout 在宽度不足时会把所有行一并退回最小高度，裁掉已经折行的选项。
     * 这里仅共享标签列宽度。每行独立安排尾部操作，按实际内容高度排版。
     */
    private final class FormLayout implements LayoutManager {
        private int lastHeight;

        @Override public void addLayoutComponent(String name, Component component) {}
        @Override public void removeLayoutComponent(Component component) {
            rows.removeIf(row -> row.field == component);
        }
        @Override public Dimension minimumLayoutSize(Container parent) { return measure(true, false); }
        @Override public Dimension preferredLayoutSize(Container parent) { return measure(false, false); }

        @Override public void layoutContainer(Container parent) {
            int height = measure(false, true).height;
            if (lastHeight != height) {
                lastHeight = height;
                javax.swing.SwingUtilities.invokeLater(FormGrid.this::revalidate);
            }
        }

        private Dimension measure(boolean minimum, boolean place) {
            Insets insets = getInsets();
            int width = getWidth() - insets.left - insets.right;
            int labelWidth = 0;
            for (Row row : rows) {
                labelWidth = Math.max(labelWidth, preferred(row.label).width);
            }
            int indent = labelWidth == 0 ? 0 : labelWidth + labelGap;
            int needed = labelWidth;
            int y = insets.top;
            for (Row row : rows) {
                Dimension label = preferred(row.label);
                Dimension field = preferred(row.field);
                Dimension tail = preferred(row.trailing);
                if (label.height + field.height + tail.height == 0) continue;

                int offset = row.fullWidth ? 0 : indent;
                int minField = row.field.isVisible() ? row.field.getMinimumSize().width : 0;
                int tailSpace = tail.width > 0 ? tail.width + Tokens.SPACE_SM : 0;
                int natural = offset + field.width + tailSpace;
                needed = Math.max(needed, minimum ? Math.max(minField, tail.width) : natural);
                int available = width > 0 ? width : natural;
                // 优先保留可编辑的宽度。窄列先把标签移至上方，仍放不下再将尾部操作换行。
                int readable = Math.max(minField, Math.min(field.width, 3 * Tokens.CONTROL_HEIGHT));
                boolean stackLabel = offset + readable + tailSpace > available;
                if (stackLabel) offset = 0;
                int room = Math.max(0, available - offset);
                boolean wrapTail = tailSpace > 0 && readable + tailSpace > room;
                int fieldWidth = Math.max(0, room - (wrapTail ? 0 : tailSpace));
                if (!row.stretch) fieldWidth = Math.min(field.width, fieldWidth);
                int line = Math.max(field.height, wrapTail ? 0 : tail.height);
                if (!stackLabel) line = Math.max(line, label.height);
                if (y > insets.top) y += row.gap;
                int x = insets.left + offset;
                if (place && label.width > 0) {
                    int dx = stackLabel ? 0 : labelWidth - label.width;
                    int dy = stackLabel ? 0 : (Math.min(line, Tokens.CONTROL_HEIGHT) - label.height) / 2;
                    row.label.setBounds(insets.left + dx, y + Math.max(0, dy),
                            Math.min(available, label.width), label.height);
                }
                if (stackLabel && label.height > 0) y += label.height + Tokens.SPACE_XS;
                if (place) {
                    row.field.setBounds(x, y + (line - field.height) / 2, fieldWidth, field.height);
                    if (tail.width > 0) {
                        int tailX = wrapTail ? insets.left : x + fieldWidth + Tokens.SPACE_SM;
                        int tailY = wrapTail ? y + line + Tokens.SPACE_XS : y + (line - tail.height) / 2;
                        row.trailing.setBounds(tailX, tailY, Math.min(tail.width, available), tail.height);
                    }
                }
                y += line + (wrapTail ? Tokens.SPACE_XS + tail.height : 0);
            }
            return new Dimension(insets.left + needed + insets.right, y + insets.bottom);
        }
    }
}
