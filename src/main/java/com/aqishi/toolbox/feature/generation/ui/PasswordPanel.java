package com.aqishi.toolbox.feature.generation.ui;

import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.*;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * 强密码生成器面板：支持排除易混淆字符、批量生成、防抖实时刷新及信息熵强度评估。
 */
public class PasswordPanel implements ManagedResourceOwner {

    private static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijklmnopqrstuvwxyz";
    private static final String DIGITS = "0123456789";
    private static final String DEFAULT_SPECIAL = "!@#$%^&*_+-=|";
    private static final String AMBIGUOUS = "0Oo1lI";
    private static final SecureRandom RANDOM = new SecureRandom();

    private JSlider lenSlider;
    private JTextField lenValueLabel;
    private JSpinner batchSpinner;
    private JCheckBox upperCheck;
    private JCheckBox lowerCheck;
    private JCheckBox digitCheck;
    private JCheckBox specialCheck;
    private JCheckBox excludeAmbiguousCheck;
    private JCheckBox[] specialCharChecks;

    private JTextArea outputArea;
    private Badges.BadgeLabel entropyBadge;
    private JProgressBar strengthBar;
    private StatusStrip statusStrip;
    private Timers.Debouncer debouncer;

    public JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();
        debouncer = new Timers.Debouncer(90, this::generatePassword);

        lenSlider = new JSlider(8, 64, 16);
        lenSlider.setPaintTicks(true);
        lenSlider.setMajorTickSpacing(8);
        lenSlider.setMinorTickSpacing(2);
        lenSlider.setOpaque(false);
        lenValueLabel = Fields.mono("16");
        lenValueLabel.setPreferredSize(new Dimension(36, Tokens.CONTROL_HEIGHT));

        batchSpinner = Fields.spinner(1, 1, 50, 1);
        upperCheck = Fields.check(I18n.get("gen.kit.pwd.upper"), true);
        lowerCheck = Fields.check(I18n.get("gen.kit.pwd.lower"), true);
        digitCheck = Fields.check(I18n.get("gen.kit.pwd.digits"), true);
        specialCheck = Fields.check(I18n.get("gen.kit.pwd.symbols"), true);
        excludeAmbiguousCheck = Fields.check(I18n.get("gen.kit.pwd.excludeAmbiguous"), false);

        JPanel charsetRow = Layouts.wrapRow(
                upperCheck, lowerCheck, digitCheck, specialCheck, excludeAmbiguousCheck);

        char[] specialArray = DEFAULT_SPECIAL.toCharArray();
        specialCharChecks = new JCheckBox[specialArray.length];
        JComponent[] specialItems = new JComponent[specialArray.length + 2];
        for (int i = 0; i < specialArray.length; i++) {
            specialCharChecks[i] = Fields.check(String.valueOf(specialArray[i]), true);
            specialCharChecks[i].setFont(Tokens.fontMono());
            specialCharChecks[i].addActionListener(e -> debouncer.trigger());
            specialItems[i] = specialCharChecks[i];
        }
        JButton selectAllBtn = Buttons.ghost("全选");
        JButton invertBtn = Buttons.ghost("反选");
        specialItems[specialArray.length] = selectAllBtn;
        specialItems[specialArray.length + 1] = invertBtn;
        JPanel specialRow = Layouts.wrapRow(specialItems);

        JPanel batchWrap = Layouts.box();
        batchWrap.add(batchSpinner, BorderLayout.WEST);

        FormGrid form = new FormGrid();
        form.row(I18n.get("gen.kit.pwd.length"), lenSlider, lenValueLabel);
        form.row(I18n.get("gen.kit.pwd.batchCount"), batchWrap);
        form.fullRow(charsetRow);
        form.fullRow(specialRow);

        JButton genBtn = Buttons.primary(I18n.get("gen.kit.pwd.generate"), WorkbenchIcons.refresh());
        Card configCard = Card.titled(I18n.get("gen.kit.data.tabPassword"));
        configCard.setContent(form);
        configCard.addHeaderAction(genBtn);

        outputArea = Fields.output(8, 40);
        outputArea.setFont(Tokens.fontMono().deriveFont(14f));
        entropyBadge = Badges.neutral(I18n.get("gen.kit.pwd.entropy", "0.0"));
        strengthBar = new JProgressBar(0, 100);
        strengthBar.setOpaque(false);
        strengthBar.setPreferredSize(new Dimension(140, 10));

        JButton copyBtn = Buttons.secondary(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, () -> outputArea.getText().trim(), statusStrip);

        Card resultCard = Card.flush(I18n.get("gen.kit.data.tabPassword"));
        resultCard.addHeaderStatus(entropyBadge);
        resultCard.addHeaderAction(copyBtn);
        resultCard.setContent(CodeEditor.wrap(outputArea, true));
        resultCard.setFooter(strengthBar);

