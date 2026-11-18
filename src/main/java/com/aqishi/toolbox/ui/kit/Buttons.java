package com.aqishi.toolbox.ui.kit;

import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JToggleButton;
import javax.swing.Timer;
import java.awt.Dimension;
import java.util.function.Supplier;

/**
 * 按钮语义工厂：主操作、次操作、文字操作、危险操作。
 *
 * <p>层级通过 FlatLaf 的 client property 与主题样式类表达，
 * 其它 LAF 会忽略这些属性并退回普通按钮，
 * 因此不需要硬编码颜色，也不会在非 FlatLaf 环境下画错。</p>
 */
public final class Buttons {

    private static final String PROP_ORIGINAL_TEXT = "toolbox.copy.originalText";
    private static final String PROP_FEEDBACK_TIMER = "toolbox.copy.feedbackTimer";

    private Buttons() {
    }

    /** 主操作：每个区域最多一个，用强调色填充 */
    public static JButton primary(String text) {
        return primary(text, null);
    }

    public static JButton primary(String text, Icon icon) {
        JButton button = new JButton(text, icon);
        button.putClientProperty("FlatLaf.styleClass", "primary");
        button.setFont(Tokens.fontBodyStrong());
        button.setFocusPainted(true);
        applyHeight(button);
        return button;
    }

    /** 次操作：常规描边按钮 */
    public static JButton secondary(String text) {
        return secondary(text, null);
    }

    public static JButton secondary(String text, Icon icon) {
        return base(new JButton(text, icon));
    }

    /** 文字按钮：低优先级操作，无边框 */
    public static JButton ghost(String text) {
        return ghost(text, null);
    }

    public static JButton ghost(String text, Icon icon) {
        JButton button = base(new JButton(text, icon));
        button.putClientProperty("JButton.buttonType", "borderless");
        return button;
    }

    /** 危险操作：删除、清空等不可逆动作 */
    public static JButton danger(String text) {
        return danger(text, null);
    }

    public static JButton danger(String text, Icon icon) {
        JButton button = base(new JButton(text, icon));
        button.putClientProperty("FlatLaf.styleClass", "danger");
        return button;
    }

    /**
     * 紧凑按钮：保留完整文字，但不套用 84px 的最小宽度。
     *
     * <p>用于密集按钮组（缩放档位、表单行尾的「自定义」之类），
     * 那些地方统一最小宽度会把整列撑宽。</p>
     */
    public static JButton snug(String text) {
        return snug(text, null);
    }

    public static JButton snug(String text, Icon icon) {
        JButton button = new JButton(text, icon);
        button.setFont(Tokens.fontBody());
        button.setFocusPainted(true);
        button.setMargin(new java.awt.Insets(2, Tokens.SPACE_SM, 2, Tokens.SPACE_SM));
        Dimension preferred = button.getPreferredSize();
        Dimension size = new Dimension(preferred.width, Tokens.CONTROL_HEIGHT);
        button.setPreferredSize(size);
        button.setMinimumSize(size);
        return button;
    }

    /** 图标 / 短文本方形按钮，用于工具条 */
    public static JButton compact(String text) {
        return compact(text, null);
    }

    public static JButton compact(String text, Icon icon) {
        JButton button = new JButton(text, icon);
        button.setFont(Tokens.fontBody());
        button.setFocusPainted(true);
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        // 收窄内边距：默认边距会让 32×32 里的字形被省略成「...」
        button.setMargin(new java.awt.Insets(2, 4, 2, 4));
        Dimension size = new Dimension(Tokens.CONTROL_HEIGHT, Tokens.CONTROL_HEIGHT);
        button.setPreferredSize(size);
        button.setMinimumSize(size);
        return button;
    }

    /** 切换按钮，用于分段控制 */
    public static JToggleButton toggle(String text, boolean selected) {
        JToggleButton button = new JToggleButton(text, selected);
        button.setFont(Tokens.fontBody());
        button.setFocusPainted(true);
        applyHeight(button);
        return button;
    }

    /**
     * 为复制按钮绑定无弹窗剪贴板写入与短暂视觉反馈（按钮自身闪烁“已复制 ✓”，可选联动内联状态条）。
     */
    public static void bindCopy(AbstractButton button, Supplier<String> textSupplier, StatusStrip statusStrip) {
        button.addActionListener(e -> copyWithFeedback(button, textSupplier.get(), statusStrip));
    }

    public static void copyWithFeedback(AbstractButton button, String text, StatusStrip statusStrip) {
        UIUtils.copyToClipboard(text == null ? "" : text);
        if (statusStrip != null) {
            statusStrip.success(I18n.get("kit.editor.copied"));
        }
        if (button == null || button.getText() == null || button.getText().isEmpty()) {
            return;
        }
        Object stored = button.getClientProperty(PROP_ORIGINAL_TEXT);
        if (!(stored instanceof String)) {
            button.putClientProperty(PROP_ORIGINAL_TEXT, button.getText());
        }
        button.setText(I18n.get("kit.button.copied"));
        Object oldTimer = button.getClientProperty(PROP_FEEDBACK_TIMER);
        if (oldTimer instanceof Timer t) {
            t.stop();
        }
        Timer timer = new Timer(1200, ev -> {
            Object original = button.getClientProperty(PROP_ORIGINAL_TEXT);
            if (original instanceof String s) {
                button.setText(s);
            }
            button.putClientProperty(PROP_ORIGINAL_TEXT, null);
        });
        timer.setRepeats(false);
        button.putClientProperty(PROP_FEEDBACK_TIMER, timer);
        timer.start();
    }

    private static JButton base(JButton button) {
        button.setFont(Tokens.fontBody());
        button.setFocusPainted(true);
        applyHeight(button);
        return button;
    }

    /**
     * 统一按钮高度，宽度按文本自适应。
     *
     * <p>最小宽度等于首选宽度：布局退化到最小尺寸时，宁可布局紧一点，也不要把
     * 「测试连接」压成「测…」——按钮文字被截断是比拥挤更严重的可用性问题。</p>
     */
    private static void applyHeight(AbstractButton button) {
        Dimension preferred = button.getPreferredSize();
        int width = Math.max(preferred.width + Tokens.SPACE_MD, 84);
        button.setPreferredSize(new Dimension(width, Tokens.CONTROL_HEIGHT));
        button.setMinimumSize(new Dimension(width, Tokens.CONTROL_HEIGHT));
    }
}
