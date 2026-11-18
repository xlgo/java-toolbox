package com.aqishi.toolbox.feature.network.ssh.ui;

import com.aqishi.toolbox.feature.network.ssh.infra.SshSessionInstance;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.FormatUtils;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Vector;
import java.util.concurrent.ExecutorService;

/**
 * SFTP 远程文件传输与目录管理面板，支持拖放本地文件上传与内联状态提示。
 */
public class SftpPanel extends JPanel {

    /**
     * 所有 SFTP 操作都排进这一个线程：JSch 的 {@code ChannelSftp} 不是线程安全的。
     */
    private final ExecutorService sftpExecutor = DaemonThreads.single("sftp");

    private final SshSessionInstance sessionInstance;
    private final JTextField pathField;
    private final JTable fileTable;
    private final DefaultTableModel tableModel;
    private final JProgressBar progressBar;
    private final JLabel statusLabel;

    private String currentPath = "/";

    public SftpPanel(SshSessionInstance sessionInstance) {
        this.sessionInstance = sessionInstance;
        setLayout(new BorderLayout(Tokens.SPACE_SM, Tokens.SPACE_SM));
        setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_SM, Tokens.SPACE_SM,
                Tokens.SPACE_SM, Tokens.SPACE_SM));
        setOpaque(false);

        // 1. 顶部路径栏与操作按钮
        JPanel topPanel = new JPanel(new BorderLayout(Tokens.SPACE_SM, Tokens.SPACE_SM));
        topPanel.setOpaque(false);

        JPanel pathBox = new JPanel(new BorderLayout(Tokens.SPACE_XS, 0));
        pathBox.setOpaque(false);
        JLabel pathLabel = new JLabel(I18n.get("tool.sftp.remotePath"));
        pathLabel.setFont(Tokens.fontSectionTitle());
        pathField = Fields.text("/");
        pathField.addActionListener(e -> loadDirectory(pathField.getText()));

        JButton goBtn = Buttons.secondary("Go");
        goBtn.addActionListener(e -> loadDirectory(pathField.getText()));

        pathBox.add(pathLabel, BorderLayout.WEST);
        pathBox.add(pathField, BorderLayout.CENTER);
        pathBox.add(goBtn, BorderLayout.EAST);

        JButton upBtn = Buttons.secondary(I18n.get("tool.sftp.upDir"));
        upBtn.addActionListener(e -> goUpDirectory());

        JButton refreshBtn = Buttons.secondary(I18n.get("tool.sftp.refresh"));
        refreshBtn.addActionListener(e -> refresh());

        JButton mkdirBtn = Buttons.secondary(I18n.get("tool.sftp.mkdir"));
        mkdirBtn.addActionListener(e -> createDirectoryDialog());

        JButton uploadBtn = Buttons.primary(I18n.get("tool.sftp.upload"));
        uploadBtn.addActionListener(e -> uploadFileDialog());

        JPanel btnBox = Layouts.wrapRow(Tokens.SPACE_XS, Tokens.SPACE_XS,
                upBtn, refreshBtn, mkdirBtn, uploadBtn);

        topPanel.add(pathBox, BorderLayout.CENTER);
        topPanel.add(btnBox, BorderLayout.EAST);
        add(topPanel, BorderLayout.NORTH);

        // 2. 文件列表表格
        String[] headers = {
                I18n.get("tool.sftp.col.type"),
                I18n.get("tool.sftp.col.name"),
                I18n.get("tool.sftp.col.size"),
                I18n.get("tool.sftp.col.mtime"),
                I18n.get("tool.sftp.col.perms")
        };
        tableModel = new DefaultTableModel(headers, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        fileTable = new JTable(tableModel);
        Tables.style(fileTable);
        fileTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileTable.setToolTipText(I18n.get("network.kit.ssh.dropHint"));

        DefaultTableCellRenderer centerRenderer = new DefaultTableCellRenderer();
        centerRenderer.setHorizontalAlignment(JLabel.CENTER);
        fileTable.getColumnModel().getColumn(0).setPreferredWidth(64);
        fileTable.getColumnModel().getColumn(0).setCellRenderer(centerRenderer);
        fileTable.getColumnModel().getColumn(1).setPreferredWidth(300);
        fileTable.getColumnModel().getColumn(2).setPreferredWidth(100);
        fileTable.getColumnModel().getColumn(3).setPreferredWidth(160);
        fileTable.getColumnModel().getColumn(4).setPreferredWidth(120);

        fileTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int row = fileTable.getSelectedRow();
                    if (row >= 0) {
                        String type = (String) tableModel.getValueAt(row, 0);
                        String name = (String) tableModel.getValueAt(row, 1);
                        if ("<DIR>".equals(type)) {
                            if ("..".equals(name)) {
                                goUpDirectory();
                            } else {
                                String nextPath = currentPath.endsWith("/") ? currentPath + name : currentPath + "/" + name;
                                loadDirectory(nextPath);
                            }
                        }
                    }
                }
            }
        });

        fileTable.setComponentPopupMenu(createPopupMenu());

        JScrollPane scrollPane = Fields.scroll(fileTable);
        DropZones.installFileDrop(fileTable, this::uploadDroppedFiles);
        DropZones.installFileDrop(scrollPane, this::uploadDroppedFiles);
        add(scrollPane, BorderLayout.CENTER);

        // 3. 底部状态与进度条
        JPanel bottomPanel = new JPanel(new BorderLayout(Tokens.SPACE_SM, Tokens.SPACE_XS));
        bottomPanel.setOpaque(false);
        statusLabel = Fields.caption(I18n.get("network.kit.ssh.dropHint"));

        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setVisible(false);
        progressBar.setPreferredSize(new Dimension(200, 16));

        bottomPanel.add(statusLabel, BorderLayout.CENTER);
        bottomPanel.add(progressBar, BorderLayout.EAST);
        add(bottomPanel, BorderLayout.SOUTH);
    }

    private JPopupMenu createPopupMenu() {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem downloadItem = new JMenuItem(I18n.get("tool.sftp.menu.download"));
        downloadItem.addActionListener(e -> downloadSelectedFile());

        JMenuItem renameItem = new JMenuItem(I18n.get("tool.sftp.menu.rename"));
        renameItem.addActionListener(e -> renameSelectedFile());

        JMenuItem deleteItem = new JMenuItem(I18n.get("tool.sftp.menu.delete"));
        deleteItem.addActionListener(e -> deleteSelectedFile());

        JMenuItem refreshItem = new JMenuItem(I18n.get("tool.sftp.menu.refresh"));
        refreshItem.addActionListener(e -> refresh());

        menu.add(downloadItem);
        menu.add(renameItem);
        menu.add(deleteItem);
        menu.addSeparator();
        menu.add(refreshItem);
        return menu;
    }

    public void refresh() {
        loadDirectory(currentPath);
    }

    public void goUpDirectory() {
        if ("/".equals(currentPath)) return;
        int idx = currentPath.lastIndexOf('/');
        if (idx <= 0) {
            loadDirectory("/");
        } else {
            loadDirectory(currentPath.substring(0, idx));
        }
    }

    /**
     * 异步加载 SFTP 目录列表
     */
    public void loadDirectory(String path) {
        if (!sessionInstance.isConnected()) {
            statusLabel.setText(I18n.get("tool.sftp.notConnected"));
            return;
        }
        statusLabel.setText(I18n.get("tool.sftp.loading", path));

        sftpExecutor.execute(() -> {
            try {
                ChannelSftp sftp = sessionInstance.getSftpChannel();
                if (sftp == null) {
                    SwingUtilities.invokeLater(() -> statusLabel.setText(I18n.get("tool.sftp.channelFailed")));
                    return;
                }
                String targetPath = (path == null || path.trim().isEmpty()) ? "/" : path.trim();
                sftp.cd(targetPath);
                String pwd = sftp.pwd();

                Vector<ChannelSftp.LsEntry> entries = sftp.ls(pwd);
                List<Object[]> rows = new ArrayList<>();
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

                for (ChannelSftp.LsEntry entry : entries) {
                    String filename = entry.getFilename();
                    if (".".equals(filename)) continue;

                    SftpATTRS attrs = entry.getAttrs();
                    boolean isDir = attrs.isDir();
                    String type = isDir ? "<DIR>" : "<FILE>";
                    String sizeStr = isDir ? "-" : FormatUtils.bytes(attrs.getSize());
                    String mtime = sdf.format(new Date(attrs.getMTime() * 1000L));
                    String permissions = attrs.getPermissionsString();

                    rows.add(new Object[]{type, filename, sizeStr, mtime, permissions});
                }

                rows.sort((a, b) -> {
                    boolean isDirA = "<DIR>".equals(a[0]);
                    boolean isDirB = "<DIR>".equals(b[0]);
                    if (isDirA && !isDirB) return -1;
                    if (!isDirA && isDirB) return 1;
                    return ((String) a[1]).compareToIgnoreCase((String) b[1]);
                });

                SwingUtilities.invokeLater(() -> {
                    currentPath = pwd;
                    pathField.setText(pwd);
                    tableModel.setRowCount(0);
                    for (Object[] r : rows) {
                        tableModel.addRow(r);
                    }
                    statusLabel.setText(I18n.get("tool.sftp.loaded", rows.size(), pwd));
                });

            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> statusLabel.setText(I18n.get("tool.sftp.loadFailed", e.getMessage())));
            }
        });
    }

    private void createDirectoryDialog() {
        String name = UIUtils.input(this, I18n.get("tool.sftp.mkdir.prompt"), I18n.get("tool.sftp.mkdir"), null);
        if (name == null || name.trim().isEmpty()) return;

        sftpExecutor.execute(() -> {
            try {
                ChannelSftp sftp = sessionInstance.getSftpChannel();
                if (sftp != null) {
                    String dirPath = currentPath.endsWith("/") ? currentPath + name.trim() : currentPath + "/" + name.trim();
                    sftp.mkdir(dirPath);
                    SwingUtilities.invokeLater(this::refresh);
                }
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> statusLabel.setText(I18n.get("tool.sftp.mkdirFailed", e.getMessage())));
            }
        });
    }

    private void uploadFileDialog() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.get("tool.sftp.upload.title"));
        int res = chooser.showOpenDialog(this);
        if (res == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            uploadSingleFile(chooser.getSelectedFile());
        }
    }

    private void uploadDroppedFiles(List<Path> paths) {
        if (paths == null || paths.isEmpty()) {
            return;
        }
        for (Path p : paths) {
            if (p != null) {
                File f = p.toFile();
                if (f.isFile()) {
                    uploadSingleFile(f);
                }
            }
        }
    }

    private void uploadSingleFile(File selectedFile) {
        if (selectedFile == null || !selectedFile.isFile()) {
            return;
        }
        if (!sessionInstance.isConnected()) {
            statusLabel.setText(I18n.get("tool.sftp.notConnected"));
            return;
        }
        String remoteFile = currentPath.endsWith("/") ? currentPath + selectedFile.getName()
                : currentPath + "/" + selectedFile.getName();

        progressBar.setVisible(true);
        progressBar.setValue(0);
        statusLabel.setText(I18n.get("tool.sftp.uploading", selectedFile.getName()));

        sftpExecutor.execute(() -> {
            try (FileInputStream fis = new FileInputStream(selectedFile)) {
                ChannelSftp sftp = sessionInstance.getSftpChannel();
                long fileSize = selectedFile.length();
                sftp.put(fis, remoteFile, new com.jcraft.jsch.SftpProgressMonitor() {
                    private long count = 0;
                    private int lastPercent = -1;
                    @Override
                    public void init(int op, String src, String dest, long max) {}
                    @Override
                    public boolean count(long count) {
                        this.count += count;
                        int percent = fileSize > 0 ? (int) ((this.count * 100) / fileSize) : 100;
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            SwingUtilities.invokeLater(() -> progressBar.setValue(percent));
                        }
                        return true;
                    }
                    @Override
                    public void end() {}
                });
                SwingUtilities.invokeLater(() -> {
                    progressBar.setVisible(false);
                    statusLabel.setText(I18n.get("tool.sftp.uploadSuccess", selectedFile.getName()));
                    refresh();
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    progressBar.setVisible(false);
                    statusLabel.setText(I18n.get("tool.sftp.uploadFailed", e.getMessage()));
                    UIUtils.error(this, I18n.get("tool.sftp.uploadFailed", e.getMessage()));
                });
            }
        });
    }

    private void downloadSelectedFile() {
        int row = fileTable.getSelectedRow();
        if (row < 0) return;
        String type = (String) tableModel.getValueAt(row, 0);
        String name = (String) tableModel.getValueAt(row, 1);
        if ("<DIR>".equals(type)) {
            statusLabel.setText(I18n.get("tool.sftp.singleFileOnly"));
            return;
        }

        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File(name));
        chooser.setDialogTitle(I18n.get("tool.sftp.download.title"));
        int res = chooser.showSaveDialog(this);
        if (res == JFileChooser.APPROVE_OPTION) {
            File saveFile = chooser.getSelectedFile();
            if (saveFile.exists() && !UIUtils.confirm(this,
                    I18n.get("tool.sftp.overwriteConfirm", saveFile.getAbsolutePath()),
                    I18n.get("tool.sftp.overwriteConfirm.title"))) {
                return;
            }
            String remoteFile = currentPath.endsWith("/") ? currentPath + name : currentPath + "/" + name;

            progressBar.setVisible(true);
            progressBar.setValue(0);
            statusLabel.setText(I18n.get("tool.sftp.downloading", name));

            sftpExecutor.execute(() -> {
                File partial = new File(saveFile.getAbsoluteFile().getParentFile(), saveFile.getName() + ".part");
                try {
                    ChannelSftp sftp = sessionInstance.getSftpChannel();
                    if (sftp == null) {
                        throw new IllegalStateException(I18n.get("tool.sftp.channelFailed"));
                    }
                    SftpATTRS attrs = sftp.stat(remoteFile);
                    long fileSize = attrs.getSize();
                    try (FileOutputStream fos = new FileOutputStream(partial)) {
                        sftp.get(remoteFile, fos, new com.jcraft.jsch.SftpProgressMonitor() {
                            private long count = 0;
                            private int lastPercent = -1;
                            @Override
                            public void init(int op, String src, String dest, long max) {}
                            @Override
                            public boolean count(long count) {
                                this.count += count;
                                int percent = fileSize > 0 ? (int) ((this.count * 100) / fileSize) : 100;
                                if (percent != lastPercent) {
                                    lastPercent = percent;
                                    SwingUtilities.invokeLater(() -> progressBar.setValue(percent));
                                }
                                return true;
                            }
                            @Override
                            public void end() {}
                        });
                    }
                    java.nio.file.Files.move(partial.toPath(), saveFile.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);

                    SwingUtilities.invokeLater(() -> {
                        progressBar.setVisible(false);
                        statusLabel.setText(I18n.get("network.kit.ssh.downloaded", saveFile.getAbsolutePath()));
                    });
                } catch (Exception e) {
                    if (!partial.delete() && partial.exists()) {
                        partial.deleteOnExit();
                    }
                    SwingUtilities.invokeLater(() -> {
                        progressBar.setVisible(false);
                        statusLabel.setText(I18n.get("tool.sftp.downloadFailed", e.getMessage()));
                        UIUtils.error(this, I18n.get("tool.sftp.downloadFailed", e.getMessage()));
                    });
                }
            });
        }
    }

    private void renameSelectedFile() {
        int row = fileTable.getSelectedRow();
        if (row < 0) return;
        String oldName = (String) tableModel.getValueAt(row, 1);
        if (isNavigationEntry(oldName)) return;
        String newName = UIUtils.input(this, I18n.get("tool.sftp.rename.prompt"), oldName);
        if (newName == null || newName.trim().isEmpty() || newName.equals(oldName)) return;

        sftpExecutor.execute(() -> {
            try {
                ChannelSftp sftp = sessionInstance.getSftpChannel();
                if (sftp != null) {
                    String oldPath = currentPath.endsWith("/") ? currentPath + oldName : currentPath + "/" + oldName;
                    String newPath = currentPath.endsWith("/") ? currentPath + newName.trim() : currentPath + "/" + newName.trim();
                    sftp.rename(oldPath, newPath);
                    SwingUtilities.invokeLater(this::refresh);
                }
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> UIUtils.error(this, I18n.get("tool.sftp.renameFailed", e.getMessage())));
            }
        });
    }

    private void deleteSelectedFile() {
        int row = fileTable.getSelectedRow();
        if (row < 0) return;
        String type = (String) tableModel.getValueAt(row, 0);
        String name = (String) tableModel.getValueAt(row, 1);
        if (isNavigationEntry(name)) return;

        boolean confirm = UIUtils.confirm(this,
                "<DIR>".equals(type) ? I18n.get("tool.sftp.deleteDirConfirm", name)
                        : I18n.get("tool.sftp.deleteFileConfirm", name),
                I18n.get("tool.sftp.deleteConfirm.title"));
        if (!confirm) return;

        sftpExecutor.execute(() -> {
            try {
                ChannelSftp sftp = sessionInstance.getSftpChannel();
                if (sftp != null) {
                    String path = currentPath.endsWith("/") ? currentPath + name : currentPath + "/" + name;
                    if ("<DIR>".equals(type)) {
                        deleteRecursive(sftp, path);
                    } else {
                        sftp.rm(path);
                    }
                    SwingUtilities.invokeLater(this::refresh);
                }
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> UIUtils.error(this, I18n.get("tool.sftp.deleteFailed", e.getMessage())));
            }
        });
    }

    private void deleteRecursive(ChannelSftp sftp, String path) throws Exception {
        Vector<ChannelSftp.LsEntry> entries = sftp.ls(path);
        for (ChannelSftp.LsEntry entry : entries) {
            String filename = entry.getFilename();
            if (".".equals(filename) || "..".equals(filename)) continue;
            String childPath = path.endsWith("/") ? path + filename : path + "/" + filename;
            if (entry.getAttrs().isDir()) {
                deleteRecursive(sftp, childPath);
            } else {
                sftp.rm(childPath);
            }
        }
        sftp.rmdir(path);
    }

    private static boolean isNavigationEntry(String name) {
        return ".".equals(name) || "..".equals(name);
    }

    /** 由所属会话标签页在关闭时调用，结束排队中的 SFTP 操作。 */
    public void dispose() {
        DaemonThreads.shutdownQuietly(sftpExecutor);
    }
}
