package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 字符串工作台：
 * 单遍零正则切分统计（150ms 防抖）、CodeEditor 行号与拖放、查找替换、按行去重/排序、批加前后缀与大小写转换。
 */
public class StringToolPanel extends ToolPanel {

    private JTextArea inputArea;
    private JTextArea outputArea;
    private JLabel statsLabel;
    private JLabel wordStatsLabel;
    private JComboBox<String> encodingCombo;
    private StatusStrip statusStrip;
    private Timers.Debouncer statsDebouncer;

    private JTextField deleteField;
    private JComboBox<String> deleteModeCombo;

    public StringToolPanel() {
        super(ToolCatalog.STRING_TOOL);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        inputArea = Fields.area(0, 40);
        outputArea = Fields.area(0, 40);

        statsLabel = Fields.caption("");
        wordStatsLabel = Fields.caption("");
        encodingCombo = Fields.combo(new String[]{"UTF-8", "GBK", "ISO-8859-1", "UTF-16"}, 110);
        encodingCombo.addActionListener(e -> updateStats());
        JLabel encodingLabel = Fields.label("编码:");
        encodingLabel.setLabelFor(encodingCombo);
        updateStats();

        Card inputCard = Card.flush("输入文本 (Input)");
        CodeEditor inputEditor = CodeEditor.wrap(inputArea).enableFileDrop(2_000_000, statusStrip::error);
        inputEditor.setMinimumSize(new Dimension(300, 72));
        inputCard.addHeaderAction(encodingLabel).addHeaderAction(encodingCombo);
        inputCard.setContent(inputEditor);
        inputCard.setFooter(new ActionBar().left(statsLabel).right(wordStatsLabel));

        Card outputCard = Card.flush("输出文本 (Output)");
        CodeEditor outputEditor = CodeEditor.wrap(outputArea);
        outputEditor.setMinimumSize(new Dimension(300, 72));
        outputCard.setContent(outputEditor);

        JButton btnApply = Buttons.snug("覆盖输入", WorkbenchIcons.swap());
        btnApply.addActionListener(e -> {
            inputArea.setText(outputArea.getText());
            inputArea.setCaretPosition(0);
            inputArea.requestFocusInWindow();
        });
        JButton btnCopy = Buttons.snug("复制输出", WorkbenchIcons.copy());
        Buttons.bindCopy(btnCopy, outputArea::getText, statusStrip);
        btnApply.setEnabled(false);
        btnCopy.setEnabled(false);
        outputArea.getDocument().addDocumentListener(new DocumentListener() {
            private void syncActions() {
                boolean hasOutput = outputArea.getDocument().getLength() > 0;
                btnApply.setEnabled(hasOutput);
                btnCopy.setEnabled(hasOutput);
            }
            @Override public void insertUpdate(DocumentEvent event) { syncActions(); }
            @Override public void removeUpdate(DocumentEvent event) { syncActions(); }
            @Override public void changedUpdate(DocumentEvent event) { syncActions(); }
        });
        JButton btnClear = Buttons.compact("", WorkbenchIcons.clear());
        btnClear.setToolTipText("清空");
        btnClear.getAccessibleContext().setAccessibleName(btnClear.getToolTipText());
        btnClear.addActionListener(e -> {
            inputArea.setText("");
            outputArea.setText("");
            statusStrip.clear();
        });

        outputCard.addHeaderAction(btnApply);
        outputCard.addHeaderAction(btnCopy);
        outputCard.addHeaderAction(btnClear);

        JSplitPane splitPane = Layouts.adaptiveSplit(inputCard, outputCard, 760, 0.5, 0.55);

        // 将操作放在编辑器上方，避免窄窗口内工具栏和编辑区竞争宽度。
        deleteField = Fields.text("", "输入要过滤的字符/字串");
        deleteModeCombo = Fields.combo(new String[]{"匹配任一字符", "精确匹配子串", "正则表达式"}, 126);
        JButton deleteBtn = Buttons.primary("执行删除");
        deleteBtn.addActionListener(e -> performDelete());

        JTextField findField = Fields.text("", I18n.get("codec.kit.string.findPlaceholder"));
        JTextField replaceField = Fields.text("", I18n.get("codec.kit.string.replacePlaceholder"));
        for (JTextField field : List.of(deleteField, findField, replaceField)) {
            String hint = (String) field.getClientProperty("JTextField.placeholderText");
            field.setToolTipText(hint);
            field.getAccessibleContext().setAccessibleName(hint);
        }
        JButton replaceBtn = Buttons.snug(I18n.get("codec.kit.string.replaceAll"));
        replaceBtn.addActionListener(e -> {
            String src = inputArea.getText();
            String f = findField.getText();
            if (!f.isEmpty()) {
                outputArea.setText(src.replace(f, replaceField.getText()));
            }
        });
        JButton wrapPrefixSuffixBtn = Buttons.snug(I18n.get("codec.kit.string.prefixSuffix"));
        wrapPrefixSuffixBtn.addActionListener(e -> transformLines(line -> findField.getText() + line + replaceField.getText()));

        ActionBar deleteBar = new ActionBar().left(deleteField).right(deleteModeCombo).right(deleteBtn);
        ActionBar replaceBar = new ActionBar().left(findField).left(replaceField)
                .right(replaceBtn).right(wrapPrefixSuffixBtn);
        deleteField.addActionListener(e -> deleteBtn.doClick(0));
        replaceField.addActionListener(e -> replaceBtn.doClick(0));
        JTabbedPane tools = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        tools.addTab("字符过滤与替换", toolPage(Layouts.stack(Tokens.SPACE_SM, deleteBar, replaceBar)));

        JButton btnNoSpace = Buttons.secondary("清除空白");
        btnNoSpace.addActionListener(e -> outputArea.setText(inputArea.getText().replaceAll("\\s+", "")));
        JButton btnNoNewline = Buttons.secondary("清除换行");
        btnNoNewline.addActionListener(e -> outputArea.setText(inputArea.getText().replaceAll("\\r?\\n", "")));
        JButton btnNoDigit = Buttons.secondary("清除数字");
        btnNoDigit.addActionListener(e -> outputArea.setText(inputArea.getText().replaceAll("\\d+", "")));
        JButton btnNoAlpha = Buttons.secondary("清除字母");
        btnNoAlpha.addActionListener(e -> outputArea.setText(inputArea.getText().replaceAll("[a-zA-Z]+", "")));
        JButton btnTrim = Buttons.secondary("首尾去空");
        btnTrim.addActionListener(e -> transformLines(String::trim));
        JButton btnNoEmptyLines = Buttons.secondary(I18n.get("codec.kit.string.trimEmpty"));
        btnNoEmptyLines.addActionListener(e -> removeEmptyLines());
        JButton btnDedupe = Buttons.secondary(I18n.get("codec.kit.string.dedupe"));
        btnDedupe.addActionListener(e -> dedupeLines());
        JButton btnSortAsc = Buttons.secondary(I18n.get("codec.kit.string.sortAsc"));
        btnSortAsc.addActionListener(e -> sortLines(true));
        JButton btnSortDesc = Buttons.secondary(I18n.get("codec.kit.string.sortDesc"));
        btnSortDesc.addActionListener(e -> sortLines(false));

        tools.addTab("快捷过滤与行处理", toolPage(Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_SM,
                btnNoSpace, btnNoNewline, btnNoDigit, btnNoAlpha, btnTrim, btnNoEmptyLines,
                btnDedupe, btnSortAsc, btnSortDesc)));

