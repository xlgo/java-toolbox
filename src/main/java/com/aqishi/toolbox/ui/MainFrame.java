package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.catalog.ToolboxContext;
import com.aqishi.toolbox.catalog.ToolRegistry;
import com.aqishi.toolbox.feature.network.ssh.infra.SshTunnelBridge;
import com.aqishi.toolbox.feature.network.ssh.ui.SshHostKeyPrompts;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.ConfigManager;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;
import com.aqishi.toolbox.util.FormatUtils;
import com.aqishi.toolbox.vault.SecureClipboard;
import com.aqishi.toolbox.vault.VaultBootstrap;
import com.aqishi.toolbox.vault.VaultService;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

/**
 * 主窗口：统一分组侧边导航、当前工具栏、CardLayout 内容区与状态栏。
 * 颜色统一由主题令牌提供，切换主题即整窗刷新。
 */
public class MainFrame extends JFrame {

    private final VaultService vaultService;
    private final SecureClipboard secureClipboard;

    private JLabel currentToolLabel;
    private JLabel breadcrumbGroupLabel;
    private JLabel topThemeLabel;
    private JLabel topLangLabel;
    private JLabel statusReadyLabel;
    private JLabel statusJdkLabel;
    private JLabel statusCpuLabel;
    private JLabel statusMemoryLabel;
    private java.util.List<JLabel> statusSegments;
    private JButton expandSidebarButton;
    private JButton quickOpenButton;
    private JButton favoriteButton;
    private JLabel searchShortcut;
    private ToolNavigationModel navigationModel;
    private ToolRegistry toolRegistry;
    private ToolSidebar sidebar;
    private ToolContentHost contentHost;
    private JSplitPane workspaceSplit;
    private String currentToolId;
    private int expandedSidebarWidth = UIUtils.SIDEBAR_DEFAULT_WIDTH;
    private boolean sidebarCollapsed;
    private javax.swing.Timer statusTimer;

    private ToolPanel[] tools;

    private void createTools() {
        toolRegistry = ToolRegistry.createDefault();
        ToolboxContext context = new ToolboxContext(vaultService, secureClipboard);
        // 采用惰性代理列表，避免应用启动时一次性创建 80+ 重型工具面板
        java.util.List<ToolPanel> registered = toolRegistry.createLazyAll(context);
        tools = registered.toArray(new ToolPanel[0]);
        if (com.aqishi.toolbox.Main.startupProgressUpdater != null) {
            com.aqishi.toolbox.Main.startupProgressUpdater.accept(85, I18n.get("startup.initializing"));
        }
    }

    public MainFrame() {
        this(VaultBootstrap.createDefault());
    }

    private MainFrame(VaultBootstrap.Components components) {
        this(components.getService(), components.getClipboard());
    }

