package com.aqishi.toolbox.ui.kit;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import com.aqishi.toolbox.util.I18n;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 卡片容器：圆角描边 + 可选标题带 + 内容区 + 可选折叠支持。
 *
 * <p>用来替代到处出现的 {@code TitledBorder}。标题带与内容之间只用一条细线分隔，
 * 不叠加阴影或额外留白；背景与描边在绘制时从 {@link Tokens} 读取，切换主题即跟随。</p>
 *
 * <p>支持原生折叠功能：配置卡片可一键折叠收缩为单行标题栏，极大地释放主要操作区域的可视空间，
 * 折叠后标题右侧的动作栏（连接/开始/停止等）依然可见可用。</p>
 *
 * <p>典型用法：</p>
 * <pre>{@code
 * Card card = Card.titled("随机数据配置").setCollapsible(true);
 * card.setContent(form);
 * card.addHeaderAction(Buttons.primary("生成数据"));
 * }</pre>
 */
public class Card extends JPanel {

    private ActionBar header;
    private JLabel titleLabel;
    private JLabel subtitleLabel;
    private JPanel titleBox;
    private int statusCount;
    private JPanel footer;
    private final JPanel content = new JPanel(new BorderLayout());
    private boolean flush;

    // 折叠支持
    private boolean collapsible = false;
    private boolean collapsed = false;
    private JButton collapseIndicator;
    private Hairline headerHairline;
    private JPanel headerWrapper;
    private List<Consumer<Boolean>> collapseListeners;

    /** 无标题卡片 */
    public static Card plain() {
        return new Card(null, null);
    }

    /** 带标题的卡片 */
    public static Card titled(String title) {
        return new Card(title, null);
    }

    /** 带标题与副标题（说明文字）的卡片 */
    public static Card titled(String title, String subtitle) {
        return new Card(title, subtitle);
    }

    /** 创建支持折叠的带标题卡片 */
    public static Card collapsible(String title) {
        return titled(title).setCollapsible(true);
    }

    /** 创建支持折叠的带标题与副标题卡片 */
    public static Card collapsible(String title, String subtitle) {
        return titled(title, subtitle).setCollapsible(true);
    }

    /** 带标题的卡片，内容直接铺满（内容自带边距时使用，例如表格、编辑器） */
    public static Card flush(String title) {
        return flush(title, null);
    }

    /** 带标题与副标题的铺满型卡片 */
    public static Card flush(String title, String subtitle) {
        Card card = new Card(title, subtitle);
        card.setFlush(true);
        return card;
    }

    public Card(String title, String subtitle) {
        super(new BorderLayout());
        setOpaque(false);
        content.setOpaque(false);
        applyContentPadding();
        add(content, BorderLayout.CENTER);
        if (title != null) {
            buildHeader(title, subtitle);
        }
    }

