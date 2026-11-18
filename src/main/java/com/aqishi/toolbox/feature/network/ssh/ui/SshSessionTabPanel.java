package com.aqishi.toolbox.feature.network.ssh.ui;

import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshSessionInstance;
import com.aqishi.toolbox.feature.network.ssh.infra.SshTtyConnector;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;
import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;

/**
 * 单个 SSH 会话 Tab 面板：集成深浅色自适应 JediTerm 终端、按需 SFTP 文件管理与端口隧道。
 */
public class SshSessionTabPanel extends JPanel implements SshSessionInstance.SessionListener {

    private final SshSessionInstance sessionInstance;

    private final Badges.BadgeLabel statusBadge;
    private final JButton reconnectBtn;
    private final JButton disconnectBtn;

    private JediTermWidget terminalWidget;
    private SshTtyConnector activeConnector;
    private final SftpPanel sftpPanel;
    private final SshTunnelPanel tunnelPanel;
    private final JTabbedPane contentTabs;
    private boolean sftpLoadedOnConnect = false;

    public SshSessionTabPanel(SshConnectionConfig config) {
        this.sessionInstance = new SshSessionInstance(config, SshHostKeyPrompts.dialogs(this));
        this.sessionInstance.addListener(this);

        setLayout(new BorderLayout());
        setOpaque(false);

        // 1. 顶部控制状态条
        JPanel topBar = new JPanel(new BorderLayout(Tokens.SPACE_SM, Tokens.SPACE_XS));
        topBar.setOpaque(false);
        topBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Tokens.border()),
                BorderFactory.createEmptyBorder(6, 12, 6, 12)
        ));

        JLabel titleLabel = new JLabel(config.toString());
        titleLabel.setFont(Tokens.fontSectionTitle());
        statusBadge = Badges.neutral(I18n.get("network.kit.disconnected"));
        JPanel leftBox = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, titleLabel, statusBadge);

        reconnectBtn = Buttons.secondary(I18n.get("tool.ssh.tab.reconnect"));
        reconnectBtn.addActionListener(e -> doConnect());

        disconnectBtn = Buttons.danger(I18n.get("network.kit.disconnect"));
        disconnectBtn.addActionListener(e -> sessionInstance.disconnect());

        JButton clearBtn = Buttons.secondary(I18n.get("tool.ssh.tab.clear"));
        clearBtn.addActionListener(e -> clearTerminal());

        JButton pasteBtn = Buttons.secondary(I18n.get("tool.ssh.tab.paste"));
        pasteBtn.addActionListener(e -> pasteToTerminal());

        JPanel rightBox = Layouts.wrapRow(Tokens.SPACE_XS, Tokens.SPACE_XS,
                clearBtn, pasteBtn, reconnectBtn, disconnectBtn);

        topBar.add(leftBox, BorderLayout.CENTER);
        topBar.add(rightBox, BorderLayout.EAST);
        add(topBar, BorderLayout.NORTH);

        // 2. 主体选项卡区（终端 / 按需加载 SFTP / 端口转发）
        contentTabs = new JTabbedPane();
        contentTabs.setFont(Tokens.fontSectionTitle());
        contentTabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);

        JPanel termContainer = new JPanel(new BorderLayout());
        termContainer.setOpaque(false);
        try {
            DefaultSettingsProvider settings = new DefaultSettingsProvider() {
                @Override
                public Font getTerminalFont() {
                    return Tokens.fontMono().deriveFont(Font.PLAIN, 14f);
                }

                @Override
                public TerminalColor getDefaultBackground() {
                    return new TerminalColor(() -> {
                        Color c = Tokens.cardBackground();
                        return new com.jediterm.core.Color(c.getRed(), c.getGreen(), c.getBlue());
                    });
                }

                @Override
                public TerminalColor getDefaultForeground() {
                    return new TerminalColor(() -> {
                        Color c = Tokens.foreground();
                        return new com.jediterm.core.Color(c.getRed(), c.getGreen(), c.getBlue());
                    });
                }
            };
            terminalWidget = new JediTermWidget(settings);
            termContainer.add(terminalWidget, BorderLayout.CENTER);
        } catch (Exception e) {
            JLabel errLabel = Fields.caption(I18n.get("tool.ssh.tab.termInitFailed", e.getMessage()));
            errLabel.setForeground(Tokens.danger());
            errLabel.setHorizontalAlignment(SwingConstants.CENTER);
            termContainer.add(errLabel, BorderLayout.CENTER);
        }

        contentTabs.addTab(I18n.get("tool.ssh.tab.terminal"), termContainer);

        sftpPanel = new SftpPanel(sessionInstance);
        contentTabs.addTab(I18n.get("tool.ssh.tab.sftp"), sftpPanel);

        tunnelPanel = new SshTunnelPanel(sessionInstance);
        contentTabs.addTab(I18n.get("tool.ssh.tab.tunnel"), tunnelPanel);

        // SFTP 仅在切换到 SFTP 页签时才懒打开并刷新目录，避免空闲建立 SFTP 通道
        contentTabs.addChangeListener(e -> {
            int sel = contentTabs.getSelectedIndex();
            if (sel == 1 && sessionInstance.isConnected()) {
                sftpLoadedOnConnect = true;
                sftpPanel.refresh();
            } else if (sel == 2) {
                tunnelPanel.refreshTable();
            }
        });

        add(contentTabs, BorderLayout.CENTER);
        doConnect();
    }

    public SshSessionInstance getSessionInstance() {
        return sessionInstance;
    }

    public void doConnect() {
        reconnectBtn.setEnabled(false);
        disconnectBtn.setEnabled(true);
        sftpLoadedOnConnect = false;

        sessionInstance.connectAsync(success -> SwingUtilities.invokeLater(() -> {
            reconnectBtn.setEnabled(true);
            if (success) {
                attachTerminal();
                if (contentTabs.getSelectedIndex() == 1) {
                    sftpLoadedOnConnect = true;
                    sftpPanel.refresh();
                }
                tunnelPanel.refreshTable();
            }
        }));
    }

    private void attachTerminal() {
        SshTtyConnector connector = sessionInstance.getTtyConnector();
        if (terminalWidget == null || connector == null || connector == activeConnector) return;
        try {
            terminalWidget.setTtyConnector(connector);
            terminalWidget.start();
            activeConnector = connector;
        } catch (Exception error) {
            statusBadge.setBadge(I18n.get("tool.ssh.tab.termRestoreFailed", error.getMessage()),
                    Badges.Tone.DANGER);
        }
    }

    private void clearTerminal() {
        if (sessionInstance.isConnected()) {
            SshTtyConnector conn = sessionInstance.getTtyConnector();
            if (conn != null) {
                try {
                    conn.write("clear\n");
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void pasteToTerminal() {
        if (sessionInstance.isConnected()) {
            try {
                String text = (String) Toolkit.getDefaultToolkit().getSystemClipboard()
                        .getData(DataFlavor.stringFlavor);
                if (text != null && !text.isEmpty()) {
                    SshTtyConnector conn = sessionInstance.getTtyConnector();
                    if (conn != null) {
                        conn.write(text);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onStatusChanged(SshSessionInstance.Status status, String message) {
        SwingUtilities.invokeLater(() -> {
            String text = status.getLabel() + (message != null && !message.isEmpty() ? " - " + message : "");
            switch (status) {
                case CONNECTED:
                    statusBadge.setBadge(text, Badges.Tone.SUCCESS);
                    reconnectBtn.setEnabled(true);
                    disconnectBtn.setEnabled(true);
                    attachTerminal();
                    if (!sftpLoadedOnConnect && contentTabs.getSelectedIndex() == 1) {
                        sftpLoadedOnConnect = true;
                        sftpPanel.refresh();
                    }
                    tunnelPanel.refreshTable();
                    break;
                case CONNECTING:
                    statusBadge.setBadge(text, Badges.Tone.WARNING);
                    reconnectBtn.setEnabled(false);
                    disconnectBtn.setEnabled(true);
                    break;
                case ERROR:
                    statusBadge.setBadge(text, Badges.Tone.DANGER);
                    reconnectBtn.setEnabled(true);
                    disconnectBtn.setEnabled(false);
                    break;
                case DISCONNECTED:
                default:
                    statusBadge.setBadge(text, Badges.Tone.NEUTRAL);
                    reconnectBtn.setEnabled(true);
                    disconnectBtn.setEnabled(false);
                    break;
            }
        });
    }

    public void closeSession() {
        if (sftpPanel != null) {
            sftpPanel.dispose();
        }
        if (sessionInstance != null) {
            sessionInstance.removeListener(this);
            sessionInstance.close();
        }
    }
}
