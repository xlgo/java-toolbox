package com.aqishi.toolbox.ui.kit;

import javax.swing.Box;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;

/**
 * 工具条及卡片标题行。输入框优先伸缩，按钮按当前文案取宽度。
 * 放不下一行时先将整组操作移到下一行，再按控件边界折行。
 */
public class ActionBar extends JPanel {

    private int firstRight = -1;
    private Component heading;

    public ActionBar() {
        super(null);
        setOpaque(false);
    }

    public ActionBar left(Component component) {
        if (firstRight >= 0) throw new IllegalStateException("left() must be called before right()");
        add(component);
        return this;
    }

    public ActionBar right(Component component) {
        if (firstRight < 0) firstRight = getComponentCount();
        add(component);
        return this;
    }

    public ActionBar gap(int width) {
        add(Box.createHorizontalStrut(width));
        return this;
    }

    void heading(Component component) {
        heading = component;
        left(component);
    }

    void insertStatus(Component component, int index) {
        if (firstRight < 0) firstRight = getComponentCount();
        add(component, firstRight + index);
    }

    @Override
    public void setBounds(int x, int y, int width, int height) {
        boolean changed = width != getWidth();
        super.setBounds(x, y, width, height);
        if (changed && width > 0 && getPreferredSize().height != height) {
            javax.swing.SwingUtilities.invokeLater(this::revalidate);
        }
    }

    @Override
    public Dimension getPreferredSize() {
        return isPreferredSizeSet() ? super.getPreferredSize() : arrange(false, false);
    }

    @Override
    public Dimension getMinimumSize() {
        return isMinimumSizeSet() ? super.getMinimumSize() : arrange(false, true);
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    @Override
    public void doLayout() {
        arrange(true, false);
    }

    private record Item(Component control, boolean right, int width, int height, int minimum) {}

    private Dimension arrange(boolean place, boolean minimumSize) {
        Insets pad = getInsets();
        int available = getWidth() <= 0 ? Integer.MAX_VALUE : Math.max(1, getWidth() - pad.left - pad.right);
        List<Item> items = new ArrayList<>();
        int natural = 0, widest = 0, rightWidth = 0;
        for (int i = 0; i < getComponentCount(); i++) {
            Component child = getComponent(i);
            if (!child.isVisible()) continue;
            Dimension size = child.getPreferredSize();
            boolean right = firstRight >= 0 && i >= firstRight;
            int min = size.width;
            if (child == heading) min = Math.min(min, 84);
            if (child instanceof JTextField) min = Math.min(min, Math.max(96, child.getMinimumSize().width));
            items.add(new Item(child, right, size.width, size.height, Math.min(min, available)));
            natural += size.width + Tokens.SPACE_SM;
            widest = Math.max(widest, min);
            if (right) rightWidth += min + Tokens.SPACE_SM;
        }
        int y = pad.top;
        for (int start = 0; start < items.size();) {
            int end = start, used = 0, height = 0;
            while (end < items.size()) {
                Item next = items.get(end);
                int gap = end == start ? 0 : Tokens.SPACE_SM;
                if (end > start && (used + gap + next.minimum > available ||
                        (next.right && !items.get(end - 1).right && used + rightWidth > available))) break;
                used += gap + next.minimum;
                height = Math.max(height, next.height);
                end++;
            }
            if (start > 0) y += Tokens.SPACE_XS;
            if (place) position(items.subList(start, end), pad.left, y, height, available - used);
            y += height;
            start = end;
        }
        int width = minimumSize ? widest : Math.max(0, natural - Tokens.SPACE_SM);
        return new Dimension(width + pad.left + pad.right, y + pad.bottom);
    }

    private void position(List<Item> row, int x, int y, int height, int extra) {
        int fields = 0;
        int titleExtra = 0;
        for (Item item : row) {
            if (item.control instanceof JTextField) fields++;
            if (item.control == heading) titleExtra = Math.min(item.width - item.minimum, extra);
        }
        extra -= titleExtra;
        boolean right = false;
        for (Item item : row) {
            int width = item.minimum;
            if (item.control == heading) width += titleExtra;
            if (item.control instanceof JTextField) {
                int grow = extra / fields--;
                width += grow;
                extra -= grow;
            }
            if (item.right && !right && fields == 0 && !(item.control instanceof JTextField)) {
                x += extra;
            }
            right = item.right;
            item.control.setBounds(x, y + (height - item.height) / 2, width, item.height);
            x += width + Tokens.SPACE_SM;
        }
    }
}