    private void buildHeader(String title, String subtitle) {
        header = new ActionBar();

        titleLabel = new JLabel(title);
        titleLabel.setToolTipText(title);
        titleLabel.setFont(Tokens.fontSectionTitle());
        titleLabel.setForeground(Tokens.foreground());

        collapseIndicator = Buttons.compact("", new ChevronIcon(true, 14));
        Dimension indicatorSize = new Dimension(Tokens.SPACE_XL, Tokens.SPACE_XL);
        collapseIndicator.setPreferredSize(indicatorSize);
        collapseIndicator.setMinimumSize(indicatorSize);
        collapseIndicator.addActionListener(e -> toggleCollapsed());
        collapseIndicator.setVisible(false);

        titleBox = new JPanel();
        titleBox.setBorder(new EmptyBorder(0, 0, 0, Tokens.SPACE_XS));
        titleBox.setOpaque(false);
        titleBox.setLayout(new javax.swing.BoxLayout(titleBox, javax.swing.BoxLayout.Y_AXIS));
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        titleBox.add(titleLabel);

        if (subtitle != null && !subtitle.isEmpty()) {
            subtitleLabel = new JLabel(subtitle);
            subtitleLabel.setToolTipText(subtitle);
            subtitleLabel.setFont(Tokens.fontCaption());
            subtitleLabel.setForeground(Tokens.mutedForeground());
            subtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            titleBox.add(javax.swing.Box.createVerticalStrut(2));
            titleBox.add(subtitleLabel);
        }

        JPanel leftBox = new JPanel(new BorderLayout(Tokens.SPACE_XS, 0));
        leftBox.setOpaque(false);
        leftBox.add(collapseIndicator, BorderLayout.WEST);
        leftBox.add(titleBox, BorderLayout.CENTER);

        header.heading(leftBox);

        headerWrapper = new JPanel(new BorderLayout());
        headerWrapper.setOpaque(false);
        headerWrapper.setBorder(new EmptyBorder(
                Tokens.SPACE_SM, Tokens.CARD_PADDING, Tokens.SPACE_SM, Tokens.CARD_PADDING));
        headerWrapper.add(header, BorderLayout.CENTER);

        headerHairline = new Hairline();

        JPanel headerBlock = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics graphics) {
                graphics.setColor(Tokens.cardHeaderBackground());
                graphics.fillRect(0, 0, getWidth(), getHeight());
                super.paintComponent(graphics);
            }
        };
        headerBlock.setOpaque(false);
        headerBlock.add(headerWrapper, BorderLayout.CENTER);
        headerBlock.add(headerHairline, BorderLayout.SOUTH);
        add(headerBlock, BorderLayout.NORTH);

        java.awt.event.MouseAdapter clickAdapter = new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (!collapsible || !javax.swing.SwingUtilities.isLeftMouseButton(e)) return;
                toggleCollapsed();
            }
        };
        headerWrapper.addMouseListener(clickAdapter);
        leftBox.addMouseListener(clickAdapter);
        titleBox.addMouseListener(clickAdapter);
        titleLabel.addMouseListener(clickAdapter);
        if (subtitleLabel != null) subtitleLabel.addMouseListener(clickAdapter);
    }

    private void applyContentPadding() {
        if (flush) {
            content.setBorder(BorderFactory.createEmptyBorder(1, 1, 1, 1));
        } else {
            content.setBorder(new EmptyBorder(
                    Tokens.SPACE_MD, Tokens.CARD_PADDING, Tokens.CARD_PADDING, Tokens.CARD_PADDING));
        }
    }

    /** 内容是否铺满卡片（不加内边距） */
    public Card setFlush(boolean value) {
        this.flush = value;
        applyContentPadding();
        return this;
    }

    /** 内容容器，可直接按 BorderLayout 使用 */
    public JPanel getContent() {
        return content;
    }

    /** 设置卡片主体内容（占据 CENTER） */
    public Card setContent(Component component) {
        content.removeAll();
        content.add(component, BorderLayout.CENTER);
        return this;
    }

    /**
     * 在标题右侧添加操作控件。
     *
     * <p>按调用顺序从左到右排列，所以**主操作最后添加**才会落在最右侧。</p>
     */
    public Card addHeaderAction(Component component) {
        if (header == null) {
            throw new IllegalStateException("card has no header");
        }
        header.right(component);
        return this;
    }

    /**
     * 在标题栏动作区左侧挂载状态胶囊徽章（卡片折叠时依然可见）。
     */
    public Card addHeaderStatus(Component component) {
        if (header == null) {
            throw new IllegalStateException("card has no header");
        }
        header.insertStatus(component, statusCount++);
        return this;
    }

    /**
     * 卡片底部状态条：与内容之间用细线分隔。
     *
     * <p>用于放统计信息、连接状态、进度这类附属信息。</p>
     */
    public Card setFooter(Component component) {
        if (footer != null) {
            remove(footer);
        }
        footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        JPanel inner = new JPanel(new BorderLayout());
        inner.setOpaque(false);
        inner.setBorder(new EmptyBorder(
                Tokens.SPACE_SM, Tokens.CARD_PADDING, Tokens.SPACE_SM, Tokens.CARD_PADDING));
        inner.add(component, BorderLayout.CENTER);
        footer.add(new Hairline(), BorderLayout.NORTH);
        footer.add(inner, BorderLayout.CENTER);
        if (collapsed) {
            footer.setVisible(false);
        }
        add(footer, BorderLayout.SOUTH);
        return this;
    }

    /** 更新标题文本（语言切换时使用） */
    public void setTitle(String title) {
        if (titleLabel != null) {
            titleLabel.setText(title);
            titleLabel.setToolTipText(title);
            updateCursorAndTooltip();
        }
    }

    /** 更新副标题文本 */
    public void setSubtitle(String subtitle) {
        if (subtitleLabel != null) {
            subtitleLabel.setText(subtitle);
            subtitleLabel.setToolTipText(subtitle);
        }
    }

    /** 开启或关闭卡片折叠能力 */
    public Card setCollapsible(boolean collapsible) {
        return setCollapsible(collapsible, false);
    }

    /** 开启卡片折叠能力，并指定是否默认折叠 */
    public Card setCollapsible(boolean collapsible, boolean defaultCollapsed) {
        if (header == null && collapsible) {
            throw new IllegalStateException("card has no header to collapse");
        }
        this.collapsible = collapsible;
        if (collapseIndicator != null) {
            collapseIndicator.setVisible(collapsible);
        }
        updateCursorAndTooltip();
        if (collapsible && defaultCollapsed) {
            setCollapsed(true);
        }
        return this;
    }

    public boolean isCollapsible() {
        return collapsible;
    }

    public boolean isCollapsed() {
        return collapsed;
    }

    public Card toggleCollapsed() {
        return setCollapsed(!collapsed);
    }

    public Card setCollapsed(boolean value) {
        if (!collapsible) {
            return this;
        }
        if (this.collapsed == value) {
            return this;
        }
        this.collapsed = value;
        content.setVisible(!value);
        if (footer != null) {
            footer.setVisible(!value);
        }
        if (headerHairline != null) {
            headerHairline.setVisible(!value);
        }
        updateCollapseIndicator();
        updateCursorAndTooltip();
        revalidate();
        repaint();

        Container parent = getParent();
        if (parent != null) {
            parent.revalidate();
            parent.repaint();
        }

        if (collapseListeners != null) {
            for (Consumer<Boolean> listener : collapseListeners) {
                try {
                    listener.accept(value);
                } catch (Throwable ignored) {
                }
            }
        }
        return this;
    }

    public Card addCollapseListener(Consumer<Boolean> listener) {
        if (collapseListeners == null) {
            collapseListeners = new ArrayList<>();
        }
        collapseListeners.add(listener);
        return this;
    }

    private void updateCollapseIndicator() {
        if (collapseIndicator != null) {
            collapseIndicator.setIcon(new ChevronIcon(!collapsed, 14));
        }
    }

    private void updateCursorAndTooltip() {
        if (headerWrapper != null) {
            Cursor cursor = collapsible ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor();
            headerWrapper.setCursor(cursor);
            if (titleBox != null) titleBox.setCursor(cursor);
            if (titleLabel != null) titleLabel.setCursor(cursor);
            if (collapseIndicator != null) collapseIndicator.setCursor(cursor);

            String tip = collapsible ? (collapsed ? I18n.get("card.expand") : I18n.get("card.collapse")) : null;
            if (collapseIndicator != null) {
                collapseIndicator.setToolTipText(tip);
                collapseIndicator.getAccessibleContext().setAccessibleName(
                        collapsible ? tip + " " + titleLabel.getText() : null);
            }
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        // 主题切换后重新取色取字，避免沿用旧主题的前景色
        if (titleLabel != null) {
            titleLabel.setFont(Tokens.fontSectionTitle());
            titleLabel.setForeground(Tokens.foreground());
        }
        if (subtitleLabel != null) {
            subtitleLabel.setFont(Tokens.fontCaption());
            subtitleLabel.setForeground(Tokens.mutedForeground());
        }
        updateCollapseIndicator();
        updateCursorAndTooltip();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(Tokens.cardBackground());
            g2.fill(shape());
        } finally {
            g2.dispose();
        }
        super.paintComponent(g);
    }

    /**
     * 子组件按圆角裁剪，避免内部文本域 / 表格的方角盖住卡片圆角。
     */
    @Override
    protected void paintChildren(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.clip(shape());
            super.paintChildren(g2);
        } finally {
            g2.dispose();
        }
    }

    /**
     * 描边最后绘制：盖住上一步硬裁剪留下的锯齿，得到平滑圆角。
     */
    @Override
    public void paint(Graphics g) {
        super.paint(g);
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setStroke(new BasicStroke(1f));
            g2.setColor(Tokens.borderSubtle());
            g2.draw(shape());
        } finally {
            g2.dispose();
        }
    }

    private RoundRectangle2D.Float shape() {
        float arc = Tokens.RADIUS_CARD;
        return new RoundRectangle2D.Float(
                0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, arc, arc);
    }

    /** 卡片内部使用的 1px 细线 */
    public static final class Hairline extends JComponent {
        @Override public Dimension getMinimumSize() { return getPreferredSize(); }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(1, 1);
        }

        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(Tokens.borderSubtle());
            g.fillRect(0, 0, getWidth(), 1);
        }
    }

    /** 矢量折叠指示 Chevron 图标 */
    private static final class ChevronIcon implements Icon {
        private final boolean down;
        private final int size;

        ChevronIcon(boolean down, int size) {
            this.down = down;
            this.size = size;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.setColor(Tokens.mutedForeground());
                g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                float midX = x + size / 2f;
                float midY = y + size / 2f;
                Path2D path = new Path2D.Float();
                if (down) {
                    path.moveTo(midX - 4f, midY - 2f);
                    path.lineTo(midX, midY + 2f);
                    path.lineTo(midX + 4f, midY - 2f);
                } else {
                    path.moveTo(midX - 2f, midY - 4f);
                    path.lineTo(midX + 2f, midY);
                    path.lineTo(midX - 2f, midY + 4f);
                }
                g2.draw(path);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }
}