        root.add(configCard, BorderLayout.NORTH);
        root.add(resultCard, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        lenSlider.addChangeListener(e -> {
            lenValueLabel.setText(String.valueOf(lenSlider.getValue()));
            debouncer.trigger();
        });
        batchSpinner.addChangeListener(e -> debouncer.trigger());
        for (JCheckBox cb : new JCheckBox[]{upperCheck, lowerCheck, digitCheck, excludeAmbiguousCheck}) {
            cb.addActionListener(e -> debouncer.trigger());
        }
        specialCheck.addActionListener(e -> {
            boolean selected = specialCheck.isSelected();
            for (JCheckBox cb : specialCharChecks) cb.setEnabled(selected);
            selectAllBtn.setEnabled(selected);
            invertBtn.setEnabled(selected);
            debouncer.trigger();
        });
        selectAllBtn.addActionListener(e -> {
            for (JCheckBox cb : specialCharChecks) if (cb.isEnabled()) cb.setSelected(true);
            debouncer.trigger();
        });
        invertBtn.addActionListener(e -> {
            for (JCheckBox cb : specialCharChecks) if (cb.isEnabled()) cb.setSelected(!cb.isSelected());
            debouncer.trigger();
        });
        genBtn.addActionListener(e -> generatePassword());

        generatePassword();
        return root;
    }

    private void generatePassword() {
        int length = lenSlider.getValue();
        int batchCount = ((Number) batchSpinner.getValue()).intValue();
        boolean noAmbiguous = excludeAmbiguousCheck.isSelected();

        String upper = filterChars(UPPER, noAmbiguous);
        String lower = filterChars(LOWER, noAmbiguous);
        String digits = filterChars(DIGITS, noAmbiguous);
        String specials = specialCheck.isSelected() ? filterChars(getSelectedSpecialChars(), noAmbiguous) : "";

        java.util.List<String> groups = new java.util.ArrayList<>();
        if (upperCheck.isSelected() && !upper.isEmpty()) groups.add(upper);
        if (lowerCheck.isSelected() && !lower.isEmpty()) groups.add(lower);
        if (digitCheck.isSelected() && !digits.isEmpty()) groups.add(digits);
        if (specialCheck.isSelected() && !specials.isEmpty()) groups.add(specials);

        if (groups.isEmpty()) {
            outputArea.setText("");
            entropyBadge.setBadge(I18n.get("gen.kit.pwd.entropy", "0.0"), Badges.Tone.DANGER);
            strengthBar.setValue(0);
            statusStrip.warn(I18n.get("wechat.send.invalid"));
            return;
        }

        StringBuilder pool = new StringBuilder();
        for (String g : groups) pool.append(g);
        String poolStr = pool.toString();

        StringBuilder out = new StringBuilder();
        for (int b = 0; b < batchCount; b++) {
            if (b > 0) out.append('\n');
            out.append(buildOnePassword(length, groups, poolStr));
        }
        outputArea.setText(out.toString());
        outputArea.setCaretPosition(0);

        double bits = length * (Math.log(poolStr.length()) / Math.log(2.0));
        updateStrengthIndicator(bits);
        statusStrip.clear();
    }

    private static String buildOnePassword(int length, java.util.List<String> groups, String pool) {
        StringBuilder pwd = new StringBuilder(length);
        for (String group : groups) {
            if (pwd.length() < length) {
                pwd.append(group.charAt(RANDOM.nextInt(group.length())));
            }
        }
        while (pwd.length() < length) {
            pwd.append(pool.charAt(RANDOM.nextInt(pool.length())));
        }
        char[] chars = pwd.toString().toCharArray();
        for (int i = chars.length - 1; i > 0; i--) {
            int j = RANDOM.nextInt(i + 1);
            char tmp = chars[i];
            chars[i] = chars[j];
            chars[j] = tmp;
        }
        return new String(chars);
    }

    private String getSelectedSpecialChars() {
        StringBuilder sb = new StringBuilder();
        if (specialCharChecks != null) {
            for (JCheckBox cb : specialCharChecks) {
                if (cb.isSelected() && cb.isEnabled()) sb.append(cb.getText());
            }
        }
        return sb.toString();
    }

    private static String filterChars(String source, boolean excludeAmbiguous) {
        if (!excludeAmbiguous || source.isEmpty()) return source;
        StringBuilder sb = new StringBuilder(source.length());
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (AMBIGUOUS.indexOf(c) < 0) sb.append(c);
        }
        return sb.toString();
    }

    private void updateStrengthIndicator(double bits) {
        Badges.Tone tone;
        Color barColor;
        int pct;
        if (bits >= 80) {
            tone = Badges.Tone.SUCCESS;
            barColor = Tokens.success();
            pct = 100;
        } else if (bits >= 50) {
            tone = Badges.Tone.WARNING;
            barColor = Tokens.warning();
            pct = 62;
        } else {
            tone = Badges.Tone.DANGER;
            barColor = Tokens.danger();
            pct = 28;
        }
        entropyBadge.setBadge(I18n.get("gen.kit.pwd.entropy", String.format(Locale.ROOT, "%.1f", bits)), tone);
        strengthBar.setValue(pct);
        strengthBar.setForeground(barColor);
    }

    @Override
    public void closeResources() {
        if (debouncer != null) {
            debouncer.cancel();
        }
    }
}
