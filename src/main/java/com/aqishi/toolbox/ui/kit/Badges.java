package com.aqishi.toolbox.ui.kit;

import javax.swing.JLabel;
import javax.swing.border.EmptyBorder;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

/**
 * 语义圆角胶囊徽章组件，用于连接状态、HTTP 状态码、风险级别、容器状态展示。
 */
public final class Badges {

    public enum Tone { NEUTRAL, ACCENT, SUCCESS, WARNING, DANGER }

    private Badges() {
    }

    public static BadgeLabel neutral(String text) { return new BadgeLabel(text, Tone.NEUTRAL); }
    public static BadgeLabel accent(String text) { return new BadgeLabel(text, Tone.ACCENT); }
    public static BadgeLabel success(String text) { return new BadgeLabel(text, Tone.SUCCESS); }
    public static BadgeLabel warning(String text) { return new BadgeLabel(text, Tone.WARNING); }
    public static BadgeLabel danger(String text) { return new BadgeLabel(text, Tone.DANGER); }

    public static BadgeLabel of(String text, Tone tone) {
        return new BadgeLabel(text, tone);
    }

    /** 自绘制圆角胶囊底色的标签，自动适配浅/深色主题 */
    public static final class BadgeLabel extends JLabel {
        private Tone tone;

        public BadgeLabel(String text, Tone tone) {
            super(text == null ? "" : text);
            this.tone = tone == null ? Tone.NEUTRAL : tone;
            setOpaque(false);
            setFont(Tokens.fontCaption().deriveFont(java.awt.Font.BOLD));
            setBorder(new EmptyBorder(2, 8, 2, 8));
            applyColors();
        }

        public void setBadge(String text, Tone tone) {
            this.tone = tone == null ? Tone.NEUTRAL : tone;
            setText(text == null ? "" : text);
            applyColors();
            repaint();
        }

        public Tone getTone() {
            return tone;
        }

        private Color toneColor() {
            return switch (tone) {
                case ACCENT -> Tokens.accent();
                case SUCCESS -> Tokens.success();
                case WARNING -> Tokens.warning();
                case DANGER -> Tokens.danger();
                default -> Tokens.mutedForeground();
            };
        }

        private void applyColors() {
            setForeground(tone == Tone.NEUTRAL ? Tokens.mutedForeground() : toneColor());
        }

        @Override
        public void updateUI() {
            super.updateUI();
            if (tone != null) {
                setFont(Tokens.fontCaption().deriveFont(java.awt.Font.BOLD));
                applyColors();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color bg = Tokens.blend(toneColor(), Tokens.cardBackground(),
                        tone == Tone.NEUTRAL ? (Tokens.isDark() ? 0.85f : 0.90f)
                                : (Tokens.isDark() ? 0.78f : 0.88f));
                g2.setColor(bg);
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), getHeight(), getHeight()));
            } finally {
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }
}
