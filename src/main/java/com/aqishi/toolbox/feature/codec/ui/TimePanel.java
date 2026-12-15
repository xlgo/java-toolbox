package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.TimeConversions;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 时间戳 ↔ 日期互转工作台：
 * 面板隐藏时自动停止实时时钟（零空转）、自动识别秒/毫秒/微秒/纳秒及 ISO 格式且切单位不覆写用户输入。
 */
public class TimePanel extends ToolPanel implements ManagedResourceOwner {

    private Timer timer;
    private JLabel topMsValueLabel;
    private JLabel topSecValueLabel;
    private StatusStrip statusStrip;

    public TimePanel() {
        super(ToolCatalog.TIMESTAMP);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        // 1. 当前时间卡片
        topMsValueLabel = new JLabel("0000000000000");
        topMsValueLabel.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 22f));
        topMsValueLabel.setForeground(Tokens.accent());

        topSecValueLabel = new JLabel("0000000000");
        topSecValueLabel.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 22f));
        topSecValueLabel.setForeground(Tokens.foreground());

        JButton refreshBtn = Buttons.snug(I18n.get("codec.kit.time.refresh"), WorkbenchIcons.refresh());
        JButton copyTopBtn = Buttons.secondary(I18n.get("codec.kit.time.copy"), WorkbenchIcons.copy());
        refreshBtn.addActionListener(e -> updateCurrentTimeLabels());
        Buttons.bindCopy(copyTopBtn, topMsValueLabel::getText, statusStrip);

        Card currentCard = Card.collapsible(I18n.get("codec.kit.time.current"));
        currentCard.setContent(Layouts.columns(Tokens.SPACE_XL,
                valueBlock(I18n.get("codec.kit.time.millis"), topMsValueLabel),
                valueBlock(I18n.get("codec.kit.time.seconds"), topSecValueLabel)));
        currentCard.addHeaderAction(refreshBtn);
        currentCard.addHeaderAction(copyTopBtn);

        // 2. 时间戳 → 时间（不破坏用户输入：切换单位仅重算结果）
        JTextField tsInput = Fields.mono(String.valueOf(System.currentTimeMillis() / 1000));
        tsInput.setToolTipText(I18n.get("codec.kit.time.autoTip"));
        JComboBox<String> unitCombo = Fields.combo(new String[]{
                I18n.get("codec.kit.time.auto"), "s", "ms", "μs"}, 100);
        unitCombo.getAccessibleContext().setAccessibleName(I18n.get("codec.kit.time.unit"));
        JComboBox<String> fmtCombo = Fields.combo(new String[]{
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd HH:mm:ss.SSS",
                "yyyy/MM/dd HH:mm:ss",
                "yyyy-MM-dd",
                "HH:mm:ss"
        });
        fmtCombo.setEditable(true);
        JComboBox<String> tzCombo = Fields.combo(buildTimeZones());
        tzCombo.setEditable(true);

        JTextField leftResultField = Fields.mono("");
        leftResultField.setEditable(false);
        leftResultField.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 14f));
        JTextField isoResultField = Fields.mono("");
        isoResultField.setEditable(false);

        JButton copyLeftResultBtn = Buttons.ghost(I18n.get("codec.kit.time.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyLeftResultBtn, leftResultField::getText, statusStrip);
        JButton copyIsoBtn = Buttons.ghost(I18n.get("codec.kit.time.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyIsoBtn, isoResultField::getText, statusStrip);

        Runnable convertTsNow = () -> {
            String inputStr = tsInput.getText().trim();
            if (inputStr.isEmpty()) {
                leftResultField.setText("");
                isoResultField.setText("");
                return;
            }
            try {
                Instant instant = parseEpochSmart(inputStr, unitCombo.getSelectedIndex());
                ZoneId zone = ZoneId.of(getSelectedZoneId(tzCombo));
                String pattern = String.valueOf(fmtCombo.getSelectedItem()).trim();
                leftResultField.setText(instant.atZone(zone).format(DateTimeFormatter.ofPattern(pattern)));
                isoResultField.setText(instant.toString());
                statusStrip.clear();
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        };

        JButton leftConvertBtn = Buttons.primary(I18n.get("codec.kit.format.convert"), WorkbenchIcons.swap());
        leftConvertBtn.addActionListener(e -> convertTsNow.run());
        unitCombo.addActionListener(e -> convertTsNow.run());
        fmtCombo.addActionListener(e -> convertTsNow.run());
        tzCombo.addActionListener(e -> convertTsNow.run());
        tsInput.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { convertTsNow.run(); }
            @Override public void removeUpdate(DocumentEvent e) { convertTsNow.run(); }
            @Override public void changedUpdate(DocumentEvent e) { convertTsNow.run(); }
        });

        FormGrid tsForm = new FormGrid();
        tsForm.row(I18n.get("codec.kit.time.timestamp"), tsInput, unitCombo);
        tsForm.row(I18n.get("codec.kit.time.pattern"), fmtCombo);
        tsForm.row(I18n.get("codec.kit.time.zone"), tzCombo);
        tsForm.row(I18n.get("devtools.output"), leftResultField, copyLeftResultBtn);
        tsForm.row("ISO-8601 UTC", isoResultField, copyIsoBtn);

        Card tsCard = Card.titled(I18n.get("codec.kit.time.toDate"));
        tsCard.setContent(tsForm);
        tsCard.addHeaderAction(leftConvertBtn);

        // 3. 时间 → 时间戳
        JTextField dateStrInput = Fields.mono("");
        dateStrInput.setText(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        JComboBox<String> rightTzCombo = Fields.combo(buildTimeZones());
        rightTzCombo.setEditable(true);

        JButton setNowBtn = Buttons.snug(I18n.get("codec.kit.time.now"));
        JButton clearDateBtn = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());

        JTextField secResultField = Fields.mono("");
        secResultField.setEditable(false);
        secResultField.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 13f));
        JTextField msResultField = Fields.mono("");
        msResultField.setEditable(false);
        msResultField.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 13f));

        Runnable convertHumanNow = () -> {
            String inputStr = dateStrInput.getText().trim();
            if (inputStr.isEmpty()) {
                secResultField.setText("");
                msResultField.setText("");
                return;
            }
            try {
                Instant instant;
                if (inputStr.endsWith("Z") || (inputStr.contains("T") && (inputStr.contains("+") || inputStr.lastIndexOf('-') > 9))) {
                    instant = Instant.parse(inputStr);
                } else {
                    String pattern = String.valueOf(fmtCombo.getSelectedItem()).trim();
                    ZoneId zone = ZoneId.of(getSelectedZoneId(rightTzCombo));
                    instant = TimeConversions.parse(inputStr, pattern, zone);
                }
                secResultField.setText(String.valueOf(instant.getEpochSecond()));
                msResultField.setText(String.valueOf(instant.toEpochMilli()));
                statusStrip.clear();
            } catch (Exception ex) {
                statusStrip.error(I18n.get("tool.time.error.parse", ex.getMessage()));
            }
        };

        setNowBtn.addActionListener(e -> {
            String pattern = String.valueOf(fmtCombo.getSelectedItem()).trim();
            ZoneId zone = ZoneId.of(getSelectedZoneId(rightTzCombo));
            dateStrInput.setText(ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern(pattern)));
            convertHumanNow.run();
        });
        clearDateBtn.addActionListener(e -> dateStrInput.setText(""));

        JButton rightConvertBtn = Buttons.primary(I18n.get("codec.kit.format.convert"), WorkbenchIcons.swap());
        rightConvertBtn.addActionListener(e -> convertHumanNow.run());
        rightTzCombo.addActionListener(e -> convertHumanNow.run());
        dateStrInput.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { convertHumanNow.run(); }
            @Override public void removeUpdate(DocumentEvent e) { convertHumanNow.run(); }
            @Override public void changedUpdate(DocumentEvent e) { convertHumanNow.run(); }
        });

        FormGrid humanForm = new FormGrid();
        humanForm.row(I18n.get("codec.kit.time.date"), dateStrInput, setNowBtn);
        humanForm.row(I18n.get("codec.kit.time.zone"), rightTzCombo);
        humanForm.row(I18n.get("codec.kit.time.seconds"), secResultField, copyButton(secResultField));
        humanForm.row(I18n.get("codec.kit.time.millis"), msResultField, copyButton(msResultField));

        Card humanCard = Card.titled(I18n.get("codec.kit.time.toEpoch"));
        humanCard.setContent(humanForm);
        humanCard.addHeaderAction(clearDateBtn).addHeaderAction(rightConvertBtn);

        JPanel conversions = new JPanel(new GridLayout(0, 2, Tokens.SPACE_MD, Tokens.SPACE_MD));
        conversions.setOpaque(false);
        conversions.add(tsCard);
        conversions.add(humanCard);
        conversions.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) {
                GridLayout grid = (GridLayout) conversions.getLayout();
                int columns = conversions.getWidth() >= 900 ? 2 : 1;
                if (grid.getColumns() != columns) {
                    grid.setColumns(columns);
                    conversions.revalidate();
                }
            }
        });
        root.add(Layouts.stack(Tokens.SPACE_MD, currentCard, conversions), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        convertTsNow.run();
        convertHumanNow.run();
        updateCurrentTimeLabels();

        timer = new Timer(200, e -> updateCurrentTimeLabels());
        Timers.bindToShowing(root, timer, () -> true, this::updateCurrentTimeLabels);
        Timers.startIfShowing(root, timer);

        return root;
    }

    private static Instant parseEpochSmart(String raw, int unitIdx) {
        long val = Long.parseLong(raw);
        int digits = raw.startsWith("-") ? raw.length() - 1 : raw.length();
        return switch (unitIdx) {
            case 1 -> Instant.ofEpochSecond(val);
            case 2 -> Instant.ofEpochMilli(val);
            case 3 -> Instant.ofEpochSecond(val / 1_000_000L, (val % 1_000_000L) * 1_000L);
            default -> {
                if (digits >= 18) {
                    yield Instant.ofEpochSecond(val / 1_000_000_000L, val % 1_000_000_000L);
                }
                if (digits >= 15) {
                    yield Instant.ofEpochSecond(val / 1_000_000L, (val % 1_000_000L) * 1_000L);
                }
                if (digits >= 12) {
                    yield Instant.ofEpochMilli(val);
                }
                yield Instant.ofEpochSecond(val);
            }
        };
    }

    private static JPanel valueBlock(String caption, JLabel value) {
        JPanel block = Layouts.box(0, Tokens.SPACE_XS);
        block.add(Fields.caption(caption), BorderLayout.NORTH);
        block.add(value, BorderLayout.CENTER);
        return block;
    }

    private JButton copyButton(JTextField field) {
        JButton copyBtn = Buttons.ghost(I18n.get("codec.kit.time.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, field::getText, statusStrip);
        return copyBtn;
    }

    private void updateCurrentTimeLabels() {
        long ms = System.currentTimeMillis();
        if (topMsValueLabel != null) topMsValueLabel.setText(String.valueOf(ms));
        if (topSecValueLabel != null) topSecValueLabel.setText(String.valueOf(ms / 1000));
    }

    private String formatOffsetShort(String offsetStr) {
        if (offsetStr == null || "Z".equals(offsetStr) || "+00:00".equals(offsetStr) || "-00:00".equals(offsetStr) || "00:00".equals(offsetStr)) {
            return "+0";
        }
        try {
            String[] parts = offsetStr.split(":");
            int hours = Integer.parseInt(parts[0]);
            int minutes = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return minutes == 0 ? (hours >= 0 ? "+" : "") + hours : (hours >= 0 ? "+" : "") + hours + ":" + String.format("%02d", minutes);
        } catch (Exception e) {
            return offsetStr;
        }
    }

    private String[] buildTimeZones() {
        List<String> list = new ArrayList<>();
        ZoneId sysId = ZoneId.systemDefault();
        String sysName = sysId.getId();
        String offsetStr = Instant.now().atZone(sysId).getOffset().getId();
        list.add(sysName + " (UTC" + formatOffsetShort(offsetStr) + ")");

        for (String entry : new String[]{"Asia/Shanghai", "UTC", "GMT", "Asia/Tokyo", "Europe/London", "America/New_York", "Europe/Paris", "Australia/Sydney"}) {
            String currentOffset = Instant.now().atZone(ZoneId.of(entry)).getOffset().getId();
            String disp = entry + " (UTC" + formatOffsetShort(currentOffset) + ")";
            if (!entry.equals(sysName) && !list.contains(disp)) {
                list.add(disp);
            }
        }
        return list.toArray(new String[0]);
    }

    private String getSelectedZoneId(JComboBox<String> combo) {
        String selected = (String) combo.getSelectedItem();
        if (selected == null) return ZoneId.systemDefault().getId();
        return selected.contains(" ") ? selected.split(" ")[0] : selected;
    }

    @Override
    public void closeResources() {
        Timer running = timer;
        timer = null;
        if (running != null && running.isRunning()) {
            running.stop();
        }
    }
}
