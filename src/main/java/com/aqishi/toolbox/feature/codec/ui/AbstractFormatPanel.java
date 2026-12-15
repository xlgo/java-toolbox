package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.*;
import java.util.function.Consumer;

/**
 * 格式化/美化面板的基础抽象类：
 * 集成 {@link CodeEditor} 行号与文件拖放、{@link StatusStrip} 状态反馈、无弹窗复制及响应式分栏。
 */
public abstract class AbstractFormatPanel extends ToolPanel {

    protected JTextArea inputArea;
    protected CodeEditor inputEditor;
    protected ActionBar actionBar;
    protected JPanel outputCardPanel;
    protected CardLayout outputCardLayout;
    protected JComponent outputComponent;
    protected StatusStrip statusStrip;

    protected AbstractFormatPanel(ToolDescriptor descriptor) {
        super(descriptor);
    }

    protected JComponent buildCommonFormatUI(String defaultInput, Consumer<ActionBar> actionBarSetup) {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        actionBar = new ActionBar();
        JButton clearBtn = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());

        clearBtn.addActionListener(e -> {
            inputArea.setText("");
            if (outputComponent instanceof JTextArea area) {
                area.setText("");
            } else if (outputComponent instanceof JTextPane pane) {
                pane.setText("");
            }
            statusStrip.clear();
        });

        actionBarSetup.accept(actionBar);
        Card configCard = Card.plain();
        configCard.setContent(actionBar);

        inputArea = Fields.area(8, 40);
        inputArea.setText(defaultInput);
        inputArea.setCaretPosition(0);
        inputEditor = CodeEditor.wrap(inputArea, true).withWrapControl()
                .enableFileDrop(2_000_000, statusStrip::error);
        Card inputCard = Card.flush(I18n.get("devtools.input"));
        inputCard.addHeaderAction(clearBtn);
        inputCard.setContent(inputEditor);

        outputCardLayout = new CardLayout();
        outputCardPanel = new JPanel(outputCardLayout);
        outputCardPanel.setOpaque(false);

        inputCard.setMinimumSize(new Dimension(280, 140));
        outputCardPanel.setMinimumSize(new Dimension(280, 140));
        JSplitPane split = Layouts.adaptiveSplit(inputCard, outputCardPanel, 700, 0.5, 0.5);
        root.add(configCard, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        return root;
    }

    protected void addOutputView(String name, JComponent comp) {
        String cardTitle = "TEXT".equals(name) ? I18n.get("devtools.output") : name;
        Card outCard = Card.flush(cardTitle);
        if (comp instanceof javax.swing.text.JTextComponent text) {
            JButton copy = Buttons.ghost(I18n.get("devtools.copy"), WorkbenchIcons.copy());
            Buttons.bindCopyText(copy, text, statusStrip);
            outCard.addHeaderAction(copy);
        }
        if (comp instanceof JTextArea area) {
            outCard.setContent(CodeEditor.wrap(area, true).withWrapControl());
        } else if (comp instanceof JTree || comp instanceof JTextPane) {
            outCard.setContent(Fields.scroll(comp));
        } else {
            outCard.setContent(comp);
        }
        outputCardPanel.add(outCard, name);
    }
}
