package com.aqishi.toolbox.feature.system.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.system.domain.LogFileService;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.Highlighter;
import java.awt.*;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 日志查看器：面向大文件的分页浏览 + 实时跟随（tail）+ 跨文件搜索 + 字符集与级别筛选。
 *
 * <p>组件声明延迟至 {@link #build()} 初始化；高亮色跟随 {@link Tokens} 深浅主题；
 * {@code followTimer} 绑定至 {@link Timers#bindToShowing}，隐藏即自动暂停。</p>
 */
public class LogViewerPanel extends ToolPanel implements ManagedResourceOwner {

    private static final int DEFAULT_PAGE_LINES = 500;
    private static final long MAX_PAGE_BYTES = 4L * 1024 * 1024;
    private static final long MAX_BACK_BYTES = 8L * 1024 * 1024;
    private static final long MAX_APPEND_BYTES = 2L * 1024 * 1024;
    private static final int FOLLOW_INTERVAL_MS = 1000;

    private JPanel root;
    private JTextArea content;
    private JTextField pathField;
    private JTextField filterField;
    private JTextField fileSearchField;
    private JComboBox<String> charsetCombo;
    private JComboBox<String> levelCombo;
    private JCheckBox followBox;
    private JCheckBox wrapBox;
    private JSpinner pageSizeSpinner;
    private StatusStrip statusStrip;

    private final Deque<Long> pageHistory = new ArrayDeque<>();
    private Path currentFile;
    private long pageStart;
    private long pageEnd;
    private long visibleEndOffset;
    private long nextSearchOffset;
    private Pattern filterPattern;
    private boolean loading;
    private javax.swing.Timer followTimer;
    private volatile SwingWorker<?, ?> activeWorker;

    public LogViewerPanel() {
        super(ToolCatalog.LOG_VIEWER);
    }

    @Override
    protected JComponent build() {
        root = Layouts.page();
        content = Fields.output(20, 100);
        content.setLineWrap(false);
        content.setEditable(false);

        pathField = Fields.mono("");
        pathField.setEditable(false);
        filterField = Fields.text("", I18n.get("log.viewer.filter.hint"));
        fileSearchField = Fields.text("", I18n.get("system.kit.log.searchPlaceholder"));
        charsetCombo = Fields.combo(new String[]{"UTF-8", "GBK", "ISO-8859-1"}, 100);
        levelCombo = Fields.combo(new String[]{I18n.get("system.kit.log.levelAll"), "ERROR", "WARN", "INFO"}, 96);
        followBox = Fields.check(I18n.get("log.viewer.follow"), false);
        wrapBox = Fields.check(I18n.get("log.viewer.wrap"), false);
        pageSizeSpinner = Fields.spinner(DEFAULT_PAGE_LINES, 50, 20000, 50);
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("log.viewer.noFile"));

        followTimer = new javax.swing.Timer(FOLLOW_INTERVAL_MS, e -> followTick());
        followTimer.setRepeats(true);
        Timers.bindToShowing(root, followTimer, followBox::isSelected, null);

        root.add(buildToolbar(), BorderLayout.NORTH);
        root.add(buildBody(), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildToolbar() {
        JButton open = Buttons.primary(I18n.get("log.viewer.open"), WorkbenchIcons.folder());
        JButton reload = Buttons.secondary(I18n.get("log.viewer.reload"), WorkbenchIcons.refresh());
        JButton first = Buttons.secondary(I18n.get("log.viewer.first"));
        JButton prev = Buttons.secondary(I18n.get("log.viewer.prev"));
        JButton next = Buttons.secondary(I18n.get("log.viewer.next"));
        JButton tail = Buttons.secondary(I18n.get("log.viewer.tail"));
        JButton apply = Buttons.secondary(I18n.get("log.viewer.filter.apply"));
        JButton clear = Buttons.ghost(I18n.get("log.viewer.filter.clear"));
        JButton fileSearchBtn = Buttons.secondary(I18n.get("system.kit.log.searchBtn"), WorkbenchIcons.search());

        open.addActionListener(e -> chooseFile());
        reload.addActionListener(e -> reload());
        first.addActionListener(e -> loadPage(0, true, false));
        prev.addActionListener(e -> prevPage());
        next.addActionListener(e -> nextPage());
        tail.addActionListener(e -> goTail());
        apply.addActionListener(e -> applyFilter());
        filterField.addActionListener(e -> applyFilter());
        clear.addActionListener(e -> {
            filterField.setText("");
            levelCombo.setSelectedIndex(0);
            applyFilter();
        });
        levelCombo.addActionListener(e -> applyFilter());
        charsetCombo.addActionListener(e -> {
            if (currentFile != null) {
                loadPage(pageStart, false, false);
            }
        });
        fileSearchBtn.addActionListener(e -> searchEntireFile());
        fileSearchField.addActionListener(e -> searchEntireFile());
        fileSearchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { nextSearchOffset = 0; }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { nextSearchOffset = 0; }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { nextSearchOffset = 0; }
        });
        followBox.addActionListener(e -> updateFollow());
        wrapBox.addActionListener(e -> content.setLineWrap(wrapBox.isSelected()));

        JPanel controls = Layouts.wrapRow(
                open, reload, first, prev, next, tail,
                followBox, wrapBox,
                Fields.label(I18n.get("log.viewer.pageSize")), pageSizeSpinner,
                Fields.label(I18n.get("system.kit.log.charset")), charsetCombo
        );
        JPanel filterRow = Layouts.wrapRow(
                filterField, levelCombo, apply, clear,
                Box.createHorizontalStrut(Tokens.SPACE_SM),
                fileSearchField, fileSearchBtn
        );

        Card config = Card.collapsible(I18n.get("log.viewer.title"), I18n.get("log.viewer.subtitle"));
        config.setContent(Layouts.stack(Tokens.SPACE_SM, pathField, controls, filterRow));
        return config;
    }

    private JComponent buildBody() {
        CodeEditor editor = CodeEditor.wrap(content, true);
        DropZones.installSingleFileDrop(content, this::openFilePath);

        Card body = Card.flush(I18n.get("log.viewer.contentTitle"));
        body.setContent(editor);
        return body;
    }

    private Highlighter.HighlightPainter currentHighlightPainter() {
        Color hl = Tokens.blend(Tokens.warning(), Tokens.cardBackground(), Tokens.isDark() ? 0.55f : 0.45f);
        return new DefaultHighlighter.DefaultHighlightPainter(hl);
    }

    private Charset selectedCharset() {
        Object sel = charsetCombo == null ? null : charsetCombo.getSelectedItem();
        if (sel == null) return StandardCharsets.UTF_8;
        try {
            return Charset.forName(sel.toString());
        } catch (Exception ex) {
            return StandardCharsets.UTF_8;
        }
    }

    // ==================== 文件与分页 ====================

    private void chooseFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.get("log.viewer.choose"));
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(content) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File selected = chooser.getSelectedFile();
        if (selected != null) {
            openFilePath(selected.toPath());
        }
    }

    private void openFilePath(Path path) {
        if (path == null || !Files.isRegularFile(path)) return;
        currentFile = path;
        pathField.setText(currentFile.toString());
        filterPattern = null;
        filterField.setText("");
        nextSearchOffset = 0;
        pageHistory.clear();
        loadPage(0, false, true);
    }

    private void reload() {
        if (currentFile == null) return;
        pageHistory.clear();
        loadPage(0, false, true);
    }

    private void nextPage() {
        if (currentFile == null || pageEnd <= pageStart) return;
        pageHistory.push(pageStart);
        loadPage(pageEnd, false, true);
    }

    private void prevPage() {
        if (currentFile == null || loading) return;
        if (!pageHistory.isEmpty()) {
            loadPage(pageHistory.pop(), false, true);
            return;
        }
        final long target = Math.max(0, pageStart);
        final Path file = currentFile;
        final int lines = pageSize();
        loadPageResolved(() -> {
            long prev = target > 0 ? computePrevStart(file, target, lines) : 0;
            return prev < target ? prev : Math.max(0, target - 1);
        }, true);
    }

    private static long computePrevStart(Path file, long from, int lines) {
        try {
            return LogFileService.previousPageStart(file, from, lines, MAX_BACK_BYTES);
        } catch (Exception ex) {
            return Math.max(0, from - MAX_BACK_BYTES);
        }
    }

    private void goTail() {
        if (currentFile == null || loading) return;
        pageHistory.clear();
        final Path file = currentFile;
        final int lines = pageSize();
        loadPageResolved(() -> {
            long size = Files.size(file);
            return LogFileService.previousPageStart(file, size, lines, MAX_BACK_BYTES);
        }, true);
    }

    @FunctionalInterface
    private interface OffsetSupplier {
        long getAsLong() throws Exception;
    }

    private void loadPage(long offset, boolean pushHistory, boolean replace) {
        loadPageResolved(() -> offset, replace);
    }

    private void loadPageResolved(OffsetSupplier offsetSupplier, boolean replace) {
        if (currentFile == null || loading) return;
        loading = true;
        statusStrip.info(I18n.get("log.viewer.loading"));
        final Path file = currentFile;
        final int lines = pageSize();
        final Charset cs = selectedCharset();
        SwingWorker<LogFileService.Chunk, Void> worker = new SwingWorker<>() {
            @Override
            protected LogFileService.Chunk doInBackground() throws Exception {
                long offset = offsetSupplier.getAsLong();
                return LogFileService.readLines(file, offset, lines, MAX_PAGE_BYTES, cs);
            }

            @Override
            protected void done() {
                loading = false;
                if (isCancelled()) return;
                try {
                    LogFileService.Chunk chunk = get();
                    pageStart = chunk.getStartOffset();
                    pageEnd = chunk.getNextOffset();
                    visibleEndOffset = chunk.getNextOffset();
                    render(chunk.getLines(), false);
                    if (replace) {
                        content.setCaretPosition(0);
                    }
                    updateStatus(chunk);
                } catch (Exception ex) {
                    statusStrip.error(I18n.get("log.viewer.read.failed", Errors.describeRoot(ex)));
                }
            }
        };
        activeWorker = worker;
        worker.execute();
    }

    private void searchEntireFile() {
        if (currentFile == null) {
            statusStrip.warn(I18n.get("log.viewer.noFile"));
            return;
        }
        String kw = fileSearchField.getText();
        if (kw == null || kw.isBlank()) {
            statusStrip.clear();
            return;
        }
        final Path file = currentFile;
        final long startAt = nextSearchOffset;
        final Charset cs = selectedCharset();
        statusStrip.info(I18n.get("devtools.working"));

        SwingWorker<LogFileService.MatchLocation, Void> worker = new SwingWorker<>() {
            @Override
            protected LogFileService.MatchLocation doInBackground() throws Exception {
                return LogFileService.findNextMatch(file, startAt, kw, cs);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    LogFileService.MatchLocation match = get();
                    if (match == null) {
                        nextSearchOffset = 0;
                        statusStrip.warn(I18n.get("system.kit.log.noMatch"));
                        return;
                    }
                    nextSearchOffset = match.nextOffset();
                    statusStrip.info(I18n.get("system.kit.log.matchAt", match.lineNumber(), match.lineOffset()));
                    loadPage(match.lineOffset(), false, true);
                } catch (Exception ex) {
                    statusStrip.error(Errors.describeRoot(ex));
                }
            }
        };
        activeWorker = worker;
        worker.execute();
    }

    private void updateStatus(LogFileService.Chunk chunk) {
        try {
            long size = Files.size(currentFile);
            statusStrip.neutral(I18n.get("log.viewer.status",
                    currentFile.getFileName().toString(),
                    chunk.getLines().size(),
                    String.valueOf(pageStart),
                    String.valueOf(pageEnd),
                    String.valueOf(size)));
        } catch (Exception ex) {
            statusStrip.neutral(currentFile.getFileName().toString());
        }
    }

    // ==================== 过滤与渲染 ====================

    private void applyFilter() {
        String text = filterField.getText().trim();
        if (text.isEmpty()) {
            filterPattern = null;
        } else {
            try {
                filterPattern = Pattern.compile(text);
            } catch (PatternSyntaxException ex) {
                statusStrip.error(I18n.get("log.viewer.filter.error", ex.getDescription()));
                return;
            }
        }
        if (currentFile == null) return;
        loadPage(pageStart, false, false);
    }

    private static final int MAX_FOLLOW_LINES = 20_000;

    private void trimToLastLines(int maxLines) {
        int excess = content.getLineCount() - maxLines;
        if (excess <= 0) return;
        try {
            content.getDocument().remove(0, content.getLineStartOffset(excess));
        } catch (BadLocationException impossible) {
            Errors.ignored("Failed to trim log text", impossible);
        }
    }

    private void render(List<String> lines, boolean append) {
        String levelFilter = levelCombo.getSelectedIndex() > 0 ? String.valueOf(levelCombo.getSelectedItem()) : null;
        List<String> shown = new ArrayList<>();
        for (String line : lines) {
            if (levelFilter != null && !line.contains(levelFilter)) {
                continue;
            }
            if (filterPattern == null || filterPattern.matcher(line).find()) {
                shown.add(line);
            }
        }
        if (append) {
            appendText(shown);
        } else {
            content.setText("");
            appendText(shown);
        }
    }

    private void appendText(List<String> lines) {
        if (lines.isEmpty()) return;
        try {
            var doc = content.getDocument();
            Highlighter highlighter = content.getHighlighter();
            Highlighter.HighlightPainter painter = currentHighlightPainter();
            boolean needLeadingNewline = doc.getLength() > 0;
            StringBuilder sb = new StringBuilder();
            List<int[]> ranges = new ArrayList<>();
            int base = doc.getLength();
            for (String line : lines) {
                if (needLeadingNewline || sb.length() > 0) {
                    sb.append('\n');
                }
                int lineStart = base + sb.length();
                sb.append(line);
                if (filterPattern != null) {
                    for (int[] r : LogFileService.matchRanges(line, filterPattern)) {
                        ranges.add(new int[]{lineStart + r[0], lineStart + r[1]});
                    }
                }
            }
            doc.insertString(doc.getLength(), sb.toString(), null);
            for (int[] r : ranges) {
                if (r[0] < r[1] && r[1] <= doc.getLength()) {
                    highlighter.addHighlight(r[0], r[1], painter);
                }
            }
        } catch (BadLocationException ignored) {
            // 偏移均由文档长度推导
        }
    }

    // ==================== 跟随（tail） ====================

    private void updateFollow() {
        if (followBox.isSelected()) {
            followTimer.start();
        } else {
            followTimer.stop();
        }
    }

    private void followTick() {
        if (currentFile == null || loading) return;
        try {
            long size = Files.size(currentFile);
            if (size < visibleEndOffset) {
                pageHistory.clear();
                loadPage(0, false, false);
                return;
            }
            if (size == visibleEndOffset) return;
            if (size - visibleEndOffset > MAX_APPEND_BYTES) {
                goTail();
                return;
            }
            final long from = visibleEndOffset;
            final Charset cs = selectedCharset();
            loading = true;
            SwingWorker<LogFileService.Chunk, Void> worker = new SwingWorker<>() {
                @Override
                protected LogFileService.Chunk doInBackground() throws Exception {
                    return LogFileService.readLines(currentFile, from, pageSize(), MAX_APPEND_BYTES, cs);
                }

                @Override
                protected void done() {
                    loading = false;
                    if (isCancelled()) return;
                    try {
                        LogFileService.Chunk chunk = get();
                        visibleEndOffset = chunk.getNextOffset();
                        pageEnd = chunk.getNextOffset();
                        render(chunk.getLines(), true);
                        trimToLastLines(MAX_FOLLOW_LINES);
                        content.setCaretPosition(content.getDocument().getLength());
                        updateStatus(chunk);
                    } catch (Exception ex) {
                        stopFollowQuietly();
                    }
                }
            };
            activeWorker = worker;
            worker.execute();
        } catch (Exception ex) {
            stopFollowQuietly();
        }
    }

    private void stopFollowQuietly() {
        if (followTimer != null) followTimer.stop();
        if (followBox != null) followBox.setSelected(false);
    }

    private int pageSize() {
        Object value = pageSizeSpinner.getValue();
        return value instanceof Number ? ((Number) value).intValue() : DEFAULT_PAGE_LINES;
    }

    @Override
    public void closeResources() {
        if (followTimer != null) followTimer.stop();
        if (activeWorker != null) activeWorker.cancel(true);
    }
}
