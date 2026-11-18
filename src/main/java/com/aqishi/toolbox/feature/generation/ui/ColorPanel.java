package com.aqishi.toolbox.feature.generation.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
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
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.Locale;

/**
 * 颜色转换面板：支持 HEX / RGB / RGBA / HSL 实时双向解析、屏幕取色、WCAG 对比度检测与 50-900 色阶。
 */
public class ColorPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String[] SHADE_LABELS = {"50", "100", "200", "300", "400", "500", "600", "700", "800", "900"};
    private static final double[] SHADE_LIGHTNESS = {0.95, 0.88, 0.78, 0.67, 0.56, 0.46, 0.37, 0.29, 0.21, 0.14};

    private JTextField hexF, rgbF, rgbaF, hslF;
    private JLabel preview;
    private JLabel wcagSummaryLabel;
    private Badges.BadgeLabel aaBadge;
    private Badges.BadgeLabel aaaBadge;
    private JButton[] shadeButtons;
    private StatusStrip statusStrip;
    private Timers.Debouncer debouncer;
    private Timer eyedropperTimer;

    private Color currentColor = new Color(0x4285F4);
    private int currentAlpha = 255;
    private boolean updatingFields;

    public ColorPanel() {
        super(ToolCatalog.COLOR_CONVERT);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();
        debouncer = new Timers.Debouncer(120, () -> {});

        hexF = Fields.mono("");
        rgbF = Fields.mono("");
        rgbaF = Fields.mono("");
        hslF = Fields.mono("");

        JButton copyHexBtn = Buttons.ghost(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        JButton copyRgbBtn = Buttons.ghost(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        JButton copyRgbaBtn = Buttons.ghost(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        JButton copyHslBtn = Buttons.ghost(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyHexBtn, hexF::getText, statusStrip);
        Buttons.bindCopy(copyRgbBtn, rgbF::getText, statusStrip);
        Buttons.bindCopy(copyRgbaBtn, rgbaF::getText, statusStrip);
        Buttons.bindCopy(copyHslBtn, hslF::getText, statusStrip);

        FormGrid form = new FormGrid();
        form.row("HEX (#RRGGBB)", hexF, copyHexBtn);
        form.row("RGB (r,g,b)", rgbF, copyRgbBtn);
        form.row("RGBA (r,g,b,a)", rgbaF, copyRgbaBtn);
        form.row("HSL (h,s%,l%)", hslF, copyHslBtn);

        JButton chooseBtn = Buttons.primary("选择颜色...");
        chooseBtn.addActionListener(e -> chooseColor());
        JButton eyedropBtn = Buttons.secondary(I18n.get("gen.kit.color.eyedropper"));
        eyedropBtn.setToolTipText(I18n.get("gen.kit.color.eyedropperTip"));
        eyedropBtn.addActionListener(e -> pickFromScreen(eyedropBtn));

        Card valuesCard = Card.titled("色值");
        valuesCard.addHeaderAction(eyedropBtn);
        valuesCard.addHeaderAction(chooseBtn);
        valuesCard.setContent(form);

        preview = new JLabel("PREVIEW", SwingConstants.CENTER);
        preview.setOpaque(true);
        preview.setFont(Tokens.fontTitle());
        preview.setPreferredSize(new Dimension(220, 76));
        preview.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        preview.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) { chooseColor(); }
        });

        wcagSummaryLabel = Fields.caption("");
        aaBadge = Badges.neutral("AA");
        aaaBadge = Badges.neutral("AAA");
        JPanel wcagRow = Layouts.wrapRow(wcagSummaryLabel, aaBadge, aaaBadge);

        Card wcagCard = Card.titled(I18n.get("gen.kit.color.wcag"));
        wcagCard.setContent(Layouts.stack(Tokens.SPACE_SM, preview, wcagRow));

        JPanel shadesGrid = new JPanel(new GridLayout(1, SHADE_LABELS.length, Tokens.SPACE_XS, 0));
        shadesGrid.setOpaque(false);
        shadeButtons = new JButton[SHADE_LABELS.length];
        for (int i = 0; i < SHADE_LABELS.length; i++) {
            JButton btn = new JButton(SHADE_LABELS[i]);
            btn.setOpaque(true);
            btn.setFocusPainted(false);
            btn.setPreferredSize(new Dimension(48, 44));
            btn.setFont(Tokens.fontCaption().deriveFont(Font.BOLD));
            btn.addActionListener(e -> {
                String hex = btn.getToolTipText();
                if (hex != null && !hex.isEmpty()) {
                    UIUtils.copyToClipboard(hex);
                    statusStrip.success(hex);
                }
            });
            shadeButtons[i] = btn;
            shadesGrid.add(btn);
        }

        Card shadesCard = Card.titled(I18n.get("gen.kit.color.shades"));
        shadesCard.setContent(shadesGrid);

        bindLiveParse(hexF, () -> fromHex(hexF.getText(), false));
        bindLiveParse(rgbF, () -> fromRgb(rgbF.getText()));
        bindLiveParse(rgbaF, () -> fromRgba(rgbaF.getText()));
        bindLiveParse(hslF, () -> fromHsl(hslF.getText()));

        JPanel center = Layouts.stack(Tokens.SPACE_MD, valuesCard, wcagCard, shadesCard);
        root.add(center, BorderLayout.NORTH);
        root.add(statusStrip, BorderLayout.SOUTH);

        apply(currentColor, 255, null);
        return root;
    }

    private void bindLiveParse(JTextField field, Runnable parser) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { if (!updatingFields) debouncer.trigger(parser); }
            @Override public void removeUpdate(DocumentEvent e) { if (!updatingFields) debouncer.trigger(parser); }
            @Override public void changedUpdate(DocumentEvent e) { if (!updatingFields) debouncer.trigger(parser); }
        });
    }

    private void chooseColor() {
        Color chosen = JColorChooser.showDialog(preview, "选择颜色", currentColor);
        if (chosen != null) {
            apply(chosen, 255, null);
        }
    }

    private void pickFromScreen(JButton triggerBtn) {
        if (eyedropperTimer != null && eyedropperTimer.isRunning()) {
            eyedropperTimer.stop();
        }
        triggerBtn.setEnabled(false);
        statusStrip.info(I18n.get("gen.kit.color.eyedropperTip"));
        eyedropperTimer = new Timer(2000, e -> {
            triggerBtn.setEnabled(true);
            try {
                Point p = MouseInfo.getPointerInfo().getLocation();
                Color picked = new Robot().getPixelColor(p.x, p.y);
                apply(picked, 255, null);
                statusStrip.success(String.format("#%02X%02X%02X", picked.getRed(), picked.getGreen(), picked.getBlue()));
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        });
        eyedropperTimer.setRepeats(false);
        eyedropperTimer.start();
    }

    private void fromHex(String text, boolean keepField) {
        String t = text.trim();
        if (t.startsWith("#")) t = t.substring(1);
        if (t.matches("[0-9A-Fa-f]{3}")) {
            t = "" + t.charAt(0) + t.charAt(0) + t.charAt(1) + t.charAt(1) + t.charAt(2) + t.charAt(2);
        }
        if (t.matches("[0-9A-Fa-f]{8}")) {
            int r = Integer.parseInt(t.substring(0, 2), 16);
            int g = Integer.parseInt(t.substring(2, 4), 16);
            int b = Integer.parseInt(t.substring(4, 6), 16);
            int a = Integer.parseInt(t.substring(6, 8), 16);
            apply(new Color(r, g, b), a, hexF);
            return;
        }
        if (!t.matches("[0-9A-Fa-f]{6}")) {
            statusStrip.warn(I18n.get("gen.kit.color.invalidInput"));
            return;
        }
        apply(new Color(Integer.parseInt(t, 16)), currentAlpha, hexF);
    }

    private void fromRgb(String text) {
        try {
            String[] p = text.trim().split("[,\\s]+");
            if (p.length < 3) throw new IllegalArgumentException();
            Color c = new Color(clamp(Integer.parseInt(p[0])), clamp(Integer.parseInt(p[1])), clamp(Integer.parseInt(p[2])));
            apply(c, currentAlpha, rgbF);
        } catch (Exception ex) {
            statusStrip.warn(I18n.get("gen.kit.color.invalidInput"));
        }
    }

    private void fromRgba(String text) {
        try {
            String[] p = text.trim().split("[,\\s]+");
            if (p.length < 4) throw new IllegalArgumentException();
            Color c = new Color(clamp(Integer.parseInt(p[0])), clamp(Integer.parseInt(p[1])), clamp(Integer.parseInt(p[2])));
            double aRaw = Double.parseDouble(p[3]);
            int a = aRaw <= 1.0 && p[3].contains(".") ? clamp((int) Math.round(aRaw * 255)) : clamp((int) Math.round(aRaw));
            apply(c, a, rgbaF);
        } catch (Exception ex) {
            statusStrip.warn(I18n.get("gen.kit.color.invalidInput"));
        }
    }

    private void fromHsl(String text) {
        try {
            String[] p = text.trim().split("[,\\s%]+");
            if (p.length < 3) throw new IllegalArgumentException();
            float h = Float.parseFloat(p[0]) / 360f;
            float s = Float.parseFloat(p[1]) / 100f;
            float l = Float.parseFloat(p[2]) / 100f;
            apply(hslToRgb(h, s, l), currentAlpha, hslF);
        } catch (Exception ex) {
            statusStrip.warn(I18n.get("gen.kit.color.invalidInput"));
        }
    }

    private void apply(Color c, int alpha, JTextField editedField) {
        currentColor = c;
        currentAlpha = clamp(alpha);
        updatingFields = true;
        try {
            if (editedField != hexF) {
                hexF.setText(String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue()));
            }
            if (editedField != rgbF) {
                rgbF.setText(c.getRed() + ", " + c.getGreen() + ", " + c.getBlue());
            }
            if (editedField != rgbaF) {
                rgbaF.setText(String.format(Locale.ROOT, "%d, %d, %d, %.2f",
                        c.getRed(), c.getGreen(), c.getBlue(), currentAlpha / 255.0));
            }
            if (editedField != hslF) {
                float[] hsl = rgbToHsl(c);
                hslF.setText(String.format(Locale.ROOT, "%.0f, %.0f%%, %.0f%%",
                        hsl[0] * 360, hsl[1] * 100, hsl[2] * 100));
            }
        } finally {
            updatingFields = false;
        }

        preview.setBackground(c);
        double whiteRatio = contrastRatio(c, Color.WHITE);
        double blackRatio = contrastRatio(c, Color.BLACK);
        Color bestFg = whiteRatio >= blackRatio ? Color.WHITE : Color.BLACK;
        double bestRatio = Math.max(whiteRatio, blackRatio);
        preview.setForeground(bestFg);
        preview.setText(String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue()));

        String bestName = whiteRatio >= blackRatio ? "#FFFFFF" : "#000000";
        wcagSummaryLabel.setText(I18n.get("gen.kit.color.wcagResult",
                String.format(Locale.ROOT, "%.2f", whiteRatio),
                String.format(Locale.ROOT, "%.2f", blackRatio),
                bestName));
        aaBadge.setBadge("AA " + (bestRatio >= 4.5 ? "PASS" : "FAIL"),
                bestRatio >= 4.5 ? Badges.Tone.SUCCESS : Badges.Tone.DANGER);
        aaaBadge.setBadge("AAA " + (bestRatio >= 7.0 ? "PASS" : "FAIL"),
                bestRatio >= 7.0 ? Badges.Tone.SUCCESS : Badges.Tone.WARNING);

        float[] baseHsl = rgbToHsl(c);
        for (int i = 0; i < shadeButtons.length; i++) {
            Color shade = hslToRgb(baseHsl[0], baseHsl[1], (float) SHADE_LIGHTNESS[i]);
            String hex = String.format("#%02X%02X%02X", shade.getRed(), shade.getGreen(), shade.getBlue());
            shadeButtons[i].setBackground(shade);
            shadeButtons[i].setForeground(contrastRatio(shade, Color.WHITE) >= contrastRatio(shade, Color.BLACK)
                    ? Color.WHITE : Color.BLACK);
            shadeButtons[i].setToolTipText(hex);
        }
        statusStrip.clear();
    }

    private static double contrastRatio(Color a, Color b) {
        double l1 = relativeLuminance(a);
        double l2 = relativeLuminance(b);
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }

    private static double relativeLuminance(Color c) {
        return 0.2126 * linearChannel(c.getRed() / 255.0)
                + 0.7152 * linearChannel(c.getGreen() / 255.0)
                + 0.0722 * linearChannel(c.getBlue() / 255.0);
    }

    private static double linearChannel(double v) {
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    private static float[] rgbToHsl(Color c) {
        float r = c.getRed() / 255f, g = c.getGreen() / 255f, b = c.getBlue() / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        float h, s, l = (max + min) / 2;
        if (max == min) {
            h = s = 0;
        } else {
            float d = max - min;
            s = l > 0.5f ? d / (2 - max - min) : d / (max + min);
            if (max == r) h = (g - b) / d + (g < b ? 6 : 0);
            else if (max == g) h = (b - r) / d + 2;
            else h = (r - g) / d + 4;
            h /= 6;
        }
        return new float[]{h, s, l};
    }

    private static Color hslToRgb(float h, float s, float l) {
        float r, g, b;
        if (s == 0) {
            r = g = b = l;
        } else {
            float q = l < 0.5f ? l * (1 + s) : l + s - l * s;
            float p = 2 * l - q;
            r = hue(p, q, h + 1f / 3);
            g = hue(p, q, h);
            b = hue(p, q, h - 1f / 3);
        }
        return new Color(clamp(Math.round(r * 255)), clamp(Math.round(g * 255)), clamp(Math.round(b * 255)));
    }

    private static float hue(float p, float q, float t) {
        if (t < 0) t += 1;
        if (t > 1) t -= 1;
        if (t < 1f / 6) return p + (q - p) * 6 * t;
        if (t < 1f / 2) return q;
        if (t < 2f / 3) return p + (q - p) * (2f / 3 - t) * 6;
        return p;
    }

    @Override
    public void closeResources() {
        if (debouncer != null) debouncer.cancel();
        if (eyedropperTimer != null && eyedropperTimer.isRunning()) eyedropperTimer.stop();
    }
}
