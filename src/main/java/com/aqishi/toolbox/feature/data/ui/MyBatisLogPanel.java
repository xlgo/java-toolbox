package com.aqishi.toolbox.feature.data.ui;

import com.aqishi.toolbox.catalog.LazyToolPanel;
import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.SqlFormatter;
import com.aqishi.toolbox.feature.data.application.MyBatisLogSql;
import com.aqishi.toolbox.feature.data.application.QueryResultExporter;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.MainFrame;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;

/**
 * MyBatis 日志 SQL 还原面板：支持实时格式化开关及一键发送至数据库工具执行。
 */
public final class MyBatisLogPanel extends ToolPanel implements ManagedResourceOwner {
    private TextWorkbench workbench;

    public MyBatisLogPanel() {
        super(ToolCatalog.MYBATIS_SQL);
    }

    @Override
    protected JComponent build() {
        JComboBox<QueryResultExporter.Dialect> dialect =
                new JComboBox<>(QueryResultExporter.Dialect.values());
        JCheckBox formatCheck = Fields.check(I18n.get("data.kit.liveSqlTip"), true);
        JButton sendToDbBtn = Buttons.secondary(I18n.get("data.kit.sendToDb"));

        FormGrid form = new FormGrid();
        form.row(I18n.get("data.export.dialect"), dialect);
        form.fullRow(Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, formatCheck, sendToDbBtn));
        form.fullRow(Fields.note(I18n.get("mybatis.hint")));

        workbench =
                new TextWorkbench(
                        form,
                        () -> {
                            String source = workbench.input.getText();
                            var selected = (QueryResultExporter.Dialect) dialect.getSelectedItem();
                            boolean format = formatCheck.isSelected();
                            return () -> {
                                String restored = new MyBatisLogSql().restore(source, selected);
                                return format ? SqlFormatter.format(restored) : restored;
                            };
                        },
                        "==> Preparing: SELECT * FROM users WHERE name = ? AND age >= ? AND"
                            + " disabled = ?\n"
                            + "==> Parameters: O'Reilly(String), 18(Integer), false(Boolean)");

        sendToDbBtn.addActionListener(e -> {
            String sql = workbench.output.getText();
            if (sql == null || sql.isBlank()) {
                return;
            }
            MainFrame frame = MainFrame.getMainFrame(getView());
            if (frame == null) {
                return;
            }
            ToolPanel target = frame.findTool(ToolCatalog.DATABASE_CONNECTOR.getId());
            if (target instanceof LazyToolPanel lazy) {
                target = lazy.resolveDelegate();
            }
            if (target != null) {
                target.getView();
                target.receivePayload(sql, getName());
                frame.selectTool(ToolCatalog.DATABASE_CONNECTOR.getId());
            }
        });

        JPanel root = Layouts.page();
        root.add(workbench);
        return root;
    }

    @Override
    public void closeResources() {
        if (workbench != null) workbench.closeResources();
    }
}
