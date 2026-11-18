package com.aqishi.toolbox.feature.system.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.system.domain.StackTraceParser;
import com.aqishi.toolbox.feature.system.domain.StackTraceReport;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;

/** 异常堆栈分析：离线解析异常链、定位根因与首个业务帧，支持结构化业务帧定位与快速复制 File:Line。 */
public final class StackTracePanel extends ToolPanel implements ManagedResourceOwner {
    private static final String SAMPLE =
            "2026-11-05 10:00:00.123 ERROR [http-nio-8080-exec-1] c.e.OrderController - failed\n"
                    + "org.springframework.dao.DataAccessResourceFailureException: query failed;"
                    + " nested exception is java.sql.SQLTransientConnectionException\n"
                    + "\tat org.springframework.jdbc.support.SQLStateSQLExceptionTranslator"
                    + ".doTranslate(SQLStateSQLExceptionTranslator.java:105)\n"
                    + "\tat org.springframework.jdbc.core.JdbcTemplate.query(JdbcTemplate.java:732)\n"
                    + "\tat com.example.order.OrderDao.findById(OrderDao.java:42)\n"
                    + "\tat com.example.order.OrderService.detail(OrderService.java:27)\n"
                    + "\tat com.example.order.OrderService$$SpringCGLIB$$0.detail(<generated>)\n"
                    + "\tat com.example.order.OrderController.detail(OrderController.java:19)\n"
                    + "\tat java.base/jdk.internal.reflect.DirectMethodHandleAccessor"
                    + ".invoke(DirectMethodHandleAccessor.java:103)\n"
                    + "\tat org.springframework.web.servlet.FrameworkServlet"
                    + ".service(FrameworkServlet.java:885)\n"
                    + "Caused by: java.sql.SQLTransientConnectionException: HikariPool-1 -"
                    + " Connection is not available, request timed out after 30000ms.\n"
                    + "\tat com.zaxxer.hikari.pool.HikariPool.createTimeoutException"
                    + "(HikariPool.java:696)\n"
                    + "\tat com.zaxxer.hikari.pool.HikariPool.getConnection(HikariPool.java:181)\n"
                    + "\t... 6 common frames omitted\n";

    private TextWorkbench workbench;

    public StackTracePanel() {
        super(ToolCatalog.STACKTRACE_ANALYZER);
    }

    @Override
    protected JComponent build() {
        JTextField packages = Fields.text("", "com.example, org.demo");
        JCheckBox fold = Fields.check(I18n.get("stack.fold"), true);
        FormGrid options = new FormGrid();
        options.row(I18n.get("stack.packages"), packages);
        options.row("", fold);
        options.fullRow(Fields.note(I18n.get("stack.hint")));

        Card optionsCard = Card.collapsible(I18n.get("tool.netdiag.label.options"));
        optionsCard.setContent(options);

        DefaultTableModel frameModel = new DefaultTableModel(new Object[]{
                I18n.get("system.kit.stack.colLevel"),
                I18n.get("system.kit.stack.colFrame"),
                "Location"
        }, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        JTable frameTable = new JTable(frameModel);
        Tables.style(frameTable);
        frameTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        JButton copyLocBtn = Buttons.snug(I18n.get("system.kit.stack.copyLoc"), WorkbenchIcons.copy());
        ActionBar bar = new ActionBar();
        bar.right(copyLocBtn);

        JPanel structuredPanel = Layouts.box(0, Tokens.SPACE_SM);
        structuredPanel.add(bar, BorderLayout.NORTH);
        structuredPanel.add(Fields.scrollBoxed(frameTable), BorderLayout.CENTER);

        workbench = new TextWorkbench(
                optionsCard,
                () -> {
                    String input = workbench.input.getText();
                    var report = new StackTraceReport(packages.getText(), fold.isSelected());
                    return () -> report.analyze(input);
                },
                SAMPLE
        ).enableLive(true);

        Buttons.bindCopy(copyLocBtn, () -> {
            int row = frameTable.getSelectedRow();
            if (row < 0) return "";
            Object loc = frameTable.getValueAt(row, 2);
            return loc == null ? "" : loc.toString();
        }, workbench.getStatusStrip());

        workbench.setStructuredResultView(I18n.get("kit.workbench.structuredTab"), structuredPanel);
        workbench.onResult(res -> populateFrames(frameModel, workbench.input.getText(), packages.getText(), fold.isSelected()));

        fold.addActionListener(e -> workbench.triggerRunNow());
        packages.addActionListener(e -> workbench.triggerRunNow());

        JPanel root = Layouts.page();
        root.add(workbench);
        return root;
    }

    private static void populateFrames(DefaultTableModel model, String input, String pkgs, boolean foldFramework) {
        model.setRowCount(0);
        if (input == null || input.isBlank()) return;
        try {
            List<StackTraceParser.Trace> traces = new StackTraceParser().parse(input);
            StackTraceReport report = new StackTraceReport(pkgs, foldFramework);
            if (traces.isEmpty()) return;
            StackTraceParser.Trace first = traces.get(0);
            StackTraceParser.Block rootCause = first.rootCause();
            model.addRow(new Object[]{"ROOT CAUSE", rootCause.header(), "-"});
            for (StackTraceParser.Block block : first.blocks()) {
                for (StackTraceParser.Frame frame : block.frames()) {
                    boolean app = report.isAppFrame(frame);
                    if (!app && foldFramework) continue;
                    model.addRow(new Object[]{
                            app ? "APP" : block.relation().name(),
                            frame.className() + "." + frame.method(),
                            frame.location()
                    });
                }
            }
        } catch (Exception ignored) {
            // 错误已通过 TextWorkbench 文本与状态栏呈现
        }
    }

    @Override
    public void closeResources() {
        if (workbench != null) workbench.closeResources();
    }
}
