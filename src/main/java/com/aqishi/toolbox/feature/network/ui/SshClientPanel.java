package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.feature.network.ssh.ui.SshConfigDialog;
import com.aqishi.toolbox.feature.network.ssh.ui.SshSessionTabPanel;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Map;

/**
 * SSH 客户端工具面板：支持服务器连接管理、分组树过滤、多会话交互终端与 SFTP 文件传输。
 */
public class SshClientPanel extends ToolPanel implements ManagedResourceOwner {

    private SshConfigStore configStore;

    private JTextField searchField;
    private JTree serverTree;
    private DefaultTreeModel treeModel;
    private DefaultMutableTreeNode rootNode;
    private StatusStrip statusStrip;

    private JTabbedPane sessionTabbedPane;
    private JPanel welcomeTabPanel;

    public SshClientPanel() {
        super(ToolCatalog.SSH);
    }

    private SshConfigStore getConfigStore() {
        if (configStore == null) {
            configStore = SshConfigStore.getInstance();
        }
        return configStore;
    }

    /** Closes all interactive SSH sessions when the main window exits. */
    public void closeSessions() {
        if (sessionTabbedPane == null) return;
        for (int i = 0; i < sessionTabbedPane.getTabCount(); i++) {
            Component component = sessionTabbedPane.getComponentAt(i);
            if (component instanceof SshSessionTabPanel tab) {
                tab.closeSession();
            }
        }
    }

    @Override
    public void closeResources() {
        closeSessions();
    }

