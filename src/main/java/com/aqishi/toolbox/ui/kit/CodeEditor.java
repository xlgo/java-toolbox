package com.aqishi.toolbox.ui.kit;

import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.Element;
import javax.swing.undo.UndoManager;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.Objects;

/**
 * 现代化轻量级代码与文本编辑器容器。
 *
 * <p>特性：
 * <ul>
 *   <li>可视区按需绘制的行号边栏（仅计算和绘制视口可见行，万行文本仍零卡顿）；</li>
 *   <li>内置 {@link UndoManager}（Ctrl+Z / Ctrl+Y）与右键快捷菜单；</li>
 *   <li>支持行错误高亮定位与底部轻量状态统计（行:列 / 字符数 / 零拷贝 UTF-8 字节数）；</li>
 *   <li>可直接包裹既有 {@link JTextArea}，无痛升级历史面板。</li>
 * </ul></p>
 */
public final class CodeEditor extends JPanel {

    private final JTextArea area;
    private final JScrollPane scrollPane;
    private final LineNumberGutter gutter;
    private final JLabel statsLabel;
    private final JPanel statsBar;
    private JCheckBox wrapControl;
    private int byteCount = -1;
    private final UndoManager undoManager = new UndoManager();
    private final Timers.Debouncer statsDebouncer;
    private Object errorHighlightTag;

    public CodeEditor(boolean editable, boolean showStats) {
        this(editable ? Fields.area(12, 45) : Fields.output(12, 45), showStats);
    }

