package com.aqishi.toolbox.feature.system.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.system.domain.CronConflictDetector;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.TimeZone;

/**
 * 多 Cron 任务冲突检测与时间窗预测面板。
 *
 * <p>保留 {@link TextWorkbench} 双视图契约，同时提供碰撞明细表、支持 Linux {@code crontab -l} 格式行、
 * 时区切换与实时防抖分析。</p>
 */
public final class CronConflictPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String SAMPLE =
            "# Nightly batch, Quartz or Linux crontab lines\n"
                    + "db_backup         0 0 2 * * ?\n"
                    + "log_archive       0 0 2 * * ?\n"
                    + "temp_cleanup      0 0 2 * * ?\n"
                    + "report_daily      0 30 2 * * ?\n"
                    + "token_refresh     0 */15 * * * ?\n"
                    + "0 */5 * * * /usr/local/bin/health_check.sh\n";

    private TextWorkbench workbench;

    public CronConflictPanel() {
        super(ToolCatalog.CRON_CONFLICT);
    }

    @Override
    protected JComponent build() {
        String[] windowKeys = {"24h", "1h", "6h", "7d", "30d"};
        JComboBox<String> windowCombo = Fields.combo(windowKeys, 100);
        windowCombo.setSelectedItem("24h");

        String sysTz = ZoneId.systemDefault().getId();
        JComboBox<String> tzCombo = Fields.combo(new String[]{sysTz, "UTC", "Asia/Shanghai", "America/New_York"}, 170);

        JPanel settingsPanel = Layouts.wrapRow(
                Fields.label(I18n.get("cron.conflict.window")), windowCombo,
                Fields.label(I18n.get("system.kit.cron.timezone")), tzCombo,
                Fields.note(I18n.get("cron.conflict.hint"))
        );
        Card optionsCard = Card.collapsible(I18n.get("tool.netdiag.label.options"));
        optionsCard.setContent(settingsPanel);

        DefaultTableModel collisionModel = new DefaultTableModel(new Object[]{
                I18n.get("system.kit.cron.colTime"),
                I18n.get("system.kit.cron.colCount"),
                I18n.get("system.kit.cron.colTasks")
        }, 0) {
            @Override public boolean isCellEditable(int row, int col) { return false; }
        };
        JTable collisionTable = new JTable(collisionModel);
        Tables.style(collisionTable);

        JPanel structuredPanel = Layouts.box(0, Tokens.SPACE_SM);
        structuredPanel.add(Fields.scrollBoxed(collisionTable), BorderLayout.CENTER);

        workbench = new TextWorkbench(
                optionsCard,
                () -> {
                    String input = workbench.input.getText();
                    String selected = (String) windowCombo.getSelectedItem();
                    Duration duration = parseDuration(selected);
                    ZoneId zone = parseZone((String) tzCombo.getSelectedItem());
                    return () -> new CronConflictDetector(duration, zone).analyze(input);
                },
                SAMPLE
        ).enableLive(true);

        workbench.setStructuredResultView(I18n.get("system.kit.cron.collisionsTab"), structuredPanel);
        workbench.onResult(res -> updateStructuredTable(
                collisionModel,
                workbench.input.getText(),
                parseDuration((String) windowCombo.getSelectedItem()),
                parseZone((String) tzCombo.getSelectedItem())
        ));

        windowCombo.addActionListener(e -> workbench.triggerRunNow());
        tzCombo.addActionListener(e -> workbench.triggerRunNow());

        JPanel root = Layouts.page();
        root.add(workbench);
        return root;
    }

    private static void updateStructuredTable(DefaultTableModel model, String input, Duration duration, ZoneId zone) {
        model.setRowCount(0);
        if (input == null || input.isBlank()) return;
        try {
            List<CronConflictDetector.TaskSpec> tasks = CronConflictDetector.parseTasks(input);
            if (tasks.isEmpty()) return;
            CronConflictDetector.ConflictReport report = new CronConflictDetector(duration, zone).detect(tasks, Instant.now());
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            sdf.setTimeZone(TimeZone.getTimeZone(zone));
            for (CronConflictDetector.Collision c : report.collisions()) {
                model.addRow(new Object[]{sdf.format(c.time()), c.concurrency(), String.join(", ", c.taskNames())});
            }
        } catch (Exception ignored) {
            // 错误已由 TextWorkbench StatusStrip 与原始文本流呈现
        }
    }

    private static Duration parseDuration(String selected) {
        return switch (selected != null ? selected : "24h") {
            case "1h" -> Duration.ofHours(1);
            case "6h" -> Duration.ofHours(6);
            case "7d" -> Duration.ofDays(7);
            case "30d" -> Duration.ofDays(30);
            default -> Duration.ofHours(24);
        };
    }

    private static ZoneId parseZone(String tz) {
        try {
            return tz == null || tz.isBlank() ? ZoneId.systemDefault() : ZoneId.of(tz);
        } catch (Exception ex) {
            return ZoneId.systemDefault();
        }
    }

    @Override
    public void closeResources() {
        if (workbench != null) {
            workbench.closeResources();
        }
    }
}
