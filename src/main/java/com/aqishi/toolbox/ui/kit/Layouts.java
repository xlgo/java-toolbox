package com.aqishi.toolbox.ui.kit;

import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridLayout;

/**
 * 页面骨架工具：统一的内容区边距、卡片纵向堆叠、等宽分栏与分隔条。
 *
 * <p>所有工具面板都用 {@link #page()} 作为根容器，保证工具之间的外边距一致。</p>
 */
public final class Layouts {

    private Layouts() {
    }

    /** 工具页根容器：统一外边距 + BorderLayout */
    public static JPanel page() {
        return new Page();
    }

    private static final class Page extends JPanel {
        private final EmptyBorder normal = margin(Tokens.SPACE_LG);
        private final EmptyBorder compact = margin(Tokens.SPACE_SM);

        Page() {
            super(new BorderLayout(Tokens.SPACE_MD, Tokens.SPACE_MD));
            setOpaque(false);
            setBorder(normal);
        }

        private static EmptyBorder margin(int size) { return new EmptyBorder(size, size, size, size); }

        @Override
        public void setBounds(int x, int y, int width, int height) {
            if (getBorder() == normal || getBorder() == compact) {
                setBorder(width < 720 || height < 460 ? compact : normal);
            }
            super.setBounds(x, y, width, height);
        }

        @Override public Dimension getMinimumSize() {
            return isMinimumSizeSet() ? super.getMinimumSize() : pageMinimum(this, super.getMinimumSize());
        }
    }

    /** BorderLayout 实际按首选高度布局顶栏和底栏，只允许中间工作区收缩。 */
    public static Dimension pageMinimum(JComponent view) {
        Dimension size = view.getMinimumSize();
        return view instanceof Page || view.isMinimumSizeSet() ? size : pageMinimum(view, size);
    }

    private static Dimension pageMinimum(JComponent view, Dimension size) {
        int height = size.height;
        if (view.getLayout() instanceof BorderLayout layout) {
            for (String edge : new String[]{ BorderLayout.NORTH, BorderLayout.SOUTH }) {
                Component section = layout.getLayoutComponent(view, edge);
                if (section != null && section.isVisible()) {
                    height += Math.max(0, section.getPreferredSize().height - section.getMinimumSize().height);
                }
            }
        }
        return new Dimension(size.width, height);
    }

    /** 无外边距的透明 BorderLayout 容器 */
    public static JPanel box() {
        return box(0, 0);
    }

    /** 无外边距的透明 BorderLayout 容器，可指定间距 */
    public static JPanel box(int horizontalGap, int verticalGap) {
        JPanel panel = new JPanel(new BorderLayout(horizontalGap, verticalGap));
        panel.setOpaque(false);
        return panel;
    }

    /**
     * 纵向堆叠：子组件按顺序自上而下排列，宽度撑满、高度取各自首选高度。
     *
     * <p>用一层包装容器动态回报最大高度，而不是在构造时把 {@code maximumSize} 锁死——
     * 否则内容高度随宽度变化的子组件（例如会换行的复选框行）在窗口变窄后会被切掉。</p>
     */
    public static JPanel stack(int gap, Component... children) {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        for (int i = 0; i < children.length; i++) {
            if (i > 0 && gap > 0) {
                panel.add(javax.swing.Box.createVerticalStrut(gap));
            }
            Component child = children[i];
            if (child instanceof JComponent) {
                ((JComponent) child).setAlignmentX(Component.LEFT_ALIGNMENT);
            }
            StackItem item = new StackItem(child);
            item.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(item);
        }
        return panel;
    }