    private CodeEditor(JTextArea area, boolean showStats) {
        super(new BorderLayout(0, 0));
        setOpaque(false);
        this.area = Objects.requireNonNull(area, "area");
        this.scrollPane = Fields.scroll(area);
        this.gutter = new LineNumberGutter(area);
        this.scrollPane.setRowHeaderView(gutter);
        this.statsLabel = Fields.caption(" ");

        add(scrollPane, BorderLayout.CENTER);
        if (showStats) {
            statsBar = Layouts.box(Tokens.SPACE_SM, 0);
            statsBar.setBorder(BorderFactory.createCompoundBorder(
                    KitBorders.lineSubtle(1, 0, 0, 0),
                    new EmptyBorder(3, Tokens.SPACE_SM, 3, Tokens.SPACE_SM)));
            statsBar.add(statsLabel, BorderLayout.CENTER);
            add(statsBar, BorderLayout.SOUTH);
        } else {
            statsBar = null;
        }

        this.statsDebouncer = new Timers.Debouncer(120, this::updateStats);

        installUndo(area, undoManager);
        installContextMenu(area, undoManager);

        area.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onDocChanged(); }
            @Override public void removeUpdate(DocumentEvent e) { onDocChanged(); }
            @Override public void changedUpdate(DocumentEvent e) { onDocChanged(); }
        });
        if (showStats) {
            area.addCaretListener(e -> statsDebouncer.trigger());
            updateStats();
        }
    }

    /** 包裹现有 {@link JTextArea}，保持外部引用不变 */
    public static CodeEditor wrap(JTextArea area, boolean showStats) {
        return new CodeEditor(area, showStats);
    }

    /** 仅升级滚动编辑器且隐藏统计行 */
    public static CodeEditor wrap(JTextArea area) {
        return new CodeEditor(area, false);
    }

    public JTextArea getArea() {
        return area;
    }

    public JScrollPane getScrollPane() {
        return scrollPane;
    }

    public void setLineNumbersVisible(boolean visible) {
        scrollPane.setRowHeaderView(visible ? gutter : null);
    }

    /** 启用统计栏时，在栏中加入自动换行开关，不改动实际文本。 */
    public CodeEditor withWrapControl() {
        if (statsBar == null || wrapControl != null) return this;
        wrapControl = Fields.check(I18n.get("log.viewer.wrap"), area.getLineWrap());
        wrapControl.setFont(Tokens.fontCaption());
        wrapControl.getAccessibleContext().setAccessibleDescription(area.getAccessibleContext().getAccessibleName());
        wrapControl.addActionListener(e -> {
            area.setLineWrap(wrapControl.isSelected());
            area.requestFocusInWindow();
        });
        area.addPropertyChangeListener("lineWrap", e -> wrapControl.setSelected(area.getLineWrap()));
        statsBar.add(wrapControl, BorderLayout.EAST);
        return this;
    }

    static CodeEditor workbenchEditor(JTextArea area) {
        CodeEditor editor = wrap(area, true).withWrapControl();
        // 保证至少三行正文，由上层按标题和操作栏的实际换行高度分配剩余空间。
        Insets pad = area.getInsets();
        int lines = area.getFontMetrics(area.getFont()).getHeight() * 3;
        int height = editor.statsBar.getPreferredSize().height + lines + pad.top + pad.bottom;
        editor.setMinimumSize(new Dimension(308, height));
        return editor;
    }

    /** 支持拖拽文本文件直接加载到可编辑编辑器中 */
    public CodeEditor enableFileDrop(long maxBytes, java.util.function.Consumer<String> onError) {
        if (!area.isEditable()) {
            return this;
        }
        DropZones.installSingleFileDrop(area, path -> loadFile(path, maxBytes, onError));
        return this;
    }

    private void loadFile(Path path, long maxBytes, java.util.function.Consumer<String> onError) {
        try {
            if (maxBytes > 0 && Files.size(path) > maxBytes) {
                throw new IllegalArgumentException(I18n.get("devtools.inputLimit"));
            }
            area.setText(Files.readString(path, StandardCharsets.UTF_8));
            area.setCaretPosition(0);
            clearErrorHighlight();
        } catch (Exception ex) {
            if (onError != null) {
                onError.accept(ex.getMessage());
            }
        }
    }

    /** 高亮指定 1-based 行号并滚动至视野内 */
    public void highlightErrorLine(int oneBasedLine) {
        clearErrorHighlight();
        if (oneBasedLine <= 0) {
            return;
        }
        try {
            int lineIndex = Math.min(oneBasedLine - 1, Math.max(0, area.getLineCount() - 1));
            int start = area.getLineStartOffset(lineIndex);
            int end = area.getLineEndOffset(lineIndex);
            Color tint = Tokens.blend(Tokens.danger(), Tokens.cardBackground(), Tokens.isDark() ? 0.72f : 0.85f);
            errorHighlightTag = area.getHighlighter().addHighlight(
                    start, Math.max(start, end),
                    new DefaultHighlighter.DefaultHighlightPainter(tint));
            area.setCaretPosition(start);
        } catch (BadLocationException ignored) {
        }
    }

    public void clearErrorHighlight() {
        if (errorHighlightTag != null) {
            area.getHighlighter().removeHighlight(errorHighlightTag);
            errorHighlightTag = null;
        }
    }

    public void refreshLabels() {
        if (wrapControl != null) wrapControl.setText(I18n.get("log.viewer.wrap"));
        if (statsBar != null) {
            updateStats();
        }
    }

    private void onDocChanged() {
        clearErrorHighlight();
        gutter.syncWidth();
        gutter.repaint();
        if (statsBar != null) {
            byteCount = -1;
            statsDebouncer.trigger();
        }
    }

    private void updateStats() {
        try {
            int caret = Math.max(0, Math.min(area.getCaretPosition(), area.getDocument().getLength()));
            Element root = area.getDocument().getDefaultRootElement();
            int lineIdx = root.getElementIndex(caret);
            int col = caret - root.getElement(lineIdx).getStartOffset() + 1;
            // 光标移动只影响行列号，不必重新扫描整篇文档。
            if (byteCount < 0) byteCount = utf8ByteLength(area.getText());
            String stats = MessageFormat.format(
                    I18n.get("kit.editor.stats"),
                    lineIdx + 1, col, area.getDocument().getLength(), byteCount);
            statsLabel.setText(stats);
            statsLabel.setToolTipText(stats);
        } catch (Exception ignored) {
        }
    }

    /** 单遍零分配统计 UTF-8 字节数，避免超大文本 {@code getBytes()} 峰值内存 */
    private static int utf8ByteLength(CharSequence s) {
        int count = 0;
        int len = s.length();
        for (int i = 0; i < len; i++) {
            char ch = s.charAt(i);
            if (ch <= 0x7F) {
                count += 1;
            } else if (ch <= 0x7FF) {
                count += 2;
            } else if (Character.isHighSurrogate(ch) && i + 1 < len && Character.isLowSurrogate(s.charAt(i + 1))) {
                count += 4;
                i++;
            } else {
                count += 3;
            }
        }
        return count;
    }

    /** 为独立 {@link JTextArea} 安装撤销/重做 */
    public static UndoManager attachUndo(JTextArea target) {
        UndoManager manager = new UndoManager();
        installUndo(target, manager);
        return manager;
    }

    private static void installUndo(JTextArea target, UndoManager manager) {
        manager.setLimit(100);
        target.getDocument().addUndoableEditListener(e -> {
            if (!e.getEdit().isSignificant()) {
                return;
            }
            manager.addEdit(e.getEdit());
        });
        int mask = GraphicsEnvironment.isHeadless()
                ? KeyEvent.CTRL_DOWN_MASK : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        target.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_Z, mask), "toolbox.undo");
        target.getActionMap().put("toolbox.undo", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (target.isEditable() && manager.canUndo()) {
                    manager.undo();
                }
            }
        });
        target.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_Y, mask), "toolbox.redo");
        target.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_Z, mask | InputEvent.SHIFT_DOWN_MASK), "toolbox.redo");
        target.getActionMap().put("toolbox.redo", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (target.isEditable() && manager.canRedo()) {
                    manager.redo();
                }
            }
        });
    }

    private static void installContextMenu(JTextArea target, UndoManager manager) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem undo = new JMenuItem(I18n.get("kit.editor.undo"));
        undo.addActionListener(e -> { if (target.isEditable() && manager.canUndo()) manager.undo(); });
        JMenuItem redo = new JMenuItem(I18n.get("kit.editor.redo"));
        redo.addActionListener(e -> { if (target.isEditable() && manager.canRedo()) manager.redo(); });
        JMenuItem copy = new JMenuItem(I18n.get("kit.editor.copy"));
        copy.addActionListener(e -> {
            String sel = target.getSelectedText();
            UIUtils.copyToClipboard(sel != null && !sel.isEmpty() ? sel : target.getText());
        });
        JMenuItem paste = new JMenuItem(I18n.get("kit.editor.paste"));
        paste.addActionListener(e -> { if (target.isEditable()) target.paste(); });
        JMenuItem clear = new JMenuItem(I18n.get("kit.editor.clear"));
        clear.addActionListener(e -> { if (target.isEditable()) target.setText(""); });
        JMenuItem selectAll = new JMenuItem(I18n.get("kit.editor.selectAll"));
        selectAll.addActionListener(e -> target.selectAll());

        menu.add(undo);
        menu.add(redo);
        menu.addSeparator();
        menu.add(copy);
        menu.add(paste);
        menu.add(clear);
        menu.addSeparator();
        menu.add(selectAll);

        target.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { maybeShow(e); }
            @Override public void mouseReleased(java.awt.event.MouseEvent e) { maybeShow(e); }
            private void maybeShow(java.awt.event.MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                boolean editable = target.isEditable();
                undo.setVisible(editable);
                undo.setEnabled(editable && manager.canUndo());
                redo.setVisible(editable);
                redo.setEnabled(editable && manager.canRedo());
                paste.setVisible(editable);
                clear.setVisible(editable);
                menu.show(e.getComponent(), e.getX(), e.getY());
            }
        });
    }

    /** 仅计算和绘制当前视口可见行的行号边栏，大文本零开销 */
    private static final class LineNumberGutter extends JComponent {
        private static final int MARGIN = 8;
        private final JTextArea textArea;
        private int lastDigits = 2;

        LineNumberGutter(JTextArea textArea) {
            this.textArea = textArea;
            setFont(Tokens.fontMono());
            syncWidth();
        }

        void syncWidth() {
            int lines = Math.max(1, textArea.getLineCount());
            int digits = Math.max(2, Integer.toString(lines).length());
            if (digits != lastDigits) {
                lastDigits = digits;
                revalidate();
            }
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(textArea.getFont());
            int width = MARGIN * 2 + fm.charWidth('0') * lastDigits;
            return new Dimension(width, Math.max(10, textArea.getHeight()));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Rectangle clip = g2.getClipBounds();
                if (clip == null) {
                    clip = new Rectangle(0, 0, getWidth(), getHeight());
                }
                g2.setColor(Tokens.cardHeaderBackground());
                g2.fillRect(clip.x, clip.y, clip.width, clip.height);
                g2.setColor(Tokens.borderSubtle());
                g2.drawLine(getWidth() - 1, clip.y, getWidth() - 1, clip.y + clip.height);

                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                Font mono = textArea.getFont();
                g2.setFont(mono);
                FontMetrics fm = g2.getFontMetrics(mono);
                g2.setColor(Tokens.mutedForeground());

                int startOffset = textArea.viewToModel2D(new Point(0, clip.y));
                int endOffset = textArea.viewToModel2D(new Point(0, clip.y + clip.height));
                Element root = textArea.getDocument().getDefaultRootElement();
                int startLine = Math.max(0, root.getElementIndex(Math.max(0, startOffset)));
                int endLine = Math.min(root.getElementCount() - 1, root.getElementIndex(Math.max(0, endOffset)));

                int activeLine = -1;
                try {
                    activeLine = root.getElementIndex(textArea.getCaretPosition());
                } catch (Exception ignored) {
                }

                for (int line = startLine; line <= endLine; line++) {
                    int lineStart = root.getElement(line).getStartOffset();
                    var rect = textArea.modelToView2D(lineStart);
                    if (rect == null) {
                        continue;
                    }
                    String num = Integer.toString(line + 1);
                    int textWidth = fm.stringWidth(num);
                    int x = getWidth() - MARGIN - textWidth;
                    int y = (int) Math.round(rect.getY()) + fm.getAscent();
                    g2.setColor(line == activeLine ? Tokens.foreground() : Tokens.mutedForeground());
                    g2.drawString(num, x, y);
                }
            } catch (Exception ignored) {
            } finally {
                g2.dispose();
            }
        }
    }
}
