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
import com.aqishi.toolbox.util.I18n;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.Dimension;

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

        JComboBox<String> fromCombo = Fields.combo(FORMATS, 116);
        JComboBox<String> toCombo = Fields.combo(
                new String[]{"YAML", "JSON", "XML", "CSV", "Properties", "INI", "TOML"}, 116);

        JButton detectBtn = Buttons.snug(I18n.get("codec.kit.format.autoDetect"));
        JButton swapBtn = Buttons.snug(I18n.get("codec.kit.format.swap"), WorkbenchIcons.swap());
        JButton validate = Buttons.secondary(I18n.get("codec.kit.format.validate"));
        JButton convert = Buttons.primary(I18n.get("codec.kit.format.convert"), WorkbenchIcons.play());
        JButton clear = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());

        ActionBar topBar = new ActionBar();
        fromCombo.getAccessibleContext().setAccessibleName(I18n.get("codec.kit.format.from"));
        toCombo.getAccessibleContext().setAccessibleName(I18n.get("codec.kit.format.to"));
        fromCombo.setToolTipText(fromCombo.getAccessibleContext().getAccessibleName());
        toCombo.setToolTipText(toCombo.getAccessibleContext().getAccessibleName());
        topBar.left(fromCombo).left(swapBtn).left(toCombo);
        topBar.right(validate);
        topBar.right(convert);

        Card config = Card.plain();
        config.setContent(topBar);

        JTextArea input = Fields.area(8, 40);
        input.setText("{\n  \"name\": \"java-toolbox\",\n  \"version\": \"1.2.0\",\n  \"author\": {\n    \"name\": \"aqishi\"\n  }\n}");
        JTextArea output = Fields.output(10, 40);

        input.setCaretPosition(0);
        JButton copy = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopyText(copy, output, statusStrip);

        Card inputCard = Card.flush(I18n.get("devtools.input"));
        inputCard.addHeaderAction(detectBtn).addHeaderAction(clear);
        inputCard.setContent(CodeEditor.wrap(input, true).withWrapControl().enableFileDrop(2_000_000, statusStrip::error));

        Card outputCard = Card.flush(I18n.get("devtools.output"));
        outputCard.setContent(CodeEditor.wrap(output, true).withWrapControl());
        outputCard.addHeaderAction(copy);

        root.add(config, BorderLayout.NORTH);
        inputCard.setMinimumSize(new Dimension(300, 140));
        outputCard.setMinimumSize(new Dimension(280, 140));
        root.add(Layouts.adaptiveSplit(inputCard, outputCard, 680, 0.5, 0.5), BorderLayout.CENTER);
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
            statusStrip.success(I18n.get("codec.kit.format.valid"));
        } else {
            statusStrip.error(I18n.get("codec.kit.format.invalid", result.getErrorMessage()));
        }
    }
}