    /** 只把高度限制在子组件当前首选高度，宽度放开 */
    private static final class StackItem extends JPanel {
        StackItem(Component child) {
            super(new BorderLayout());
            setOpaque(false);
            add(child, BorderLayout.CENTER);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /**
     * 会换行的横向流式行，并且换行后的高度会计入首选高度。
     *
     * <p>{@link java.awt.FlowLayout} 折行后首选高度仍按一行计算，放进 {@code GridBagLayout}
     * 会把折下去的那几行整排裁掉；这里按当前宽度重新计算所需高度，并把最小宽度压到单个子组件，
     * 这样窄窗口下才会真的换行而不是把行尾控件挤没。</p>
     */
    public static JPanel wrapRow(int horizontalGap, int verticalGap, Component... children) {
        WrapRow panel = new WrapRow(horizontalGap, verticalGap);
        for (Component child : children) {
            panel.add(child);
        }
        return panel;
    }

    /** 会换行的横向流式行，使用默认间距 */
    public static JPanel wrapRow(Component... children) {
        return wrapRow(Tokens.SPACE_MD, Tokens.SPACE_XS, children);
    }

    private static final class WrapRow extends JPanel {

        WrapRow(int horizontalGap, int verticalGap) {
            super(new WrapLayout(horizontalGap, verticalGap));
            setOpaque(false);
            // 宽度变化会改变行数，因而改变所需高度：必须让上层重新做一次布局
            addComponentListener(new java.awt.event.ComponentAdapter() {
                @Override
                public void componentResized(java.awt.event.ComponentEvent event) {
                    revalidate();
                }
            });
        }
    }

    /**
     * 自动换行的行布局。
     *
     * <p>相比 {@link java.awt.FlowLayout}：首选高度按**当前可用宽度**计算，所以折行后的高度会
     * 被上层正确分配；首尾不留额外空隙，同一行高矮不一的控件垂直居中。</p>
     */
    private static final class WrapLayout implements java.awt.LayoutManager {

        private final int horizontalGap;
        private final int verticalGap;

        WrapLayout(int horizontalGap, int verticalGap) {
            this.horizontalGap = horizontalGap;
            this.verticalGap = verticalGap;
        }

        @Override
        public void addLayoutComponent(String name, Component component) {
        }

        @Override
        public void removeLayoutComponent(Component component) {
        }

        @Override
        public Dimension preferredLayoutSize(java.awt.Container target) {
            return arrange(target, availableWidth(target), false);
        }

        @Override
        public Dimension minimumLayoutSize(java.awt.Container target) {
            java.awt.Insets insets = target.getInsets();
            int widest = 0;
            for (Component child : target.getComponents()) {
                if (!child.isVisible()) {
                    continue;
                }
                Dimension size = child.getPreferredSize();
                widest = Math.max(widest, size.width);
            }
            return new Dimension(
                    widest + insets.left + insets.right,
                    preferredLayoutSize(target).height);
        }

        /** 容器自身还没有宽度时（首次布局），向上找一个已经有宽度的祖先 */
        private int availableWidth(java.awt.Container target) {
            int width = target.getWidth();
            java.awt.Container cursor = target;
            while (width <= 0 && cursor.getParent() != null) {
                cursor = cursor.getParent();
                width = cursor.getWidth();
            }
            return width <= 0 ? Integer.MAX_VALUE : width;
        }

        private Dimension arrange(java.awt.Container target, int width, boolean place) {
            java.awt.Insets insets = target.getInsets();
            int available = Math.max(1, width - insets.left - insets.right);
            int rowWidth = 0;
            int rowHeight = 0;
            int totalWidth = 0;
            int totalHeight = 0;
            int start = 0;
            Component[] children = target.getComponents();
            for (int i = 0; i <= children.length; i++) {
                boolean end = i == children.length;
                if (!end && !children[i].isVisible()) continue;
                Dimension size = end ? null : children[i].getPreferredSize();
                int w = end ? 0 : Math.min(available, size.width);
                if (end || (rowWidth > 0 && rowWidth + horizontalGap + w > available)) {
                    if (place) {
                        int x = insets.left;
                        for (int j = start; j < i; j++) {
                            Component child = children[j];
                            if (!child.isVisible()) continue;
                            Dimension bounds = child.getPreferredSize();
                            int childWidth = Math.min(available, bounds.width);
                            child.setBounds(x, insets.top + totalHeight + (rowHeight - bounds.height) / 2,
                                    childWidth, bounds.height);
                            x += childWidth + horizontalGap;
                        }
                    }
                    totalWidth = Math.max(totalWidth, rowWidth);
                    totalHeight += rowHeight;
                    if (end) break;
                    totalHeight += verticalGap;
                    start = i;
                    rowWidth = rowHeight = 0;
                }
                rowWidth += (rowWidth > 0 ? horizontalGap : 0) + w;
                rowHeight = Math.max(rowHeight, size.height);
            }
            return new Dimension(
                    totalWidth + insets.left + insets.right,
                    totalHeight + insets.top + insets.bottom);
        }

        @Override
        public void layoutContainer(java.awt.Container target) {
            arrange(target, target.getWidth(), true);
        }
    }

    /** 纵向堆叠，默认卡片间距 */
    public static JPanel stack(Component... children) {
        return stack(Tokens.SPACE_LG, children);
    }

    /** 等宽分栏 */
    public static JPanel columns(int gap, Component... children) {
        JPanel panel = new JPanel(new GridLayout(1, children.length, gap, 0));
        panel.setOpaque(false);
        for (Component child : children) {
            panel.add(child);
        }
        return panel;
    }

    /** 等高分行 */
    public static JPanel rows(int gap, Component... children) {
        JPanel panel = new JPanel(new GridLayout(children.length, 1, 0, gap));
        panel.setOpaque(false);
        for (Component child : children) {
            panel.add(child);
        }
        return panel;
    }

    /** 无边框分隔面板，分隔条细而可拖动 */
    public static JSplitPane split(int orientation, Component first, Component second, double weight) {
        JSplitPane split = new JSplitPane(orientation, first, second);
        split.setBorder(null);
        split.setOpaque(false);
        split.setContinuousLayout(true);
        split.setDividerSize(Tokens.SPACE_SM);
        split.setResizeWeight(weight);
        return split;
    }

    /** 左右分隔 */
    public static JSplitPane splitHorizontal(Component left, Component right, double weight) {
        return split(JSplitPane.HORIZONTAL_SPLIT, left, right, weight);
    }

    /** 上下分隔 */
    public static JSplitPane splitVertical(Component top, Component bottom, double weight) {
        return split(JSplitPane.VERTICAL_SPLIT, top, bottom, weight);
    }

    /** 按工作区的实际宽度切换方向，两个方向分别记忆用户拖动的比例。 */
    public static JSplitPane adaptiveSplit(Component first, Component second, int breakpoint,
                                          double horizontalRatio, double verticalRatio) {
        JSplitPane pane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, first, second) {
            private final double[] ratios = { verticalRatio, horizontalRatio };
            private boolean positioning;
            private boolean resized;

            @Override
            public void setBounds(int x, int y, int width, int height) {
                int direction = width >= breakpoint ? HORIZONTAL_SPLIT : VERTICAL_SPLIT;
                boolean changed = getOrientation() != direction || getWidth() != width || getHeight() != height;
                super.setBounds(x, y, width, height);
                if (ratios == null || !changed || width <= 0 || height <= 0) return;
                resized = true;
                if (direction != getOrientation()) {
                    setOrientation(direction);
                    javax.swing.SwingUtilities.invokeLater(this::revalidate);
                }
            }

            @Override
            public void doLayout() {
                // 切换方向时 BasicSplitPaneUI 会在首次布局重置分隔位置。
                // 等两侧都有实际尺寸后再应用比例，避免 UI 回写覆盖用户的偏好。
                positioning = true;
                try {
                    super.doLayout();
                    if (resized) {
                        resized = false;
                        double ratio = ratios[getOrientation()];
                        setResizeWeight(ratio);
                        applyRatio(this, ratio);
                        super.doLayout();
                    }
                } finally {
                    positioning = false;
                }
            }

            @Override
            public void setDividerLocation(int location) {
                int usable = extent(this) - getDividerSize();
                if (!positioning && ratios != null && location > 0 && location < usable) {
                    ratios[getOrientation()] = (double) location / usable;
                }
                super.setDividerLocation(location);
            }
        };
        pane.setBorder(null);
        pane.setOpaque(false);
        pane.setContinuousLayout(true);
        pane.setDividerSize(Tokens.SPACE_MD);
        return pane;
    }

