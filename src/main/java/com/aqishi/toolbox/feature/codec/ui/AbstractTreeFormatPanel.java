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
    protected String lastResult = "";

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

    protected abstract String configTitle();

    protected abstract String caption();

    protected abstract String inputCardTitle();

    protected abstract String defaultInput();

    protected abstract String treeRootLabel();

    protected abstract String parseErrorPrefix();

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

        prettyBtn = Buttons.primary("美化", WorkbenchIcons.play());
        JButton compact = Buttons.secondary("压缩");
        JButton copy = Buttons.ghost(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        JButton clear = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());
        returnBtn = Buttons.ghost("⬅");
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

        ActionBar bar = new ActionBar();
        bar.left(Fields.caption(caption()));
        bar.right(returnBtn);
        bar.right(clear);
        bar.right(copy);
        addExtraActions(bar);
        bar.right(compact);
        bar.right(prettyBtn);
        Card config = Card.titled(configTitle());
        config.setContent(bar);

        inputArea = Fields.area(8, 40);
        inputArea.setText(defaultInput());
        initialInput = inputArea.getText();
        inputEditor = CodeEditor.wrap(inputArea, true)
                .enableFileDrop(2_000_000, statusStrip::error);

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

        Card treeCard = Card.flush(I18n.get("codec.kit.treeView"));
        treeCard.addHeaderAction(treeSearchField);
        treeCard.addHeaderAction(expandAllBtn);
        treeCard.addHeaderAction(collapseAllBtn);
        treeCard.setContent(Fields.scroll(prettyTree));

        // 2. 美化源码文本卡片
        prettyOutputArea = Fields.output(8, 40);
        CodeEditor prettyTextEditor = CodeEditor.wrap(prettyOutputArea, true);
        Card prettyTextCard = Card.flush(I18n.get("codec.kit.prettyText"));
        prettyTextCard.setContent(prettyTextEditor);

        // 3. 压缩文本卡片
        compactPane = new JTextPane();
        compactPane.setEditable(false);
        compactPane.setFont(UIUtils.monoFont());
        Card compactCard = Card.flush(I18n.get("codec.kit.compactView"));
        compactCard.setContent(Fields.scroll(compactPane));

        outputDeckLayout = new CardLayout();
        outputDeck = new JPanel(outputDeckLayout);
        outputDeck.setOpaque(false);
        outputDeck.add(treeCard, "TREE");
        outputDeck.add(prettyTextCard, "TEXT");
        outputDeck.add(compactCard, "COMPACT");

        treeModeBtn = Buttons.toggle(I18n.get("codec.kit.treeView"), true);
        textModeBtn = Buttons.toggle(I18n.get("codec.kit.prettyText"), false);
        compactModeBtn = Buttons.toggle(I18n.get("codec.kit.compactView"), false);
        ButtonGroup viewGroup = new ButtonGroup();
        viewGroup.add(treeModeBtn);
        viewGroup.add(textModeBtn);
        viewGroup.add(compactModeBtn);
        treeModeBtn.addActionListener(e -> selectOutputView(0));
        textModeBtn.addActionListener(e -> selectOutputView(1));
        compactModeBtn.addActionListener(e -> selectOutputView(2));

        JPanel outputPanel = Layouts.box(0, Tokens.SPACE_SM);
        outputPanel.add(Layouts.wrapRow(treeModeBtn, textModeBtn, compactModeBtn), BorderLayout.NORTH);
        outputPanel.add(outputDeck, BorderLayout.CENTER);
        selectOutputView(0);

        Card inputCard = Card.flush(inputCardTitle());
        inputCard.setContent(inputEditor);

        root.add(config, BorderLayout.NORTH);
        root.add(Layouts.splitHorizontal(inputCard, outputPanel, 0.48, 0.48), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        prettyBtn.addActionListener(e -> runFormatAsync(false));
        compact.addActionListener(e -> runFormatAsync(true));
        Buttons.bindCopy(copy, () -> lastResult, statusStrip);

        clear.addActionListener(e -> {
            cancelWorker();
            inputArea.setText("");
            inputEditor.clearErrorHighlight();
            prettyOutputArea.setText("");
            compactPane.setText("");
            lastResult = "";
            prettyTree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode(treeRootLabel())));
            statusStrip.clear();
        });

        runFormatAsync(false);
        initialFormatGeneration = formatGeneration;
        return root;
    }

    protected final void runFormatAsync(boolean compactTarget) {
        String source = inputArea == null ? "" : inputArea.getText().trim();
        if (source.isEmpty()) {
            return;
        }
        inputEditor.clearErrorHighlight();
        cancelWorker();
        int gen = ++formatGeneration;

        SwingWorker<FormatOutcome, Void> worker = new SwingWorker<>() {
            @Override
            protected FormatOutcome doInBackground() throws Exception {
                String formatted = compactTarget ? compactText(source) : prettyText(source);
                DefaultMutableTreeNode rootNode = compactTarget ? null : buildTreeRoot(source);
                return new FormatOutcome(formatted, rootNode);
            }

            @Override
            protected void done() {
                if (isCancelled() || gen != formatGeneration) {
                    return;
                }
                try {
                    FormatOutcome outcome = get();
                    lastResult = outcome.formatted;
                    if (compactTarget) {
                        compactPane.setText(outcome.formatted);
                        compactPane.setCaretPosition(0);
                        selectOutputView(2);
                    } else {
                        prettyOutputArea.setText(outcome.formatted);
                        prettyOutputArea.setCaretPosition(0);
                        if (outcome.treeRoot != null) {
                            prettyTree.setModel(new DefaultTreeModel(outcome.treeRoot));
                            expandAll(true);
                        } else {
                            buildTree(source);
                        }
                        if (selectedOutputIndex == 2) {
                            selectOutputView(0);
                        }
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
                returnBtn.setText("⬅ " + sourceToolName);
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