    @Override
    protected JComponent build() {
        statusStrip = new StatusStrip();

        // 1. 左侧：服务器连接列表与分组树
        JPanel leftPanel = Layouts.box(0, Tokens.SPACE_SM);

        JPanel searchBox = Layouts.box(Tokens.SPACE_XS, 0);
        searchField = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        JButton searchBtn = Buttons.secondary(I18n.get("tool.ssh.btn.search"));
        searchBtn.addActionListener(e -> refreshServerTree());
        searchField.addActionListener(e -> refreshServerTree());
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { refreshServerTree(); }
            @Override public void removeUpdate(DocumentEvent e) { refreshServerTree(); }
            @Override public void changedUpdate(DocumentEvent e) { refreshServerTree(); }
        });
        searchBox.add(searchField, BorderLayout.CENTER);
        searchBox.add(searchBtn, BorderLayout.EAST);

        rootNode = new DefaultMutableTreeNode(I18n.get("tool.ssh.tree.root"));
        treeModel = new DefaultTreeModel(rootNode);
        serverTree = new JTree(treeModel);
        serverTree.setFont(Tokens.fontBody());
        serverTree.setRowHeight(26);
        serverTree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        serverTree.setShowsRootHandles(true);
        serverTree.setRootVisible(false);

        serverTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) {
                    int row = serverTree.getClosestRowForLocation(e.getX(), e.getY());
                    if (row >= 0) serverTree.setSelectionRow(row);
                }
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    connectSelectedServer();
                }
            }
        });
        serverTree.setComponentPopupMenu(createTreePopupMenu());

        JButton addBtn = Buttons.primary(I18n.get("tool.ssh.btn.add"));
        addBtn.addActionListener(e -> openConfigDialog(null));
        JButton editBtn = Buttons.secondary(I18n.get("tool.ssh.btn.edit"));
        editBtn.addActionListener(e -> editSelectedServer());
        JButton delBtn = Buttons.danger(I18n.get("tool.ssh.btn.delete"));
        delBtn.addActionListener(e -> deleteSelectedServer());
        JButton connBtn = Buttons.primary(I18n.get("tool.ssh.btn.connect"));
        connBtn.addActionListener(e -> connectSelectedServer());

        JPanel treeToolBar = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                addBtn, editBtn, delBtn, connBtn);

        leftPanel.add(searchBox, BorderLayout.NORTH);
        leftPanel.add(Fields.scroll(serverTree), BorderLayout.CENTER);
        leftPanel.add(treeToolBar, BorderLayout.SOUTH);

        // 2. 右侧：多会话页签区
        sessionTabbedPane = new JTabbedPane();
        sessionTabbedPane.setFont(Tokens.fontSectionTitle());
        sessionTabbedPane.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        welcomeTabPanel = createWelcomePanel();
        sessionTabbedPane.addTab(I18n.get("tool.ssh.tab.welcome"), welcomeTabPanel);

        refreshServerTree();

        JPanel root = Layouts.page();
        root.add(Layouts.splitHorizontal(leftPanel, sessionTabbedPane, 0.25, 0.24), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    private JPopupMenu createTreePopupMenu() {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem connItem = new JMenuItem(I18n.get("tool.ssh.menu.connect"));
        connItem.addActionListener(e -> connectSelectedServer());

        JMenuItem editItem = new JMenuItem(I18n.get("tool.ssh.menu.edit"));
        editItem.addActionListener(e -> editSelectedServer());

        JMenuItem copyItem = new JMenuItem(I18n.get("tool.ssh.menu.clone"));
        copyItem.addActionListener(e -> cloneSelectedServer());

        JMenuItem delItem = new JMenuItem(I18n.get("tool.ssh.menu.delete"));
        delItem.addActionListener(e -> deleteSelectedServer());

        menu.add(connItem);
        menu.addSeparator();
        menu.add(editItem);
        menu.add(copyItem);
        menu.add(delItem);
        return menu;
    }

    private void refreshServerTree() {
        rootNode.removeAllChildren();

        String filter = searchField != null ? searchField.getText().trim().toLowerCase() : "";
        Map<String, List<SshConnectionConfig>> grouped = getConfigStore().getGroupedConfigs();

        for (Map.Entry<String, List<SshConnectionConfig>> entry : grouped.entrySet()) {
            DefaultMutableTreeNode groupNode = new DefaultMutableTreeNode(entry.getKey());

            for (SshConnectionConfig cfg : entry.getValue()) {
                if (filter.isEmpty() || matchesFilter(cfg, filter)) {
                    groupNode.add(new DefaultMutableTreeNode(cfg));
                }
            }

            if (groupNode.getChildCount() > 0) {
                rootNode.add(groupNode);
            }
        }

        treeModel.reload();
        for (int i = 0; i < serverTree.getRowCount(); i++) {
            serverTree.expandRow(i);
        }
    }

    private boolean matchesFilter(SshConnectionConfig cfg, String filter) {
        if (cfg.getName() != null && cfg.getName().toLowerCase().contains(filter)) return true;
        if (cfg.getHost() != null && cfg.getHost().toLowerCase().contains(filter)) return true;
        if (cfg.getUsername() != null && cfg.getUsername().toLowerCase().contains(filter)) return true;
        return cfg.getGroup() != null && cfg.getGroup().toLowerCase().contains(filter);
    }

    private SshConnectionConfig getSelectedConfig() {
        TreePath path = serverTree.getSelectionPath();
        if (path == null) return null;
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
        if (node != null && node.getUserObject() instanceof SshConnectionConfig cfg) {
            return cfg;
        }
        return null;
    }

    private void openConfigDialog(SshConnectionConfig existing) {
        Window owner = SwingUtilities.getWindowAncestor(serverTree);
        SshConfigDialog dialog = new SshConfigDialog(owner, existing);
        dialog.setVisible(true);

        if (dialog.isSaved()) {
            getConfigStore().addOrUpdate(dialog.getConfig());
            refreshServerTree();
            if (statusStrip != null) {
                statusStrip.success(dialog.getConfig().toString());
            }
        }
    }

    private void editSelectedServer() {
        SshConnectionConfig cfg = getSelectedConfig();
        if (cfg != null) {
            openConfigDialog(cfg);
        } else if (statusStrip != null) {
            statusStrip.info(I18n.get("tool.ssh.selectToEdit"));
        }
    }

    private void cloneSelectedServer() {
        SshConnectionConfig cfg = getSelectedConfig();
        if (cfg != null) {
            SshConnectionConfig cloned = cfg.duplicate();
            cloned.setName(cfg.getName() + " (Copy)");
            openConfigDialog(cloned);
        }
    }

    private void deleteSelectedServer() {
        SshConnectionConfig cfg = getSelectedConfig();
        if (cfg != null) {
            boolean confirm = UIUtils.confirm(serverTree,
                    I18n.get("tool.ssh.deleteConfirm", cfg.getName()),
                    I18n.get("tool.ssh.deleteConfirm.title"));
            if (confirm) {
                getConfigStore().delete(cfg.getId());
                refreshServerTree();
                if (statusStrip != null) {
                    statusStrip.info(cfg.getName());
                }
            }
        } else if (statusStrip != null) {
            statusStrip.info(I18n.get("tool.ssh.selectToDelete"));
        }
    }

    /** 打开并建立新的 SSH 会话 Tab 页。 */
    private void connectSelectedServer() {
        SshConnectionConfig cfg = getSelectedConfig();
        if (cfg == null) {
            if (statusStrip != null) {
                statusStrip.info(I18n.get("tool.ssh.selectToConnect"));
            }
            return;
        }

        SshSessionTabPanel sessionTab = new SshSessionTabPanel(cfg);
        String tabTitle = cfg.getName() != null && !cfg.getName().isEmpty() ? cfg.getName() : cfg.getHost();
        sessionTabbedPane.addTab(tabTitle, sessionTab);

        int tabIndex = sessionTabbedPane.getTabCount() - 1;
        sessionTabbedPane.setTabComponentAt(tabIndex, createTabHeader(tabTitle, sessionTab));
        sessionTabbedPane.setSelectedIndex(tabIndex);
    }

    private JPanel createTabHeader(String title, SshSessionTabPanel sessionTab) {
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_XS, 0));
        header.setOpaque(false);

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(Tokens.fontSectionTitle());

        JButton closeBtn = Buttons.compact("×");
        closeBtn.setToolTipText(I18n.get("tool.ssh.closeTab"));
        closeBtn.addActionListener(e -> {
            int idx = sessionTabbedPane.indexOfComponent(sessionTab);
            if (idx >= 0) {
                sessionTab.closeSession();
                sessionTabbedPane.remove(idx);
            }
        });

        header.add(titleLabel);
        header.add(closeBtn);
        return header;
    }

    private JPanel createWelcomePanel() {
        Card welcomeCard = Card.titled(I18n.get("tool.ssh.welcome.title"),
                I18n.get("network.kit.ssh.welcomeHint"));

        JButton newConnBtn = Buttons.primary(I18n.get("tool.ssh.welcome.addBtn"));
        newConnBtn.addActionListener(e -> openConfigDialog(null));

        JPanel box = Layouts.stack(Tokens.SPACE_MD,
                Fields.caption(I18n.get("tool.ssh.welcome.subtitle")),
                Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, newConnBtn));
        welcomeCard.setContent(box);

        JPanel wrap = new JPanel(new GridBagLayout());
        wrap.setOpaque(false);
        wrap.add(welcomeCard);
        return wrap;
    }
}
