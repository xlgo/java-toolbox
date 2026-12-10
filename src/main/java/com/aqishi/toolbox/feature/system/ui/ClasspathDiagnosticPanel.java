package com.aqishi.toolbox.feature.system.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.system.application.ClasspathDiagnosticService;
import com.aqishi.toolbox.feature.system.domain.ClassAbiSignature;
import com.aqishi.toolbox.feature.system.domain.ClassConflict;
import com.aqishi.toolbox.feature.system.domain.ClasspathDiagnosticReport;
import com.aqishi.toolbox.feature.system.domain.ClasspathParser;
import com.aqishi.toolbox.feature.system.domain.KnownConflictDetector;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Classpath 拓扑与类冲突诊断面板：模拟 ClassLoader 加载顺序，深度比对公开方法与字段 ABI 签名。
 *
 * <p>全部 Swing 组件推迟至 {@link #build()} 懒初始化；卡片折叠后不占用核心结果空间；
 * 支持文件/目录拖放导入与 Markdown 诊断报告保存导出。</p>
 */
public final class ClasspathDiagnosticPanel extends ToolPanel implements ManagedResourceOwner {

    private final ClasspathDiagnosticService service;

    private JTextArea inputArea;
    private DefaultListModel<Path> sourcesListModel;
    private JList<Path> sourcesList;

    private JButton parseBtn, addJarBtn, addDirBtn, clearBtn, moveUpBtn, moveDownBtn;
    private JButton diagnoseBtn, cancelBtn, exportBtn, copyReportBtn;
    private JProgressBar progressBar;
    private StatusStrip statusStrip;

    private JLabel breakingBadge, warningBadge, safeBadge, knownBadge;
    private JTextField filterField;
    private JComboBox<String> riskFilterCombo;

    private JarUi.RowsModel<ClassConflict> conflictTableModel;
    private JTable conflictTable;

    private JTabbedPane detailTabs;
    private DefaultListModel<String> missingMethodsModel;
    private JList<String> missingMethodsList;
    private JButton copyMethodBtn;
    private JTextArea incompatibleArea, knownClashesArea, abiOverviewArea;

    private JPanel root;
    private SwingWorker<ClasspathDiagnosticReport, Void> currentWorker;
    private final AtomicBoolean cancelFlag = new AtomicBoolean(false);
    private ClasspathDiagnosticReport currentReport;
    private List<ClassConflict> allConflicts = Collections.emptyList();
    private File lastDirectory;

    public ClasspathDiagnosticPanel() {
        this(new ClasspathDiagnosticService());
    }

    public ClasspathDiagnosticPanel(ClasspathDiagnosticService service) {
        super(ToolCatalog.CLASSPATH_DIAGNOSTIC);
        this.service = service;
    }

    @Override
    protected JComponent build() {
        initControls();
        initModels();
        initListeners();

        root = Layouts.page();
        root.add(buildInputCard(), BorderLayout.NORTH);
        root.add(buildResultCard(), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        cancelBtn.setEnabled(false);
        exportBtn.setEnabled(false);
        copyReportBtn.setEnabled(false);
        progressBar.setVisible(false);

        return root;
    }

    private void initControls() {
        inputArea = Fields.area(4, 30);
        sourcesListModel = new DefaultListModel<>();
        sourcesList = new JList<>(sourcesListModel);

        parseBtn = Buttons.secondary(I18n.get("tool.classpath.diagnostic.btn.parse"));
        addJarBtn = Buttons.secondary(I18n.get("tool.classpath.diagnostic.btn.addJar"), WorkbenchIcons.folder());
        addDirBtn = Buttons.secondary(I18n.get("tool.classpath.diagnostic.btn.addDir"), WorkbenchIcons.folder());
        clearBtn = Buttons.ghost(I18n.get("tool.classpath.diagnostic.btn.clear"), WorkbenchIcons.clear());
        moveUpBtn = Buttons.secondary(I18n.get("tool.classpath.diagnostic.btn.moveUp"));
        moveDownBtn = Buttons.secondary(I18n.get("tool.classpath.diagnostic.btn.moveDown"));

        diagnoseBtn = Buttons.primary(I18n.get("tool.classpath.diagnostic.btn.diagnose"), WorkbenchIcons.play());
        cancelBtn = Buttons.danger(I18n.get("tool.classpath.diagnostic.btn.cancel"), WorkbenchIcons.stop());
        exportBtn = Buttons.secondary(I18n.get("system.kit.classpath.saveReport"), WorkbenchIcons.download());
        copyReportBtn = Buttons.snug(I18n.get("tool.classpath.diagnostic.btn.export"), WorkbenchIcons.copy());

        progressBar = new JProgressBar(0, 100);
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("tool.classpath.diagnostic.status.ready"));

        breakingBadge = new JLabel("0");
        warningBadge = new JLabel("0");
        safeBadge = new JLabel("0");
        knownBadge = new JLabel("0");

        filterField = Fields.text("", I18n.get("tool.classpath.diagnostic.filter.placeholder"));
        riskFilterCombo = Fields.combo(new String[]{
                I18n.get("tool.classpath.diagnostic.filter.all"),
                I18n.get("tool.classpath.diagnostic.filter.breaking"),
                I18n.get("tool.classpath.diagnostic.filter.warning"),
                I18n.get("tool.classpath.diagnostic.filter.safe")
        }, 170);

        conflictTableModel = new JarUi.RowsModel<>();
        conflictTable = new JTable(conflictTableModel);

        detailTabs = new JTabbedPane();
        missingMethodsModel = new DefaultListModel<>();
        missingMethodsList = new JList<>(missingMethodsModel);
        copyMethodBtn = Buttons.secondary(I18n.get("tool.classpath.diagnostic.btn.copyMethod"), WorkbenchIcons.copy());

        incompatibleArea = JarUi.detailArea();
        knownClashesArea = JarUi.detailArea();
        abiOverviewArea = JarUi.detailArea();
    }

    private void initModels() {
        conflictTableModel
                .column(I18n.get("tool.classpath.diagnostic.col.risk"), String.class,
                        c -> c.worstRiskLevel().name())
                .column(I18n.get("tool.classpath.diagnostic.col.className"), String.class,
                        ClassConflict::className)
                .column(I18n.get("tool.classpath.diagnostic.col.winner"), String.class,
                        c -> c.winnerSource().orderLabel())
                .column(I18n.get("tool.classpath.diagnostic.col.masked"), String.class,
                        this::formatMaskedSources)
                .column(I18n.get("tool.classpath.diagnostic.col.missingMethods"), Integer.class,
                        ClassConflict::totalMissingMethods);

        Tables.style(conflictTable);
        conflictTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        conflictTable.getTableHeader().setReorderingAllowed(false);

        DefaultTableCellRenderer riskRenderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object val, boolean sel, boolean focus, int r, int c) {
                super.getTableCellRendererComponent(t, val, sel, focus, r, c);
                setHorizontalAlignment(SwingConstants.CENTER);
                if (!sel && val != null) {
                    String s = val.toString();
                    setForeground("BREAKING".equals(s) ? Tokens.danger()
                            : "WARNING".equals(s) ? Tokens.warning() : Tokens.success());
                }
                return this;
            }
        };
        if (conflictTable.getColumnModel().getColumnCount() > 0) {
            conflictTable.getColumnModel().getColumn(0).setPreferredWidth(100);
            conflictTable.getColumnModel().getColumn(0).setMaxWidth(120);
            conflictTable.getColumnModel().getColumn(0).setCellRenderer(riskRenderer);
        }
    }

    private String formatMaskedSources(ClassConflict conflict) {
        List<String> labels = new ArrayList<>();
        for (ClassConflict.MaskedOccurrence m : conflict.maskedOccurrences()) {
            labels.add(m.source().orderLabel());
        }
        return String.join(", ", labels);
    }

    private void initListeners() {
        parseBtn.addActionListener(e -> parseInputArea());
        addJarBtn.addActionListener(e -> pickJarFiles());
        addDirBtn.addActionListener(e -> pickDirectory());
        clearBtn.addActionListener(e -> clearAll());
        moveUpBtn.addActionListener(e -> moveSelectedSource(-1));
        moveDownBtn.addActionListener(e -> moveSelectedSource(1));

        diagnoseBtn.addActionListener(e -> startDiagnosis());
        cancelBtn.addActionListener(e -> cancelDiagnosis());
        exportBtn.addActionListener(e -> saveReportFile());
        Buttons.bindCopy(copyReportBtn, () -> currentReport == null ? "" : currentReport.toMarkdown(), statusStrip);
        copyMethodBtn.addActionListener(e -> copySelectedMethod());

        sourcesList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof Path p) {
                    setText("[#" + (index + 1) + "] " + p.getFileName() + " (" + p + ")");
                }
                return this;
            }
        });

        conflictTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int row = conflictTable.getSelectedRow();
                if (row >= 0 && row < conflictTableModel.getRowCount()) {
                    showConflictDetails(conflictTableModel.rowAt(row));
                } else {
                    clearConflictDetails();
                }
            }
        });

        DocumentListener filterDocListener = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent e) { applyFilter(); }
        };
        filterField.getDocument().addDocumentListener(filterDocListener);
        riskFilterCombo.addActionListener(e -> applyFilter());
    }

    private Card buildInputCard() {
        inputArea.setToolTipText(I18n.get("tool.classpath.diagnostic.card.input.subtitle"));
        JScrollPane inputScroll = Fields.scrollBoxed(inputArea);
        inputScroll.setPreferredSize(new Dimension(600, 72));

        JPanel sourceActionRow = Layouts.wrapRow(parseBtn, addJarBtn, addDirBtn, moveUpBtn, moveDownBtn, clearBtn);

        JScrollPane listScroll = Fields.scrollBoxed(sourcesList);
        listScroll.setPreferredSize(new Dimension(600, 92));
        DropZones.installFileDrop(sourcesList, paths -> {
            for (Path p : paths) {
                if (!sourcesListModel.contains(p)) {
                    sourcesListModel.addElement(p);
                }
            }
        });

        JPanel form = Layouts.stack(Tokens.SPACE_XS, inputScroll, sourceActionRow, listScroll, progressBar);
        Card card = Card.collapsible(
                I18n.get("tool.classpath.diagnostic.card.input"),
                I18n.get("tool.classpath.diagnostic.card.input.subtitle")
        );
        card.addHeaderAction(copyReportBtn);
        card.addHeaderAction(exportBtn);
        card.addHeaderAction(cancelBtn);
        card.addHeaderAction(diagnoseBtn);
        card.setContent(form);
        return card;
    }

    private Card buildResultCard() {
        JPanel metricsPanel = new JPanel(new GridLayout(1, 4, Tokens.SPACE_SM, 0));
        metricsPanel.setOpaque(false);
        metricsPanel.add(buildMetricCard(I18n.get("tool.classpath.diagnostic.metric.breaking"), breakingBadge, 0));
        metricsPanel.add(buildMetricCard(I18n.get("tool.classpath.diagnostic.metric.warning"), warningBadge, 1));
        metricsPanel.add(buildMetricCard(I18n.get("tool.classpath.diagnostic.metric.safe"), safeBadge, 2));
        metricsPanel.add(buildMetricCard(I18n.get("tool.classpath.diagnostic.metric.known"), knownBadge, 3));

        JPanel filterRow = Layouts.wrapRow(filterField, riskFilterCombo);
        buildDetailTabs();

        JComponent splitPane = Layouts.splitHorizontal(Fields.scrollBoxed(conflictTable), detailTabs, 0.55);

        JPanel top = Layouts.stack(Tokens.SPACE_SM, metricsPanel, filterRow);
        JPanel content = Layouts.box(0, Tokens.SPACE_SM);
        content.add(top, BorderLayout.NORTH);
        content.add(splitPane, BorderLayout.CENTER);

        Card card = Card.titled(I18n.get("tool.classpath.diagnostic.tab.conflicts"));
        card.setContent(content);
        return card;
    }

    private JPanel buildMetricCard(String title, JLabel valueLabel, int toneIdx) {
        JPanel p = new JPanel(new BorderLayout(Tokens.SPACE_XS, Tokens.SPACE_XS)) {
            @Override
            public void updateUI() {
                super.updateUI();
                setBorder(BorderFactory.createCompoundBorder(
                        KitBorders.lineSubtle(1, 1, 1, 1),
                        new EmptyBorder(8, 12, 8, 12)));
                valueLabel.setForeground(metricToneColor(toneIdx));
            }
        };
        p.setOpaque(false);
        p.setBorder(BorderFactory.createCompoundBorder(
                KitBorders.lineSubtle(1, 1, 1, 1),
                new EmptyBorder(8, 12, 8, 12)
        ));
        JLabel titleLabel = Fields.caption(title);
        valueLabel.setFont(valueLabel.getFont().deriveFont(Font.BOLD, 18f));
        valueLabel.setForeground(metricToneColor(toneIdx));

        p.add(titleLabel, BorderLayout.NORTH);
        p.add(valueLabel, BorderLayout.CENTER);
        return p;
    }

    private static Color metricToneColor(int toneIdx) {
        return switch (toneIdx) {
            case 0 -> Tokens.danger();
            case 1 -> Tokens.warning();
            case 2 -> Tokens.success();
            default -> Tokens.accent();
        };
    }

    private void buildDetailTabs() {
        JPanel missingPanel = Layouts.box(0, Tokens.SPACE_XS);
        JScrollPane missingScroll = Fields.scrollBoxed(missingMethodsList);
        ActionBar bar = new ActionBar();
        bar.right(copyMethodBtn);
        missingPanel.add(missingScroll, BorderLayout.CENTER);
        missingPanel.add(bar, BorderLayout.SOUTH);

        detailTabs.addTab(I18n.get("tool.classpath.diagnostic.tab.missingMethods"), missingPanel);
        detailTabs.addTab(I18n.get("tool.classpath.diagnostic.tab.incompatible"), CodeEditor.wrap(incompatibleArea, false));
        detailTabs.addTab(I18n.get("tool.classpath.diagnostic.tab.overview"), CodeEditor.wrap(abiOverviewArea, false));
        detailTabs.addTab(I18n.get("tool.classpath.diagnostic.tab.known"), CodeEditor.wrap(knownClashesArea, false));
    }

    private void parseInputArea() {
        String text = inputArea.getText();
        List<Path> paths = ClasspathParser.parse(text);
        for (Path p : paths) {
            if (!sourcesListModel.contains(p)) {
                sourcesListModel.addElement(p);
            }
        }
        statusStrip.neutral(I18n.get("tool.classpath.diagnostic.status.ready"));
    }

    private void pickJarFiles() {
        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new FileNameExtensionFilter("Java Archives (*.jar, *.war)", "jar", "war"));
        if (chooser.showOpenDialog(root) == JFileChooser.APPROVE_OPTION) {
            File[] files = chooser.getSelectedFiles();
            if (files != null && files.length > 0) {
                lastDirectory = files[0].getParentFile();
                for (File f : files) {
                    Path p = f.toPath();
                    if (!sourcesListModel.contains(p)) {
                        sourcesListModel.addElement(p);
                    }
                }
            }
        }
    }

    private void pickDirectory() {
        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(root) == JFileChooser.APPROVE_OPTION) {
            File dir = chooser.getSelectedFile();
            if (dir != null) {
                lastDirectory = dir;
                Path p = dir.toPath();
                if (!sourcesListModel.contains(p)) {
                    sourcesListModel.addElement(p);
                }
            }
        }
    }

    private void clearAll() {
        inputArea.setText("");
        sourcesListModel.clear();
        conflictTableModel.setRows(Collections.emptyList());
        allConflicts = Collections.emptyList();
        currentReport = null;
        clearConflictDetails();
        breakingBadge.setText("0");
        warningBadge.setText("0");
        safeBadge.setText("0");
        knownBadge.setText("0");
        exportBtn.setEnabled(false);
        copyReportBtn.setEnabled(false);
        statusStrip.neutral(I18n.get("tool.classpath.diagnostic.status.ready"));
    }

    private void moveSelectedSource(int direction) {
        int index = sourcesList.getSelectedIndex();
        if (index < 0) return;
        int target = index + direction;
        if (target >= 0 && target < sourcesListModel.getSize()) {
            Path item = sourcesListModel.remove(index);
            sourcesListModel.add(target, item);
            sourcesList.setSelectedIndex(target);
            sourcesList.ensureIndexIsVisible(target);
        }
    }

    private void startDiagnosis() {
        if (sourcesListModel.isEmpty()) {
            parseInputArea();
        }
        if (sourcesListModel.isEmpty()) {
            statusStrip.warn(I18n.get("tool.classpath.diagnostic.status.empty"));
            return;
        }

        List<Path> paths = new ArrayList<>();
        for (int i = 0; i < sourcesListModel.getSize(); i++) {
            paths.add(sourcesListModel.get(i));
        }

        diagnoseBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        progressBar.setVisible(true);
        progressBar.setIndeterminate(true);
        cancelFlag.set(false);

        currentWorker = new SwingWorker<>() {
            @Override
            protected ClasspathDiagnosticReport doInBackground() {
                return service.diagnose(paths, (done, total, cur) -> {
                    SwingUtilities.invokeLater(() -> {
                        progressBar.setIndeterminate(false);
                        progressBar.setMaximum(total);
                        progressBar.setValue(done);
                        statusStrip.info(I18n.get("tool.classpath.diagnostic.status.scanning", done, total, cur));
                    });
                }, cancelFlag::get);
            }

            @Override
            protected void done() {
                diagnoseBtn.setEnabled(true);
                cancelBtn.setEnabled(false);
                progressBar.setVisible(false);

                if (cancelFlag.get()) {
                    statusStrip.warn(I18n.get("tool.classpath.diagnostic.status.cancelled"));
                    return;
                }

                try {
                    ClasspathDiagnosticReport report = get();
                    applyReport(report);
                } catch (Exception ex) {
                    statusStrip.error(Errors.describeRoot(ex));
                }
            }
        };

        currentWorker.execute();
    }

    private void cancelDiagnosis() {
        cancelFlag.set(true);
        if (currentWorker != null) {
            currentWorker.cancel(true);
        }
        cancelBtn.setEnabled(false);
        statusStrip.warn(I18n.get("tool.classpath.diagnostic.status.cancelled"));
    }

    private void applyReport(ClasspathDiagnosticReport report) {
        this.currentReport = report;
        this.allConflicts = report.conflicts();

        breakingBadge.setText(String.valueOf(report.breakingCount()));
        warningBadge.setText(String.valueOf(report.warningCount()));
        safeBadge.setText(String.valueOf(report.safeCount()));
        knownBadge.setText(String.valueOf(report.knownCount()));

        exportBtn.setEnabled(true);
        copyReportBtn.setEnabled(true);
        String summary = I18n.get("tool.classpath.diagnostic.status.done",
                report.sources().size(), report.totalClassesScanned(), report.conflicts().size(), report.elapsedMillis());
        if (report.skippedInputs().isEmpty()) {
            statusStrip.success(summary);
        } else {
            statusStrip.warn(summary + " " + I18n.get("tool.classpath.diagnostic.status.skippedInputs",
                    report.skippedInputs().size()));
        }

        renderKnownClashes(report.knownMatches());
        applyFilter();
    }

    private void renderKnownClashes(List<KnownConflictDetector.Match> matches) {
        if (matches == null || matches.isEmpty()) {
            knownClashesArea.setText(I18n.get("tool.classpath.diagnostic.detail.noIncompatible"));
            return;
        }

        StringBuilder sb = new StringBuilder();
        for (KnownConflictDetector.Match m : matches) {
            sb.append("=== ").append(I18n.get(m.rule().categoryKey())).append(" ===\n");
            sb.append("Winner: ").append(m.firstSource().displayName()).append("\n");
            sb.append("Clashing: ").append(m.secondSource().displayName()).append("\n\n");
            sb.append("Issue:\n").append(I18n.get(m.rule().descriptionKey())).append("\n\n");
            sb.append("Suggestion:\n").append(I18n.get(m.rule().suggestionKey())).append("\n");
            sb.append("--------------------------------------------------\n\n");
        }
        knownClashesArea.setText(sb.toString());
        knownClashesArea.setCaretPosition(0);
    }

    private void applyFilter() {
        String keyword = filterField.getText().trim().toLowerCase(Locale.ROOT);
        int riskIndex = riskFilterCombo.getSelectedIndex();

        List<ClassConflict> filtered = new ArrayList<>();
        for (ClassConflict conflict : allConflicts) {
            if (!keyword.isEmpty() && !conflict.className().toLowerCase(Locale.ROOT).contains(keyword)) {
                continue;
            }
            if (riskIndex == 1 && conflict.worstRiskLevel() != ClassConflict.RiskLevel.BREAKING) continue;
            if (riskIndex == 2 && conflict.worstRiskLevel() != ClassConflict.RiskLevel.WARNING) continue;
            if (riskIndex == 3 && conflict.worstRiskLevel() != ClassConflict.RiskLevel.SAFE) continue;
            filtered.add(conflict);
        }

        conflictTableModel.setRows(filtered);
        if (conflictTableModel.getRowCount() > 0) {
            conflictTable.setRowSelectionInterval(0, 0);
        } else {
            clearConflictDetails();
        }
    }

    private void showConflictDetails(ClassConflict conflict) {
        missingMethodsModel.clear();
        StringBuilder incompBuilder = new StringBuilder();
        StringBuilder overviewBuilder = new StringBuilder();

        overviewBuilder.append("Class: ").append(conflict.className()).append("\n\n");
        overviewBuilder.append("[WINNER] ").append(conflict.winnerSource().orderLabel()).append("\n");
        ClassAbiSignature wAbi = conflict.winnerAbi();
        overviewBuilder.append("  - Major Version: ").append(wAbi.majorVersion()).append("\n");
        overviewBuilder.append("  - Public Methods: ").append(wAbi.publicMethods().size()).append("\n");
        overviewBuilder.append("  - Public Fields: ").append(wAbi.publicFields().size()).append("\n");
        overviewBuilder.append("  - SHA-256: ").append(wAbi.sha256()).append("\n\n");

        for (ClassConflict.MaskedOccurrence masked : conflict.maskedOccurrences()) {
            overviewBuilder.append("[MASKED] ").append(masked.source().orderLabel()).append("\n");
            ClassAbiSignature mAbi = masked.abi();
            overviewBuilder.append("  - Major Version: ").append(mAbi.majorVersion()).append("\n");
            overviewBuilder.append("  - Public Methods: ").append(mAbi.publicMethods().size()).append("\n");
            overviewBuilder.append("  - Public Fields: ").append(mAbi.publicFields().size()).append("\n");
            overviewBuilder.append("  - SHA-256: ").append(mAbi.sha256()).append("\n");
            overviewBuilder.append("  - Risk Assessment: ").append(masked.riskLevel()).append("\n\n");

            if (!masked.missingMethods().isEmpty()) {
                for (ClassAbiSignature.MethodSignature m : masked.missingMethods()) {
                    missingMethodsModel.addElement("[" + masked.source().displayName() + "] " + m.renderedSignature());
                }
            }

            if (!masked.incompatibleMethods().isEmpty()) {
                incompBuilder.append("Incompatible Method Modifiers in ").append(masked.source().displayName()).append(":\n");
                for (ClassConflict.IncompatibleMethodChange im : masked.incompatibleMethods()) {
                    incompBuilder.append("  - ").append(im.masked().renderedSignature())
                            .append(" (").append(im.reason()).append(")\n");
                }
                incompBuilder.append("\n");
            }
            if (!masked.missingFields().isEmpty()) {
                incompBuilder.append("Missing Public Fields in ").append(masked.source().displayName()).append(":\n");
                for (ClassAbiSignature.FieldSignature f : masked.missingFields()) {
                    incompBuilder.append("  - ").append(f.renderedType()).append(" ").append(f.name()).append("\n");
                }
                incompBuilder.append("\n");
            }
        }

        if (missingMethodsModel.isEmpty()) {
            missingMethodsModel.addElement(I18n.get("tool.classpath.diagnostic.detail.noMissing"));
        }

        if (incompBuilder.isEmpty()) {
            incompatibleArea.setText(I18n.get("tool.classpath.diagnostic.detail.noIncompatible"));
        } else {
            incompatibleArea.setText(incompBuilder.toString());
            incompatibleArea.setCaretPosition(0);
        }

        abiOverviewArea.setText(overviewBuilder.toString());
        abiOverviewArea.setCaretPosition(0);
    }

    private void clearConflictDetails() {
        missingMethodsModel.clear();
        missingMethodsModel.addElement(I18n.get("tool.classpath.diagnostic.detail.empty"));
        incompatibleArea.setText(I18n.get("tool.classpath.diagnostic.detail.empty"));
        abiOverviewArea.setText(I18n.get("tool.classpath.diagnostic.detail.empty"));
    }

    private void copySelectedMethod() {
        String selected = missingMethodsList.getSelectedValue();
        if (selected != null && !selected.isBlank()) {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(selected), null);
            statusStrip.success(I18n.get("tool.classpath.diagnostic.status.copied"));
        }
    }

    private void saveReportFile() {
        if (currentReport == null) return;
        JFileChooser chooser = new JFileChooser(lastDirectory);
        chooser.setSelectedFile(new File("classpath-diagnostic.md"));
        if (chooser.showSaveDialog(root) != JFileChooser.APPROVE_OPTION) return;
        Path out = chooser.getSelectedFile().toPath();
        lastDirectory = out.getParent() == null ? lastDirectory : out.getParent().toFile();
        try {
            new com.aqishi.toolbox.vault.AtomicFiles().write(out, currentReport.toMarkdown().getBytes(StandardCharsets.UTF_8));
            statusStrip.success(I18n.get("devtools.saved"));
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    @Override
    public void closeResources() {
        cancelDiagnosis();
    }
}
