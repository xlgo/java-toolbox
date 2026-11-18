package com.aqishi.toolbox.feature.system.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.system.domain.HostsFile;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Hosts 域名本地环境切换管理工具。
 *
 * <p>采用后台异步读写，支持规则表格与源码文本双视图联动、同域名多启用 IP 冲突检测、
 * 搜索态可见行精准启禁以及 {@code .javatoolbox.bak} 备份一键恢复。</p>
 */
public class HostsManagerPanel extends ToolPanel implements ManagedResourceOwner {

    private static final int ID_COLUMN = 4;

    private DefaultTableModel tableModel;
    private JTable hostsTable;
    private TableRowSorter<DefaultTableModel> rowSorter;
    private JTextField searchField;
    private JTextArea rawArea;
    private JTabbedPane viewTabs;
    private Badges.BadgeLabel conflictBadge;
    private StatusStrip statusStrip;

    private File hostsFile;
    private HostsFile loadedDocument;
    private Charset loadedCharset = StandardCharsets.UTF_8;
    private boolean syncingRaw = false;

    private volatile SwingWorker<?, ?> ioWorker;
    private volatile SwingWorker<?, ?> dnsWorker;
    private volatile Process dnsProcess;

    public HostsManagerPanel() {
        super(ToolCatalog.HOSTS_MANAGER);
    }

