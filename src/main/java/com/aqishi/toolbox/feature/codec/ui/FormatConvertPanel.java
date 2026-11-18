package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.FormatConversionService;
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
import com.aqishi.toolbox.util.I18n;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import java.awt.BorderLayout;

/**
 * JSON, XML, YAML, CSV, Properties, INI 与 TOML 多格式互转工作台：
 * 懒加载转换服务、紧凑单行头栏与格式自动识别、双侧 CodeEditor 行号与拖放、纯净输出与非阻塞状态条。
 */
public class FormatConvertPanel extends ToolPanel {

    private static final String[] FORMATS = {"JSON", "XML", "YAML", "CSV", "Properties", "INI", "TOML"};

    private volatile FormatConversionService conversionService;
    private StatusStrip statusStrip;

    public FormatConvertPanel() {
        super(ToolCatalog.FORMAT_CONVERT);
    }

    private FormatConversionService getService() {
        FormatConversionService current = conversionService;
        if (current == null) {
            synchronized (this) {
                current = conversionService;
                if (current == null) {
                    current = new FormatConversionService();
                    conversionService = current;
                }
            }
        }
        return current;
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        JComboBox<String> fromCombo = Fields.combo(FORMATS, 130);
        JComboBox<String> toCombo = Fields.combo(
                new String[]{"YAML", "JSON", "XML", "CSV", "Properties", "INI", "TOML"}, 130);

        JButton detectBtn = Buttons.snug(I18n.get("codec.kit.format.autoDetect"));
        JButton swapBtn = Buttons.snug(I18n.get("codec.kit.format.swap"), WorkbenchIcons.swap());
        JButton validate = Buttons.secondary("校验语法");
        JButton convert = Buttons.primary("转换", WorkbenchIcons.play());
        JButton clear = Buttons.ghost("清空", WorkbenchIcons.clear());

        ActionBar topBar = new ActionBar();
        topBar.left(Layouts.wrapRow(Tokens.SPACE_SM, 0,
                Fields.label("源格式:"), fromCombo, swapBtn, Fields.label("目标格式:"), toCombo, detectBtn));
        topBar.right(clear);
        topBar.right(validate);
        topBar.right(convert);

        Card config = Card.titled("格式互转");
        config.setContent(topBar);

        JTextArea input = Fields.area(8, 40);
        input.setText("{\n  \"name\": \"java-toolbox\",\n  \"version\": \"1.2.0\",\n  \"author\": {\n    \"name\": \"aqishi\"\n  }\n}");
        JTextArea output = Fields.output(10, 40);

        JButton copy = Buttons.snug("复制结果", WorkbenchIcons.copy());
        Buttons.bindCopy(copy, output::getText, statusStrip);

        Card inputCard = Card.flush("输入");
        inputCard.setContent(CodeEditor.wrap(input, true).enableFileDrop(2_000_000, statusStrip::error));

        Card outputCard = Card.flush("输出");
        outputCard.setContent(CodeEditor.wrap(output, true));
        outputCard.addHeaderAction(copy);

        root.add(config, BorderLayout.NORTH);
        root.add(Layouts.splitHorizontal(inputCard, outputCard, 0.5, 0.5), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        detectBtn.addActionListener(e -> {
            String detected = detectFormat(input.getText());
            fromCombo.setSelectedItem(detected);
            statusStrip.info(detected);
        });
        swapBtn.addActionListener(e -> {
            String from = (String) fromCombo.getSelectedItem();
            String to = (String) toCombo.getSelectedItem();
            fromCombo.setSelectedItem(to);
            toCombo.setSelectedItem(from);
            String outText = output.getText();
            if (!outText.isBlank()) {
                input.setText(outText);
                input.setCaretPosition(0);
                convert(input, output, fromCombo, toCombo);
            }
        });
        convert.addActionListener(e -> convert(input, output, fromCombo, toCombo));
        validate.addActionListener(e -> validate(input, fromCombo));
        clear.addActionListener(e -> {
            input.setText("");
            output.setText("");
            statusStrip.clear();
        });

        convert.doClick();
        return root;
    }

    private static String detectFormat(String raw) {
        if (raw == null) return "JSON";
        String s = raw.trim();
        if (s.startsWith("{") || s.startsWith("[")) return "JSON";
        if (s.startsWith("<")) return "XML";
        if (s.matches("(?s).*^\\[[^\\]\\r\\n]+\\].*") && s.contains("=")) return "INI";
        if (s.contains(" = \"") || s.contains(" = '")) return "TOML";
        if (s.startsWith("---") || s.matches("(?s).*[a-zA-Z0-9_-]+:\\s+.*")) return "YAML";
        if (s.contains("=") && !s.contains(":")) return "Properties";
        if (s.contains(",")) return "CSV";
        return "JSON";
    }

    private void convert(JTextArea input, JTextArea output, JComboBox<String> source, JComboBox<String> target) {
        String raw = input.getText();
        if (raw.trim().isEmpty()) {
            output.setText("");
            statusStrip.clear();
            return;
        }
        FormatConversionService.ConversionResult result = getService().convert(raw,
                (String) source.getSelectedItem(), (String) target.getSelectedItem());
        if (result.isSuccess()) {
            output.setText(result.getOutput());
            output.setCaretPosition(0);
            statusStrip.success(source.getSelectedItem() + " → " + target.getSelectedItem());
        } else {
            statusStrip.error(result.getErrorMessage());
        }
    }

    private void validate(JTextArea input, JComboBox<String> source) {
        FormatConversionService.ValidationResult result = getService().validate(input.getText(),
                (String) source.getSelectedItem());
        if (result.isValid()) {
            statusStrip.success("语法校验通过");
        } else {
            statusStrip.error("语法校验失败: " + result.getErrorMessage());
        }
    }
}
