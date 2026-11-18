package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.feature.security.domain.BatchDigestService;
import com.aqishi.toolbox.feature.security.domain.CertUtils;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.List;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 文件批量摘要与签名校验面板。
 */
public class BatchDigestPanel extends ToolPanel implements ManagedResourceOwner {

    private static final int MAX_DIGEST_WORKERS = 4;

    private final BatchDigestService service;

    // 文件列表与结果
    private final List<File> selectedFiles = new ArrayList<>();
    private final List<BatchDigestService.DigestResult> results = new ArrayList<>();

    // 控件
    private JCheckBox md5Check, sha1Check, sha256Check, sha512Check, sm3Check;
    private JProgressBar progressBar;
    private JLabel progressLabel;
    private JButton addFilesBtn, addDirBtn, clearBtn, startBtn, stopBtn;
    private final AtomicReference<SwingWorker<?, ?>> batchWorker = new AtomicReference<>();
    private final AtomicReference<ExecutorService> batchExecutor = new AtomicReference<>();
    private final AtomicReference<AtomicBoolean> batchCancellation = new AtomicReference<>();

    // 结果表格
    private DefaultTableModel tableModel;
    private JTable resultTable;
    private StatusStrip statusStrip;

    // 清单与签名
    private JTextArea checksumArea;
    private JComboBox<String> checksumAlgCombo;
    private JTextArea signKeyArea;
    private JTextField signatureField;

    public BatchDigestPanel() {
        this(ToolCatalog.FILE_BATCH_DIGEST, new BatchDigestService());
    }

    public BatchDigestPanel(BatchDigestService service) {
        this(ToolCatalog.FILE_BATCH_DIGEST, service);
    }