    /**
     * 左右分隔，并按比例设置初始分隔位置。
     *
     * <p>{@code resizeWeight} 只影响「窗口变化时多余空间怎么分」，初始位置仍取决于子组件首选宽度，
     * 常常会让一侧一上来就只剩一条缝。这里在第一次拿到实际尺寸时按比例摆一次分隔条。</p>
     *
     * @param initialRatio 左侧初始占比，0 到 1
     */
    public static JSplitPane splitHorizontal(
            Component left, Component right, double weight, double initialRatio) {
        return placeDivider(split(JSplitPane.HORIZONTAL_SPLIT, left, right, weight), initialRatio);
    }

    /** 上下分隔，并按比例设置初始分隔位置 */
    public static JSplitPane splitVertical(
            Component top, Component bottom, double weight, double initialRatio) {
        return placeDivider(split(JSplitPane.VERTICAL_SPLIT, top, bottom, weight), initialRatio);
    }

    /**
     * 在拿到实际尺寸后按比例摆一次分隔条，并用两侧子组件的最小尺寸夹住结果。
     *
     * <p>两点容易踩坑：</p>
     * <ul>
     *   <li>嵌套分隔面板时，外层 {@code setDividerLocation} 要到下一轮布局才生效。若在
     *       {@code componentResized} 里立即读取内层宽度，拿到的还是旧值，比例就会算错——
     *       所以这里推迟到下一次事件循环再摆放，让外层先落位。</li>
     *   <li>{@code setDividerLocation} 只在拖动时受最小尺寸约束，程序设置不受约束，
     *       比例可能把一侧压到内容装不下。这里显式夹一次。</li>
     * </ul>
     */
    private static JSplitPane placeDivider(final JSplitPane split, final double ratio) {
        split.addComponentListener(new java.awt.event.ComponentAdapter() {
            private boolean placed;

            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                if (placed) {
                    return;
                }
                if (extent(split) <= 0) {
                    return;
                }
                placed = true;
                javax.swing.SwingUtilities.invokeLater(new Runnable() {
                    @Override
                    public void run() {
                        applyRatio(split, ratio);
                    }
                });
            }
        });
        return split;
    }

    private static int extent(JSplitPane split) {
        return split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT
                ? split.getWidth()
                : split.getHeight();
    }

    private static void applyRatio(JSplitPane split, double ratio) {
        int total = extent(split);
        if (total <= 0) {
            return;
        }
        boolean horizontal = split.getOrientation() == JSplitPane.HORIZONTAL_SPLIT;
        int usable = total - split.getDividerSize();
        int location = (int) Math.round(usable * ratio);
        int firstMin = minimumExtent(split.getLeftComponent(), horizontal);
        int secondMin = minimumExtent(split.getRightComponent(), horizontal);
        location = Math.max(location, firstMin);
        location = Math.min(location, usable - secondMin);
        if (location > 0 && location < usable && location != split.getDividerLocation()) {
            split.setDividerLocation(location);
        }
    }

    private static int minimumExtent(Component component, boolean horizontal) {
        if (component == null) {
            return 0;
        }
        Dimension minimum = component.getMinimumSize();
        return horizontal ? minimum.width : minimum.height;
    }
}
