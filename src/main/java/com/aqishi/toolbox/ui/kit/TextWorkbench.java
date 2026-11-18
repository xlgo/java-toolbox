package com.aqishi.toolbox.ui.kit;

import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.util.*;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * 共享文本/诊断工作台组件：EDT 快照、可取消后台任务、文件拖放导入、可选实时防抖、可选结构化双视图。
 *
 * <p>保留 {@link #input} 与 {@link #output} 公开字段及既有按钮文案，全面升级交互与视觉。</p>
 */
public final class TextWorkbench extends JPanel implements ManagedResourceOwner {
    public final JTextArea input = Fields.area(12, 45);
    public final JTextArea output = Fields.output(12, 45);
    private final JButton run = Buttons.primary(I18n.get("devtools.run"), WorkbenchIcons.play());
    private final JButton cancel = Buttons.secondary(I18n.get("devtools.cancel"), WorkbenchIcons.stop());
    private final JButton copy = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
    private final JButton save = Buttons.snug(I18n.get("devtools.save"), WorkbenchIcons.download());
    private final JCheckBox liveCheck = Fields.check(I18n.get("kit.workbench.live"), false);
    private final StatusStrip statusStrip = new StatusStrip();
    private final JSplitPane editorSplit;
    private final CodeEditor inputEditor;
    private final CodeEditor outputEditor;
    private final Card resultCard;
    private JPanel resultDeck;
    private JToggleButton structuredToggle;
    private JPanel structuredWrapper;
    private final Supplier<Callable<String>> taskSupplier;
    private final Timers.Debouncer liveDebouncer;
    private Consumer<String> resultListener;
    private Consumer<Path> customFileLoader;
    private SwingWorker<String, Void> worker;
    private int generation;
    private boolean liveEnabled;

    public TextWorkbench(JComponent settings, Supplier<Callable<String>> task, String sample) {
        super(new BorderLayout(Tokens.SPACE_MD, Tokens.SPACE_MD));
        setOpaque(false);
        this.taskSupplier = task;
        this.liveDebouncer = new Timers.Debouncer(320, () -> {
            if (liveEnabled && liveCheck.isSelected() && worker == null && !input.getText().isBlank()) {
                triggerRun();
            }
        });

        JButton example = Buttons.snug(I18n.get("devtools.sample"));
        example.addActionListener(e -> {
            input.setText(sample == null ? "" : sample);
            input.setCaretPosition(0);
        });
        JButton paste = Buttons.snug(I18n.get("kit.workbench.paste"), WorkbenchIcons.paste());
        paste.addActionListener(e -> {
            try {
                var contents = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
                if (contents != null && contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                    input.setText((String) contents.getTransferData(DataFlavor.stringFlavor));
                    input.setCaretPosition(0);
                }
            } catch (Exception error) {
                statusStrip.error(Errors.describeRoot(error));
            }
        });
        JButton clear = Buttons.snug(I18n.get("kit.workbench.clear"), WorkbenchIcons.clear());
        clear.addActionListener(e -> {
            input.setText("");
            output.setText("");
            statusStrip.clear();
            if (resultListener != null) {
                resultListener.accept("");
            }
        });
        JButton open = Buttons.snug(I18n.get("devtools.open"), WorkbenchIcons.folder());
        open.addActionListener(e -> load());

        Buttons.bindCopy(copy, output::getText, statusStrip);
        save.addActionListener(e -> saveOutput());
        output.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { updateOutputActions(); }
            @Override public void removeUpdate(DocumentEvent e) { updateOutputActions(); }
            @Override public void changedUpdate(DocumentEvent e) { updateOutputActions(); }
        });
        updateOutputActions();

        inputEditor = CodeEditor.wrap(input, true)
                .enableFileDrop(2_000_000, statusStrip::error);
        outputEditor = CodeEditor.wrap(output, true);

        Card source = Card.flush(I18n.get("devtools.input"));
        source.setContent(inputEditor);
        source.addHeaderAction(open);
        source.addHeaderAction(paste);
        source.addHeaderAction(example);
        source.addHeaderAction(clear);

        resultCard = Card.flush(I18n.get("devtools.output"));
        resultCard.setContent(outputEditor);
        resultCard.addHeaderAction(copy);
        resultCard.addHeaderAction(save);

        source.setMinimumSize(new Dimension(180, 100));
        resultCard.setMinimumSize(new Dimension(180, 100));

        if (settings != null && settings.getComponentCount() > 0) {
            JPanel heading = Layouts.box(0, Tokens.SPACE_SM);
            heading.add(settings, BorderLayout.CENTER);
            add(heading, BorderLayout.NORTH);
        }

        editorSplit = Layouts.splitHorizontal(source, resultCard, 0.5, 0.5);
        add(editorSplit, BorderLayout.CENTER);
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent event) {
                updateEditorOrientation();
            }
        });

        liveCheck.setToolTipText(I18n.get("kit.workbench.liveTip"));
        liveCheck.setVisible(false);
        liveCheck.addActionListener(e -> {
            if (liveCheck.isSelected() && !input.getText().isBlank()) {
                triggerRun();
            }
        });

        run.setToolTipText(I18n.get("kit.workbench.runTip"));
        cancel.setEnabled(false);
        cancel.addActionListener(e -> {
            if (worker != null) {
                worker.cancel(true);
            }
        });
        run.addActionListener(e -> triggerRun());

        JPanel actions = Layouts.box(Tokens.SPACE_MD, 0);
        actions.add(statusStrip, BorderLayout.CENTER);
        actions.add(Layouts.wrapRow(liveCheck, cancel, run), BorderLayout.EAST);
        add(actions, BorderLayout.SOUTH);

        installShortcuts();
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { if (liveEnabled) liveDebouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { if (liveEnabled) liveDebouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { if (liveEnabled) liveDebouncer.trigger(); }
        });

        input.setText(sample);
        input.setCaretPosition(0);
    }

    /** 启用实时防抖自动运行开关 */
    public TextWorkbench enableLive(boolean selectedByDefault) {
        this.liveEnabled = true;
        this.liveCheck.setVisible(true);
        this.liveCheck.setSelected(selectedByDefault);
        if (selectedByDefault && !input.getText().isBlank()) {
            SwingUtilities.invokeLater(this::triggerRun);
        }
        return this;
    }

    /** 挂载结构化结果视图，同时保留原始 {@link #output} 文本切换以兼顾原始复制/导出及自动化契约 */
    public TextWorkbench setStructuredResultView(String tabTitle, JComponent structuredView) {
        if (structuredView == null) {
            return this;
        }
        String resolvedTitle = (tabTitle == null || tabTitle.isBlank())
                ? I18n.get("kit.workbench.structuredTab")
                : tabTitle;
        if (resultDeck == null) {
            CardLayout deckLayout = new CardLayout();
            resultDeck = new JPanel(deckLayout);
            resultDeck.setOpaque(false);
            structuredWrapper = new JPanel(new BorderLayout());
            structuredWrapper.setOpaque(false);
            structuredWrapper.add(structuredView, BorderLayout.CENTER);
            resultDeck.add(structuredWrapper, "STRUCTURED");
            resultDeck.add(outputEditor, "RAW");

            structuredToggle = Buttons.toggle(resolvedTitle, true);
            JToggleButton rawToggle = Buttons.toggle(I18n.get("kit.workbench.rawTab"), false);
            ButtonGroup group = new ButtonGroup();
            group.add(structuredToggle);
            group.add(rawToggle);
            structuredToggle.addActionListener(e -> deckLayout.show(resultDeck, "STRUCTURED"));
            rawToggle.addActionListener(e -> deckLayout.show(resultDeck, "RAW"));

            resultCard.addHeaderAction(structuredToggle);
            resultCard.addHeaderAction(rawToggle);
            resultCard.setContent(resultDeck);
            deckLayout.show(resultDeck, "STRUCTURED");
        } else {
            structuredWrapper.removeAll();
            structuredWrapper.add(structuredView, BorderLayout.CENTER);
            if (structuredToggle != null) {
                structuredToggle.setText(resolvedTitle);
            }
        }
        resultCard.revalidate();
        resultCard.repaint();
        return this;
    }

    /** 注册结构化结果刷新回调 */
    public TextWorkbench onResult(Consumer<String> listener) {
        this.resultListener = listener;
        return this;
    }

    /** 覆盖「打开/拖放文件」的读取行为（如用于直接读取二进制 .pb 文件） */
    public TextWorkbench setFileLoader(Consumer<Path> loader) {
        this.customFileLoader = loader;
        if (loader != null) {
            DropZones.installSingleFileDrop(input, loader);
        }
        return this;
    }

    /** 暴露输入改动监听器给需要同步响应的子类面板 */
    public void triggerRunNow() {
        triggerRun();
    }

    public StatusStrip getStatusStrip() {
        return statusStrip;
    }

    private void installShortcuts() {
        int mask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, mask);
        Action runAction = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                triggerRun();
            }
        };
        input.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "devtools.run");
        input.getActionMap().put("devtools.run", runAction);
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(ctrlEnter, "devtools.run");
        getActionMap().put("devtools.run", runAction);
    }

    private void triggerRun() {
        try {
            execute(taskSupplier.get());
        } catch (Exception error) {
            statusStrip.error(Errors.describeRoot(error));
        }
    }

    @Override
    public void doLayout() {
        updateEditorOrientation();
        super.doLayout();
    }

    private void execute(Callable<String> action) {
        if (worker != null) {
            worker.cancel(true);
        }
        final int runGen = ++generation;
        run.setEnabled(false);
        cancel.setEnabled(true);
        statusStrip.info(I18n.get("devtools.working"));
        worker = new SwingWorker<>() {
            @Override
            protected String doInBackground() throws Exception {
                return action.call();
            }

            @Override
            protected void done() {
                if (runGen != generation) {
                    return;
                }
                try {
                    if (!isCancelled()) {
                        String res = get();
                        output.setText(res);
                        output.setCaretPosition(0);
                        if (resultListener != null) {
                            resultListener.accept(res);
                        }
                        statusStrip.success(I18n.get("devtools.done"));
                    } else {
                        statusStrip.warn(I18n.get("devtools.cancelled"));
                    }
                } catch (Exception error) {
                    statusStrip.error(Errors.describeRoot(error));
                } finally {
                    if (runGen == generation) {
                        worker = null;
                        run.setEnabled(true);
                        cancel.setEnabled(false);
                    }
                }
            }
        };
        worker.execute();
    }

    private void load() {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path path = chooser.getSelectedFile().toPath();
        if (customFileLoader != null) {
            customFileLoader.accept(path);
            return;
        }
        try {
            if (Files.size(path) > 2_000_000)
                throw new IllegalArgumentException(I18n.get("devtools.inputLimit"));
            input.setText(Files.readString(path, StandardCharsets.UTF_8));
            input.setCaretPosition(0);
        } catch (Exception error) {
            statusStrip.error(Errors.describeRoot(error));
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
            statusStrip.success(localized("devtools.saved", "Saved"));
        } catch (Exception error) {
            statusStrip.error(Errors.describeRoot(error));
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

    private static String localized(String key, String fallback) {
        String value = I18n.get(key);
        return value == null || value.equals(key) ? fallback : value;
    }

    @Override
    public void closeResources() {
        liveDebouncer.cancel();
        if (worker != null) worker.cancel(true);
    }
}
