package com.aqishi.toolbox;

import com.aqishi.toolbox.ui.MainFrame;
import com.aqishi.toolbox.ui.ThemeManager;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Logging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;

/**
 * 工具箱启动入口。
 * <p>运行：{@code java -jar java-toolbox.jar} 或直接运行此类。</p>
 */
public final class Main {

    // 全局启动进度接收器，用于 MainFrame 初始化工具组件时实时回调
    public static java.util.function.BiConsumer<Integer, String> startupProgressUpdater;

    public static void main(String[] args) {
        // 0. 必须先于任何 Logger 创建：logback 只在首次取 Logger 时读配置，
        //    此刻之后再设置日志目录属性就不生效了
        java.nio.file.Path logDirectory = Logging.bootstrap();
        Logger log = LoggerFactory.getLogger(Main.class);
        log.info("Java Toolbox starting, log directory {}", logDirectory);
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                log.error("Uncaught exception on thread {}", thread.getName(), error);
            } catch (Throwable loggingError) {
                System.err.println("[uncaught] thread: " + thread.getName());
                if (error != null) {
                    error.printStackTrace(System.err);
                }
            }
        });

        I18n.init();
        SplashWindow splash = new SplashWindow();
        splash.setVisible(true);
        startupProgressUpdater = splash::setProgress;

        try {
            splash.setProgress(20, I18n.get("startup.initializing"));
            ThemeManager.setupDefault();

            splash.setProgress(55, I18n.get("startup.initializing"));
            final MainFrame[] frameHolder = new MainFrame[1];
            EventQueue.invokeAndWait(() -> frameHolder[0] = new MainFrame());

            splash.setProgress(100, I18n.get("startup.ready"));
            EventQueue.invokeLater(() -> {
                splash.dispose();
                frameHolder[0].setVisible(true);
            });
        } catch (Exception ex) {
            Errors.log("Startup failed with splash, falling back to direct MainFrame launch", ex);
            EventQueue.invokeLater(() -> {
                splash.dispose();
                MainFrame frame = new MainFrame();
                frame.setVisible(true);
            });
        }
    }

    private Main() {
    }

    /** 现代矢量风格启动闪屏窗口（圆角微框，无额外外部资源依赖） */
    private static class SplashWindow extends JWindow {
        private final JProgressBar progressBar;
        private final JLabel statusLabel;

        public SplashWindow() {
            setSize(420, 220);
            setLocationRelativeTo(null);

            JPanel content = new JPanel(new BorderLayout()) {
                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    try {
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g2.setColor(new Color(0x1E, 0x28, 0x37));
                        g2.fillRect(0, 0, getWidth(), getHeight());
                        g2.setColor(new Color(0x34, 0x42, 0x58));
                        g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, 8, 8));
                    } finally {
                        g2.dispose();
                    }
                }
            };
            content.setOpaque(true);

            JPanel titlePanel = new JPanel();
            titlePanel.setOpaque(false);
            titlePanel.setLayout(new BoxLayout(titlePanel, BoxLayout.Y_AXIS));
            titlePanel.setBorder(BorderFactory.createEmptyBorder(34, 24, 10, 24));

            JLabel iconLabel = new JLabel(WorkbenchIcons.brand(40));
            iconLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

            JLabel titleLabel = new JLabel("Java Toolbox");
            titleLabel.setFont(new Font(Font.DIALOG, Font.BOLD, 24));
            titleLabel.setForeground(new Color(0xE8, 0xEE, 0xF7));
            titleLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

            JLabel subLabel = new JLabel(I18n.get("startup.subtitle"));
            subLabel.setFont(new Font(Font.DIALOG, Font.PLAIN, 13));
            subLabel.setForeground(new Color(0x9A, 0xA8, 0xBE));
            subLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

            titlePanel.add(iconLabel);
            titlePanel.add(Box.createVerticalStrut(10));
            titlePanel.add(titleLabel);
            titlePanel.add(Box.createVerticalStrut(4));
            titlePanel.add(subLabel);

            JPanel progressPanel = new JPanel(new BorderLayout(0, 8));
            progressPanel.setOpaque(false);
            progressPanel.setBorder(BorderFactory.createEmptyBorder(8, 36, 28, 36));

            statusLabel = new JLabel(I18n.get("startup.initializing"));
            statusLabel.setFont(new Font(Font.DIALOG, Font.PLAIN, 12));
            statusLabel.setForeground(new Color(0x9A, 0xA8, 0xBE));

            progressBar = new JProgressBar(0, 100);
            progressBar.setStringPainted(false);
            progressBar.setValue(0);
            progressBar.setPreferredSize(new Dimension(348, 4));
            progressBar.setForeground(new Color(0x52, 0x8B, 0xFF));
            progressBar.setBackground(new Color(0x2D, 0x39, 0x4D));
            progressBar.setBorder(BorderFactory.createEmptyBorder());

            progressPanel.add(statusLabel, BorderLayout.NORTH);
            progressPanel.add(progressBar, BorderLayout.CENTER);

            content.add(titlePanel, BorderLayout.CENTER);
            content.add(progressPanel, BorderLayout.SOUTH);
            setContentPane(content);
        }

        public void setProgress(int val, String message) {
            Runnable r = () -> {
                progressBar.setValue(val);
                statusLabel.setText(message);
                progressBar.paintImmediately(0, 0, progressBar.getWidth(), progressBar.getHeight());
                statusLabel.paintImmediately(0, 0, statusLabel.getWidth(), statusLabel.getHeight());
            };
            if (SwingUtilities.isEventDispatchThread()) {
                r.run();
            } else {
                SwingUtilities.invokeLater(r);
            }
        }
    }
}