    @Override
    protected JComponent build() {
        detectSystemHostsFile();
        statusStrip = new StatusStrip();

        // --- 顶部配置与操作卡片 ---
        JTextField pathDisplay = Fields.mono(hostsFile != null ? hostsFile.getAbsolutePath() : "-");
        pathDisplay.setEditable(false);

        searchField = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { filterTable(); }
            @Override public void removeUpdate(DocumentEvent e) { filterTable(); }
            @Override public void changedUpdate(DocumentEvent e) { filterTable(); }
        });

        JButton reloadBtn = Buttons.secondary("重新读取系统 Hosts", WorkbenchIcons.refresh());
        JButton restoreBakBtn = Buttons.secondary(I18n.get("system.kit.hosts.restoreBak"));
        JButton flushDnsBtn = Buttons.secondary("刷新 DNS 缓存");
        reloadBtn.addActionListener(e -> loadHostsFileAsync());
        restoreBakBtn.addActionListener(e -> restoreBackupAsync());
        flushDnsBtn.addActionListener(e -> flushDnsCache(flushDnsBtn));

        FormGrid topForm = new FormGrid();
        topForm.row("系统 Hosts 文件路径: ", pathDisplay);
        JPanel filterRow = Layouts.box(Tokens.SPACE_SM, 0);
        filterRow.add(searchField, BorderLayout.CENTER);
        filterRow.add(Layouts.wrapRow(reloadBtn, restoreBakBtn, flushDnsBtn), BorderLayout.EAST);
        topForm.row("检索过滤:", filterRow);

        Card topCard = Card.collapsible("Hosts");
        topCard.setContent(topForm);

        // --- 中央：规则表格 / 源码文本双视图 ---
        String[] columnNames = {"启用", "IP 地址", I18n.get("tool.hosts.column.hosts"), "注释 / 说明", "id"};
        tableModel = new DefaultTableModel(columnNames, 0) {
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                if (columnIndex == 0) return Boolean.class;
                return columnIndex == ID_COLUMN ? Integer.class : String.class;
            }
        };
        tableModel.addTableModelListener(e -> {
            if (!syncingRaw) {
                refreshConflictBadge();
            }
        });

        hostsTable = new JTable(tableModel);
        Tables.style(hostsTable);
        hostsTable.setFont(Tokens.fontMono());
        hostsTable.getColumnModel().getColumn(0).setMaxWidth(60);
        hostsTable.removeColumn(hostsTable.getColumnModel().getColumn(ID_COLUMN));
        rowSorter = new TableRowSorter<>(tableModel);
        hostsTable.setRowSorter(rowSorter);

        JButton addRowBtn = Buttons.secondary("添加规则");
        addRowBtn.addActionListener(e -> tableModel.addRow(new Object[]{true, "127.0.0.1", "dev.example.com", "本地开发", null}));
        JButton delRowBtn = Buttons.danger("删除选中规则");
        delRowBtn.addActionListener(e -> {
            int row = hostsTable.getSelectedRow();
            if (row >= 0) tableModel.removeRow(hostsTable.convertRowIndexToModel(row));
        });
        JButton enableAllBtn = Buttons.secondary("全部启用");
        enableAllBtn.addActionListener(e -> setVisibleRowsState(true));
        JButton disableAllBtn = Buttons.secondary("全部禁用");
        disableAllBtn.addActionListener(e -> setVisibleRowsState(false));
        JButton presetLocalBtn = Buttons.snug("127.0.0.1 localhost");
        presetLocalBtn.addActionListener(e -> tableModel.addRow(new Object[]{true, "127.0.0.1", "localhost", "Loopback", null}));
        JButton presetBlockBtn = Buttons.snug("0.0.0.0 ad.example.com");
        presetBlockBtn.addActionListener(e -> tableModel.addRow(new Object[]{true, "0.0.0.0", "ad.example.com", "Block", null}));

        JPanel tableView = Layouts.box(0, Tokens.SPACE_SM);
        tableView.add(Fields.scrollBoxed(hostsTable), BorderLayout.CENTER);
        tableView.add(Layouts.wrapRow(addRowBtn, delRowBtn, enableAllBtn, disableAllBtn, presetLocalBtn, presetBlockBtn), BorderLayout.SOUTH);

        rawArea = Fields.area(16, 60);
        rawArea.setLineWrap(false);
        JComponent rawEditor = CodeEditor.wrap(rawArea, true);

        viewTabs = new JTabbedPane();
        viewTabs.addTab(I18n.get("system.kit.hosts.tableView"), tableView);
        viewTabs.addTab(I18n.get("system.kit.hosts.rawView"), rawEditor);
        viewTabs.addChangeListener(e -> onTabChanged());

        conflictBadge = Badges.neutral(I18n.get("system.kit.hosts.noConflict"));
        JButton saveBtn = Buttons.primary("保存修改至系统 Hosts");
        saveBtn.addActionListener(e -> saveHostsFileAsync());

        Card centerCard = Card.flush(I18n.get("tool.hosts.column.hosts"));
        centerCard.addHeaderStatus(conflictBadge);
        centerCard.addHeaderAction(saveBtn);
        centerCard.setContent(viewTabs);

        JPanel root = Layouts.page();
        root.add(topCard, BorderLayout.NORTH);
        root.add(centerCard, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        loadHostsFileAsync();
        return root;
    }

    private void onTabChanged() {
        if (viewTabs.getSelectedIndex() == 1) {
            if (loadedDocument != null) {
                rawArea.setText(renderTableContent());
                rawArea.setCaretPosition(0);
            }
        } else {
            String raw = rawArea.getText();
            if (loadedDocument != null && raw != null && !raw.isEmpty()) {
                applyParsedDocument(HostsFile.parse(raw), raw.length() + " chars");
            }
        }
    }

    private void detectSystemHostsFile() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            hostsFile = new File("C:\\Windows\\System32\\drivers\\etc\\hosts");
        } else {
            hostsFile = new File("/etc/hosts");
        }
    }

    private void loadHostsFileAsync() {
        if (hostsFile == null || !hostsFile.exists()) {
            statusStrip.warn("未找到系统 hosts 文件");
            return;
        }
        statusStrip.info(I18n.get("devtools.working"));
        Path path = hostsFile.toPath();
        SwingWorker<LoadResult, Void> worker = new SwingWorker<>() {
            @Override
            protected LoadResult doInBackground() throws Exception {
                byte[] raw = Files.readAllBytes(path);
                Charset cs = detectCharset(raw);
                String text = new String(raw, cs);
                return new LoadResult(HostsFile.parse(text), cs, text);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    LoadResult res = get();
                    loadedCharset = res.charset;
                    loadedDocument = res.doc;
                    rawArea.setText(res.text);
                    rawArea.setCaretPosition(0);
                    applyParsedDocument(res.doc, null);
                    statusStrip.success("成功载入 " + tableModel.getRowCount() + " 条解析规则");
                } catch (Exception e) {
                    statusStrip.error("读取失败: " + Errors.describeRoot(e));
                }
            }
        };
        ioWorker = worker;
        worker.execute();
    }

    private void restoreBackupAsync() {
        if (hostsFile == null) return;
        Path backup = hostsFile.toPath().resolveSibling(hostsFile.getName() + ".javatoolbox.bak");
        if (!Files.exists(backup)) {
            statusStrip.warn(I18n.get("system.kit.hosts.noBackup"));
            return;
        }
        SwingWorker<LoadResult, Void> worker = new SwingWorker<>() {
            @Override
            protected LoadResult doInBackground() throws Exception {
                byte[] raw = Files.readAllBytes(backup);
                Charset cs = detectCharset(raw);
                String text = new String(raw, cs);
                return new LoadResult(HostsFile.parse(text), cs, text);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    LoadResult res = get();
                    loadedCharset = res.charset;
                    loadedDocument = res.doc;
                    rawArea.setText(res.text);
                    applyParsedDocument(res.doc, null);
                    statusStrip.info(I18n.get("system.kit.hosts.restored"));
                } catch (Exception e) {
                    statusStrip.error(Errors.describeRoot(e));
                }
            }
        };
        ioWorker = worker;
        worker.execute();
    }

    private void applyParsedDocument(HostsFile doc, String ignored) {
        syncingRaw = true;
        try {
            hostsTable.setRowSorter(null);
            tableModel.setRowCount(0);
            for (HostsFile.Entry entry : doc.entries()) {
                tableModel.addRow(new Object[]{entry.enabled(), entry.ip(), entry.hostsText(), entry.comment(), entry.id()});
            }
            hostsTable.setRowSorter(rowSorter);
            filterTable();
        } finally {
            syncingRaw = false;
        }
        refreshConflictBadge();
    }

    private String renderTableContent() {
        if (hostsTable.isEditing() && hostsTable.getCellEditor() != null) {
            hostsTable.getCellEditor().stopCellEditing();
        }
        List<HostsFile.Entry> edited = new ArrayList<>();
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            edited.add(HostsFile.entry(
                    (Integer) tableModel.getValueAt(i, ID_COLUMN),
                    Boolean.TRUE.equals(tableModel.getValueAt(i, 0)),
                    String.valueOf(tableModel.getValueAt(i, 1)),
                    String.valueOf(tableModel.getValueAt(i, 2)),
                    String.valueOf(tableModel.getValueAt(i, 3))));
        }
        return loadedDocument.render(edited);
    }

    private void saveHostsFileAsync() {
        if (hostsFile == null) return;
        if (loadedDocument == null) {
            statusStrip.error(I18n.get("tool.hosts.notLoaded"));
            return;
        }
        final String content = viewTabs.getSelectedIndex() == 1 ? rawArea.getText() : renderTableContent();
        final Path target = hostsFile.toPath();
        final Path backup = target.resolveSibling(target.getFileName() + ".javatoolbox.bak");
        final Charset cs = loadedCharset;

        statusStrip.info(I18n.get("devtools.working"));
        SwingWorker<HostsFile, Void> worker = new SwingWorker<>() {
            @Override
            protected HostsFile doInBackground() throws Exception {
                Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
                Files.write(target, content.getBytes(cs));
                return HostsFile.parse(content);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    loadedDocument = get();
                    rawArea.setText(content);
                    applyParsedDocument(loadedDocument, null);
                    statusStrip.success(I18n.get("tool.hosts.saved.status", String.valueOf(backup.getFileName())));
                } catch (Exception e) {
                    statusStrip.error("保存失败 (无写入权限)");
                    UIUtils.copyToClipboard(content);
                    UIUtils.warn(getView(), I18n.get("tool.hosts.writeFailed", Errors.describeRoot(e), hostsFile.getAbsolutePath()), "权限受限提示");
                }
            }
        };
        ioWorker = worker;
        worker.execute();
    }

    private void refreshConflictBadge() {
        Map<String, Set<String>> domainIps = new HashMap<>();
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            if (!Boolean.TRUE.equals(tableModel.getValueAt(i, 0))) continue;
            String ip = String.valueOf(tableModel.getValueAt(i, 1)).trim();
            String hostsStr = String.valueOf(tableModel.getValueAt(i, 2)).trim();
            if (ip.isEmpty() || hostsStr.isEmpty()) continue;
            for (String domain : hostsStr.split("\\s+")) {
                String d = domain.toLowerCase(Locale.ROOT);
                domainIps.computeIfAbsent(d, k -> new HashSet<>()).add(ip);
            }
        }
        int conflicts = 0;
        for (Set<String> ips : domainIps.values()) {
            if (ips.size() > 1) conflicts++;
        }
        if (conflicts > 0) {
            conflictBadge.setBadge(I18n.get("system.kit.hosts.conflictCount", conflicts), Badges.Tone.WARNING);
        } else {
            conflictBadge.setBadge(I18n.get("system.kit.hosts.noConflict"), Badges.Tone.SUCCESS);
        }
    }

    private static Charset detectCharset(byte[] raw) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw));
            return StandardCharsets.UTF_8;
        } catch (CharacterCodingException notUtf8) {
            String nativeName = System.getProperty("native.encoding");
            try {
                return nativeName == null ? Charset.defaultCharset() : Charset.forName(nativeName);
            } catch (RuntimeException unsupported) {
                return Charset.defaultCharset();
            }
        }
    }

    private void flushDnsCache(JButton flushDnsBtn) {
        String[] command = flushDnsCommand();
        if (command == null) {
            statusStrip.error("当前操作系统暂不支持自动刷新 DNS 缓存。");
            return;
        }
        flushDnsBtn.setEnabled(false);
        statusStrip.info("正在刷新 DNS 缓存...");

        SwingWorker<Integer, Void> worker = new SwingWorker<>() {
            @Override
            protected Integer doInBackground() throws Exception {
                ProcessBuilder builder = new ProcessBuilder(command);
                builder.redirectErrorStream(true);
                Process process = builder.start();
                dnsProcess = process;
                try (java.io.InputStream output = process.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    while (output.read(buffer) != -1 && !isCancelled()) {
                        // 清空管道缓冲避免子进程阻塞
                    }
                }
                if (!process.waitFor(15, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return null;
                }
                return process.exitValue();
            }

            @Override
            protected void done() {
                flushDnsBtn.setEnabled(true);
                dnsProcess = null;
                if (isCancelled()) return;
                try {
                    Integer exit = get();
                    if (exit == null) {
                        statusStrip.warn("刷新 DNS 超时");
                    } else if (exit == 0) {
                        statusStrip.success("DNS 缓存已刷新");
                    } else {
                        statusStrip.info("DNS 刷新命令已执行 (退出代码: " + exit + ")");
                    }
                } catch (Exception ex) {
                    statusStrip.error("刷新 DNS 失败: " + Errors.describeRoot(ex));
                }
            }
        };
        dnsWorker = worker;
        worker.execute();
    }

    private static String[] flushDnsCommand() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.contains("win")) return new String[]{"ipconfig", "/flushdns"};
        if (os.contains("mac")) return new String[]{"sudo", "killall", "-HUP", "mDNSResponder"};
        if (os.contains("nix") || os.contains("nux")) return new String[]{"systemd-resolve", "--flush-caches"};
        return null;
    }

    private void filterTable() {
        String query = searchField.getText().trim();
        rowSorter.setRowFilter(query.isEmpty() ? null
                : RowFilter.regexFilter("(?i)" + java.util.regex.Pattern.quote(query), 1, 2, 3));
    }

    /** 仅对当前搜索过滤后可见的行批量启用或禁用，避免过滤状态下误改隐藏规则（如 localhost）。 */
    private void setVisibleRowsState(boolean enabled) {
        int visibleCount = hostsTable.getRowCount();
        for (int v = 0; v < visibleCount; v++) {
            int modelRow = hostsTable.convertRowIndexToModel(v);
            tableModel.setValueAt(enabled, modelRow, 0);
        }
        refreshConflictBadge();
    }

    @Override
    public void closeResources() {
        if (ioWorker != null) ioWorker.cancel(true);
        if (dnsWorker != null) dnsWorker.cancel(true);
        Process p = dnsProcess;
        if (p != null && p.isAlive()) p.destroyForcibly();
    }

    private record LoadResult(HostsFile doc, Charset charset, String text) {}
}
