package com.aqishi.toolbox.feature.compute.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.compute.domain.SimpleEval;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;

/**
 * 计算器面板：支持标准 / 科学 / 程序员三种模式，右侧联动可复用历史列表。
 */
public class CalculatorPanel extends ToolPanel {

    private static final String MODE_STD = "STD";
    private static final String MODE_SCI = "SCI";
    private static final String MODE_PROG = "PROG";

    private JTextField exprField;
    private StatusStrip statusStrip;
    private DefaultListModel<String> historyModel;
    private JList<String> historyList;

    private JPanel extraBarHost;
    private JPanel sciBar;
    private JPanel progBar;

    private JTextField hexField;
    private JTextField decField;
    private JTextField octField;
    private JTextField binField;

    private long progOperand = 0L;
    private String progOp = "";
    private String currentMode = MODE_STD;

    public CalculatorPanel() {
        super(ToolCatalog.CALCULATOR);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        exprField = Fields.mono("");
        exprField.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 20f));
        exprField.setHorizontalAlignment(JTextField.RIGHT);
        int displayHeight = Tokens.CONTROL_HEIGHT + Tokens.SPACE_MD;
        exprField.setPreferredSize(new Dimension(exprField.getPreferredSize().width, displayHeight));
        exprField.setMinimumSize(new Dimension(80, displayHeight));

        JToggleButton stdBtn = Buttons.toggle("123", true);
        JToggleButton sciBtn = Buttons.toggle(I18n.get("compute.kit.calc.sciMode"), false);
        JToggleButton progBtn = Buttons.toggle(I18n.get("compute.kit.calc.progMode"), false);
        ButtonGroup modeGroup = new ButtonGroup();
        modeGroup.add(stdBtn);
        modeGroup.add(sciBtn);
        modeGroup.add(progBtn);

        stdBtn.addActionListener(e -> switchMode(MODE_STD));
        sciBtn.addActionListener(e -> switchMode(MODE_SCI));
        progBtn.addActionListener(e -> switchMode(MODE_PROG));

        sciBar = buildScientificBar();
        progBar = buildProgrammerBar();
        extraBarHost = new JPanel(new CardLayout());
        extraBarHost.setOpaque(false);
        extraBarHost.add(new JPanel(), MODE_STD);
        extraBarHost.add(sciBar, MODE_SCI);
        extraBarHost.add(progBar, MODE_PROG);
        extraBarHost.setVisible(false);

        Card displayCard = Card.titled("表达式", "回车或按 = 求值");
        displayCard.addHeaderAction(stdBtn);
        displayCard.addHeaderAction(sciBtn);
        displayCard.addHeaderAction(progBtn);
        displayCard.setContent(Layouts.stack(Tokens.SPACE_SM, exprField, extraBarHost));

        String[] keys = {
                "C", "(", ")", "/",
                "7", "8", "9", "*",
                "4", "5", "6", "-",
                "1", "2", "3", "+",
                "0", ".", "=", "sqrt",
                "pow", "pi", "e", "<-"
        };
        JPanel pad = new JPanel(new GridLayout(6, 4, Tokens.SPACE_SM, Tokens.SPACE_SM));
        pad.setOpaque(false);
        for (String k : keys) {
            JButton b = "=".equals(k) ? Buttons.primary(k)
                    : ("C".equals(k) ? Buttons.danger(k) : Buttons.secondary(k));
            b.addActionListener(e -> handleKey(k));
            pad.add(b);
        }
        JPanel padHolder = Layouts.box();
        padHolder.add(pad, BorderLayout.CENTER);
        padHolder.setMaximumSize(new Dimension(520, Integer.MAX_VALUE));
        Card padCard = Card.titled("按键");
        padCard.setContent(padHolder);

        historyModel = new DefaultListModel<>();
        historyList = new JList<>(historyModel);
        historyList.setFont(Tokens.fontMono());
        historyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        historyList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int idx = historyList.locationToIndex(e.getPoint());
                if (idx >= 0) {
                    String item = historyModel.get(idx);
                    int eq = item.indexOf(" = ");
                    String restore = eq > 0 ? item.substring(0, eq) : item;
                    exprField.setText(restore);
                    exprField.requestFocusInWindow();
                }
            }
        });

        JButton copyHistBtn = Buttons.ghost(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyHistBtn, () -> {
            String sel = historyList.getSelectedValue();
            if (sel != null) {
                return sel;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < historyModel.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(historyModel.get(i));
            }
            return sb.toString();
        }, statusStrip);
        JButton clearHistBtn = Buttons.ghost(I18n.get("compute.kit.calc.clearHist"), WorkbenchIcons.clear());
        clearHistBtn.addActionListener(e -> {
            historyModel.clear();
            statusStrip.clear();
        });

        Card historyCard = Card.flush(I18n.get("compute.kit.calc.history"));
        historyCard.addHeaderAction(copyHistBtn);
        historyCard.addHeaderAction(clearHistBtn);
        historyCard.setContent(Fields.scroll(historyList));

        JSplitPane centerSplit = Layouts.splitHorizontal(padCard, historyCard, 0.45, 0.48);
        root.add(displayCard, BorderLayout.NORTH);
        root.add(centerSplit, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        exprField.addActionListener(e -> evaluateAndRecord());
        return root;
    }

    private JPanel buildScientificBar() {
        String[] funcs = {"sin(", "cos(", "tan(", "ln(", "log10(", "abs(", "fact(", "^"};
        JComponent[] btns = new JComponent[funcs.length];
        for (int i = 0; i < funcs.length; i++) {
            String f = funcs[i];
            JButton btn = Buttons.snug(f.endsWith("(") ? f.substring(0, f.length() - 1) : f);
            btn.addActionListener(e -> insertToken(f));
            btns[i] = btn;
        }
        return Layouts.wrapRow(btns);
    }

    private JPanel buildProgrammerBar() {
        hexField = Fields.mono("0");
        decField = Fields.mono("0");
        octField = Fields.mono("0");
        binField = Fields.mono("0");
        for (JTextField f : new JTextField[]{hexField, decField, octField, binField}) {
            f.setEditable(false);
        }

        FormGrid radices = new FormGrid(Tokens.SPACE_SM, Tokens.SPACE_XS);
        radices.row("HEX", hexField);
        radices.row("DEC", decField);
        radices.row("OCT", octField);
        radices.row("BIN", binField);

        String[] bitOps = {"AND", "OR", "XOR", "NOT", "<<", ">>"};
        JComponent[] opBtns = new JComponent[bitOps.length];
        for (int i = 0; i < bitOps.length; i++) {
            String op = bitOps[i];
            JButton btn = Buttons.snug(op);
            btn.addActionListener(e -> applyBitOp(op));
            opBtns[i] = btn;
        }
        return Layouts.stack(Tokens.SPACE_SM, radices, Layouts.wrapRow(opBtns));
    }

    private void switchMode(String mode) {
        currentMode = mode;
        extraBarHost.setVisible(!MODE_STD.equals(mode));
        ((CardLayout) extraBarHost.getLayout()).show(extraBarHost, mode);
        if (MODE_PROG.equals(mode)) {
            updateProgrammerRadices();
        }
        extraBarHost.revalidate();
        extraBarHost.repaint();
    }

    private void handleKey(String k) {
        switch (k) {
            case "C" -> {
                exprField.setText("");
                progOp = "";
                statusStrip.clear();
                if (MODE_PROG.equals(currentMode)) updateProgrammerRadices();
            }
            case "<-" -> {
                String t = exprField.getText();
                if (!t.isEmpty()) exprField.setText(t.substring(0, t.length() - 1));
            }
            case "=" -> evaluateAndRecord();
            case "sqrt" -> exprField.setText("sqrt(" + (exprField.getText().isEmpty() ? "0" : exprField.getText()) + ")");
            case "pow" -> insertToken("pow(,)");
            case "pi", "e" -> insertToken(k);
            default -> insertToken(k);
        }
    }

    private void insertToken(String token) {
        int pos = exprField.getCaretPosition();
        String cur = exprField.getText();
        String next = cur.substring(0, pos) + token + cur.substring(pos);
        exprField.setText(next);
        exprField.setCaretPosition(pos + token.length());
        if (MODE_PROG.equals(currentMode)) {
            updateProgrammerRadices();
        }
    }

    private void applyBitOp(String op) {
        try {
            long val = parseCurrentLong();
            if ("NOT".equals(op)) {
                long r = ~val;
                historyModel.add(0, "NOT(" + val + ") = " + r);
                exprField.setText(Long.toString(r));
                progOp = "";
            } else {
                progOperand = val;
                progOp = op;
                exprField.setText("");
                statusStrip.info(val + " " + op + " ...");
            }
            updateProgrammerRadices();
        } catch (IllegalArgumentException ex) {
            statusStrip.error(ex.getMessage());
        }
    }

    private long parseCurrentLong() {
        String txt = exprField.getText().trim();
        if (txt.isEmpty()) return 0L;
        if (txt.startsWith("0x") || txt.startsWith("0X")) {
            return Long.parseLong(txt.substring(2), 16);
        }
        if (txt.startsWith("0b") || txt.startsWith("0B")) {
            return Long.parseLong(txt.substring(2), 2);
        }
        double d = SimpleEval.eval(txt);
        return (long) d;
    }

    private void updateProgrammerRadices() {
        try {
            long v = parseCurrentLong();
            hexField.setText(Long.toHexString(v).toUpperCase());
            decField.setText(Long.toString(v));
            octField.setText(Long.toOctalString(v));
            binField.setText(Long.toBinaryString(v));
        } catch (IllegalArgumentException ignored) {
            hexField.setText("--");
            decField.setText("--");
            octField.setText("--");
            binField.setText("--");
        }
    }

    private void evaluateAndRecord() {
        String raw = exprField.getText();
        if (raw == null || raw.trim().isEmpty()) {
            statusStrip.clear();
            return;
        }
        try {
            if (MODE_PROG.equals(currentMode) && !progOp.isEmpty()) {
                long rhs = parseCurrentLong();
                long res = switch (progOp) {
                    case "AND" -> progOperand & rhs;
                    case "OR" -> progOperand | rhs;
                    case "XOR" -> progOperand ^ rhs;
                    case "<<" -> progOperand << (rhs & 63);
                    case ">>" -> progOperand >> (rhs & 63);
                    default -> rhs;
                };
                String record = progOperand + " " + progOp + " " + rhs + " = " + res;
                historyModel.add(0, record);
                exprField.setText(Long.toString(res));
                progOp = "";
                updateProgrammerRadices();
                statusStrip.success(record);
                return;
            }
            String result = formatResult(SimpleEval.eval(raw));
            historyModel.add(0, raw.trim() + " = " + result);
            exprField.setText(result);
            if (MODE_PROG.equals(currentMode)) {
                updateProgrammerRadices();
            }
            statusStrip.success(result);
        } catch (IllegalArgumentException ex) {
            statusStrip.error(ex.getMessage());
        }
    }

    /** 格式化浮点结果并消除 IEEE-754 尾数误差 */
    private static String formatResult(double value) {
        if (Double.isNaN(value)) return "NaN";
        if (Double.isInfinite(value)) return value > 0 ? "Infinity" : "-Infinity";
        double abs = Math.abs(value);
        if (abs != 0 && (abs >= 1e15 || abs < 1e-10)) {
            return BigDecimal.valueOf(value).stripTrailingZeros().toString();
        }
        BigDecimal bd = BigDecimal.valueOf(value).setScale(12, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros();
        return bd.compareTo(BigDecimal.ZERO) == 0 ? "0" : bd.toPlainString();
    }
}
