package com.aqishi.toolbox.feature.data.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.ssh.domain.RemoteEndpoint;
import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.feature.network.ssh.infra.SshTunnelBridge;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.util.UIUtils;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.WatchedEvent;
import org.apache.zookeeper.Watcher;
import org.apache.zookeeper.ZooDefs;
import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.data.Stat;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TreeSelectionEvent;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** ZooKeeper node browser and editor with optional SSH local forwarding. */
public class ZooKeeperPanel extends ToolPanel implements ManagedResourceOwner {

    private JTextField serversField;
    private JSpinner timeoutSpinner;
    private JCheckBox useSshCheck;
    private JComboBox<SshConnectionConfig> sshCombo;
    private Card connectionCard;
    private Badges.BadgeLabel statusBadge;
    private JButton connectBtn;
    private JLabel statusLabel;
    private StatusStrip statusStrip;

    private JTextField treeSearchField;
    private JTree nodeTree;
    private DefaultTreeModel treeModel;
    private JTextField pathField;
    private JTextArea dataArea;
    private JLabel versionLabel;
    /** 编辑器当前显示的节点及其读取时的版本号，保存时用于乐观并发控制。 */
    private String loadedPath;
    private int loadedVersion = -1;
    private JButton refreshBtn;
    private JButton createBtn;
    private JButton deleteBtn;
    private JButton saveDataBtn;

    private volatile ZooKeeper zooKeeper;
    private volatile boolean connected;
    private volatile boolean closed;
    private volatile List<SshTunnelBridge.BridgeResult> activeSshBridges = new ArrayList<>();
    private final AtomicLong connectGeneration = new AtomicLong();
    private final AtomicLong dataGeneration = new AtomicLong();
    private final Runnable sshChanges = this::refreshSshConfigs;
    private List<String> lastRootChildren = List.of();

    public ZooKeeperPanel() {
        super(ToolCatalog.ZOOKEEPER_MANAGEMENT);
    }

    @Override
    protected JComponent build() {
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("data.kit.disconnected"));
        statusLabel = Fields.caption(I18n.get("data.kit.disconnected"));
        statusLabel.setVisible(false);

        JPanel root = Layouts.page();
        root.add(buildConnectionCard(), BorderLayout.NORTH);
        root.add(Layouts.splitHorizontal(buildTreeCard(), buildDataCard(), 0.34, 0.32), BorderLayout.CENTER);
        JPanel south = Layouts.box();
        south.add(statusLabel, BorderLayout.WEST);
        south.add(statusStrip, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);

