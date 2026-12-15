package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Enumeration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 折叠树式格式化面板（JSON / XML）的共同骨架：
 * 后台单次异步解析，同时提供「结构树（搜索/展开/折叠/双击复制）」与「美化源码 / 压缩文本」多视图及错误行高亮定位。
 */
public abstract class AbstractTreeFormatPanel extends ToolPanel implements ManagedResourceOwner {

    private static final Pattern LINE_NUMBER_PATTERN = Pattern.compile("(?i)(?:line|行)[:\\s#]*(\\d+)");

    protected JTextArea inputArea;
    protected CodeEditor inputEditor;
    protected JTree prettyTree;
    protected JTextArea prettyOutputArea;
    protected JTextPane compactPane;
    protected JButton prettyBtn;
    protected StatusStrip statusStrip;
    private JButton copy;
    private String prettyResult = "";
    private String compactResult = "";
    private int revision;
    private int prettyRevision = -1;
    private int compactRevision = -1;
    private final List<Runnable> labels = new ArrayList<>();

    private JPanel outputDeck;
    private CardLayout outputDeckLayout;
    private JToggleButton treeModeBtn;
    private JToggleButton textModeBtn;
    private JToggleButton compactModeBtn;
    private int selectedOutputIndex;
    private JTextField treeSearchField;
    private JButton returnBtn;
    private String returnToolId = null;
    private SwingWorker<?, ?> formatWorker;
    private int formatGeneration;
    private int initialFormatGeneration;
    private String initialInput;

    protected AbstractTreeFormatPanel(ToolDescriptor descriptor) {
        super(descriptor);
    }

    protected abstract String defaultInput();

    protected abstract String treeRootLabel();

    protected final String parseErrorPrefix() {
        return I18n.get("codec.kit.format.error", treeRootLabel()) + " ";
    }

    protected final void localize(Runnable update) {
        labels.add(update);
        update.run();
    }

    @Override
    public void onLocaleChanged() {
        labels.forEach(Runnable::run);
    }

    protected abstract void buildTree(String source) throws Exception;

    protected DefaultMutableTreeNode buildTreeRoot(String source) throws Exception {
        return null;
    }

    protected abstract String prettyText(String source) throws Exception;

    protected abstract String compactText(String source) throws Exception;

    protected void addExtraActions(ActionBar bar) {
    }

    protected void onFormattingSucceeded(String prettySource) {
    }

    @Override
    protected final JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        labels.clear();
        prettyResult = compactResult = "";
        prettyRevision = compactRevision = -1;
        prettyBtn = Buttons.primary("", WorkbenchIcons.play());
        JButton compact = Buttons.secondary("");
        copy = Buttons.ghost("", WorkbenchIcons.copy());
        copy.setEnabled(false);
        JButton clear = Buttons.ghost("", WorkbenchIcons.clear());
        returnBtn = Buttons.ghost("");
        returnBtn.setVisible(false);

        returnBtn.addActionListener(e -> {
            if (returnToolId != null) {
                com.aqishi.toolbox.ui.MainFrame mainFrame = com.aqishi.toolbox.ui.MainFrame.getMainFrame(root);
                if (mainFrame != null) {
                    mainFrame.selectTool(returnToolId);
                }
                returnBtn.setVisible(false);
                returnToolId = null;
            }
        });

