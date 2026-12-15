package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.RegexMatchService;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.Highlighter;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 正则表达式测试工作台：
 * 懒初始化后台匹配线程（防 ReDoS 卡死 EDT）、输入区实时背景色块高亮、替换预览、捕获组明细表与常用模板下拉。
 */
public class RegexPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String[][] TEMPLATES = {
            {"-- Select Template --", ""},
            {"Email", "[\\w.-]+@[\\w.-]+\\.[a-zA-Z]{2,}"},
            {"IPv4", "\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b"},
            {"URL", "https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+"},
            {"CN Mobile", "1[3-9]\\d{9}"},
            {"ISO Date", "\\d{4}-\\d{2}-\\d{2}"},
            {"UUID", "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"},
            {"Chinese", "[\\u4e00-\\u9fa5]+"}
    };

    private volatile ExecutorService executor;
    private final AtomicLong generation = new AtomicLong();
    private volatile Future<?> task;
    private Timer debounce;
    private volatile boolean closed;
    private StatusStrip statusStrip;

    public RegexPanel() {
        super(ToolCatalog.REGEX_TESTER);
    }

    private ExecutorService getExecutor() {
        ExecutorService current = executor;
        if (current == null || current.isShutdown()) {
            synchronized (this) {
                current = executor;
                if (current == null || current.isShutdown()) {
                    current = DaemonThreads.single("regex-match");
                    executor = current;
                }
            }
        }
        return current;
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        // fields.get(0) 必须是正则输入框（不可改变顺序）
        JTextField pattern = Fields.mono("\\d+");

        JCheckBox global = Fields.check("全局", true);
        JCheckBox multiline = Fields.check("多行", false);
        JCheckBox caseIns = Fields.check("忽略大小写", false);

        JComboBox<String> templateCombo = Fields.combo(templateLabels(), 156);
        templateCombo.getAccessibleContext().setAccessibleName(I18n.get("codec.kit.regex.templates"));
        templateCombo.addActionListener(e -> {
            int idx = templateCombo.getSelectedIndex();
            if (idx > 0 && idx < TEMPLATES.length) {
                pattern.setText(TEMPLATES[idx][1]);
            }
        });

        JPanel flags = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, global, multiline, caseIns);

        JTextField replaceField = Fields.mono("");

        FormGrid form = new FormGrid();
        form.row("正则", pattern, templateCombo);
        form.row(I18n.get("codec.kit.regex.replaceWith"), replaceField);

        Badges.BadgeLabel countBadge = Badges.neutral("0 matches");
        Card config = Card.collapsible("正则表达式");
        config.addHeaderStatus(countBadge).addHeaderAction(flags);
        config.setContent(form);

        // areas.get(0) 待匹配源文本（叠加 Highlighter 背景高亮）
        JTextArea input = Fields.area(4, 40);
        input.setText("订单A123，金额45.6元，日期2024-01-01；订单B456，金额78.9元。");
        Card inputCard = Card.flush("待匹配文本");
        input.setCaretPosition(0);
        inputCard.setContent(CodeEditor.wrap(input, true).withWrapControl().enableFileDrop(1_000_000, statusStrip::error));

        // areas.get(1) 必须保持结果输出框（含 【...】 与超时提示文本契约）
        JTextArea out = Fields.output(6, 40);
        JButton copyMatchBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopyText(copyMatchBtn, out, statusStrip);
        Card outCard = Card.flush("匹配结果（高亮用【】标记）");
        outCard.addHeaderAction(copyMatchBtn);
        outCard.setContent(Fields.scroll(out));

        // areas.get(2) 替换预览区
        JTextArea replaceOut = Fields.output(6, 40);
        JButton copyReplaceBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopyText(copyReplaceBtn, replaceOut, statusStrip);
        Card replaceCard = Card.flush(I18n.get("codec.kit.regex.tabReplace"));
        replaceCard.addHeaderAction(copyReplaceBtn);
        replaceCard.setContent(Fields.scroll(replaceOut));

        DefaultTableModel groupModel = new DefaultTableModel(
                new String[]{"#", "Group 0", "Group 1", "Group 2", "Span"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        JTable groupTable = new JTable(groupModel);
        Tables.style(groupTable);
        Card groupCard = Card.flush(I18n.get("codec.kit.regex.tabGroups"));
        groupCard.setContent(Fields.scroll(groupTable));

        JTabbedPane resultTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        resultTabs.setBorder(null);
        resultTabs.addTab(I18n.get("codec.kit.regex.tabMatch"), outCard);
        resultTabs.addTab(I18n.get("codec.kit.regex.tabReplace"), replaceCard);
        resultTabs.addTab(I18n.get("codec.kit.regex.tabGroups"), groupCard);

        inputCard.setMinimumSize(new Dimension(300, 144));
        resultTabs.setMinimumSize(new Dimension(330, 174));
        JSplitPane split = Layouts.adaptiveSplit(inputCard, resultTabs, 740, 0.45, 0.45);
        root.add(config, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        List<Object> highlightTags = new ArrayList<>();

        Runnable doMatch = () -> {
            if (closed) return;
            long ticket = generation.get();
            String p = pattern.getText();
            String text = input.getText();
            String rep = replaceField.getText();
            int opts = (multiline.isSelected() ? Pattern.MULTILINE : 0)
                    | (caseIns.isSelected() ? Pattern.CASE_INSENSITIVE : 0);
            boolean matchAll = global.isSelected();

            task = getExecutor().submit(() -> {
                String result;
                List<int[]> spans = new ArrayList<>();
                List<Object[]> rows = new ArrayList<>();
                String replacedText = "";
                try {
                    result = new RegexMatchService().match(p, text, opts, matchAll);
                    if (!p.isEmpty() && !result.contains(I18n.get("regex.timeout"))) {
                        Pattern compiled = Pattern.compile(p, opts);
                        Matcher matcher = compiled.matcher(new InterruptibleCharSequence(text));
                        int idx = 0;
                        while (matcher.find()) {
                            if (Thread.currentThread().isInterrupted() || idx >= 500) break;
                            idx++;
                            spans.add(new int[]{matcher.start(), matcher.end()});
                            rows.add(new Object[]{
                                    idx,
                                    matcher.group(0),
                                    matcher.groupCount() >= 1 ? safeGroup(matcher, 1) : "",
                                    matcher.groupCount() >= 2 ? safeGroup(matcher, 2) : "",
                                    matcher.start() + ".." + matcher.end()
                            });
                            if (!matchAll) break;
                        }
                        try {
                            replacedText = matchAll ? matcher.replaceAll(rep) : compiled.matcher(text).replaceFirst(rep);
                        } catch (Exception repEx) {
                            replacedText = Errors.describeRoot(repEx);
                        }
                    }
                } catch (CancellationException cancelled) {
                    return;
                } catch (Exception error) {
                    result = I18n.get("regex.failed", error.getMessage());
                }

                final String finalOut = result;
                final String finalRep = replacedText;
                SwingUtilities.invokeLater(() -> {
                    if (closed || ticket != generation.get()) return;
                    out.setText(finalOut);
                    replaceOut.setText(finalRep);
                    out.setCaretPosition(0);
                    replaceOut.setCaretPosition(0);
                    groupModel.setRowCount(0);
                    for (Object[] r : rows) groupModel.addRow(r);
                    countBadge.setBadge(rows.size() + " matches",
                            rows.isEmpty() ? Badges.Tone.NEUTRAL : Badges.Tone.ACCENT);
                    applyHighlights(input, spans, highlightTags);
                });
            });
        };

        debounce = new Timer(200, e -> doMatch.run());
        debounce.setRepeats(false);
        Runnable schedule = () -> {
            generation.incrementAndGet();
            if (task != null) task.cancel(true);
            if (!closed) debounce.restart();
        };

        pattern.addActionListener(e -> schedule.run());
        for (Component c : flags.getComponents()) {
            ((AbstractButton) c).addItemListener(e -> schedule.run());
        }
        input.getDocument().addDocumentListener(new SimpleDocListener(schedule));
        pattern.getDocument().addDocumentListener(new SimpleDocListener(schedule));
        replaceField.getDocument().addDocumentListener(new SimpleDocListener(schedule));
        schedule.run();

        return root;
    }

    private static String[] templateLabels() {
        String[] labels = new String[TEMPLATES.length];
        for (int i = 0; i < TEMPLATES.length; i++) {
            labels[i] = i == 0 ? I18n.get("codec.kit.regex.templates") : TEMPLATES[i][0];
        }
        return labels;
    }

    private static String safeGroup(Matcher m, int group) {
        String val = m.group(group);
        return val == null ? "" : val;
    }

    private static void applyHighlights(JTextArea input, List<int[]> spans, List<Object> tags) {
        Highlighter highlighter = input.getHighlighter();
        for (Object tag : tags) {
            highlighter.removeHighlight(tag);
        }
        tags.clear();
        Color bg = Tokens.blend(Tokens.accent(), Tokens.cardBackground(), Tokens.isDark() ? 0.65f : 0.78f);
        Highlighter.HighlightPainter painter = new DefaultHighlighter.DefaultHighlightPainter(bg);
        for (int[] span : spans) {
            if (span[0] < span[1]) {
                try {
                    tags.add(highlighter.addHighlight(span[0], span[1], painter));
                } catch (Exception ignored) {
                }
            }
        }
    }

    @Override
    public void closeResources() {
        closed = true;
        generation.incrementAndGet();
        if (debounce != null) debounce.stop();
        if (task != null) task.cancel(true);
        DaemonThreads.shutdownQuietly(executor);
    }

    private static final class InterruptibleCharSequence implements CharSequence {
        private final CharSequence delegate;
        InterruptibleCharSequence(CharSequence delegate) { this.delegate = delegate; }
        @Override public int length() { return delegate.length(); }
        @Override public char charAt(int index) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            return delegate.charAt(index);
        }
        @Override public CharSequence subSequence(int start, int end) {
            return new InterruptibleCharSequence(delegate.subSequence(start, end));
        }
        @Override public String toString() { return delegate.toString(); }
    }

    private static class SimpleDocListener implements javax.swing.event.DocumentListener {
        private final Runnable r;
        SimpleDocListener(Runnable r) { this.r = r; }
        public void insertUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
        public void removeUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
        public void changedUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
    }
}
