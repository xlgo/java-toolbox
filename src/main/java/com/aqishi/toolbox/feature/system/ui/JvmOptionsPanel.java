package com.aqishi.toolbox.feature.system.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.system.domain.JvmOptionAnalyzer;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;

/**
 * JVM 启动参数分析与解释面板。
 *
 * <p>保留 {@link TextWorkbench} 契约，扩展支持 JDK 25、容器规格最佳实践参数预设与结构化分类诊断表。</p>
 */
public final class JvmOptionsPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String SAMPLE =
            "# Typical Java service startup command example\n"
                    + "java -server \\\n"
                    + "  -Xms2048m -Xmx4096m -Xss512k \\\n"
                    + "  -XX:MetaspaceSize=256m -XX:MaxMetaspaceSize=512m \\\n"
                    + "  -XX:+UseG1GC -XX:MaxGCPauseMillis=200 \\\n"
                    + "  -XX:+HeapDumpOnOutOfMemoryError \\\n"
                    + "  -XX:+UseConcMarkSweepGC \\\n"
                    + "  -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai \\\n"
                    + "  -javaagent:/opt/agents/skywalking-agent.jar \\\n"
                    + "  -jar app.jar --spring.profiles.active=prod\n";

    private static final String PRESET_2C4G =
            "java -Xms2g -Xmx2g -XX:+UseG1GC -XX:MaxGCPauseMillis=100 \\\n"
                    + "  -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/heapdump.hprof \\\n"
                    + "  -Dfile.encoding=UTF-8 -jar app.jar";
    private static final String PRESET_4C8G =
            "java -Xms4g -Xmx4g -XX:+UseG1GC -XX:MaxGCPauseMillis=100 \\\n"
                    + "  -XX:MetaspaceSize=256m -XX:MaxMetaspaceSize=512m \\\n"
                    + "  -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/heapdump.hprof \\\n"
                    + "  -Xlog:gc*:file=/tmp/gc.log:time,uptime,level,tags:filecount=5,filesize=32m \\\n"
                    + "  -Dfile.encoding=UTF-8 -jar app.jar";
    private static final String PRESET_ZGC =
            "java -Xms10g -Xmx10g -XX:+UseZGC -XX:+ZGenerational \\\n"
                    + "  -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/heapdump.hprof \\\n"
                    + "  -Dfile.encoding=UTF-8 -jar app.jar";

    private TextWorkbench workbench;

    public JvmOptionsPanel() {
        super(ToolCatalog.JVM_OPTIONS);
    }

    @Override
    protected JComponent build() {
        Integer[] jdkVersions = {8, 11, 17, 21, 25};
        JComboBox<Integer> jdkCombo = Fields.combo(jdkVersions, 90);
        jdkCombo.setSelectedItem(17);

        JButton p2c4g = Buttons.snug(I18n.get("system.kit.jvm.preset2c4g"));
        JButton p4c8g = Buttons.snug(I18n.get("system.kit.jvm.preset4c8g"));
        JButton pzgc = Buttons.snug(I18n.get("system.kit.jvm.presetZgc"));

        FormGrid options = new FormGrid();
        options.row(I18n.get("jvm.jdkSelect"), Layouts.wrapRow(
                jdkCombo,
                Fields.label(I18n.get("system.kit.jvm.presets")),
                p2c4g, p4c8g, pzgc));
        options.fullRow(Fields.note(I18n.get("jvm.hint")));

        Card optionsCard = Card.collapsible(I18n.get("tool.netdiag.label.options"));
        optionsCard.setContent(options);

        DefaultTableModel diagModel = new DefaultTableModel(new Object[]{
                I18n.get("system.kit.jvm.colKind"),
                I18n.get("system.kit.jvm.colDetail")
        }, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        JTable diagTable = new JTable(diagModel);
        Tables.style(diagTable);

        JPanel structuredPanel = Layouts.box(0, Tokens.SPACE_SM);
        structuredPanel.add(Fields.scrollBoxed(diagTable), BorderLayout.CENTER);

        workbench = new TextWorkbench(
                optionsCard,
                () -> {
                    String input = workbench.input.getText();
                    Integer selectedJdk = (Integer) jdkCombo.getSelectedItem();
                    int jdk = selectedJdk != null ? selectedJdk : 17;
                    return () -> new JvmOptionAnalyzer(jdk).analyze(input);
                },
                SAMPLE
        ).enableLive(true);

        workbench.setStructuredResultView(I18n.get("kit.workbench.structuredTab"), structuredPanel);
        workbench.onResult(res -> populateSections(diagModel, res));

        jdkCombo.addActionListener(e -> workbench.triggerRunNow());
        p2c4g.addActionListener(e -> { workbench.input.setText(PRESET_2C4G); workbench.triggerRunNow(); });
        p4c8g.addActionListener(e -> { workbench.input.setText(PRESET_4C8G); workbench.triggerRunNow(); });
        pzgc.addActionListener(e -> { workbench.input.setText(PRESET_ZGC); workbench.triggerRunNow(); });

        JPanel root = Layouts.page();
        root.add(workbench);
        return root;
    }

    private static void populateSections(DefaultTableModel model, String report) {
        model.setRowCount(0);
        if (report == null || report.isBlank()) return;
        String currentSection = "Summary";
        for (String line : report.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.startsWith("===") && trimmed.endsWith("===")) {
                currentSection = trimmed.replace("===", "").trim();
            } else {
                model.addRow(new Object[]{currentSection, trimmed});
            }
        }
    }

    @Override
    public void closeResources() {
        if (workbench != null) {
            workbench.closeResources();
        }
    }
}