        inputArea = Fields.area(8, 40);
        inputArea.setText(defaultInput());
        inputArea.setCaretPosition(0);
        initialInput = inputArea.getText();
        inputEditor = CodeEditor.wrap(inputArea, true).withWrapControl()
                .enableFileDrop(2_000_000, statusStrip::error);
        inputArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { edited(); }
            @Override public void removeUpdate(DocumentEvent e) { edited(); }
            @Override public void changedUpdate(DocumentEvent e) { edited(); }
            private void edited() {
                revision++;
                copy.setEnabled(false);
            }
        });

        // Ctrl+Enter 快捷触发美化
        inputArea.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), "formatNow");
        inputArea.getActionMap().put("formatNow", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                runFormatAsync(false);
            }
        });

        // 1. 可折叠结构树卡片（含搜索与全部展开/折叠）
        prettyTree = new JTree(new DefaultMutableTreeNode(treeRootLabel()));
        prettyTree.setFont(UIUtils.monoFont());
        prettyTree.putClientProperty("JTree.lineStyle", "None");
        prettyTree.setRootVisible(true);
        prettyTree.setShowsRootHandles(true);
        prettyTree.setRowHeight(22);
        prettyTree.setCellRenderer(new CodeTreeCellRenderer());
        prettyTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    copySelectedTreeNode();
                }
            }
        });

        treeSearchField = Fields.text("", I18n.get("codec.kit.searchTree"));
        treeSearchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { selectFirstMatchingTreeNode(); }
            @Override public void removeUpdate(DocumentEvent e) { selectFirstMatchingTreeNode(); }
            @Override public void changedUpdate(DocumentEvent e) { selectFirstMatchingTreeNode(); }
        });
        JButton expandAllBtn = Buttons.snug(I18n.get("codec.kit.expandAll"));
        JButton collapseAllBtn = Buttons.snug(I18n.get("codec.kit.collapseAll"));
        expandAllBtn.addActionListener(e -> expandAll(true));
        collapseAllBtn.addActionListener(e -> expandAll(false));

        treeSearchField.putClientProperty("JTextField.leadingIcon", WorkbenchIcons.search());
        treeSearchField.putClientProperty("JTextField.showClearButton", true);
        ActionBar search = toolsRow();
        search.left(treeSearchField).right(expandAllBtn).right(collapseAllBtn);
        JPanel treeView = Layouts.box();
        treeView.add(search, BorderLayout.NORTH);
        treeView.add(Fields.scroll(prettyTree), BorderLayout.CENTER);

        // 2. 美化源码文本卡片
        prettyOutputArea = Fields.output(8, 40);
        CodeEditor prettyTextEditor = CodeEditor.wrap(prettyOutputArea, true).withWrapControl();

        // 3. 压缩文本卡片
        compactPane = new JTextPane();
        compactPane.setEditable(false);
        compactPane.setFont(UIUtils.monoFont());
        compactPane.setMargin(new Insets(Tokens.SPACE_SM, Tokens.SPACE_MD, Tokens.SPACE_SM, Tokens.SPACE_MD));

        outputDeckLayout = new CardLayout();
        outputDeck = new JPanel(outputDeckLayout);
        outputDeck.setOpaque(false);
        outputDeck.add(treeView, "TREE");
        outputDeck.add(prettyTextEditor, "TEXT");
        outputDeck.add(Fields.scroll(compactPane), "COMPACT");

        treeModeBtn = viewButton();
        textModeBtn = viewButton();
        compactModeBtn = viewButton();
        ButtonGroup viewGroup = new ButtonGroup();
        viewGroup.add(treeModeBtn);
        viewGroup.add(textModeBtn);
        viewGroup.add(compactModeBtn);
        treeModeBtn.addActionListener(e -> showResult(0));
        textModeBtn.addActionListener(e -> showResult(1));
        compactModeBtn.addActionListener(e -> showResult(2));

        ActionBar views = toolsRow();
        views.left(treeModeBtn).left(textModeBtn).left(compactModeBtn).right(copy);
        JPanel outputPanel = Layouts.box();
        outputPanel.add(Layouts.stack(0, views, new Card.Hairline()), BorderLayout.NORTH);
        outputPanel.add(outputDeck, BorderLayout.CENTER);
        Card outputCard = Card.plain().setFlush(true).setContent(outputPanel);
        selectOutputView(0);

        Card inputCard = Card.flush("");
        inputCard.addHeaderAction(clear).addHeaderAction(compact).addHeaderAction(prettyBtn);
        ActionBar transforms = toolsRow();
        addExtraActions(transforms);
        inputCard.getContent().add(transforms, BorderLayout.NORTH);
        inputCard.getContent().add(inputEditor, BorderLayout.CENTER);
        inputCard.setMinimumSize(new Dimension(350, 176));
        outputCard.setMinimumSize(new Dimension(350, 158));
        localize(() -> {
            String title = I18n.get("codec.kit.format.input", treeRootLabel());
            inputCard.setTitle(title);
            inputArea.getAccessibleContext().setAccessibleName(title);
            prettyBtn.setText(I18n.get("codec.kit.format.pretty"));
            prettyBtn.setToolTipText(prettyBtn.getText() + " (Ctrl+Enter)");
            compact.setText(I18n.get("codec.kit.format.minify"));
            copy.setText(I18n.get("devtools.copy"));
            clear.setText(I18n.get("devtools.clear"));
            treeModeBtn.setText(I18n.get("codec.kit.format.tree"));
            textModeBtn.setText(I18n.get("codec.kit.format.source"));
            compactModeBtn.setText(I18n.get("codec.kit.format.minified"));
            expandAllBtn.setText(I18n.get("codec.kit.expandAll"));
            collapseAllBtn.setText(I18n.get("codec.kit.collapseAll"));
            String filter = I18n.get("codec.kit.searchTree");
            treeSearchField.putClientProperty("JTextField.placeholderText", filter);
            treeSearchField.getAccessibleContext().setAccessibleName(filter);
            inputEditor.refreshLabels();
            prettyTextEditor.refreshLabels();
        });
        root.add(returnBtn, BorderLayout.NORTH);
        root.add(Layouts.adaptiveSplit(inputCard, outputCard, 750, 0.5, 0.52), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        prettyBtn.addActionListener(e -> runFormatAsync(false));
        compact.addActionListener(e -> runFormatAsync(true));
        Buttons.bindCopy(copy, this::visibleResult, statusStrip);

        clear.addActionListener(e -> {
            formatGeneration++;
            cancelWorker();
            inputArea.setText("");
            inputEditor.clearErrorHighlight();
            prettyOutputArea.setText("");
            compactPane.setText("");
            prettyResult = compactResult = "";
            prettyRevision = compactRevision = -1;
            copy.setEnabled(false);
            treeSearchField.setText("");
            prettyTree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode(treeRootLabel())));
            statusStrip.clear();
        });

        runFormatAsync(false);
        initialFormatGeneration = formatGeneration;
        return root;
    }

    private static ActionBar toolsRow() {
        ActionBar row = new ActionBar();
        row.setBorder(BorderFactory.createEmptyBorder(Tokens.SPACE_SM, Tokens.SPACE_MD,
                Tokens.SPACE_SM, Tokens.SPACE_MD));
        return row;
    }

    private static JToggleButton viewButton() {
        JToggleButton button = new JToggleButton();
        button.setFont(Tokens.fontBodyStrong());
        button.putClientProperty("JButton.buttonType", "tab");
        button.putClientProperty("JComponent.minimumWidth", 0);
        button.setMargin(new Insets(2, Tokens.SPACE_SM, 2, Tokens.SPACE_SM));
        return button;
    }

    private String visibleResult() {
        return selectedOutputIndex == 2 ? compactResult : prettyResult;
    }

    private void showResult(int index) {
        // 已缓存的视图也要终止上次切换，防止较慢的转换完成后抢回焦点。
        if (formatWorker != null) {
            formatGeneration++;
            cancelWorker();
        }
        selectOutputView(index);
        if (revision != (index == 2 ? compactRevision : prettyRevision)) {
            runFormatAsync(index == 2);
        }
    }

    protected final void runFormatAsync(boolean compactTarget) {
        String source = inputArea == null ? "" : inputArea.getText().trim();
        if (source.isEmpty()) {
            return;
        }
        inputEditor.clearErrorHighlight();
        cancelWorker();
        int gen = ++formatGeneration;
        int sourceRevision = revision;

        SwingWorker<FormatOutcome, Void> worker = new SwingWorker<>() {
            @Override
            protected FormatOutcome doInBackground() throws Exception {
                String formatted = compactTarget ? compactText(source) : prettyText(source);
                DefaultMutableTreeNode rootNode = compactTarget ? null : buildTreeRoot(source);
                return new FormatOutcome(formatted, rootNode);
            }

            @Override
            protected void done() {
                if (isCancelled() || gen != formatGeneration || revision != sourceRevision) {
                    return;
                }
                formatWorker = null;
                try {
                    FormatOutcome outcome = get();
                    if (compactTarget) {
                        compactResult = outcome.formatted;
                        compactRevision = sourceRevision;
                        compactPane.setText(outcome.formatted);
                        compactPane.setCaretPosition(0);
                        selectOutputView(2);
                    } else {
                        prettyResult = outcome.formatted;
                        prettyRevision = sourceRevision;
                        prettyOutputArea.setText(outcome.formatted);
                        prettyOutputArea.setCaretPosition(0);
                        if (outcome.treeRoot != null) {
                            prettyTree.setModel(new DefaultTreeModel(outcome.treeRoot));
                            expandAll(true);
                        } else {
                            buildTree(source);
                        }
                        selectOutputView(selectedOutputIndex == 1 ? 1 : 0);
                        onFormattingSucceeded(outcome.formatted);
                    }
                    statusStrip.clear();
                } catch (Exception ex) {
                    String msg = Errors.describeRoot(ex);
                    statusStrip.error(parseErrorPrefix() + msg);
                    highlightErrorFromMessage(msg);
                }
            }
        };
        formatWorker = worker;
        worker.execute();
    }

    private void selectOutputView(int idx) {
        selectedOutputIndex = idx;
        if (outputDeck == null || outputDeckLayout == null) {
            return;
        }
        String key = switch (idx) {
            case 1 -> "TEXT";
            case 2 -> "COMPACT";
            default -> "TREE";
        };
        outputDeckLayout.show(outputDeck, key);
        copy.setEnabled(!visibleResult().isEmpty() && revision == (idx == 2 ? compactRevision : prettyRevision));
        if (treeModeBtn != null) treeModeBtn.setSelected(idx == 0);
        if (textModeBtn != null) textModeBtn.setSelected(idx == 1);
        if (compactModeBtn != null) compactModeBtn.setSelected(idx == 2);
    }

    private void highlightErrorFromMessage(String message) {
        if (message == null) {
            return;
        }
        Matcher m = LINE_NUMBER_PATTERN.matcher(message);
        if (m.find()) {
            try {
                int line = Integer.parseInt(m.group(1));
                inputEditor.highlightErrorLine(line);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private void copySelectedTreeNode() {
        TreePath path = prettyTree.getSelectionPath();
        if (path == null) {
            return;
        }
        String text = String.valueOf(path.getLastPathComponent()).replaceAll("<[^>]+>", "");
        UIUtils.copyToClipboard(text);
        statusStrip.success(I18n.get("kit.editor.copied"));
    }

    private void expandAll(boolean expand) {
        TreeNode rootNode = (TreeNode) prettyTree.getModel().getRoot();
        if (rootNode == null) {
            return;
        }
        if (expand) {
            for (int i = 0; i < prettyTree.getRowCount(); i++) {
                prettyTree.expandRow(i);
            }
        } else {
            for (int i = prettyTree.getRowCount() - 1; i >= 1; i--) {
                prettyTree.collapseRow(i);
            }
        }
    }

    private void selectFirstMatchingTreeNode() {
        String keyword = treeSearchField.getText().trim().toLowerCase();
        if (keyword.isEmpty()) {
            return;
        }
        DefaultMutableTreeNode rootNode = (DefaultMutableTreeNode) prettyTree.getModel().getRoot();
        Enumeration<TreeNode> e = rootNode.depthFirstEnumeration();
        while (e.hasMoreElements()) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) e.nextElement();
            String plain = String.valueOf(node.getUserObject()).replaceAll("<[^>]+>", "").toLowerCase();
            if (plain.contains(keyword)) {
                TreePath path = new TreePath(node.getPath());
                prettyTree.setSelectionPath(path);
                prettyTree.scrollPathToVisible(path);
                return;
            }
        }
    }

    public final void formatTextWithReturn(String text, String sourceToolId, String sourceToolName) {
        getView();
        if (inputArea != null) {
            inputArea.setText(text != null ? text : "");
            runFormatAsync(false);
        }
        if (sourceToolId != null && sourceToolName != null) {
            this.returnToolId = sourceToolId;
            if (returnBtn != null) {
                returnBtn.setText(I18n.get("codec.kit.format.back", sourceToolName));
                returnBtn.setVisible(true);
            }
        }
    }

    protected static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private void cancelWorker() {
        SwingWorker<?, ?> running = formatWorker;
        formatWorker = null;
        if (running != null && !running.isDone()) {
            running.cancel(true);
        }
    }

    @Override
    public boolean hasActiveSession() {
        return formatWorker != null && !formatWorker.isDone();
    }

    @Override
    protected boolean hasModifiedDraft() {
        return formatGeneration != initialFormatGeneration
                || !initialInput.equals(inputArea.getText())
                || returnToolId != null
                || selectedOutputIndex != 0
                || !treeSearchField.getText().isEmpty();
    }

    @Override
    public void closeResources() {
        formatGeneration++;
        cancelWorker();
    }

    private record FormatOutcome(String formatted, DefaultMutableTreeNode treeRoot) {
    }
}
