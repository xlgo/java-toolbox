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
    private JSpinner batchSpinner;
    private JCheckBox upperCheck;
    private JCheckBox lowerCheck;
    private JCheckBox digitCheck;
    private JCheckBox specialCheck;
    private JCheckBox excludeAmbiguousCheck;
    private JCheckBox[] specialCharChecks;

    private JTextArea outputArea;
    private JButton copyBtn;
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
        JSpinner length = Fields.spinner(lenSlider.getValue(), lenSlider.getMinimum(), lenSlider.getMaximum(), 1);
        length.getAccessibleContext().setAccessibleName(I18n.get("gen.kit.pwd.length"));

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
        JButton selectAllBtn = Buttons.snug(I18n.get("gen.kit.pwd.selectAll"));
        JButton invertBtn = Buttons.snug(I18n.get("gen.kit.pwd.invert"));
        specialItems[specialArray.length] = selectAllBtn;
        specialItems[specialArray.length + 1] = invertBtn;
        JPanel specialRow = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, specialItems);
        JPanel lengthControls = Layouts.box(Tokens.SPACE_SM, 0);
        lengthControls.add(lenSlider);
        lengthControls.add(length, BorderLayout.EAST);
        JLabel lengthLabel = Fields.label(I18n.get("gen.kit.pwd.length"));
        lengthLabel.setLabelFor(lenSlider);

        FormGrid form = new FormGrid();
        form.row(lengthLabel, lengthControls,
                FormGrid.inline(I18n.get("gen.kit.pwd.batchCount"), batchSpinner), true);
        form.fullRow(charsetRow);
        form.fullRow(specialRow);

        JButton genBtn = Buttons.primary(I18n.get("gen.kit.pwd.generate"), WorkbenchIcons.refresh());
        Card configCard = Card.collapsible(I18n.get("gen.kit.pwd.options"));
        configCard.setContent(form);
        configCard.addHeaderAction(genBtn);

        outputArea = Fields.output(2, 40);
        outputArea.setFont(Tokens.fontMono().deriveFont(14f));
        outputArea.getAccessibleContext().setAccessibleName(I18n.get("gen.kit.data.tabPassword"));
        entropyBadge = Badges.neutral(I18n.get("gen.kit.pwd.entropy", "0.0"));
        strengthBar = new JProgressBar(0, 100);
        strengthBar.setOpaque(false);
        strengthBar.setPreferredSize(new Dimension(Tokens.CONTROL_HEIGHT * 2, Tokens.SPACE_SM));

        copyBtn = Buttons.secondary(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, () -> outputArea.getText().trim(), statusStrip);

        Card resultCard = Card.flush(I18n.get("gen.kit.data.tabPassword"));
        resultCard.addHeaderStatus(strengthBar);
        resultCard.addHeaderStatus(entropyBadge);
        resultCard.addHeaderAction(copyBtn);
        CodeEditor output = CodeEditor.wrap(outputArea, true);
        output.getScrollPane().setMinimumSize(new Dimension(0, Tokens.CONTROL_HEIGHT * 2));
        resultCard.setContent(output);

        root.add(configCard, BorderLayout.NORTH);
        root.add(resultCard, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        length.addChangeListener(e -> lenSlider.setValue((Integer) length.getValue()));
        lenSlider.addChangeListener(e -> {
            length.setValue(lenSlider.getValue());
            debouncer.trigger();
        });
        batchSpinner.addChangeListener(e -> debouncer.trigger());
        for (JCheckBox cb : new JCheckBox[]{upperCheck, lowerCheck, digitCheck, excludeAmbiguousCheck}) {
            cb.addActionListener(e -> debouncer.trigger());
        }
        specialCheck.addActionListener(e -> {
            specialRow.setVisible(specialCheck.isSelected());
            debouncer.trigger();
        });
        selectAllBtn.addActionListener(e -> {
            for (JCheckBox cb : specialCharChecks) cb.setSelected(true);
            debouncer.trigger();
        });
        invertBtn.addActionListener(e -> {
            for (JCheckBox cb : specialCharChecks) cb.setSelected(!cb.isSelected());
            debouncer.trigger();
        });
        genBtn.addActionListener(e -> {
            debouncer.cancel();
            generatePassword();
        });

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

        copyBtn.setEnabled(!groups.isEmpty());
        if (groups.isEmpty()) {
            outputArea.setText("");
            entropyBadge.setBadge(I18n.get("gen.kit.pwd.entropy", "0.0"), Badges.Tone.DANGER);
            strengthBar.setValue(0);
            statusStrip.warn(I18n.get("gen.kit.pwd.noCharacters"));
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
                if (cb.isSelected()) sb.append(cb.getText());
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
