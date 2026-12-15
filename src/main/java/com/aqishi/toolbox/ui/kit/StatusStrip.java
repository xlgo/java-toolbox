package com.aqishi.toolbox.ui.kit;

import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/**
 * 内联非阻塞状态通知条：用于替代打断工作流的模态 {@code UIUtils.info / error} 弹窗。
 *
 * <p>支持中性、信息、成功、警告、错误五种语义级别，背景与前景色均跟随 {@link Tokens}，
 * 文本过长时自动省略并提供完整 Tooltip 与一键复制按钮。</p>
 */
public final class StatusStrip extends JPanel {

    public enum Level { NEUTRAL, INFO, SUCCESS, WARN, ERROR }

    private final JLabel dot = new JLabel();
    private final JLabel message = new JLabel(" ");
    private final JButton copyBtn = Buttons.compact("");
    private Level level = Level.NEUTRAL;
    private String rawText = "";

    public StatusStrip() {
        super(new BorderLayout(Tokens.SPACE_SM, 0));
        setOpaque(false);
        setBorder(new EmptyBorder(4, 10, 4, 8));

        dot.setPreferredSize(new Dimension(10, 10));
        message.setFont(Tokens.fontCaption());
        message.setMinimumSize(new Dimension(0, 0));

        copyBtn.setIcon(WorkbenchIcons.copy());
        setVisible(false);
        copyBtn.setToolTipText(I18n.get("kit.status.copyError"));
        copyBtn.setVisible(false);
        copyBtn.addActionListener(e -> {
            if (rawText != null && !rawText.isEmpty()) {
                UIUtils.copyToClipboard(rawText);
            }
        });

        add(dot, BorderLayout.WEST);
        add(message, BorderLayout.CENTER);
        add(copyBtn, BorderLayout.EAST);
        applyTheme();
    }

    public void info(String text) { setStatus(Level.INFO, text); }
    public void success(String text) { setStatus(Level.SUCCESS, text); }
    public void warn(String text) { setStatus(Level.WARN, text); }
    public void error(String text) { setStatus(Level.ERROR, text); }
    public void neutral(String text) { setStatus(Level.NEUTRAL, text); }
    public void clear() { setStatus(Level.NEUTRAL, " "); }

    public void setStatus(Level level, String text) {
        this.level = level == null ? Level.NEUTRAL : level;
        this.rawText = text == null ? "" : text.trim();
        setVisible(!rawText.isEmpty());
        message.setText(rawText.isEmpty() ? " " : rawText);
        message.setToolTipText(rawText.isEmpty() ? null : rawText);
        copyBtn.setVisible(this.level == Level.ERROR && !rawText.isEmpty());
        applyTheme();
        repaint();
    }

    public String getText() {
        return rawText;
    }

    public Level getLevel() {
        return level;
    }

    private Color toneColor() {
        return switch (level) {
            case INFO -> Tokens.accent();
            case SUCCESS -> Tokens.success();
            case WARN -> Tokens.warning();
            case ERROR -> Tokens.danger();
            default -> Tokens.mutedForeground();
        };
    }

    private void applyTheme() {
        Color tone = toneColor();
        dot.setIcon(new DotIcon(tone));
        message.setForeground(level == Level.NEUTRAL ? Tokens.mutedForeground() : tone);
        copyBtn.setToolTipText(I18n.get("kit.status.copyError"));
        copyBtn.getAccessibleContext().setAccessibleName(I18n.get("kit.status.copyError"));
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (message != null) {
            applyTheme();
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (level != Level.NEUTRAL && !rawText.isEmpty()) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color bg = Tokens.blend(toneColor(), Tokens.cardBackground(), Tokens.isDark() ? 0.84f : 0.90f);
                g2.setColor(bg);
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(),
                        Tokens.RADIUS_CONTROL, Tokens.RADIUS_CONTROL));
            } finally {
                g2.dispose();
            }
        }
        super.paintComponent(g);
    }

    private static final class DotIcon implements Icon {
        private final Color color;
        private DotIcon(Color color) { this.color = color; }
        @Override public int getIconWidth() { return 8; }
        @Override public int getIconHeight() { return 8; }
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(color);
                g2.fillOval(x, y, 8, 8);
            } finally {
                g2.dispose();
            }
        }
    }
}
