package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.StructuredDiff;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * 结构化差异对比工作台（JSON / YAML）：
 * 支持折叠配置卡、CodeEditor 行号与拖放、左右互换、变更关键字过滤、语义着色及异步代次保护。
 */
public final class StructuredDiffPanel extends ToolPanel implements ManagedResourceOwner {

    private final AtomicLong generation = new AtomicLong();
    private SwingWorker<?, ?> worker;
    private StatusStrip statusStrip;

    public StructuredDiffPanel() {
        super(ToolCatalog.STRUCTURED_DIFF);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        JTextArea left = Fields.area(10, 35);
        JTextArea right = Fields.area(10, 35);
        left.setText("{\"users\":[{\"id\":1,\"name\":\"Alice\"}],\"time\":1}");
        right.setText("{\"time\":2,\"users\":[{\"id\":1,\"name\":\"Bob\"}]}");

        JComboBox<String> format = Fields.combo(new String[]{"JSON", "YAML"}, 100);
        JTextField ignored = Fields.text("$.time");
        JTextField key = Fields.text("id");

        FormGrid options = new FormGrid();
        options.row(I18n.get("structured.format"), format);
        options.row(I18n.get("structured.ignore"), ignored);
        options.row(I18n.get("structured.key"), key);
        options.fullRow(Fields.note(I18n.get("structured.hint")));

        Card optionsCard = Card.collapsible(I18n.get("structured.format"));
        optionsCard.setContent(options);

        Card a = Card.flush(I18n.get("structured.before"));
        a.setContent(CodeEditor.wrap(left, true).enableFileDrop(2_000_000, statusStrip::error));
        Card b = Card.flush(I18n.get("structured.after"));
        b.setContent(CodeEditor.wrap(right, true).enableFileDrop(2_000_000, statusStrip::error));

        var model = new DefaultTableModel(
                new Object[]{
                        I18n.get("structured.path"),
                        I18n.get("structured.kind"),
                        I18n.get("structured.before"),
                        I18n.get("structured.after")
                }, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        Tables.style(table);
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);
        table.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                setFont(Tokens.fontMono());
                return comp;
            }
        });
        table.getColumnModel().getColumn(1).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean foc, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, foc, r, c);
                setHorizontalAlignment(CENTER);
                if (!sel && v != null) {
                    String s = v.toString();
                    if (I18n.get("structured.added").equals(s)) {
                        setForeground(Tokens.success());
                    } else if (I18n.get("structured.removed").equals(s)) {
                        setForeground(Tokens.danger());
                    } else {
                        setForeground(Tokens.warning());
                    }
                    setFont(Tokens.fontBodyStrong());
                }
                return comp;
            }
        });

        JTextArea detail = Fields.output(3, 30);
        table.getSelectionModel().addListSelectionListener(e -> {
            int r = table.getSelectedRow();
            if (r >= 0) {
                r = table.convertRowIndexToModel(r);
                detail.setText(model.getValueAt(r, 0) + "\n- " + model.getValueAt(r, 2) + "\n+ " + model.getValueAt(r, 3));
            }
        });

        JTextField filterField = Fields.text("", I18n.get("codec.kit.struct.filterPlaceholder"));
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent e) { applyFilter(); }
            private void applyFilter() {
                String q = filterField.getText().trim();
                sorter.setRowFilter(q.isEmpty() ? null : RowFilter.regexFilter("(?i)" + Pattern.quote(q)));
            }
        });

        Badges.BadgeLabel countBadge = Badges.neutral("0");
        JButton swapBtn = Buttons.snug(I18n.get("codec.kit.diff.swap"), WorkbenchIcons.swap());
        JButton run = Buttons.primary(I18n.get("devtools.run"), WorkbenchIcons.play());
        JButton cancel = Buttons.secondary(I18n.get("devtools.cancel"), WorkbenchIcons.stop());
        cancel.setEnabled(false);
        JButton copy = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());

        optionsCard.addHeaderStatus(countBadge);
        optionsCard.addHeaderAction(swapBtn);
        optionsCard.addHeaderAction(copy);
        optionsCard.addHeaderAction(cancel);
        optionsCard.addHeaderAction(run);

        swapBtn.addActionListener(e -> {
            String temp = left.getText();
            left.setText(right.getText());
            right.setText(temp);
            run.doClick();
        });

        run.addActionListener(e -> {
            long ticket = generation.incrementAndGet();
            if (worker != null && !worker.isDone()) worker.cancel(true);

            String aa = left.getText();
            String bb = right.getText();
            String id = key.getText();
            boolean yaml = format.getSelectedIndex() == 1;
            Set<String> skip = new HashSet<>(Arrays.asList(ignored.getText().split("\\s*[,\\r\\n]\\s*")));
            run.setEnabled(false);
            cancel.setEnabled(true);

            SwingWorker<java.util.List<StructuredDiff.Change>, Void> job = new SwingWorker<>() {
                @Override
                protected java.util.List<StructuredDiff.Change> doInBackground() throws Exception {
                    return new StructuredDiff().compare(aa, bb, yaml, skip, id);
                }

                @Override
                protected void done() {
                    if (ticket != generation.get()) return;
                    try {
                        if (!isCancelled()) {
                            var changes = get();
                            model.setRowCount(0);
                            detail.setText("");
                            for (var c : changes) {
                                model.addRow(new Object[]{
                                        c.path(),
                                        I18n.get("structured." + c.kind()),
                                        c.before(),
                                        c.after()
                                });
                            }
                            String msg = I18n.get("structured.count", changes.size());
                            countBadge.setBadge(String.valueOf(changes.size()),
                                    changes.isEmpty() ? Badges.Tone.SUCCESS : Badges.Tone.ACCENT);
                            statusStrip.info(msg);
                        }
                    } catch (Exception error) {
                        statusStrip.error(Errors.describeRoot(error));
                    } finally {
                        run.setEnabled(true);
                        cancel.setEnabled(false);
                        worker = null;
                    }
                }
            };
            worker = job;
            job.execute();
        });

        cancel.addActionListener(e -> {
            generation.incrementAndGet();
            if (worker != null) worker.cancel(true);
        });
        copy.addActionListener(e -> {
            StringBuilder text = new StringBuilder();
            for (int r = 0; r < model.getRowCount(); r++) {
                text.append(model.getValueAt(r, 0)).append('\t')
                        .append(model.getValueAt(r, 1)).append('\t')
                        .append(model.getValueAt(r, 2)).append('\t')
                        .append(model.getValueAt(r, 3)).append('\n');
            }
            Buttons.copyWithFeedback(copy, text.toString(), statusStrip);
        });

        Card tableCard = Card.flush(I18n.get("structured.path"));
        tableCard.addHeaderAction(filterField);
        tableCard.setContent(Fields.scroll(table));

        root.add(optionsCard, BorderLayout.NORTH);
        root.add(Layouts.splitVertical(
                Layouts.splitHorizontal(a, b, 0.5, 0.5),
                Layouts.splitVertical(tableCard, Fields.scroll(detail), 0.72, 0.72),
                0.48, 0.48), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    @Override
    public void closeResources() {
        generation.incrementAndGet();
        if (worker != null) worker.cancel(true);
    }
}