    public BatchDigestPanel(ToolDescriptor descriptor, BatchDigestService service) {
        super(Objects.requireNonNull(descriptor, "descriptor"));
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();

        // ================= 1. 顶部控制栏 =================
        Card controlCard = Card.titled(I18n.get("tool.batchdigest.control.title", "批量摘要任务配置"));

        addFilesBtn = Buttons.primary(I18n.get("tool.batchdigest.btn.addFiles", "添加文件..."));
        addDirBtn = Buttons.secondary(I18n.get("tool.batchdigest.btn.addDir", "添加文件夹..."));
        clearBtn = Buttons.ghost(I18n.get("tool.batchdigest.btn.clear", "清空列表"));

        addFilesBtn.addActionListener(e -> chooseFiles());
        addDirBtn.addActionListener(e -> chooseDirectory());
        clearBtn.addActionListener(e -> clearFiles());

        JPanel fileActions = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_SM, 0));
        fileActions.setOpaque(false);
        fileActions.add(addFilesBtn);
        fileActions.add(addDirBtn);
        fileActions.add(clearBtn);

        // 算法复选框
        md5Check = Fields.check("MD5", true);
        sha1Check = Fields.check("SHA-1", false);
        sha256Check = Fields.check("SHA-256", true);
        sha512Check = Fields.check("SHA-512", false);
        sm3Check = Fields.check("SM3 (国密)", true);

        JPanel algBar = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_MD, 0));
        algBar.setOpaque(false);
        algBar.add(md5Check);
        algBar.add(sha1Check);
        algBar.add(sha256Check);
        algBar.add(sha512Check);
        algBar.add(sm3Check);

        // 执行与进度控制
        startBtn = Buttons.primary(I18n.get("tool.batchdigest.btn.start", "开始计算"));
        stopBtn = Buttons.danger(I18n.get("tool.batchdigest.btn.stop", "停止"));
        stopBtn.setEnabled(false);

        startBtn.addActionListener(e -> startBatchCalculation());
        stopBtn.addActionListener(e -> cancelBatch());

        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressLabel = Fields.caption("待添加文件");

        JPanel execBar = new JPanel(new BorderLayout(Tokens.SPACE_MD, 0));
        execBar.setOpaque(false);
        JPanel execBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_SM, 0));
        execBtns.setOpaque(false);
        execBtns.add(startBtn);
        execBtns.add(stopBtn);
        execBar.add(execBtns, BorderLayout.WEST);
        execBar.add(progressBar, BorderLayout.CENTER);
        execBar.add(progressLabel, BorderLayout.EAST);

        FormGrid configGrid = new FormGrid();
        configGrid.row(I18n.get("tool.batchdigest.label.files", "待测文件"), fileActions);
        configGrid.row(I18n.get("tool.batchdigest.label.algorithms", "计算算法"), algBar);
        configGrid.row(I18n.get("tool.batchdigest.label.action", "任务执行"), execBar);
        controlCard.setContent(configGrid);

        // ================= 2. 中部表格卡片 =================
        Card tableCard = Card.flush(I18n.get("tool.batchdigest.table.title", "摘要计算结果清单"),
                I18n.get("security.batch.dropTip"));

        String[] columnNames = {"比对状态", "文件名", "文件大小", "SHA-256", "SHA-1", "SHA-512", "MD5", "SM3", "耗时"};
        tableModel = new DefaultTableModel(columnNames, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        resultTable = new JTable(tableModel);
        Tables.style(resultTable);
        resultTable.getColumnModel().getColumn(0).setPreferredWidth(80);
        resultTable.getColumnModel().getColumn(1).setPreferredWidth(180);
        resultTable.getColumnModel().getColumn(2).setPreferredWidth(90);
        resultTable.getColumnModel().getColumn(3).setPreferredWidth(240);
        resultTable.getColumnModel().getColumn(4).setPreferredWidth(180);
        resultTable.getColumnModel().getColumn(5).setPreferredWidth(240);
        resultTable.getColumnModel().getColumn(6).setPreferredWidth(200);
        resultTable.getColumnModel().getColumn(7).setPreferredWidth(240);
        resultTable.getColumnModel().getColumn(8).setPreferredWidth(70);

        // 状态列高亮着色（自适应主题语义色）
        resultTable.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                setHorizontalAlignment(CENTER);
                String val = String.valueOf(value);
                if ("PASS".equalsIgnoreCase(val)) {
                    setForeground(Tokens.success());
                    setFont(Tokens.fontBodyStrong());
                } else if ("FAIL".equalsIgnoreCase(val)) {
                    setForeground(Tokens.danger());
                    setFont(Tokens.fontBodyStrong());
                } else {
                    setForeground(Tokens.mutedForeground());
                    setFont(Tokens.fontBody());
                }
                return c;
            }
        });

        JScrollPane tableScroll = Fields.scroll(resultTable);
        DropZones.installFileDrop(tableScroll, this::handleDroppedPaths);
        DropZones.installFileDrop(resultTable, this::handleDroppedPaths);
        tableCard.setContent(tableScroll);
        syncColumnVisibility();
        md5Check.addActionListener(e -> syncColumnVisibility());
        sha1Check.addActionListener(e -> syncColumnVisibility());
        sha256Check.addActionListener(e -> syncColumnVisibility());
        sha512Check.addActionListener(e -> syncColumnVisibility());
        sm3Check.addActionListener(e -> syncColumnVisibility());

        // ================= 3. 底部选项卡：清单比对与数字签名 =================
        JTabbedPane bottomTabs = new JTabbedPane();

        // ----- Tab 1: 校验清单比对与导出 -----
        JPanel checksumPanel = new JPanel(new BorderLayout(0, Tokens.SPACE_SM));
        checksumPanel.setOpaque(false);
        checksumPanel.setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM));

        checksumArea = Fields.area(5, 30);
        checksumArea.putClientProperty("JTextField.placeholderText", "粘贴 sha256sum 或 md5sum 文本清单，例如：\n2c7a... *app.jar\n5d41...  config.yaml");

        checksumAlgCombo = Fields.combo(new String[]{"SHA-256", "MD5", "SM3", "SHA-1"}, 120);
        JButton matchBtn = Buttons.primary("执行清单比对");
        JButton exportBtn = Buttons.secondary("导出为清单文本");
        JButton loadChecksumFileBtn = Buttons.ghost("从文件加载清单...");

        matchBtn.addActionListener(e -> runChecksumMatch());
        exportBtn.addActionListener(e -> exportChecksumList());
        loadChecksumFileBtn.addActionListener(e -> loadChecksumFile());

        JPanel checkActions = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_SM, 0));
        checkActions.setOpaque(false);
        checkActions.add(new JLabel("目标算法:"));
        checkActions.add(checksumAlgCombo);
        checkActions.add(matchBtn);
        checkActions.add(exportBtn);
        checkActions.add(loadChecksumFileBtn);

        checksumPanel.add(checkActions, BorderLayout.NORTH);
        checksumPanel.add(Fields.scroll(checksumArea), BorderLayout.CENTER);
        bottomTabs.addTab(I18n.get("tool.batchdigest.tab.checksum", "哈希清单校验 (Check)"), checksumPanel);

        // ----- Tab 2: 数字签名与验签 -----
        JPanel signPanel = new JPanel(new BorderLayout(0, Tokens.SPACE_SM));
        signPanel.setOpaque(false);
        signPanel.setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM));

        signKeyArea = Fields.area(4, 30);
        signKeyArea.putClientProperty("JTextField.placeholderText", "输入 RSA / SM2 私钥 PEM（用于签名）或公钥 PEM（用于验签）");

        signatureField = Fields.mono("");
        signatureField.putClientProperty("JTextField.placeholderText", "十六进制或 Base64 签名串");

        JComboBox<String> signAlgCombo = Fields.combo(
                new String[]{"SHA256withRSA", "SHA1withRSA", "SHA512withRSA", "SM3withSM2"}, 160);
        JButton doSignBtn = Buttons.primary("为选中文件签名");
        JButton doVerifyBtn = Buttons.secondary("验证选中文件签名");

        doSignBtn.addActionListener(e -> runSignFile((String) signAlgCombo.getSelectedItem()));
        doVerifyBtn.addActionListener(e -> runVerifyFile((String) signAlgCombo.getSelectedItem()));

        FormGrid signGrid = new FormGrid();
        signGrid.row("签名算法", signAlgCombo);
        signGrid.row("密钥 (PEM)", Fields.scroll(signKeyArea));
        signGrid.row("签名结果/凭据", signatureField);

        JPanel signActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, Tokens.SPACE_SM, 0));
        signActions.setOpaque(false);
        signActions.add(doSignBtn);
        signActions.add(doVerifyBtn);

        signPanel.add(signGrid, BorderLayout.CENTER);
        signPanel.add(signActions, BorderLayout.SOUTH);
        bottomTabs.addTab(I18n.get("tool.batchdigest.tab.sign", "数字签名与验签 (Signature)"), signPanel);

        statusStrip = new StatusStrip();
        JPanel mainArea = Layouts.box(0, Tokens.SPACE_SM);
        mainArea.add(controlCard, BorderLayout.NORTH);
        mainArea.add(tableCard, BorderLayout.CENTER);
        mainArea.add(bottomTabs, BorderLayout.SOUTH);

        root.add(mainArea, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    private void chooseFiles() {
        JFileChooser chooser = new JFileChooser();
        chooser.setMultiSelectionEnabled(true);
        chooser.setDialogTitle("选择待计算摘要的文件");
        if (chooser.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            File[] files = chooser.getSelectedFiles();
            Set<File> existing = new HashSet<>(selectedFiles);
            for (File f : files) {
                if (f.isFile() && existing.add(f)) {
                    selectedFiles.add(f);
                }
            }
            refreshTablePlaceholder();
        }
    }

    private void chooseDirectory() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择要批量扫描的文件夹");
        if (chooser.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            File dir = chooser.getSelectedFile();
            Set<File> existing = new HashSet<>(selectedFiles);
            addDirBtn.setEnabled(false);
            new SwingWorker<List<File>, Void>() {
                @Override
                protected List<File> doInBackground() {
                    List<File> scanned = service.scanFiles(dir, true);
                    List<File> added = new ArrayList<>();
                    for (File f : scanned) {
                        if (existing.add(f)) {
                            added.add(f);
                        }
                    }
                    return added;
                }

                @Override
                protected void done() {
                    addDirBtn.setEnabled(true);
                    try {
                        selectedFiles.addAll(get());
                        refreshTablePlaceholder();
                    } catch (Exception ignored) {
                    }
                }
            }.execute();
        }
    }

    private void clearFiles() {
        cancelBatch();
        selectedFiles.clear();
        results.clear();
        tableModel.setRowCount(0);
        progressBar.setValue(0);
        progressLabel.setText("已清空");
    }

    private void refreshTablePlaceholder() {
        tableModel.setRowCount(0);
        String pending = "-";
        for (File f : selectedFiles) {
            tableModel.addRow(new Object[]{
                    "-", f.getName(), formatSize(f.length()),
                    sha256Check.isSelected() ? pending : "-",
                    sha1Check.isSelected() ? pending : "-",
                    sha512Check.isSelected() ? pending : "-",
                    md5Check.isSelected() ? pending : "-",
                    sm3Check.isSelected() ? pending : "-",
                    "-"
            });
        }
        progressLabel.setText("共 " + selectedFiles.size() + " 个文件就绪");
    }

    private void syncColumnVisibility() {
        setDigestColumnVisible(3, sha256Check.isSelected(), 240);
        setDigestColumnVisible(4, sha1Check.isSelected(), 190);
        setDigestColumnVisible(5, sha512Check.isSelected(), 240);
        setDigestColumnVisible(6, md5Check.isSelected(), 200);
        setDigestColumnVisible(7, sm3Check.isSelected(), 240);
    }

    private void setDigestColumnVisible(int colIndex, boolean visible, int preferredWidth) {
        var col = resultTable.getColumnModel().getColumn(colIndex);
        if (visible) {
            col.setMinWidth(60);
            col.setMaxWidth(Integer.MAX_VALUE);
            col.setPreferredWidth(preferredWidth);
        } else {
            col.setMinWidth(0);
            col.setMaxWidth(0);
            col.setPreferredWidth(0);
        }
    }

    private void handleDroppedPaths(List<java.nio.file.Path> paths) {
        Set<File> existing = new HashSet<>(selectedFiles);
        boolean hasDir = false;
        for (java.nio.file.Path path : paths) {
            File f = path.toFile();
            if (f.isFile() && existing.add(f)) {
                selectedFiles.add(f);
            } else if (f.isDirectory()) {
                hasDir = true;
            }
        }
        refreshTablePlaceholder();
        if (hasDir) {
            List<File> dirs = paths.stream().map(java.nio.file.Path::toFile).filter(File::isDirectory).toList();
            new SwingWorker<List<File>, Void>() {
                @Override
                protected List<File> doInBackground() {
                    List<File> added = new ArrayList<>();
                    for (File dir : dirs) {
                        for (File f : service.scanFiles(dir, true)) {
                            if (existing.add(f)) {
                                added.add(f);
                            }
                        }
                    }
                    return added;
                }

                @Override
                protected void done() {
                    try {
                        selectedFiles.addAll(get());
                        refreshTablePlaceholder();
                    } catch (Exception ignored) {
                    }
                }
            }.execute();
        }
    }

    private void startBatchCalculation() {
        if (selectedFiles.isEmpty()) {
            UIUtils.info(getView(), "请先添加文件或目录！");
            return;
        }

        List<String> selectedAlgs = new ArrayList<>();
        if (md5Check.isSelected()) selectedAlgs.add("MD5");
        if (sha1Check.isSelected()) selectedAlgs.add("SHA-1");
        if (sha256Check.isSelected()) selectedAlgs.add("SHA-256");
        if (sha512Check.isSelected()) selectedAlgs.add("SHA-512");
        if (sm3Check.isSelected()) selectedAlgs.add("SM3");

        if (selectedAlgs.isEmpty()) {
            UIUtils.info(getView(), "请至少勾选一种哈希算法！");
            return;
        }

        List<File> files = List.copyOf(selectedFiles);
        List<String> algorithms = List.copyOf(selectedAlgs);
        cancelBatch(false);
        startBtn.setEnabled(false);
        stopBtn.setEnabled(true);
        setConfigurationEnabled(false);
        results.clear();
        progressBar.setValue(0);
        progressBar.setMaximum(files.size());

        AtomicBoolean cancellation = new AtomicBoolean(false);
        int workerCount = Math.min(MAX_DIGEST_WORKERS, files.size());
        ExecutorService executor = DaemonThreads.fixed("batch-digest", workerCount);
        batchCancellation.set(cancellation);
        batchExecutor.set(executor);
        CompletionService<IndexedDigestResult> completion = new ExecutorCompletionService<>(executor);
        List<Future<IndexedDigestResult>> futures = new ArrayList<>(files.size());
        BatchDigestService.DigestResult[] orderedResults =
                new BatchDigestService.DigestResult[files.size()];

        SwingWorker<Void, IndexedDigestResult> worker = new SwingWorker<Void, IndexedDigestResult>() {
            @Override
            protected Void doInBackground() {
                int count = 0;
                int nextIndex = 0;
                try {
                    while (nextIndex < workerCount) {
                        int fileIndex = nextIndex++;
                        File file = files.get(fileIndex);
                        futures.add(completion.submit(() -> new IndexedDigestResult(fileIndex,
                                service.computeFileDigest(file, algorithms))));
                    }
                    while (count < files.size() && !cancellation.get() && !isCancelled()) {
                        IndexedDigestResult result = completion.take().get();
                        publish(result);
                        count++;
                        setProgress((int) ((count / (double) files.size()) * 100));
                        if (nextIndex < files.size()) {
                            int fileIndex = nextIndex++;
                            File file = files.get(fileIndex);
                            futures.add(completion.submit(() -> new IndexedDigestResult(fileIndex,
                                    service.computeFileDigest(file, algorithms))));
                        }
                    }
                } catch (InterruptedException interrupted) {
                    cancellation.set(true);
                    Thread.currentThread().interrupt();
                } catch (ExecutionException failedTask) {
                    cancellation.set(true);
                } finally {
                    if (cancellation.get() || isCancelled()) {
                        for (Future<IndexedDigestResult> future : futures) {
                            future.cancel(true);
                        }
                    }
                    executor.shutdownNow();
                }
                return null;
            }

            @Override
            protected void process(List<IndexedDigestResult> chunks) {
                if (batchWorker.get() != this) {
                    return;
                }
                for (IndexedDigestResult indexed : chunks) {
                    BatchDigestService.DigestResult r = indexed.result();
                    orderedResults[indexed.index()] = r;
                    results.add(r);
                    updateRow(indexed.index(), r);
                    progressBar.setValue(results.size());
                    progressLabel.setText(String.format("进度: %d / %d", results.size(), files.size()));
                }
            }

            @Override
            protected void done() {
                if (!batchWorker.compareAndSet(this, null)) {
                    return;
                }
                batchCancellation.compareAndSet(cancellation, null);
                batchExecutor.compareAndSet(executor, null);
                executor.shutdownNow();
                results.clear();
                for (BatchDigestService.DigestResult result : orderedResults) {
                    if (result != null) {
                        results.add(result);
                    }
                }
                startBtn.setEnabled(true);
                stopBtn.setEnabled(false);
                setConfigurationEnabled(true);
                progressLabel.setText(cancellation.get() || isCancelled() ? "已中断" : "计算完成！");
            }
        };
        batchWorker.set(worker);
        worker.execute();
    }

    private void cancelBatch() {
        cancelBatch(true);
    }

    private void cancelBatch(boolean showCancelled) {
        boolean onEdt = SwingUtilities.isEventDispatchThread();
        AtomicBoolean cancellation = batchCancellation.getAndSet(null);
        boolean wasRunning = cancellation != null;
        if (cancellation != null) {
            cancellation.set(true);
        }
        SwingWorker<?, ?> worker = batchWorker.getAndSet(null);
        if (worker != null && !worker.isDone()) {
            wasRunning = true;
            worker.cancel(true);
        }
        ExecutorService executor = batchExecutor.getAndSet(null);
        DaemonThreads.shutdownQuietly(executor);
        if (onEdt) {
            if (startBtn != null) {
                startBtn.setEnabled(true);
            }
            if (stopBtn != null) {
                stopBtn.setEnabled(false);
            }
            setConfigurationEnabled(true);
            if (wasRunning && showCancelled && progressLabel != null) {
                progressLabel.setText("已中断");
            }
        }
    }

    private void setConfigurationEnabled(boolean enabled) {
        if (addFilesBtn != null) {
            addFilesBtn.setEnabled(enabled);
        }
        if (addDirBtn != null) {
            addDirBtn.setEnabled(enabled);
        }
        for (JCheckBox algorithm : new JCheckBox[]{md5Check, sha1Check, sha256Check, sha512Check, sm3Check}) {
            if (algorithm != null) {
                algorithm.setEnabled(enabled);
            }
        }
    }

    private void updateRow(BatchDigestService.DigestResult r) {
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            if (tableModel.getValueAt(i, 1).equals(r.getFileName())) {
                updateRow(i, r);
                break;
            }
        }
    }

    private void updateRow(int row, BatchDigestService.DigestResult r) {
        if (row < 0 || row >= tableModel.getRowCount()) {
            return;
        }
        tableModel.setValueAt(r.getMatchStatus(), row, 0);
        tableModel.setValueAt(formatSize(r.getFileSize()), row, 2);
        tableModel.setValueAt(r.getHashes().getOrDefault("SHA-256", "-"), row, 3);
        tableModel.setValueAt(r.getHashes().getOrDefault("SHA-1", "-"), row, 4);
        tableModel.setValueAt(r.getHashes().getOrDefault("SHA-512", "-"), row, 5);
        tableModel.setValueAt(r.getHashes().getOrDefault("MD5", "-"), row, 6);
        tableModel.setValueAt(r.getHashes().getOrDefault("SM3", "-"), row, 7);
        tableModel.setValueAt(r.getDurationMillis() + " ms", row, 8);
    }

    private void runChecksumMatch() {
        if (results.isEmpty()) {
            UIUtils.info(getView(), "请先执行批量摘要计算！");
            return;
        }
        String content = checksumArea.getText();
        Map<String, String> map = service.parseChecksumFile(content);
        if (map.isEmpty()) {
            UIUtils.info(getView(), "未能识别到有效清单格式（格式样例: <hash>  <filename>）！");
            return;
        }
        String targetAlg = (String) checksumAlgCombo.getSelectedItem();
        service.matchChecksums(results, map, targetAlg);
        for (BatchDigestService.DigestResult r : results) {
            updateRow(r);
        }
        UIUtils.info(getView(), "清单比对完成！已更新表格「比对状态」列。");
    }

    private void exportChecksumList() {
        if (results.isEmpty()) {
            UIUtils.info(getView(), "暂无计算结果可供导出！");
            return;
        }
        String targetAlg = (String) checksumAlgCombo.getSelectedItem();
        String exported = service.exportChecksums(results, targetAlg);
        checksumArea.setText(exported);
        UIUtils.info(getView(), "已生成 " + targetAlg + " 校验清单！");
    }

    private void loadChecksumFile() {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            try {
                byte[] bytes = Files.readAllBytes(chooser.getSelectedFile().toPath());
                checksumArea.setText(new String(bytes, StandardCharsets.UTF_8));
                runChecksumMatch();
            } catch (Exception ex) {
                UIUtils.error(getView(), "加载失败: " + ex.getMessage());
            }
        }
    }

    private void runSignFile(String alg) {
        int row = resultTable.getSelectedRow();
        if (row < 0 || row >= selectedFiles.size()) {
            UIUtils.info(getView(), "请先在表格中选中需要签名的文件！");
            return;
        }
        File targetFile = selectedFiles.get(row);
        String keyPem = signKeyArea.getText().trim();
        if (keyPem.isEmpty()) {
            UIUtils.info(getView(), "请在密钥文本框中输入私钥 PEM！");
            return;
        }
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                PrivateKey pk = CertUtils.parsePrivateKeyFromPem(keyPem);
                byte[] sig = service.signFile(targetFile, pk, alg);
                return Base64.getEncoder().encodeToString(sig);
            }

            @Override
            protected void done() {
                try {
                    String b64 = get();
                    signatureField.setText(b64);
                    UIUtils.info(getView(), "签名成功！已生成 Base64 签名串。");
                } catch (Exception ex) {
                    Throwable cause = ex instanceof ExecutionException && ex.getCause() != null ? ex.getCause() : ex;
                    UIUtils.error(getView(), "签名失败: " + cause.getMessage());
                }
            }
        }.execute();
    }

    private void runVerifyFile(String alg) {
        int row = resultTable.getSelectedRow();
        if (row < 0 || row >= selectedFiles.size()) {
            UIUtils.info(getView(), "请先在表格中选中需要验签的文件！");
            return;
        }
        File targetFile = selectedFiles.get(row);
        String keyPem = signKeyArea.getText().trim();
        String sigStr = signatureField.getText().trim();
        if (keyPem.isEmpty() || sigStr.isEmpty()) {
            UIUtils.info(getView(), "请输入公钥（或证书）PEM 和签名串！");
            return;
        }
        new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() throws Exception {
                PublicKey pk;
                if (keyPem.contains("CERTIFICATE")) {
                    pk = CertUtils.parseCertFromPem(keyPem).getPublicKey();
                } else {
                    pk = parsePublicKeyFromPem(keyPem, alg);
                }
                byte[] sigBytes = Base64.getDecoder().decode(sigStr);
                return service.verifyFileSignature(targetFile, pk, sigBytes, alg);
            }

            @Override
            protected void done() {
                try {
                    boolean pass = get();
                    if (pass) {
                        UIUtils.info(getView(), "验签结果：PASS（签名校验成功，文件未被篡改）！");
                    } else {
                        UIUtils.error(getView(), "验签结果：FAIL（签名不匹配或文件已被修改）！");
                    }
                } catch (Exception ex) {
                    Throwable cause = ex instanceof ExecutionException && ex.getCause() != null ? ex.getCause() : ex;
                    UIUtils.error(getView(), "验签异常: " + cause.getMessage());
                }
            }
        }.execute();
    }

    private static PublicKey parsePublicKeyFromPem(String pem, String alg) throws Exception {
        String body = pem.replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s+", "");
        byte[] der = Base64.getDecoder().decode(body);
        X509EncodedKeySpec spec = new X509EncodedKeySpec(der);
        if (alg != null && alg.toUpperCase().contains("SM2")) {
            return KeyFactory.getInstance("EC", "BC").generatePublic(spec);
        }
        return KeyFactory.getInstance("RSA").generatePublic(spec);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    @Override
    public void closeResources() {
        cancelBatch();
    }

    private record IndexedDigestResult(int index, BatchDigestService.DigestResult result) {
    }
}