        setConnectionInputsEnabled(true);
        return root;
    }

    private Card buildConnectionCard() {
        serversField = Fields.mono("127.0.0.1:2181");
        timeoutSpinner = Fields.spinner(15000, 2000, 60000, 1000);
        statusBadge = Badges.neutral(I18n.get("data.kit.disconnected"));
        connectBtn = Buttons.primary("连接");
        connectBtn.addActionListener(e -> toggleConnection());

        useSshCheck = Fields.check("启用 SSH 隧道", false);
        List<SshConnectionConfig> configs = SshConfigStore.getInstance().getAll();
        sshCombo = Fields.combo(configs.toArray(new SshConnectionConfig[0]));
        sshCombo.setEnabled(false);
        useSshCheck.addActionListener(e -> {
            sshCombo.setEnabled(useSshCheck.isSelected() && !connected);
            if (!useSshCheck.isSelected()) releaseSshBridges();
        });
        SshConfigStore.getInstance().addChangeListener(sshChanges);

        JPanel sshRow = Layouts.box(Tokens.SPACE_MD, 0);
        sshRow.add(useSshCheck, BorderLayout.WEST);
        sshRow.add(sshCombo, BorderLayout.CENTER);

        FormGrid form = new FormGrid();
        form.row("连接地址:", serversField);
        form.row("会话超时:", Layouts.wrapRow(timeoutSpinner, Fields.caption("ms")));
        form.row("SSH 隧道:", sshRow);

        connectionCard = Card.titled(getLabel()).setCollapsible(true);
        connectionCard.addHeaderAction(statusBadge);
        connectionCard.addHeaderAction(connectBtn);
        connectionCard.setContent(form);
        return connectionCard;
    }

    private Card buildTreeCard() {
        treeSearchField = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        treeSearchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyTreeFilter(); }
            @Override public void removeUpdate(DocumentEvent e) { applyTreeFilter(); }
            @Override public void changedUpdate(DocumentEvent e) { applyTreeFilter(); }
        });

        DefaultMutableTreeNode root = new DefaultMutableTreeNode(new NodeRef("/"));
        treeModel = new DefaultTreeModel(root);
        nodeTree = new JTree(treeModel);
        nodeTree.setRootVisible(true);
        nodeTree.setShowsRootHandles(true);
        nodeTree.setRowHeight(Tokens.TABLE_ROW_HEIGHT);
        nodeTree.addTreeSelectionListener(this::onNodeSelected);

        refreshBtn = Buttons.secondary("刷新");
        refreshBtn.addActionListener(e -> refreshSelectedNode());
        createBtn = Buttons.primary("创建节点");
        createBtn.addActionListener(e -> createNode());
        deleteBtn = Buttons.danger("删除节点");
        deleteBtn.addActionListener(e -> deleteNode());

        JPanel top = Layouts.stack(Tokens.SPACE_XS,
                Layouts.wrapRow(Tokens.SPACE_XS, Tokens.SPACE_XS, refreshBtn, createBtn, deleteBtn),
                treeSearchField);
        Card card = Card.flush("节点树");
        JPanel content = Layouts.box(0, Tokens.SPACE_SM);
        content.add(top, BorderLayout.NORTH);
        content.add(Fields.scroll(nodeTree), BorderLayout.CENTER);
        card.setContent(content);
        return card;
    }

    private Card buildDataCard() {
        pathField = Fields.mono("");
        pathField.setEditable(true);
        pathField.addActionListener(e -> jumpToTypedPath());
        versionLabel = Fields.caption("未选择节点");
        dataArea = Fields.area(16, 60);
        saveDataBtn = Buttons.primary("保存数据");
        saveDataBtn.addActionListener(e -> saveNodeData());

        JButton beautifyBtn = Buttons.secondary(I18n.get("network.kit.beautify"));
        beautifyBtn.addActionListener(e -> {
            try {
                dataArea.setText(JsonFormatter.pretty(dataArea.getText()));
            } catch (Exception ex) {
                setStatus(StatusStrip.Level.WARN, safeMessage(ex));
            }
        });
        JButton copyBtn = Buttons.secondary(I18n.get("devtools.copy"));
        Buttons.bindCopy(copyBtn, dataArea::getText, statusStrip);

        JPanel pathRow = Layouts.box(Tokens.SPACE_MD, 0);
        pathRow.add(pathField, BorderLayout.CENTER);
        pathRow.add(versionLabel, BorderLayout.EAST);

        JPanel content = Layouts.box(0, Tokens.SPACE_SM);
        content.add(pathRow, BorderLayout.NORTH);
        content.add(CodeEditor.wrap(dataArea), BorderLayout.CENTER);

        Card card = Card.titled("节点数据");
        card.setContent(content);
        card.addHeaderAction(copyBtn);
        card.addHeaderAction(beautifyBtn);
        card.addHeaderAction(saveDataBtn);
        return card;
    }

    private void jumpToTypedPath() {
        if (!connected) {
            return;
        }
        String typed = pathField.getText().trim();
        if (typed.isEmpty()) {
            typed = "/";
        }
        if (!typed.startsWith("/")) {
            typed = "/" + typed;
        }
        pathField.setText(typed);
        loadNodeData(typed);
    }

    private void setStatus(StatusStrip.Level level, String text) {
        if (statusLabel != null) {
            statusLabel.setText(text);
        }
        if (statusStrip != null) {
            statusStrip.setStatus(level, text);
        }
    }

    private void toggleConnection() {
        if (connected) {
            disconnect();
        } else {
            connect();
        }
    }

    private void connect() {
        final String rawServers = serversField.getText().trim();
        final int sessionTimeout = ((Number) timeoutSpinner.getValue()).intValue();
        final boolean sshEnabled = useSshCheck.isSelected();
        final SshConnectionConfig sshConfig = (SshConnectionConfig) sshCombo.getSelectedItem();
        if (rawServers.isEmpty()) {
            setStatus(StatusStrip.Level.WARN, "ZooKeeper endpoint empty");
            return;
        }
        if (sshEnabled && sshConfig == null) {
            setStatus(StatusStrip.Level.WARN, "SSH config required");
            return;
        }

        closeConnection();
        final long gen = connectGeneration.incrementAndGet();
        connectBtn.setEnabled(false);
        statusBadge.setBadge("Connecting...", Badges.Tone.WARNING);
        setStatus(StatusStrip.Level.INFO, "正在连接...");

        new SwingWorker<ConnectionResult, Void>() {
            @Override
            protected ConnectionResult doInBackground() throws Exception {
                List<RemoteEndpoint> endpoints = RemoteEndpoint.parseList(rawServers, 2181);
                List<SshTunnelBridge.BridgeResult> bridges = new ArrayList<>();
                ZooKeeper client = null;
                try {
                    StringBuilder connectString = new StringBuilder();
                    for (RemoteEndpoint endpoint : endpoints) {
                        String host = endpoint.getHost();
                        int port = endpoint.getPort();
                        if (sshEnabled) {
                            SshTunnelBridge.BridgeResult bridge = SshTunnelBridge.bridge(
                                    sshConfig.getId(), host, port);
                            bridges.add(bridge);
                            host = bridge.getLocalHost();
                            port = bridge.getLocalPort();
                        }
                        if (connectString.length() > 0) connectString.append(',');
                        connectString.append(host).append(':').append(port);
                    }

                    final CountDownLatch connectedLatch = new CountDownLatch(1);
                    final String[] state = new String[]{""};
                    client = new ZooKeeper(connectString.toString(), sessionTimeout, event -> {
                        state[0] = event.getState().name();
                        if (event.getState() == Watcher.Event.KeeperState.SyncConnected
                                || event.getState() == Watcher.Event.KeeperState.Expired) {
                            connectedLatch.countDown();
                        }
                        SwingUtilities.invokeLater(() -> updateWatcherStatus(event));
                    });
                    if (!connectedLatch.await(Math.max(15000L, sessionTimeout + 5000L), TimeUnit.MILLISECONDS)) {
                        throw new IllegalStateException("ZooKeeper timeout");
                    }
                    if (!Watcher.Event.KeeperState.SyncConnected.name().equals(state[0])) {
                        throw new IllegalStateException("ZooKeeper state: " + state[0]);
                    }
                    return new ConnectionResult(client, bridges);
                } catch (Exception error) {
                    closeQuietly(client);
                    closeBridges(bridges);
                    throw error;
                }
            }

            @Override
            protected void done() {
                try {
                    ConnectionResult result = get();
                    if (closed || gen != connectGeneration.get()) {
                        DaemonThreads.factory("zk-discard").newThread(() -> {
                            closeQuietly(result.client);
                            closeBridges(result.bridges);
                        }).start();
                        return;
                    }
                    zooKeeper = result.client;
                    activeSshBridges = result.bridges;
                    connected = true;
                    setConnectionInputsEnabled(false);
                    connectBtn.setText("断开");
                    connectBtn.setEnabled(true);
                    statusBadge.setBadge(I18n.get("data.kit.connected"), Badges.Tone.SUCCESS);
                    setStatus(StatusStrip.Level.SUCCESS, sshEnabled ? "已连接（SSH 隧道）" : "已连接");
                    if (connectionCard != null && !connectionCard.isCollapsed()) connectionCard.setCollapsed(true);
                    refreshRoot();
                } catch (Exception error) {
                    if (closed || gen != connectGeneration.get()) {
                        return;
                    }
                    connected = false;
                    connectBtn.setText("连接");
                    connectBtn.setEnabled(true);
                    setConnectionInputsEnabled(true);
                    statusBadge.setBadge(I18n.get("data.kit.disconnected"), Badges.Tone.DANGER);
                    setStatus(StatusStrip.Level.ERROR, safeMessage(error));
                }
            }
        }.execute();
    }

    private void updateWatcherStatus(WatchedEvent event) {
        if (connected) {
            setStatus(StatusStrip.Level.INFO, "State: " + event.getState());
        }
    }

    private void disconnect() {
        closeConnection();
        connected = false;
        setConnectionInputsEnabled(true);
        connectBtn.setText("连接");
        connectBtn.setEnabled(true);
        statusBadge.setBadge(I18n.get("data.kit.disconnected"), Badges.Tone.NEUTRAL);
        setStatus(StatusStrip.Level.NEUTRAL, I18n.get("data.kit.disconnected"));
        lastRootChildren = List.of();
        resetTree();
        pathField.setText("");
        versionLabel.setText("未选择节点");
        dataArea.setText("");
    }

    private void closeConnection() {
        connectGeneration.incrementAndGet();
        dataGeneration.incrementAndGet();
        ZooKeeper client = zooKeeper;
        zooKeeper = null;
        connected = false;
        List<SshTunnelBridge.BridgeResult> bridges = activeSshBridges;
        activeSshBridges = new ArrayList<>();
        if (client == null && (bridges == null || bridges.isEmpty())) {
            return;
        }
        Runnable closeTask = () -> {
            closeQuietly(client);
            closeBridges(bridges);
        };
        if (!closed && SwingUtilities.isEventDispatchThread()) {
            DaemonThreads.factory("zk-close").newThread(closeTask).start();
        } else {
            closeTask.run();
        }
    }

    /** Called by the main window before the shared SSH bridge manager shuts down. */
    @Override
    public void closeResources() {
        closed = true;
        SshConfigStore.getInstance().removeChangeListener(sshChanges);
        closeConnection();
    }

    private void setConnectionInputsEnabled(boolean enabled) {
        if (serversField != null) serversField.setEnabled(enabled);
        if (timeoutSpinner != null) timeoutSpinner.setEnabled(enabled);
        if (useSshCheck != null) useSshCheck.setEnabled(enabled);
        if (sshCombo != null) sshCombo.setEnabled(enabled && useSshCheck != null && useSshCheck.isSelected());
        if (refreshBtn != null) refreshBtn.setEnabled(!enabled);
        if (createBtn != null) createBtn.setEnabled(!enabled);
        if (deleteBtn != null) deleteBtn.setEnabled(!enabled);
        if (saveDataBtn != null) saveDataBtn.setEnabled(!enabled);
    }

    private void refreshRoot() {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) treeModel.getRoot();
        refreshChildren(root, false);
        nodeTree.setSelectionPath(new javax.swing.tree.TreePath(root.getPath()));
    }

    private void refreshSelectedNode() {
        DefaultMutableTreeNode selected = selectedTreeNode();
        if (selected == null) selected = (DefaultMutableTreeNode) treeModel.getRoot();
        refreshChildren(selected, true);
    }

    private void applyTreeFilter() {
        if (!connected || treeModel == null) {
            return;
        }
        String kw = treeSearchField == null ? ""
                : treeSearchField.getText().trim().toLowerCase(Locale.ROOT);
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) treeModel.getRoot();
        root.removeAllChildren();
        for (String child : lastRootChildren) {
            if (kw.isEmpty() || child.toLowerCase(Locale.ROOT).contains(kw)) {
                root.add(new DefaultMutableTreeNode(new NodeRef(childPath("/", child))));
            }
        }
        treeModel.reload(root);
    }

    private void refreshChildren(DefaultMutableTreeNode treeNode, boolean showStatus) {
        ZooKeeper client = zooKeeper;
        NodeRef ref = nodeRef(treeNode);
        if (!connected || client == null || ref == null) return;
        if (showStatus) setStatus(StatusStrip.Level.INFO, ref.path);
        final DefaultMutableTreeNode targetNode = treeNode;
        final long gen = connectGeneration.get();
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                return client.getChildren(ref.path, false);
            }

            @Override
            protected void done() {
                if (closed || !connected || gen != connectGeneration.get()) return;
                try {
                    List<String> children = get();
                    Collections.sort(children);
                    if ("/".equals(ref.path)) {
                        lastRootChildren = List.copyOf(children);
                    }
                    String kw = ("/".equals(ref.path) && treeSearchField != null)
                            ? treeSearchField.getText().trim().toLowerCase(Locale.ROOT)
                            : "";
                    targetNode.removeAllChildren();
                    for (String child : children) {
                        if (kw.isEmpty() || child.toLowerCase(Locale.ROOT).contains(kw)) {
                            targetNode.add(new DefaultMutableTreeNode(new NodeRef(childPath(ref.path, child))));
                        }
                    }
                    treeModel.reload(targetNode);
                    if (showStatus) {
                        setStatus(StatusStrip.Level.SUCCESS, ref.path + " (" + children.size() + ")");
                    }
                } catch (Exception error) {
                    setStatus(StatusStrip.Level.ERROR, safeMessage(error));
                }
            }
        }.execute();
    }

    private void onNodeSelected(TreeSelectionEvent event) {
        DefaultMutableTreeNode selected = selectedTreeNode();
        NodeRef ref = nodeRef(selected);
        if (ref == null) return;
        pathField.setText(ref.path);
        loadNodeData(ref.path);
        refreshChildren(selected, false);
    }

    private void loadNodeData(String path) {
        ZooKeeper client = zooKeeper;
        if (!connected || client == null) return;
        final long ticket = dataGeneration.incrementAndGet();
        new SwingWorker<NodeData, Void>() {
            @Override
            protected NodeData doInBackground() throws Exception {
                Stat stat = new Stat();
                byte[] data = client.getData(path, false, stat);
                return new NodeData(data, stat);
            }

            @Override
            protected void done() {
                if (closed || ticket != dataGeneration.get()) return;
                try {
                    NodeData nodeData = get();
                    if (path.equals(pathField.getText())) {
                        loadedPath = path;
                        loadedVersion = nodeData.stat.getVersion();
                        String meta = "v" + nodeData.stat.getVersion()
                                + " | " + nodeData.stat.getDataLength() + " B"
                                + " | children: " + nodeData.stat.getNumChildren()
                                + (nodeData.stat.getEphemeralOwner() != 0 ? " | EPHEMERAL" : "");
                        String text = decodeUtf8Strict(nodeData.data);
                        if (text == null) {
                            dataArea.setText(com.aqishi.toolbox.util.Hex.toHex(nodeData.data));
                            dataArea.setEditable(false);
                            saveDataBtn.setEnabled(false);
                            versionLabel.setText(I18n.get("tool.zookeeper.binaryReadOnly", meta));
                        } else {
                            dataArea.setText(text);
                            dataArea.setEditable(true);
                            saveDataBtn.setEnabled(true);
                            versionLabel.setText(meta);
                        }
                        dataArea.setCaretPosition(0);
                    }
                } catch (Exception error) {
                    if (path.equals(pathField.getText())) {
                        dataArea.setText("");
                        versionLabel.setText("Error");
                        setStatus(StatusStrip.Level.ERROR, safeMessage(error));
                    }
                }
            }
        }.execute();
    }

    private void createNode() {
        DefaultMutableTreeNode selected = selectedTreeNode();
        NodeRef parent = nodeRef(selected);
        if (parent == null || !connected) return;
        String name = UIUtils.input(getView(), "Node Name:", "");
        if (name == null) return;
        name = name.trim();
        if (name.isEmpty() || name.contains("/")) {
            setStatus(StatusStrip.Level.WARN, "Invalid node name");
            return;
        }
        String data = UIUtils.input(getView(), "Node Data:", "");
        if (data == null) return;
        String path = childPath(parent.path, name);
        ZooKeeper client = zooKeeper;
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return client.create(path, data.getBytes(StandardCharsets.UTF_8),
                        ZooDefs.Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT);
            }

            @Override
            protected void done() {
                try {
                    get();
                    setStatus(StatusStrip.Level.SUCCESS, path);
                    refreshChildren(selected, true);
                } catch (Exception error) {
                    setStatus(StatusStrip.Level.ERROR, safeMessage(error));
                }
            }
        }.execute();
    }

    private void saveNodeData() {
        String path = pathField.getText().trim();
        ZooKeeper client = zooKeeper;
        if (!connected || client == null || path.isEmpty()) return;
        if (!path.equals(loadedPath)) {
            setStatus(StatusStrip.Level.WARN, I18n.get("tool.zookeeper.notLoaded"));
            return;
        }
        String data = dataArea.getText();
        int expectedVersion = loadedVersion;
        saveDataBtn.setEnabled(false);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                client.setData(path, data.getBytes(StandardCharsets.UTF_8), expectedVersion);
                return null;
            }

            @Override
            protected void done() {
                saveDataBtn.setEnabled(true);
                try {
                    get();
                    setStatus(StatusStrip.Level.SUCCESS, I18n.get("data.kit.savedOk") + ": " + path);
                    loadNodeData(path);
                } catch (Exception error) {
                    if (error.getCause() instanceof org.apache.zookeeper.KeeperException.BadVersionException) {
                        setStatus(StatusStrip.Level.ERROR, I18n.get("tool.zookeeper.badVersion"));
                    } else {
                        setStatus(StatusStrip.Level.ERROR, safeMessage(error));
                    }
                }
            }
        }.execute();
    }

    private void deleteNode() {
        DefaultMutableTreeNode selected = selectedTreeNode();
        NodeRef ref = nodeRef(selected);
        ZooKeeper client = zooKeeper;
        if (!connected || client == null || ref == null || "/".equals(ref.path)) {
            setStatus(StatusStrip.Level.WARN, "Select non-root node");
            return;
        }
        boolean confirm = UIUtils.confirm(getView(), "Delete " + ref.path + " ?", "Confirm");
        if (!confirm) return;

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                List<String> children = client.getChildren(ref.path, false);
                if (!children.isEmpty()) throw new IllegalStateException("Node has children");
                client.delete(ref.path, -1);
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                    setStatus(StatusStrip.Level.SUCCESS, ref.path);
                    DefaultMutableTreeNode parent = (DefaultMutableTreeNode) selected.getParent();
                    if (parent != null) refreshChildren(parent, true);
                    pathField.setText("");
                    dataArea.setText("");
                    versionLabel.setText("未选择节点");
                } catch (Exception error) {
                    setStatus(StatusStrip.Level.ERROR, safeMessage(error));
                }
            }
        }.execute();
    }

    private void resetTree() {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) treeModel.getRoot();
        root.removeAllChildren();
        treeModel.reload();
    }

    private DefaultMutableTreeNode selectedTreeNode() {
        Object selected = nodeTree.getLastSelectedPathComponent();
        return selected instanceof DefaultMutableTreeNode ? (DefaultMutableTreeNode) selected : null;
    }

    private static NodeRef nodeRef(DefaultMutableTreeNode node) {
        if (node == null || !(node.getUserObject() instanceof NodeRef)) return null;
        return (NodeRef) node.getUserObject();
    }

    private void refreshSshConfigs() {
        Runnable refresh = () -> {
            if (sshCombo == null) return;
            String selectedId = null;
            SshConnectionConfig selected = (SshConnectionConfig) sshCombo.getSelectedItem();
            if (selected != null) selectedId = selected.getId();
            sshCombo.removeAllItems();
            for (SshConnectionConfig config : SshConfigStore.getInstance().getAll()) sshCombo.addItem(config);
            if (selectedId != null) {
                for (int i = 0; i < sshCombo.getItemCount(); i++) {
                    if (selectedId.equals(sshCombo.getItemAt(i).getId())) {
                        sshCombo.setSelectedIndex(i);
                        break;
                    }
                }
            }
            sshCombo.setEnabled(!connected && useSshCheck != null && useSshCheck.isSelected());
        };
        if (SwingUtilities.isEventDispatchThread()) refresh.run();
        else SwingUtilities.invokeLater(refresh);
    }

    private void releaseSshBridges() {
        List<SshTunnelBridge.BridgeResult> bridges = activeSshBridges;
        activeSshBridges = new ArrayList<>();
        if (bridges == null || bridges.isEmpty()) {
            return;
        }
        if (!closed && SwingUtilities.isEventDispatchThread()) {
            DaemonThreads.factory("zk-ssh-close").newThread(() -> closeBridges(bridges)).start();
        } else {
            closeBridges(bridges);
        }
    }

    private static void closeBridges(List<SshTunnelBridge.BridgeResult> bridges) {
        if (bridges == null) return;
        for (SshTunnelBridge.BridgeResult bridge : bridges) {
            if (bridge != null) bridge.close();
        }
    }

    private static void closeQuietly(ZooKeeper client) {
        if (client == null) return;
        try {
            client.close();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    private static String childPath(String parent, String child) {
        return "/".equals(parent) ? "/" + child : parent + "/" + child;
    }

    private static String safeMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && (current.getMessage() == null || current.getMessage().trim().isEmpty())) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null || message.trim().isEmpty()) message = current.getClass().getSimpleName();
        return message;
    }

    private static final class NodeRef {
        private final String path;

        private NodeRef(String path) {
            this.path = path;
        }

        @Override
        public String toString() {
            if ("/".equals(path)) return "/";
            int slash = path.lastIndexOf('/');
            return slash < 0 ? path : path.substring(slash + 1);
        }
    }

    /** 严格按 UTF-8 解码；不是合法 UTF-8 时返回 null。 */
    private static String decodeUtf8Strict(byte[] data) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(data)).toString();
        } catch (java.nio.charset.CharacterCodingException binary) {
            return null;
        }
    }

    private static final class NodeData {
        private final byte[] data;
        private final Stat stat;

        private NodeData(byte[] data, Stat stat) {
            this.data = data == null ? new byte[0] : data;
            this.stat = stat;
        }
    }

    private static final class ConnectionResult {
        private final ZooKeeper client;
        private final List<SshTunnelBridge.BridgeResult> bridges;

        private ConnectionResult(ZooKeeper client, List<SshTunnelBridge.BridgeResult> bridges) {
            this.client = client;
            this.bridges = bridges;
        }
    }
}
