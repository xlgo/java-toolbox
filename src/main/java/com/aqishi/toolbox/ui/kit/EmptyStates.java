package com.aqishi.toolbox.ui.kit;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import java.awt.Component;

/**
 * 统一空状态引导视图：轻量居中矢量图标 + 标题 + 副标题说明 + 可选主动作按钮。
 */
public final class EmptyStates {

    private EmptyStates() {
    }

    public static JPanel create(Icon icon, String title, String subtitle) {
        return create(icon, title, subtitle, null);
    }

    public static JPanel create(Icon icon, String title, String subtitle, JButton actionButton) {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(new EmptyBorder(Tokens.SPACE_XL, Tokens.SPACE_LG, Tokens.SPACE_XL, Tokens.SPACE_LG));

        panel.add(Box.createVerticalGlue());

        if (icon != null) {
            JLabel iconLabel = new JLabel(icon);
            iconLabel.setForeground(Tokens.mutedForeground());
            iconLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            panel.add(iconLabel);
            panel.add(Box.createVerticalStrut(Tokens.SPACE_MD));
        }

        if (title != null && !title.isEmpty()) {
            JLabel titleLabel = new JLabel(title, SwingConstants.CENTER);
            titleLabel.setFont(Tokens.fontSectionTitle());
            titleLabel.setForeground(Tokens.foreground());
            titleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            panel.add(titleLabel);
        }

        if (subtitle != null && !subtitle.isEmpty()) {
            panel.add(Box.createVerticalStrut(Tokens.SPACE_XS));
            JLabel subLabel = new JLabel(subtitle, SwingConstants.CENTER);
            subLabel.setFont(Tokens.fontCaption());
            subLabel.setForeground(Tokens.mutedForeground());
            subLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            panel.add(subLabel);
        }

        if (actionButton != null) {
            panel.add(Box.createVerticalStrut(Tokens.SPACE_MD));
            actionButton.setAlignmentX(Component.CENTER_ALIGNMENT);
            panel.add(actionButton);
        }

        panel.add(Box.createVerticalGlue());
        return panel;
    }
}
