package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.TextDiffService;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 文本对比工作台：
 * 双侧接入 CodeEditor 行号与拖放、左右互换、语义新增/删除/未变统计徽章、可选折叠相同上下文与行底色高亮。
 */
public class TextDiffPanel extends ToolPanel implements ManagedResourceOwner {
    private static final int CONTEXT_RADIUS = 3;

    private final AtomicLong generation = new AtomicLong();
    private volatile SwingWorker<DiffOutcome, Void> worker;
    private volatile boolean closed;
    private StatusStrip statusStrip;

    public TextDiffPanel() {
        super(ToolCatalog.TEXT_DIFF);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        JTextArea leftArea = Fields.area(8, 20);
        leftArea.setText("Hello World\nJava is great\nWe love programming\nGood morning!");
        Card leftCard = Card.flush("原文本 (A)");
        leftCard.setContent(CodeEditor.wrap(leftArea, true).enableFileDrop(2_000_000, statusStrip::error));

        JTextArea rightArea = Fields.area(8, 20);
        rightArea.setText("Hello World\nKotlin is great\nWe love programming\nGood evening!\nHave a nice day!");
        Card rightCard = Card.flush("修改后文本 (B)");
        rightCard.setContent(CodeEditor.wrap(rightArea, true).enableFileDrop(2_000_000, statusStrip::error));

        JSplitPane inputSplit = Layouts.splitHorizontal(leftCard, rightCard, 0.5);

        JTextPane diffPane = new JTextPane();
        diffPane.setFont(Tokens.fontMono());
        diffPane.setEditable(false);
        diffPane.setBorder(KitBorders.padding(Tokens.SPACE_SM));

        JCheckBox ignoreCaseCheck = Fields.check("忽略大小写", false);
        JCheckBox ignoreSpaceCheck = Fields.check("忽略空白", false);
        JCheckBox onlyDiffCheck = Fields.check(I18n.get("codec.kit.diff.onlyDiff"), false);

        Badges.BadgeLabel addedBadge = Badges.success(I18n.get("codec.kit.diff.statsAdded", 0));
        Badges.BadgeLabel removedBadge = Badges.danger(I18n.get("codec.kit.diff.statsRemoved", 0));
        Badges.BadgeLabel sameBadge = Badges.neutral(I18n.get("codec.kit.diff.statsSame", 0));

        JButton swap = Buttons.snug(I18n.get("codec.kit.diff.swap"), WorkbenchIcons.swap());
        JButton compare = Buttons.primary("对比差异", WorkbenchIcons.play());
        JButton cancel = Buttons.secondary(I18n.get("devtools.cancel"), WorkbenchIcons.stop());
        cancel.setEnabled(false);
        JButton clear = Buttons.danger("清空", WorkbenchIcons.clear());

        Card resultCard = Card.flush("对比结果 ( + 新增, - 删除 )");
        resultCard.setContent(Fields.scroll(diffPane));
        resultCard.addHeaderStatus(addedBadge);
        resultCard.addHeaderStatus(removedBadge);
        resultCard.addHeaderStatus(sameBadge);

        resultCard.addHeaderAction(ignoreCaseCheck);
        resultCard.addHeaderAction(ignoreSpaceCheck);
        resultCard.addHeaderAction(onlyDiffCheck);
        resultCard.addHeaderAction(swap);
        resultCard.addHeaderAction(clear);
        resultCard.addHeaderAction(cancel);
        resultCard.addHeaderAction(compare);

        JSplitPane mainSplit = Layouts.splitVertical(inputSplit, resultCard, 0.38);
        root.add(mainSplit, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        swap.addActionListener(e -> {
            String left = leftArea.getText();
            leftArea.setText(rightArea.getText());
            rightArea.setText(left);
            compare.doClick();
        });

        compare.addActionListener(e -> {
            if (closed || worker != null) return;
            String before = leftArea.getText();
            String after = rightArea.getText();
            boolean ignoreCase = ignoreCaseCheck.isSelected();
            boolean ignoreSpace = ignoreSpaceCheck.isSelected();
            boolean onlyDiff = onlyDiffCheck.isSelected();

            SimpleAttributeSet deleteStyle = attributes(Tokens.danger(),
                    Tokens.blend(Tokens.danger(), Tokens.cardBackground(), Tokens.isDark() ? 0.80f : 0.90f));
            SimpleAttributeSet insertStyle = attributes(Tokens.success(),
                    Tokens.blend(Tokens.success(), Tokens.cardBackground(), Tokens.isDark() ? 0.80f : 0.90f));
            SimpleAttributeSet equalStyle = attributes(Tokens.foreground(), null);
            SimpleAttributeSet foldStyle = attributes(Tokens.mutedForeground(), null);

            long ticket = generation.incrementAndGet();
            compare.setEnabled(false);
            cancel.setEnabled(true);
            worker = new SwingWorker<>() {
                @Override
                protected DiffOutcome doInBackground() throws Exception {
                    List<TextDiffService.Entry> entries = new TextDiffService()
                            .compare(before, after, ignoreCase, ignoreSpace);
                    int added = 0, removed = 0, same = 0;
                    for (var entry : entries) {
                        switch (entry.kind()) {
                            case INSERT -> added++;
                            case DELETE -> removed++;
                            default -> same++;
                        }
                    }

                    boolean[] visible = computeVisibleMask(entries, onlyDiff);
                    DefaultStyledDocument document = new DefaultStyledDocument();
                    StringBuilder run = new StringBuilder();
                    SimpleAttributeSet runStyle = null;
                    boolean omitting = false;

                    for (int i = 0; i < entries.size(); i++) {
                        if (isCancelled()) return new DiffOutcome(document, added, removed, same);
                        if (!visible[i]) {
                            if (!omitting) {
                                flushRun(document, run, runStyle);
                                run.append("  ···\n");
                                runStyle = foldStyle;
                                omitting = true;
                            }
                            continue;
                        }
                        omitting = false;
                        var entry = entries.get(i);
                        SimpleAttributeSet targetStyle = entry.kind() == TextDiffService.Kind.DELETE
                                ? deleteStyle : entry.kind() == TextDiffService.Kind.INSERT ? insertStyle : equalStyle;
                        if (runStyle != null && runStyle != targetStyle) {
                            flushRun(document, run, runStyle);
                        }
                        runStyle = targetStyle;
                        run.append(entry.kind() == TextDiffService.Kind.DELETE ? "- "
                                        : entry.kind() == TextDiffService.Kind.INSERT ? "+ " : "  ")
                                .append(entry.line()).append('\n');
                    }
                    flushRun(document, run, runStyle);
                    return new DiffOutcome(document, added, removed, same);
                }

                @Override
                protected void done() {
                    if (closed || generation.get() != ticket) return;
                    try {
                        if (!isCancelled()) {
                            DiffOutcome outcome = get();
                            diffPane.setDocument(outcome.doc);
                            addedBadge.setBadge(I18n.get("codec.kit.diff.statsAdded", outcome.added), Badges.Tone.SUCCESS);
                            removedBadge.setBadge(I18n.get("codec.kit.diff.statsRemoved", outcome.removed), Badges.Tone.DANGER);
                            sameBadge.setBadge(I18n.get("codec.kit.diff.statsSame", outcome.same), Badges.Tone.NEUTRAL);
                        }
                    } catch (Exception error) {
                        statusStrip.error(I18n.get("diff.failed", Errors.describeRoot(error)));
                    } finally {
                        worker = null;
                        compare.setEnabled(true);
                        cancel.setEnabled(false);
                    }
                }
            };
            worker.execute();
        });

        cancel.addActionListener(e -> { if (worker != null) worker.cancel(true); });
        clear.addActionListener(e -> {
            generation.incrementAndGet();
            if (worker != null) worker.cancel(true);
            worker = null;
            compare.setEnabled(true);
            cancel.setEnabled(false);
            leftArea.setText("");
            rightArea.setText("");
            diffPane.setText("");
            addedBadge.setBadge(I18n.get("codec.kit.diff.statsAdded", 0), Badges.Tone.SUCCESS);
            removedBadge.setBadge(I18n.get("codec.kit.diff.statsRemoved", 0), Badges.Tone.DANGER);
            sameBadge.setBadge(I18n.get("codec.kit.diff.statsSame", 0), Badges.Tone.NEUTRAL);
            statusStrip.clear();
        });

        onlyDiffCheck.addActionListener(e -> compare.doClick());
        compare.doClick();

        return root;
    }

    private static boolean[] computeVisibleMask(List<TextDiffService.Entry> entries, boolean onlyDiff) {
        int n = entries.size();
        boolean[] mask = new boolean[n];
        if (!onlyDiff) {
            java.util.Arrays.fill(mask, true);
            return mask;
        }
        for (int i = 0; i < n; i++) {
            if (entries.get(i).kind() != TextDiffService.Kind.EQUAL) {
                int from = Math.max(0, i - CONTEXT_RADIUS);
                int to = Math.min(n - 1, i + CONTEXT_RADIUS);
                for (int j = from; j <= to; j++) {
                    mask[j] = true;
                }
            }
        }
        return mask;
    }

    private static void flushRun(DefaultStyledDocument doc, StringBuilder run, SimpleAttributeSet style) throws Exception {
        if (run.length() > 0 && style != null) {
            doc.insertString(doc.getLength(), run.toString(), style);
            run.setLength(0);
        }
    }

    private static SimpleAttributeSet attributes(Color fg, Color bg) {
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setForeground(attributes, fg);
        if (bg != null) {
            StyleConstants.setBackground(attributes, bg);
        }
        StyleConstants.setFontFamily(attributes, Tokens.fontMono().getFamily());
        return attributes;
    }

    @Override
    public void closeResources() {
        closed = true;
        generation.incrementAndGet();
        SwingWorker<?, ?> current = worker;
        if (current != null) current.cancel(true);
    }

    private record DiffOutcome(StyledDocument doc, int added, int removed, int same) {
    }
}
