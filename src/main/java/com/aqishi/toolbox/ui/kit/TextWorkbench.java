package com.aqishi.toolbox.ui.kit;

import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.util.*;

import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

import javax.swing.*;

/**
 * Shared offline-tool UI: EDT snapshots, cancellable background computation, bounded files and
 * atomic output.
 */
public final class TextWorkbench extends JPanel implements ManagedResourceOwner {
    public final JTextArea input = Fields.area(12, 45);
    public final JTextArea output = Fields.output(12, 45);
    private final JButton run = Buttons.primary(I18n.get("devtools.run"));
    private final JButton cancel = Buttons.secondary(I18n.get("devtools.cancel"));
    private final JButton copy = Buttons.snug(I18n.get("devtools.copy"));
    private final JButton save = Buttons.snug(I18n.get("devtools.save"));
    private final JLabel status = Fields.caption(" ");
    private final JSplitPane editorSplit;
    private SwingWorker<String, Void> worker;

    public TextWorkbench(JComponent settings, Supplier<Callable<String>> task, String sample) {
        super(new BorderLayout(Tokens.SPACE_MD, Tokens.SPACE_MD));
        setOpaque(false);
        JPanel heading = Layouts.box(0, Tokens.SPACE_SM);
        heading.add(Fields.scrollVertical(settings), BorderLayout.CENTER);
        heading.setPreferredSize(
                new Dimension(0, Math.min(170, settings.getPreferredSize().height + 12)));
        JButton example = Buttons.snug(I18n.get("devtools.sample"));
        example.addActionListener(e -> input.setText(sample));
        JButton open = Buttons.snug(I18n.get("devtools.open"));
        open.addActionListener(e -> load());
        copy.addActionListener(e -> {
            UIUtils.copyToClipboard(output.getText());
            setStatus(localized("devtools.copied", "Result copied to clipboard"), Tokens.success());
        });
        save.addActionListener(e -> saveOutput());
        output.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { updateOutputActions(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { updateOutputActions(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { updateOutputActions(); }
        });
        updateOutputActions();
        Card source = Card.flush(I18n.get("devtools.input"));
        source.setContent(Fields.scroll(input));
        source.addHeaderAction(open);
        source.addHeaderAction(example);
        Card result = Card.flush(I18n.get("devtools.output"));
        result.setContent(Fields.scroll(output));
        result.addHeaderAction(copy);
        result.addHeaderAction(save);
        source.setMinimumSize(new Dimension(180, 100));
        result.setMinimumSize(new Dimension(180, 100));
        add(heading, BorderLayout.NORTH);
        editorSplit = Layouts.splitHorizontal(source, result, 0.5, 0.5);
        add(editorSplit, BorderLayout.CENTER);
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                updateEditorOrientation();
            }
        });
        JPanel actions = Layouts.box();
        actions.add(status);
        actions.add(Layouts.wrapRow(cancel, run), BorderLayout.EAST);
        add(actions, BorderLayout.SOUTH);
        cancel.setEnabled(false);
        cancel.addActionListener(
                e -> {
                    if (worker != null) worker.cancel(true);
                });
        run.addActionListener(
                e -> {
                    try {
                        execute(task.get());
                    } catch (Exception error) {
                        setStatus(Errors.describeRoot(error), Tokens.danger());
                    }
                });
        input.setText(sample);
    }

    @Override
    public void doLayout() {
        updateEditorOrientation();
        super.doLayout();
    }

    private void execute(Callable<String> action) {
        if (worker != null) return;
        run.setEnabled(false);
        cancel.setEnabled(true);
        setStatus(I18n.get("devtools.working"), Tokens.mutedForeground());
        worker =
                new SwingWorker<>() {
                    protected String doInBackground() throws Exception {
                        return action.call();
                    }

                    protected void done() {
                        try {
                            if (!isCancelled()) {
                                output.setText(get());
                                output.setCaretPosition(0);
                                setStatus(I18n.get("devtools.done"), Tokens.success());
                            } else {
                                setStatus(I18n.get("devtools.cancelled"), Tokens.warning());
                            }
                        } catch (Exception error) {
                            setStatus(Errors.describeRoot(error), Tokens.danger());
                            status.setToolTipText(status.getText());
                        } finally {
                            worker = null;
                            run.setEnabled(true);
                            cancel.setEnabled(false);
                        }
                    }
                };
        worker.execute();
    }

    private void load() {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path path = chooser.getSelectedFile().toPath();
        try {
            if (Files.size(path) > 2_000_000)
                throw new IllegalArgumentException(I18n.get("devtools.inputLimit"));
            input.setText(Files.readString(path));
        } catch (Exception error) {
            UIUtils.error(this, Errors.describeRoot(error));
        }
    }

    private void saveOutput() {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path path = chooser.getSelectedFile().toPath();
        if (Files.exists(path)
                && !UIUtils.confirm(
                        this, I18n.get("devtools.overwrite"), I18n.get("devtools.save"))) return;
        try {
            new com.aqishi.toolbox.vault.AtomicFiles()
                    .write(path, output.getText().getBytes(StandardCharsets.UTF_8));
            setStatus(localized("devtools.saved", "Result saved"), Tokens.success());
        } catch (Exception error) {
            UIUtils.error(this, Errors.describeRoot(error));
        }
    }

    private void updateOutputActions() {
        boolean hasOutput = !output.getText().isBlank();
        copy.setEnabled(hasOutput);
        save.setEnabled(hasOutput);
    }

    /** 窄窗口把左右双栏改为上下双栏，避免两个文本区同时被压到不可用。 */
    private void updateEditorOrientation() {
        if (editorSplit == null || getWidth() <= 0) return;
        int orientation = getWidth() < 720
                ? JSplitPane.VERTICAL_SPLIT
                : JSplitPane.HORIZONTAL_SPLIT;
        if (editorSplit.getOrientation() == orientation) return;
        editorSplit.setOrientation(orientation);
        editorSplit.setResizeWeight(0.5);
        SwingUtilities.invokeLater(() -> editorSplit.setDividerLocation(0.5));
        revalidate();
        repaint();
    }

    private void setStatus(String text, Color color) {
        status.setText(text);
        status.setForeground(color);
        status.setToolTipText(text);
    }

    private static String localized(String key, String fallback) {
        String value = I18n.get(key);
        return value == null || value.equals(key) ? fallback : value;
    }

    @Override
    public void closeResources() {
        if (worker != null) worker.cancel(true);
    }
}
