package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.SqlFormatter;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * SQL 格式化 / 压缩面板：支持关键字大小写切换、缩进宽度、多行值转 SQL IN(...) 列表及 Ctrl+Enter 快捷格式化。
 */
public class SqlPanel extends AbstractFormatPanel {

    public SqlPanel() {
        super(ToolCatalog.SQL_FORMAT);
    }

    @Override
    protected JComponent build() {
        JTextArea out = Fields.output(10, 40);
        this.outputComponent = out;

        JCheckBox upperCheck = Fields.check(I18n.get("codec.kit.sql.upperCase"), true);
        JComboBox<Integer> indentCombo = Fields.combo(new Integer[]{2, 4}, 64);

        JComponent root = buildCommonFormatUI(
                "select id, name, age from users left join roles on users.role_id = roles.id where age > 18 and status = 'active' order by age desc limit 10",
                bar -> {
                    Runnable runFormat = () -> {
                        int indent = indentCombo.getSelectedItem() instanceof Integer v ? v : 2;
                        out.setText(SqlFormatter.format(inputArea.getText(), upperCheck.isSelected(), indent));
                        out.setCaretPosition(0);
                    };

                    JButton pretty = Buttons.primary(I18n.get("codec.kit.format.pretty"), WorkbenchIcons.play());
                    pretty.setToolTipText(pretty.getText() + " (Ctrl+Enter)");
                    JButton compress = Buttons.secondary(I18n.get("codec.kit.format.minify"));
                    JButton inListBtn = Buttons.snug(I18n.get("codec.kit.sql.toInList"));

                    pretty.addActionListener(e -> runFormat.run());
                    compress.addActionListener(e -> {
                        out.setText(SqlFormatter.compress(inputArea.getText()));
                        out.setCaretPosition(0);
                    });
                    inListBtn.addActionListener(e -> {
                        out.setText(toSqlInList(inputArea.getText()));
                        out.setCaretPosition(0);
                    });
                    upperCheck.addActionListener(e -> runFormat.run());
                    indentCombo.addActionListener(e -> runFormat.run());

                    bar.left(upperCheck);
                    bar.left(Fields.label(I18n.get("codec.kit.indent")));
                    bar.left(indentCombo);
                    bar.right(inListBtn);
                    bar.right(compress);
                    bar.right(pretty);
                });

        inputArea.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), "sqlFormat");
        inputArea.getActionMap().put("sqlFormat", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                int indent = indentCombo.getSelectedItem() instanceof Integer v ? v : 2;
                out.setText(SqlFormatter.format(inputArea.getText(), upperCheck.isSelected(), indent));
            }
        });

        addOutputView(I18n.get("devtools.output"), out);
        out.setText(SqlFormatter.format(inputArea.getText()));
        out.setCaretPosition(0);
        return root;
    }

    private static String toSqlInList(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String[] lines = raw.split("[,\\r\\n]+");
        List<String> items = new ArrayList<>();
        boolean allNumeric = true;
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                items.add(trimmed);
                if (!trimmed.matches("-?\\d+(?:\\.\\d+)?")) {
                    allNumeric = false;
                }
            }
        }
        if (items.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("IN (");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(", ");
            String item = items.get(i);
            if (allNumeric) {
                sb.append(item);
            } else {
                sb.append('\'').append(item.replace("'", "''")).append('\'');
            }
        }
        return sb.append(')').toString();
    }
}