    MainFrame(VaultService vaultService, SecureClipboard secureClipboard) {
        super(I18n.get("app.title"));
        this.vaultService = java.util.Objects.requireNonNull(vaultService, "vaultService");
        this.secureClipboard = java.util.Objects.requireNonNull(secureClipboard, "secureClipboard");
        createTools();
        // 数据库 / Redis / Kafka 等工具经 SSH 隧道首次连接新主机时，与 SSH 终端一样弹出指纹确认
        SshTunnelBridge.setHostKeyPrompt(SshHostKeyPrompts.dialogs(this));
        navigationModel = new ToolNavigationModel(java.util.Arrays.asList(tools));

        try {
            java.net.URL iconUrl = MainFrame.class.getResource("icon.png");
            if (iconUrl != null) {
                setIconImage(new ImageIcon(iconUrl).getImage());
            }
        } catch (Exception e) {
            Errors.ignored("窗口图标加载失败，回退到默认图标", e);
        }

        setDefaultCloseOperation(EXIT_ON_CLOSE);

        int width = ConfigManager.getInt("width", 1280);
        int height = ConfigManager.getInt("height", 800);
        int x = ConfigManager.getInt("x", -1);
        int y = ConfigManager.getInt("y", -1);
        setSize(width, height);
        setMinimumSize(new Dimension(820, 520));
        if (x != -1 && y != -1 && UIUtils.isWindowPositionVisible(x, y, width, height)) {
            setLocation(x, y);
        } else {
            setLocationRelativeTo(null);
        }

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                if (statusTimer != null) {
                    try {
                        statusTimer.stop();
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    ConfigManager.setInt("width", getWidth());
                    ConfigManager.setInt("height", getHeight());
                    Point p = getLocation();
                    ConfigManager.setInt("x", p.x);
                    ConfigManager.setInt("y", p.y);
                    persistNavigationState();
                    ConfigManager.save();
                } catch (Throwable ignored) {
                }
                closeManagedResources();
                try {
                    secureClipboard.clearPending();
                } catch (Throwable ignored) {
                }
                try {
                    vaultService.close();
                } catch (Throwable ignored) {
                }
            }
        });

        initUI();

        String ssPath = System.getProperty("screenshot");
        if (ssPath != null && !ssPath.isEmpty()) {
            final String path = ssPath;
            javax.swing.Timer ssTimer = new javax.swing.Timer(2000, e -> takeScreenshot(path));
            ssTimer.setRepeats(false);
            ssTimer.start();
        }
    }

    VaultService getVaultServiceForTest() {
        return vaultService;
    }

    @Override
    public void dispose() {
        if (statusTimer != null) {
            try {
                statusTimer.stop();
            } catch (Throwable ignored) {
            }
        }
        closeManagedResources();
        try {
            secureClipboard.clearPending();
        } catch (Throwable ignored) {
        }
        try {
            vaultService.close();
        } catch (Throwable ignored) {
        }
        super.dispose();
    }

    /**
     * Releases resources held by lazily created tool panels before the process
     * exits. Each panel owns its own client details; the shell only knows the
     * common lifecycle boundary.
     */
    private void closeManagedResources() {
        if (tools == null) return;
        for (ToolPanel tool : tools) {
            if (!(tool instanceof ManagedResourceOwner)) {
                continue;
            }
            try {
                ((ManagedResourceOwner) tool).closeResources();
            } catch (Throwable error) {
                // One panel failing to release must not strand the sockets and
                // threads owned by every panel after it.
                System.err.println("[shutdown] " + tool.getClass().getSimpleName()
                        + " 资源释放失败: " + error.getMessage());
            }
        }
        SshTunnelBridge.shutdown();
        SshTunnelBridge.setHostKeyPrompt(null);
    }

    private void takeScreenshot(String path) {
        try {
            Robot robot = new Robot();
            Rectangle bounds = getBounds();
            toFront();
            Thread.sleep(300);
            java.awt.image.BufferedImage img = robot.createScreenCapture(bounds);
            javax.imageio.ImageIO.write(img, "png", new java.io.File(path));
            System.out.println("Screenshot saved: " + path);
        } catch (Exception ex) {
            System.err.println("Screenshot failed: " + ex.getMessage());
        }
    }

    private void initUI() {
        setLayout(new BorderLayout(0, 0));
        add(buildWorkbench(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);
        installGlobalShortcuts();

        String restoredId = ToolNavigationState.resolveToolId(
                navigationModel,
                ConfigManager.get("nav.selectedTool", null));
        String savedExpandedGroups = ConfigManager.get("nav.expandedGroups", null);
        java.util.Set<String> expandedGroups = ToolNavigationState.parseExpandedGroups(
                savedExpandedGroups,
                navigationModel.getGroupIds());
        if (savedExpandedGroups == null) {
            expandedGroups.clear();
            ToolPanel restoredTool = navigationModel.findTool(restoredId);
            if (restoredTool != null) {
                expandedGroups.add(restoredTool.getGroup());
            }
        }
        sidebar.setExpandedGroupIds(expandedGroups);
        selectTool(restoredId);
        sidebar.setSelectedTool(restoredId);

        expandedSidebarWidth = ToolNavigationState.clampSidebarWidth(
                ConfigManager.getInt("nav.sidebarWidth", UIUtils.SIDEBAR_DEFAULT_WIDTH));
        boolean restoredCollapsed = Boolean.parseBoolean(
                ConfigManager.get("nav.sidebarCollapsed", "false"));
        sidebarCollapsed = false;
        SwingUtilities.invokeLater(() -> {
            workspaceSplit.setDividerLocation(expandedSidebarWidth);
            setSidebarCollapsed(restoredCollapsed);
        });
    }

    private JComponent buildWorkbench() {
        sidebar = new ToolSidebar(
                navigationModel,
                this::selectTool,
                () -> setSidebarCollapsed(true));
        sidebar.setMinimumSize(new Dimension(UIUtils.SIDEBAR_MIN_WIDTH, 0));
        sidebar.setPreferredSize(new Dimension(UIUtils.SIDEBAR_DEFAULT_WIDTH, 0));

        contentHost = new ToolContentHost(java.util.Arrays.asList(tools));
        // 外边距由每个工具面板自己的页面容器提供，这里不再叠加，避免双层留白
        contentHost.setBorder(BorderFactory.createEmptyBorder());

        JPanel contentArea = new JPanel(new BorderLayout(0, 0));
        contentArea.setMinimumSize(new Dimension(0, 0));
        contentArea.add(buildToolBar(), BorderLayout.NORTH);
        JScrollPane pages = Fields.scroll(contentHost);
        pages.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        contentArea.add(pages, BorderLayout.CENTER);
        addPropertyChangeListener("focusOwner", event -> {
            if (event.getNewValue() instanceof Component focus && SwingUtilities.isDescendingFrom(focus, contentHost)
                    && pages.getVerticalScrollBar().isVisible()) {
                Rectangle target = SwingUtilities.convertRectangle(focus.getParent(), focus.getBounds(), contentHost);
                if (target.height <= pages.getViewport().getHeight()) contentHost.scrollRectToVisible(target);
            }
        });

        workspaceSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sidebar, contentArea);
        workspaceSplit.setBorder(null);
        workspaceSplit.setContinuousLayout(true);
        workspaceSplit.setResizeWeight(0.0);
        workspaceSplit.setDividerSize(UIUtils.WORKBENCH_DIVIDER_SIZE);
        workspaceSplit.setDividerLocation(UIUtils.SIDEBAR_DEFAULT_WIDTH);
        workspaceSplit.addPropertyChangeListener(
                JSplitPane.DIVIDER_LOCATION_PROPERTY,
                event -> {
                    int location = workspaceSplit.getDividerLocation();
                    if (sidebarCollapsed || location <= 0) return;
                    int clamped = ToolNavigationState.clampSidebarWidth(location);
                    expandedSidebarWidth = clamped;
                    if (location != clamped) {
                        SwingUtilities.invokeLater(() -> {
                            if (!sidebarCollapsed) workspaceSplit.setDividerLocation(clamped);
                        });
                    }
                });
        return workspaceSplit;
    }

    /**
     * 当前工具栏：左侧分类说明与工具标题，右侧主题与语言。
     *
     * <p>分类与标题横排，空间不足时优先保留工具标题和设置。</p>
     */
    private JComponent buildToolBar() {
        JPanel bar = chromePanel();
        bar.setLayout(new BorderLayout(UIUtils.SPACE_SM, 0) {
            @Override public void layoutContainer(Container container) {
                updateQuickOpenButton(container.getWidth());
                super.layoutContainer(container);
            }
        });
        bar.setBorder(new EmptyBorder(
                UIUtils.SPACE_MD, UIUtils.SPACE_LG,
                UIUtils.SPACE_MD, UIUtils.SPACE_LG));

        JPanel location = new JPanel(new BorderLayout(UIUtils.SPACE_SM, 0));
        location.setOpaque(false);
        location.setMinimumSize(new Dimension(0, 0));
        expandSidebarButton = Buttons.compact("");
        expandSidebarButton.setName("workbench.expandNavigation");
        expandSidebarButton.setIcon(WorkbenchIcons.sidebar(true));
        expandSidebarButton.setToolTipText(I18n.get("nav.expand"));
        expandSidebarButton.getAccessibleContext().setAccessibleName(I18n.get("nav.expand"));
        expandSidebarButton.addActionListener(event -> setSidebarCollapsed(false));
        expandSidebarButton.setVisible(false);

        breadcrumbGroupLabel = new JLabel();
        breadcrumbGroupLabel.setFont(Tokens.fontBody());
        breadcrumbGroupLabel.setForeground(Tokens.mutedForeground());
        breadcrumbGroupLabel.setIconTextGap(Tokens.SPACE_SM);
        currentToolLabel = new JLabel();
        currentToolLabel.setName("workbench.title");
        currentToolLabel.setFont(Tokens.fontTitle().deriveFont(18f));
        currentToolLabel.setForeground(Tokens.foreground());
        currentToolLabel.setMinimumSize(new Dimension(0, 0));

        JPanel breadcrumb = new JPanel();
        breadcrumb.setLayout(new BoxLayout(breadcrumb, BoxLayout.X_AXIS));
        breadcrumb.setOpaque(false);
        breadcrumbGroupLabel.setBorder(new EmptyBorder(0, 0, 0, Tokens.SPACE_MD));
        breadcrumb.add(breadcrumbGroupLabel);
        breadcrumb.add(currentToolLabel);
        breadcrumb.add(Box.createHorizontalStrut(Tokens.SPACE_XS));
        favoriteButton = Buttons.compact("");
        favoriteButton.setName("workbench.favorite");
        favoriteButton.setMaximumSize(favoriteButton.getPreferredSize());
        favoriteButton.addActionListener(event -> {
            QuickOpenService.getInstance().toggleFavorite(currentToolId);
            refreshFavorite();
        });
        breadcrumb.add(favoriteButton);
        breadcrumb.add(Box.createHorizontalGlue());

        location.add(expandSidebarButton, BorderLayout.WEST);
        location.add(breadcrumb, BorderLayout.CENTER);
        bar.add(location, BorderLayout.CENTER);

        JPanel settings = new JPanel();
        settings.setLayout(new BoxLayout(settings, BoxLayout.X_AXIS));
        settings.setOpaque(false);
        quickOpenButton = Buttons.secondary(I18n.get("top.search.placeholder"));
        quickOpenButton.setName("workbench.quickOpen");
        quickOpenButton.setIcon(WorkbenchIcons.search());
        quickOpenButton.setForeground(Tokens.mutedForeground());
        quickOpenButton.setHorizontalAlignment(SwingConstants.LEFT);
        quickOpenButton.setLayout(new BorderLayout());
        searchShortcut = Fields.caption("Ctrl+K");
        searchShortcut.setBorder(BorderFactory.createCompoundBorder(
                com.aqishi.toolbox.ui.kit.KitBorders.lineSubtle(1, 1, 1, 1),
                new EmptyBorder(0, Tokens.SPACE_XS, 0, Tokens.SPACE_XS)));
        quickOpenButton.add(searchShortcut, BorderLayout.EAST);
        quickOpenButton.setToolTipText(I18n.get("quickopen.title") + " (Ctrl+P / Ctrl+K)");
        quickOpenButton.getAccessibleContext().setAccessibleName(I18n.get("quickopen.title"));
        quickOpenButton.addActionListener(event -> showQuickOpen());
        settings.add(quickOpenButton);
        settings.add(Box.createHorizontalStrut(Tokens.SPACE_SM));

        topThemeLabel = new JLabel(I18n.get("top.theme"), WorkbenchIcons.appearance(), SwingConstants.LEFT);
        JComboBox<String> themeBox = new JComboBox<>(ThemeManager.names());
        themeBox.setName("workbench.theme");
        themeBox.setSelectedItem(ThemeManager.current().name);
        themeBox.setFont(Tokens.fontBody());
        themeBox.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                String name = getText();
                if (index < 0 || "en".equals(I18n.getLocale().getLanguage())) {
                    int suffix = name.indexOf('（');
                    if (suffix > 0) setText(name.substring(0, suffix));
                }
                if (index < 0) setIcon(WorkbenchIcons.appearance());
                return this;
            }
        });
        themeBox.setPreferredSize(new Dimension(148, Tokens.CONTROL_HEIGHT));
        themeBox.setMaximumRowCount(16);
        topThemeLabel.setLabelFor(themeBox);
        themeBox.getAccessibleContext().setAccessibleName(I18n.get("top.theme"));
        themeBox.setToolTipText(I18n.get("top.theme") + ": " + ThemeManager.current().name);
        themeBox.addActionListener(event -> {
            ThemeManager.apply((String) themeBox.getSelectedItem());
            themeBox.setToolTipText(I18n.get("top.theme") + ": " + ThemeManager.current().name);
            restyleAfterThemeChange();
            SwingUtilities.invokeLater(() -> {
                if (!sidebarCollapsed) workspaceSplit.setDividerLocation(expandedSidebarWidth);
            });
        });
        settings.add(themeBox);
        settings.add(Box.createHorizontalStrut(Tokens.SPACE_SM));

        topLangLabel = new JLabel(I18n.get("top.lang"), WorkbenchIcons.globe(), SwingConstants.LEFT);
        JComboBox<String> langBox = new JComboBox<>(new String[]{"简体中文", "English"});
        langBox.setName("workbench.language");
        langBox.setSelectedIndex(
                "en_US".equals(ConfigManager.get("locale", "zh_CN")) ? 1 : 0);
        langBox.setFont(Tokens.fontBody());
        langBox.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (index < 0) setIcon(WorkbenchIcons.globe());
                return this;
            }
        });
        langBox.setPreferredSize(new Dimension(120, Tokens.CONTROL_HEIGHT));
        topLangLabel.setLabelFor(langBox);
        langBox.getAccessibleContext().setAccessibleName(I18n.get("top.lang"));
        langBox.setToolTipText(I18n.get("top.lang"));
        langBox.addActionListener(event -> {
            String target = "English".equals(langBox.getSelectedItem()) ? "en_US" : "zh_CN";
            if (!target.equals(ConfigManager.get("locale", "zh_CN"))) {
                ConfigManager.set("locale", target);
                ConfigManager.save();
                I18n.init();
                reloadInPlace();
            }
        });
        settings.add(langBox);
        bar.add(settings, BorderLayout.EAST);
        updateQuickOpenButton(bar.getWidth());

        JPanel wrapper = new JPanel(new BorderLayout(0, 0));
        wrapper.setOpaque(false);
        wrapper.add(bar, BorderLayout.CENTER);
        wrapper.add(new Card.Hairline(), BorderLayout.SOUTH);
        return wrapper;
    }

    /** 宽窗口显示搜索式入口，窄窗口保留图标，避免挤压当前工具标题。 */
    private void updateQuickOpenButton(int availableWidth) {
        if (quickOpenButton == null) return;
        boolean compact = availableWidth > 0 && availableWidth < 760;
        breadcrumbGroupLabel.setVisible(availableWidth >= 920
                && availableWidth >= 722 + breadcrumbGroupLabel.getPreferredSize().width);
        searchShortcut.setVisible(!compact);
        String text = compact ? "" : I18n.get("top.search.placeholder");
        if (quickOpenButton.isPreferredSizeSet() && text.equals(quickOpenButton.getText())) return;
        quickOpenButton.setText(text);
        quickOpenButton.setMargin(new Insets(2, compact ? 4 : 10, 2, compact ? 4 : 8));
        quickOpenButton.setHorizontalAlignment(compact ? SwingConstants.CENTER : SwingConstants.LEFT);
        Dimension size = new Dimension(compact ? Tokens.CONTROL_HEIGHT : 212, Tokens.CONTROL_HEIGHT);
        quickOpenButton.setPreferredSize(size);
        quickOpenButton.setMinimumSize(size);
        quickOpenButton.revalidate();
    }

    /** Read the surface at paint time so every theme, including gallery themes, follows. */
    private static JPanel chromePanel() {
        JPanel panel = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(Tokens.chromeBackground());
                g.fillRect(0, 0, getWidth(), getHeight());
                super.paintComponent(g);
            }
        };
        panel.setOpaque(false);
        return panel;
    }

    /** 主题切换后重新取色：这些标签的前景色是手动设置的，不会随 LAF 自动更新 */
    private void restyleAfterThemeChange() {
        if (breadcrumbGroupLabel != null) {
            breadcrumbGroupLabel.setForeground(Tokens.mutedForeground());
        }
        if (currentToolLabel != null) {
            currentToolLabel.setFont(Tokens.fontTitle().deriveFont(18f));
            currentToolLabel.setForeground(Tokens.foreground());
        }
        if (topThemeLabel != null) {
            topThemeLabel.setForeground(Tokens.mutedForeground());
        }
        if (topLangLabel != null) {
            topLangLabel.setForeground(Tokens.mutedForeground());
        }
        if (quickOpenButton != null) {
            quickOpenButton.setForeground(Tokens.mutedForeground());
            quickOpenButton.setIcon(WorkbenchIcons.search());
        }
        if (statusSegments != null) {
            for (JLabel label : statusSegments) {
                label.setForeground(Tokens.mutedForeground());
            }
        }
        if (sidebar != null) {
            sidebar.restyle();
        }
        refreshFavorite();
        repaint();
    }

    public static MainFrame getMainFrame(Component comp) {
        Window window = SwingUtilities.getWindowAncestor(comp);
        if (window instanceof MainFrame) {
            return (MainFrame) window;
        }
        return null;
    }

    public ToolPanel findTool(String toolId) {
        return navigationModel != null ? navigationModel.findTool(toolId) : null;
    }

    public void selectTool(String toolId) {
        ToolPanel tool = navigationModel.findTool(toolId);
        if (tool == null || !contentHost.showTool(toolId)) {
            return;
        }
        currentToolId = toolId;
        ConfigManager.set("nav.selectedTool", toolId);
        QuickOpenService.getInstance().recordUsage(toolId);
        updateCurrentToolLabel();
        if (sidebar != null) {
            sidebar.setSelectedTool(toolId);
        }
    }

    public void showQuickOpen() {
        QuickOpenDialog dialog = new QuickOpenDialog(this, navigationModel, this::selectTool);
        dialog.setVisible(true);
        refreshFavorite();
    }

    private void refreshFavorite() {
        boolean favorite = QuickOpenService.getInstance().isFavorite(currentToolId);
        String tip = I18n.get(favorite ? "nav.unfavorite" : "nav.favorite");
        favoriteButton.setIcon(WorkbenchIcons.star(favorite));
        favoriteButton.setForeground(favorite ? Tokens.accent() : Tokens.mutedForeground());
        favoriteButton.setToolTipText(tip);
        favoriteButton.getAccessibleContext().setAccessibleName(tip);
    }

    private void updateCurrentToolLabel() {
        ToolPanel tool = navigationModel.findTool(currentToolId);
        String group = tool == null ? "" : tool.getGroupLabel();
        String name = tool == null ? "" : tool.getLabel();
        breadcrumbGroupLabel.setText(group + "   /");
        breadcrumbGroupLabel.setIcon(tool == null ? null : WorkbenchIcons.category(tool.getGroup()));
        currentToolLabel.setText(name);
        String full = group.isEmpty() ? name : group + " / " + name;
        currentToolLabel.setToolTipText(full);
        breadcrumbGroupLabel.setToolTipText(full);
        refreshFavorite();
    }

    private void setSidebarCollapsed(boolean collapsed) {
        if (workspaceSplit == null) return;
        if (collapsed && !sidebarCollapsed && workspaceSplit.getDividerLocation() > 0) {
            expandedSidebarWidth = ToolNavigationState.clampSidebarWidth(
                    workspaceSplit.getDividerLocation());
        }
        sidebarCollapsed = collapsed;
        sidebar.setVisible(!collapsed);
        workspaceSplit.setDividerSize(collapsed ? 0 : UIUtils.WORKBENCH_DIVIDER_SIZE);
        workspaceSplit.setDividerLocation(collapsed ? 0 : expandedSidebarWidth);
        expandSidebarButton.setVisible(collapsed);
        ConfigManager.set("nav.sidebarCollapsed", Boolean.toString(collapsed));
        workspaceSplit.revalidate();
        workspaceSplit.repaint();
    }

    private void installGlobalShortcuts() {
        JRootPane root = getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_B, InputEvent.CTRL_DOWN_MASK), "nav.toggleSidebar");
        root.getActionMap().put("nav.toggleSidebar", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                setSidebarCollapsed(!sidebarCollapsed);
            }
        });
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_K, InputEvent.CTRL_DOWN_MASK),
                "nav.quickOpen");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.CTRL_DOWN_MASK),
                "nav.quickOpen");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
                "nav.quickOpen");
        root.getActionMap().put("nav.quickOpen", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                showQuickOpen();
            }
        });
    }

    private void persistNavigationState() {
        ConfigManager.set("nav.selectedTool", currentToolId == null ? "" : currentToolId);
        ConfigManager.setInt("nav.sidebarWidth", expandedSidebarWidth);
        ConfigManager.set("nav.sidebarCollapsed", Boolean.toString(sidebarCollapsed));
        ConfigManager.set(
                "nav.expandedGroups",
                ToolNavigationState.serializeExpandedGroups(sidebar.getExpandedGroupIds()));
    }

    private void reloadInPlace() {
        setTitle(I18n.get("app.title"));
        topThemeLabel.setText(I18n.get("top.theme"));
        topLangLabel.setText(I18n.get("top.lang"));
        topThemeLabel.getLabelFor().getAccessibleContext().setAccessibleName(topThemeLabel.getText());
        if (topThemeLabel.getLabelFor() instanceof JComponent field) {
            field.setToolTipText(I18n.get("top.theme") + ": " + ThemeManager.current().name);
        }
        topLangLabel.getLabelFor().getAccessibleContext().setAccessibleName(topLangLabel.getText());
        expandSidebarButton.setToolTipText(I18n.get("nav.expand"));
        expandSidebarButton.getAccessibleContext().setAccessibleName(I18n.get("nav.expand"));
        if (quickOpenButton != null) {
            quickOpenButton.setToolTipText(I18n.get("quickopen.title") + " (Ctrl+P / Ctrl+K)");
            quickOpenButton.getAccessibleContext().setAccessibleName(I18n.get("quickopen.title"));
            updateQuickOpenButton(quickOpenButton.getParent() == null
                    ? getWidth() : quickOpenButton.getParent().getParent().getWidth());
        }
        if (topLangLabel.getLabelFor() instanceof JComponent field) {
            field.setToolTipText(I18n.get("top.lang"));
        }
        if (statusMemoryLabel != null) {
            statusMemoryLabel.setToolTipText(I18n.get("status.gcTip"));
        }
        sidebar.refreshLabels();
        sidebar.setSelectedTool(currentToolId);
        if (tools != null) {
            for (ToolPanel tool : tools) {
                if (tool.isViewBuilt()) {
                    tool.onLocaleChanged();
                }
            }
        }
        updateCurrentToolLabel();
        updateStatusBar();
        revalidate();
        repaint();
    }

    /**
     * 状态栏：左侧运行状态，右侧运行时指标，各段之间用细竖线分隔。
     *
     * <p>原来是一整条拼接字符串，分段之后每项都能独立本地化，也更容易扫读。</p>
     */
    private JComponent buildStatusBar() {
        statusReadyLabel = statusSegment();
        statusReadyLabel.setIcon(WorkbenchIcons.status());
        statusReadyLabel.setIconTextGap(Tokens.SPACE_XS);
        statusJdkLabel = statusSegment();
        statusCpuLabel = statusSegment();
        statusMemoryLabel = statusSegment();
        statusMemoryLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        statusMemoryLabel.setToolTipText(I18n.get("status.gcTip"));
        statusMemoryLabel.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                System.gc();
                updateStatusBar();
                statusReadyLabel.setText(I18n.get("status.memoryReleased"));
            }
        });
        statusSegments = java.util.Arrays.asList(
                statusReadyLabel, statusJdkLabel, statusCpuLabel, statusMemoryLabel);

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.setOpaque(false);
        left.add(statusReadyLabel);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        right.setOpaque(false);
        right.add(statusJdkLabel);
        right.add(statusDivider());
        right.add(statusCpuLabel);
        right.add(statusDivider());
        right.add(statusMemoryLabel);

        JPanel bar = chromePanel();
        bar.setLayout(new BorderLayout(UIUtils.SPACE_MD, 0));
        bar.setBorder(new EmptyBorder(
                UIUtils.SPACE_XS + 1, UIUtils.SPACE_LG, UIUtils.SPACE_XS + 1, UIUtils.SPACE_LG));
        bar.add(left, BorderLayout.WEST);
        bar.add(right, BorderLayout.EAST);

        JPanel wrapper = new JPanel(new BorderLayout(0, 0));
        wrapper.setOpaque(false);
        wrapper.add(new Card.Hairline(), BorderLayout.NORTH);
        wrapper.add(bar, BorderLayout.CENTER);

        statusTimer = new javax.swing.Timer(2000, e -> updateStatusBar());
        statusTimer.setInitialDelay(0);
        statusTimer.start();

        return wrapper;
    }

    private JLabel statusSegment() {
        JLabel label = new JLabel();
        label.setFont(Tokens.fontCaption());
        label.setForeground(Tokens.mutedForeground());
        return label;
    }

    private JComponent statusDivider() {
        JComponent divider = new JComponent() {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(UIUtils.SPACE_MD * 2 + 1, Tokens.fontCaption().getSize());
            }

            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(Tokens.borderSubtle());
                g.fillRect(getWidth() / 2, 1, 1, getHeight() - 2);
            }
        };
        return divider;
    }

    private void updateStatusBar() {
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        long max = rt.maxMemory();
        int memPct = max > 0 ? (int) (used * 100L / max) : 0;

        statusReadyLabel.setText(localized("status.ready.short", "就绪"));
        statusJdkLabel.setText("JDK " + System.getProperty("java.version"));

        double cpuLoad = -1;
        try {
            java.lang.management.OperatingSystemMXBean osBean =
                    java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (osBean instanceof com.sun.management.OperatingSystemMXBean) {
                cpuLoad = ((com.sun.management.OperatingSystemMXBean) osBean).getProcessCpuLoad();
            }
        } catch (Exception ignored) {
        }
        statusCpuLabel.setText(cpuLoad >= 0
                ? String.format("CPU %.1f%%", cpuLoad * 100)
                : "CPU --%");

        String memoryTemplate = localized("status.memory", "内存 {0} / {1} ({2}%)");
        statusMemoryLabel.setText(java.text.MessageFormat.format(
                memoryTemplate, FormatUtils.bytes(used), FormatUtils.bytes(max), memPct));
    }

    /** 取本地化文案，键缺失时回退到内置中文，避免界面上出现原始 key */
    private static String localized(String key, String fallback) {
        String value = I18n.get(key);
        return key.equals(value) ? fallback : value;
    }

}