        JButton btnUpper = Buttons.secondary("转换为大写");
        btnUpper.addActionListener(e -> outputArea.setText(inputArea.getText().toUpperCase()));
        JButton btnLower = Buttons.secondary("转换为小写");
        btnLower.addActionListener(e -> outputArea.setText(inputArea.getText().toLowerCase()));
        JButton btnReverse = Buttons.secondary("反转文本");
        btnReverse.addActionListener(e -> outputArea.setText(new StringBuilder(inputArea.getText()).reverse().toString()));

        tools.addTab("大小写与转换", toolPage(Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_SM,
                btnUpper, btnLower, btnReverse)));

        root.add(Card.plain().setFlush(true).setContent(tools), BorderLayout.NORTH);
        root.add(splitPane, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        statsDebouncer = new Timers.Debouncer(150, this::updateStats);
        inputArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { statsDebouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { statsDebouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { statsDebouncer.trigger(); }
        });

        return root;
    }

    private static JPanel toolPage(JComponent controls) {
        // 仅当前页参与高度计算，避免其他页折行时挤占文本区。
        JPanel page = new JPanel(new BorderLayout()) {
            @Override public Dimension getPreferredSize() {
                return isVisible() ? super.getPreferredSize() : new Dimension();
            }
            @Override public Dimension getMinimumSize() {
                return isVisible() ? super.getMinimumSize() : new Dimension();
            }
        };
        page.setOpaque(false);
        page.setBorder(KitBorders.padding(Tokens.SPACE_SM, Tokens.SPACE_MD, Tokens.SPACE_SM, Tokens.SPACE_MD));
        page.add(controls, BorderLayout.NORTH);
        return page;
    }

    private void updateStats() {
        String text = inputArea.getText();
        if (text == null) text = "";

        int charCount = text.length();
        int byteCount = 0;
        try {
            byteCount = text.getBytes(Charset.forName((String) encodingCombo.getSelectedItem())).length;
        } catch (Exception ignored) {
            Errors.ignored("按所选字符集统计字节数失败", ignored);
        }

        // 单遍 O(N) 线性扫描：零正则与 String[] 临时分配
        int lineCount = text.isEmpty() ? 0 : 1;
        int wordCount = 0;
        int whitespaceCount = 0;
        boolean inWord = false;
        for (int i = 0; i < charCount; i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                lineCount++;
            }
            if (Character.isWhitespace(c)) {
                whitespaceCount++;
                inWord = false;
            } else if (!inWord) {
                wordCount++;
                inWord = true;
            }
        }
        statsLabel.setText(String.format("字符数 %d  ·  字节数 %d  ·  行数 %d", charCount, byteCount, lineCount));
        wordStatsLabel.setText(String.format("单词数 %d  ·  空白字符数 %d", wordCount, whitespaceCount));
    }

    private void transformLines(Function<String, String> mapper) {
        String input = inputArea.getText();
        if (input == null || input.isEmpty()) {
            outputArea.setText("");
            return;
        }
        String[] lines = input.split("\\r?\\n", -1);
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < lines.length; i++) {
            sb.append(mapper.apply(lines[i]));
            if (i < lines.length - 1) sb.append('\n');
        }
        outputArea.setText(sb.toString());
    }

    private void removeEmptyLines() {
        String input = inputArea.getText();
        if (input == null || input.isEmpty()) {
            outputArea.setText("");
            return;
        }
        List<String> kept = new ArrayList<>();
        for (String line : input.split("\\r?\\n", -1)) {
            if (!line.trim().isEmpty()) kept.add(line);
        }
        outputArea.setText(String.join("\n", kept));
    }

    private void dedupeLines() {
        String input = inputArea.getText();
        if (input == null || input.isEmpty()) {
            outputArea.setText("");
            return;
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>(List.of(input.split("\\r?\\n", -1)));
        outputArea.setText(String.join("\n", unique));
    }

    private void sortLines(boolean asc) {
        String input = inputArea.getText();
        if (input == null || input.isEmpty()) {
            outputArea.setText("");
            return;
        }
        List<String> lines = new ArrayList<>(List.of(input.split("\\r?\\n", -1)));
        lines.sort(asc ? Comparator.naturalOrder() : Comparator.reverseOrder());
        outputArea.setText(String.join("\n", lines));
    }

    private void performDelete() {
        String input = inputArea.getText();
        String target = deleteField.getText();
        int mode = deleteModeCombo.getSelectedIndex();
        if (input == null || input.isEmpty()) { outputArea.setText(""); return; }
        if (target == null || target.isEmpty()) { outputArea.setText(input); return; }

        if (mode == 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < input.length(); i++) {
                char c = input.charAt(i);
                if (target.indexOf(c) < 0) sb.append(c);
            }
            outputArea.setText(sb.toString());
        } else if (mode == 1) {
            outputArea.setText(input.replace(target, ""));
        } else {
            try {
                Matcher matcher = Pattern.compile(target).matcher(input);
                outputArea.setText(matcher.replaceAll(""));
                statusStrip.clear();
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }
}
