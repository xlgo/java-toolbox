package com.aqishi.toolbox.feature.generation.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.MainFrame;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;
import java.util.UUID;

/**
 * 批量 UUID 生成面板：支持去连字符、大小写切换、无弹窗复制及跳转分布式 ID 工具箱。
 */
public class UuidPanel implements ManagedResourceOwner {

    private Timers.Debouncer debouncer;

    public JComponent build() {
        JPanel root = Layouts.page();
        StatusStrip statusStrip = new StatusStrip();

        JSpinner countSpinner = Fields.spinner(5, 1, 1000, 1);
        JCheckBox noDash = Fields.check(I18n.get("gen.kit.uuid.noHyphen"), false);
        JCheckBox upper = Fields.check(I18n.get("gen.kit.uuid.uppercase"), false);

        JPanel countWrap = Layouts.box();
        countWrap.add(countSpinner, BorderLayout.WEST);

        FormGrid form = new FormGrid();
        form.row(I18n.get("gen.kit.uuid.count"), countWrap);
        form.fullRow(Layouts.wrapRow(noDash, upper));

        JButton genBtn = Buttons.primary(I18n.get("gen.kit.uuid.generate"), WorkbenchIcons.refresh());
        JButton openToolkitBtn = Buttons.ghost(I18n.get("gen.kit.uuid.openToolkit"));

        Card config = Card.titled(I18n.get("gen.kit.data.tabUuid"));
        config.setContent(form);
        config.addHeaderAction(openToolkitBtn);
        config.addHeaderAction(genBtn);

        JTextArea out = Fields.output(10, 40);
        JButton copyAll = Buttons.secondary(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyAll, out::getText, statusStrip);

        Card result = Card.flush("UUID");
        result.addHeaderAction(copyAll);
        result.setContent(CodeEditor.wrap(out, true));

        root.add(config, BorderLayout.NORTH);
        root.add(result, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        Runnable generate = () -> {
            int n = ((Number) countSpinner.getValue()).intValue();
            boolean dashless = noDash.isSelected();
            boolean isUpper = upper.isSelected();
            StringBuilder sb = new StringBuilder(n * 38);
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append('\n');
                String u = UUID.randomUUID().toString();
                if (dashless) u = u.replace("-", "");
                if (isUpper) u = u.toUpperCase(Locale.ROOT);
                sb.append(u);
            }
            out.setText(sb.toString());
            out.setCaretPosition(0);
            statusStrip.info(I18n.get("tool.idtoolkit.gen.status.done", String.valueOf(n)));
        };

        debouncer = new Timers.Debouncer(90, generate);
        countSpinner.addChangeListener(e -> debouncer.trigger());
        noDash.addActionListener(e -> debouncer.trigger());
        upper.addActionListener(e -> debouncer.trigger());
        genBtn.addActionListener(e -> generate.run());
        openToolkitBtn.addActionListener(e -> {
            Window ancestor = SwingUtilities.getWindowAncestor(root);
            if (ancestor instanceof MainFrame frame) {
                frame.selectTool(ToolCatalog.ID_TOOLKIT.getId());
            }
        });

        generate.run();
        return root;
    }

    @Override
    public void closeResources() {
        if (debouncer != null) {
            debouncer.cancel();
        }
    }
}
