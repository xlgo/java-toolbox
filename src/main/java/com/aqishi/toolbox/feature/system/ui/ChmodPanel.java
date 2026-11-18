package com.aqishi.toolbox.feature.system.ui;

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
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;

/**
 * Linux 权限计算器 (Chmod Calculator)
 *
 * <p>提供 r/w/x 与特殊位矩阵勾选、八进制数字、符号权限或完整 {@code ls -l} 权限段的双向实时解析，
 * 并内置危险权限徽章告警、{@code -R} 递归命令生成及无阻塞一键复制。</p>
 */
public class ChmodPanel extends ToolPanel implements ManagedResourceOwner {

    private JCheckBox[][] permBoxes;
    private JCheckBox[] specialBoxes;
    private JTextField octalField;
    private JTextField symbolicField;
    private JTextField chmodCmdField;
    private JTextField filenameField;
    private JCheckBox recursiveCheck;
    private Badges.BadgeLabel riskBadge;
    private StatusStrip statusStrip;
    private boolean isUpdatingFromCode = false;

    public ChmodPanel() {
        super(ToolCatalog.CHMOD_CALC);
    }

    @Override
    protected JComponent build() {
        permBoxes = new JCheckBox[3][3];
        specialBoxes = new JCheckBox[3];
        statusStrip = new StatusStrip();

        octalField = Fields.mono("0755");
        symbolicField = Fields.mono("rwxr-xr-x");
        filenameField = Fields.text("filename");
        chmodCmdField = Fields.mono("");
        chmodCmdField.setEditable(false);
        recursiveCheck = Fields.check(I18n.get("system.kit.chmod.recursive"), false);
        riskBadge = Badges.neutral(I18n.get("system.kit.chmod.safe"));

        // --- 顶部：八进制/符号换算 + 常用预设 ---
        FormGrid topForm = new FormGrid();
        topForm.row(I18n.get("system.kit.chmod.octal"), octalField);
        topForm.row(I18n.get("system.kit.chmod.symbolic"), symbolicField);
        JPanel presetRow = Layouts.wrapRow(
                Fields.label(I18n.get("system.kit.chmod.presets")),
                presetButton(I18n.get("system.kit.chmod.preset755"), "755"),
                presetButton(I18n.get("system.kit.chmod.preset644"), "644"),
                presetButton(I18n.get("system.kit.chmod.preset700"), "700"),
                presetButton(I18n.get("system.kit.chmod.preset600"), "600"),
                presetButton(I18n.get("system.kit.chmod.preset777"), "777")
        );
        topForm.fullRow(presetRow);

        Card topCard = Card.titled(I18n.get("system.kit.chmod.title"));
        topCard.addHeaderStatus(riskBadge);
        topCard.setContent(topForm);

        // --- 中央：可视化权限矩阵 ---
        JPanel matrixGrid = new JPanel(new GridLayout(5, 4, Tokens.SPACE_MD, Tokens.SPACE_SM));
        matrixGrid.setOpaque(false);
        matrixGrid.add(new JLabel(""));
        matrixGrid.add(boldCenter(I18n.get("system.kit.chmod.owner")));
        matrixGrid.add(boldCenter(I18n.get("system.kit.chmod.group")));
        matrixGrid.add(boldCenter(I18n.get("system.kit.chmod.others")));

        String[] rowLabels = {
                I18n.get("system.kit.chmod.read"),
                I18n.get("system.kit.chmod.write"),
                I18n.get("system.kit.chmod.exec")
        };
        String[] shortTags = {"Read (4)", "Write (2)", "Exec (1)"};
        for (int bit = 0; bit < 3; bit++) {
            matrixGrid.add(Fields.label(rowLabels[bit]));
            for (int role = 0; role < 3; role++) {
                JCheckBox box = Fields.check(shortTags[bit], false);
                box.setHorizontalAlignment(SwingConstants.CENTER);
                box.addActionListener(e -> onCheckboxChanged());
                permBoxes[role][bit] = box;
                matrixGrid.add(box);
            }
        }

        matrixGrid.add(Fields.label(I18n.get("system.kit.chmod.special")));
        String[] specialTags = {"SetUID (4000)", "SetGID (2000)", "Sticky (1000)"};
        for (int i = 0; i < 3; i++) {
            JCheckBox box = Fields.check(specialTags[i], false);
            box.setHorizontalAlignment(SwingConstants.CENTER);
            box.addActionListener(e -> onCheckboxChanged());
            specialBoxes[i] = box;
            matrixGrid.add(box);
        }

        Card matrixCard = Card.titled(I18n.get("system.kit.chmod.matrix"));
        matrixCard.setContent(matrixGrid);

        // --- 下方：命令生成 + 无阻塞复制按钮 ---
        FormGrid cmdForm = new FormGrid();
        JPanel targetRow = Layouts.box(Tokens.SPACE_SM, 0);
        targetRow.add(filenameField, BorderLayout.CENTER);
        targetRow.add(recursiveCheck, BorderLayout.EAST);
        cmdForm.row(I18n.get("system.kit.chmod.target"), targetRow);
        cmdForm.row(I18n.get("system.kit.chmod.cmd"), chmodCmdField);

        JButton copyOctalBtn = Buttons.secondary(I18n.get("system.kit.chmod.copyOctal"), WorkbenchIcons.copy());
        JButton copySymBtn = Buttons.secondary(I18n.get("system.kit.chmod.copySymbolic"), WorkbenchIcons.copy());
        JButton copyCmdBtn = Buttons.primary(I18n.get("system.kit.chmod.copyCmd"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyOctalBtn, () -> octalField.getText().trim(), statusStrip);
        Buttons.bindCopy(copySymBtn, () -> symbolicField.getText().trim(), statusStrip);
        Buttons.bindCopy(copyCmdBtn, () -> chmodCmdField.getText().trim(), statusStrip);

        Card bottomCard = Card.titled(I18n.get("system.kit.chmod.cmd"));
        bottomCard.addHeaderAction(copyOctalBtn);
        bottomCard.addHeaderAction(copySymBtn);
        bottomCard.addHeaderAction(copyCmdBtn);
        bottomCard.setContent(cmdForm);

        JPanel stack = Layouts.stack(Tokens.SPACE_MD, topCard, matrixCard, bottomCard);
        JPanel root = Layouts.page();
        root.add(Fields.scrollVertical(stack), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        setupListeners();
        applyOctalString("755");
        return root;
    }

    private static JLabel boldCenter(String text) {
        JLabel label = new JLabel(text, SwingConstants.CENTER);
        label.setFont(Tokens.fontBody().deriveFont(Font.BOLD));
        return label;
    }

    private JButton presetButton(String label, String value) {
        JButton btn = Buttons.snug(label);
        btn.addActionListener(e -> applyOctalString(value));
        return btn;
    }

    private void setupListeners() {
        SimpleDocumentListener cmdListener = this::updateChmodCmd;
        filenameField.getDocument().addDocumentListener(cmdListener);
        recursiveCheck.addActionListener(e -> updateChmodCmd());

        octalField.getDocument().addDocumentListener((SimpleDocumentListener) () -> {
            if (isUpdatingFromCode) return;
            applyOctalString(octalField.getText().trim());
        });
        symbolicField.getDocument().addDocumentListener((SimpleDocumentListener) () -> {
            if (isUpdatingFromCode) return;
            applySymbolicString(symbolicField.getText().trim());
        });
    }

    private void onCheckboxChanged() {
        if (isUpdatingFromCode) return;
        isUpdatingFromCode = true;
        try {
            int special = 0;
            if (specialBoxes[0].isSelected()) special += 4;
            if (specialBoxes[1].isSelected()) special += 2;
            if (specialBoxes[2].isSelected()) special += 1;

            int[] roles = new int[3];
            for (int i = 0; i < 3; i++) {
                if (permBoxes[i][0].isSelected()) roles[i] += 4;
                if (permBoxes[i][1].isSelected()) roles[i] += 2;
                if (permBoxes[i][2].isSelected()) roles[i] += 1;
            }

            String octalStr = (special > 0 ? String.valueOf(special) : "") + roles[0] + roles[1] + roles[2];
            octalField.setText(octalStr);
            symbolicField.setText(buildSymbolicString(special, roles[0], roles[1], roles[2]));
            updateRiskAndCommand(special, roles[0], roles[1], roles[2]);
            statusStrip.clear();
        } finally {
            isUpdatingFromCode = false;
        }
    }

    private void applyOctalString(String str) {
        if (str == null) return;
        String clean = str.trim();
        if (clean.isEmpty()) {
            statusStrip.clear();
            return;
        }
        if (!clean.matches("^[0-7]{3,4}$")) {
            statusStrip.warn(I18n.get("system.kit.chmod.invalidOctal"));
            return;
        }
        isUpdatingFromCode = true;
        try {
            int special = clean.length() == 4 ? clean.charAt(0) - '0' : 0;
            int offset = clean.length() == 4 ? 1 : 0;
            int u = clean.charAt(offset) - '0';
            int g = clean.charAt(offset + 1) - '0';
            int o = clean.charAt(offset + 2) - '0';

            updateBoxesFromValues(special, u, g, o);
            symbolicField.setText(buildSymbolicString(special, u, g, o));
            if (!octalField.getText().trim().equals(clean)) {
                octalField.setText(clean);
            }
            updateRiskAndCommand(special, u, g, o);
            statusStrip.clear();
        } finally {
            isUpdatingFromCode = false;
        }
    }

    private void applySymbolicString(String str) {
        if (str == null) return;
        String raw = str.trim();
        if (raw.isEmpty()) {
            statusStrip.clear();
            return;
        }
        // 支持直接粘贴 ls -l 完整行（如 "-rwxr-xr-x 1 root root ..."）
        String token = raw.split("\\s+")[0];
        if (token.length() == 10 && "-dlcbps".indexOf(token.charAt(0)) >= 0) {
            token = token.substring(1);
        }
        if (token.length() != 9 || !token.matches("^[r\\-][w\\-][xsS\\-][r\\-][w\\-][xsS\\-][r\\-][w\\-][xtT\\-]$")) {
            statusStrip.warn(I18n.get("system.kit.chmod.invalidSymbolic"));
            return;
        }

        isUpdatingFromCode = true;
        try {
            int u = parseTriplet(token.substring(0, 3));
            int g = parseTriplet(token.substring(3, 6));
            int o = parseTriplet(token.substring(6, 9));

            int special = 0;
            if (token.charAt(2) == 's' || token.charAt(2) == 'S') special += 4;
            if (token.charAt(5) == 's' || token.charAt(5) == 'S') special += 2;
            if (token.charAt(8) == 't' || token.charAt(8) == 'T') special += 1;

            updateBoxesFromValues(special, u, g, o);
            String octStr = (special > 0 ? String.valueOf(special) : "") + u + g + o;
            octalField.setText(octStr);
            updateRiskAndCommand(special, u, g, o);
            statusStrip.clear();
        } finally {
            isUpdatingFromCode = false;
        }
    }

    private static int parseTriplet(String triplet) {
        int val = 0;
        if (triplet.charAt(0) == 'r') val += 4;
        if (triplet.charAt(1) == 'w') val += 2;
        char x = triplet.charAt(2);
        if (x == 'x' || x == 's' || x == 't') val += 1;
        return val;
    }

    private void updateBoxesFromValues(int special, int u, int g, int o) {
        specialBoxes[0].setSelected((special & 4) != 0);
        specialBoxes[1].setSelected((special & 2) != 0);
        specialBoxes[2].setSelected((special & 1) != 0);

        int[] vals = {u, g, o};
        for (int i = 0; i < 3; i++) {
            permBoxes[i][0].setSelected((vals[i] & 4) != 0);
            permBoxes[i][1].setSelected((vals[i] & 2) != 0);
            permBoxes[i][2].setSelected((vals[i] & 1) != 0);
        }
    }

    private static String buildSymbolicString(int special, int u, int g, int o) {
        StringBuilder sb = new StringBuilder(9);
        appendTriplet(sb, u, (special & 4) != 0, 's', 'S');
        appendTriplet(sb, g, (special & 2) != 0, 's', 'S');
        appendTriplet(sb, o, (special & 1) != 0, 't', 'T');
        return sb.toString();
    }

    private static void appendTriplet(StringBuilder sb, int mode, boolean specialBit, char lower, char upper) {
        sb.append((mode & 4) != 0 ? 'r' : '-');
        sb.append((mode & 2) != 0 ? 'w' : '-');
        if (specialBit) {
            sb.append((mode & 1) != 0 ? lower : upper);
        } else {
            sb.append((mode & 1) != 0 ? 'x' : '-');
        }
    }

    private void updateRiskAndCommand(int special, int u, int g, int o) {
        if (u == 7 && g == 7 && o == 7) {
            riskBadge.setBadge(I18n.get("system.kit.chmod.riskAll"), Badges.Tone.DANGER);
        } else if (special > 0) {
            riskBadge.setBadge(I18n.get("system.kit.chmod.riskSpecial"), Badges.Tone.WARNING);
        } else {
            riskBadge.setBadge(I18n.get("system.kit.chmod.safe"), Badges.Tone.SUCCESS);
        }
        updateChmodCmd();
    }

    private void updateChmodCmd() {
        String oct = octalField.getText().trim();
        String file = filenameField.getText().trim();
        if (file.isEmpty()) file = "filename";
        String rec = recursiveCheck.isSelected() ? "-R " : "";
        chmodCmdField.setText("chmod " + rec + oct + " " + file);
    }

    @Override
    public void closeResources() {
        // 无常驻后台线程或调度器
    }

    @FunctionalInterface
    private interface SimpleDocumentListener extends DocumentListener {
        void update();
        @Override default void insertUpdate(DocumentEvent e) { update(); }
        @Override default void removeUpdate(DocumentEvent e) { update(); }
        @Override default void changedUpdate(DocumentEvent e) { update(); }
    }
}
