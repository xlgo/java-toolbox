package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.feature.codec.domain.JsonPathService;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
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
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.JsonFormatter;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JSONPath 提取与查询工作台：
 * 懒初始化服务、CodeEditor 行号与拖放、250ms 防抖异步提取、匹配统计徽章与非阻塞状态栏。
 */
public class JsonPathPanel extends ToolPanel implements ManagedResourceOwner {

    private volatile JsonPathService service;
    private final AtomicLong generation = new AtomicLong();
    private SwingWorker<JsonPathService.EvaluationResult, Void> worker;
    private Timers.Debouncer debouncer;
    private StatusStrip statusStrip;

    public JsonPathPanel() {
        super(ToolCatalog.JSONPATH_TESTER);
    }

    public JsonPathPanel(JsonPathService service) {
        this(ToolCatalog.JSONPATH_TESTER, service);
    }

    public JsonPathPanel(ToolDescriptor descriptor, JsonPathService service) {
        super(Objects.requireNonNull(descriptor, "descriptor"));
        this.service = Objects.requireNonNull(service, "service");
    }

    private JsonPathService getService() {
        JsonPathService current = service;
        if (current == null) {
            synchronized (this) {
                current = service;
                if (current == null) {
                    current = new JsonPathService();
                    service = current;
                }
            }
        }
        return current;
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        JTextField pathField = Fields.mono("$.store.book[*].author");
        pathField.putClientProperty("JTextField.placeholderText", "$.store.book[*].author");

        Map<String, String> commonExprMap = JsonPathService.getCommonExpressions();
        String[] exprItems = new String[commonExprMap.size() + 1];
        exprItems[0] = I18n.get("tool.jsonpath.common.placeholder");
        int idx = 1;
        String[] exprKeys = new String[commonExprMap.size() + 1];
        exprKeys[0] = "";
        for (Map.Entry<String, String> entry : commonExprMap.entrySet()) {
            exprItems[idx] = entry.getValue();
            exprKeys[idx] = entry.getKey();
            idx++;
        }
        JComboBox<String> commonCombo = Fields.combo(exprItems, 208);
        commonCombo.getAccessibleContext().setAccessibleName(exprItems[0]);

        JCheckBox prettyCheck = Fields.check(I18n.get("tool.jsonpath.opt.pretty"), true);
        JCheckBox asPathCheck = Fields.check(I18n.get("tool.jsonpath.opt.as_path"), false);
        JButton executeBtn = Buttons.primary(I18n.get("tool.jsonpath.btn.execute"), WorkbenchIcons.play());

        FormGrid form = new FormGrid();
        form.row(I18n.get("tool.jsonpath.label.expression"), pathField, commonCombo);

        Card configCard = Card.collapsible(I18n.get("tool.jsonpath.card.config"));
        configCard.addHeaderAction(prettyCheck).addHeaderAction(asPathCheck).addHeaderAction(executeBtn);
        configCard.setContent(form);

        JTextArea jsonArea = Fields.area(12, 30);
        jsonArea.setText(JsonPathService.SAMPLE_JSON);
        jsonArea.setCaretPosition(0);
        Card jsonCard = Card.flush(I18n.get("tool.jsonpath.card.input"));
        jsonCard.setContent(CodeEditor.wrap(jsonArea, true).withWrapControl().enableFileDrop(2_000_000, statusStrip::error));

        JButton sampleBtn = Buttons.snug(I18n.get("tool.jsonpath.btn.sample"));
        JButton formatBtn = Buttons.snug(I18n.get("tool.jsonpath.btn.format"));
        JButton clearBtn = Buttons.danger(I18n.get("tool.jsonpath.btn.clear"), WorkbenchIcons.clear());
        jsonCard.addHeaderAction(sampleBtn);
        jsonCard.addHeaderAction(formatBtn);
        jsonCard.addHeaderAction(clearBtn);

        JTextArea resultArea = Fields.output(12, 30);
        Card resultCard = Card.flush(I18n.get("tool.jsonpath.card.output"));
        resultCard.setContent(CodeEditor.wrap(resultArea, true).withWrapControl());

        Badges.BadgeLabel countBadge = Badges.neutral("0");
        JButton copyBtn = Buttons.snug(I18n.get("tool.jsonpath.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopyText(copyBtn, resultArea, statusStrip);
        resultCard.addHeaderStatus(countBadge);
        resultCard.addHeaderAction(copyBtn);

        root.add(configCard, BorderLayout.NORTH);
        jsonCard.setMinimumSize(new Dimension(340, 144));
        resultCard.setMinimumSize(new Dimension(290, 132));
        root.add(Layouts.adaptiveSplit(jsonCard, resultCard, 720, 0.53, 0.52), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        Runnable runAsync = () -> {
            long ticket = generation.incrementAndGet();
            if (worker != null && !worker.isDone()) {
                worker.cancel(true);
            }
            String json = jsonArea.getText();
            String expr = pathField.getText();
            boolean asPath = asPathCheck.isSelected();
            boolean pretty = prettyCheck.isSelected();

            worker = new SwingWorker<>() {
                @Override
                protected JsonPathService.EvaluationResult doInBackground() {
                    return getService().evaluate(json, expr, asPath, pretty);
                }

                @Override
                protected void done() {
                    if (isCancelled() || ticket != generation.get()) return;
                    try {
                        JsonPathService.EvaluationResult result = get();
                        if (result.isSuccess()) {
                            resultArea.setText(result.getOutput());
                            resultArea.setCaretPosition(0);
                            countBadge.setBadge(String.valueOf(result.getMatchCount()),
                                    result.getMatchCount() > 0 ? Badges.Tone.SUCCESS : Badges.Tone.WARNING);
                            statusStrip.success(I18n.get("tool.jsonpath.status.matched",
                                    result.getMatchCount(), result.getElapsedMs()));
                        } else {
                            resultArea.setText(result.getErrorMessage());
                            countBadge.setBadge("!", Badges.Tone.DANGER);
                            statusStrip.error(I18n.get("tool.jsonpath.status.error"));
                        }
                    } catch (Exception ex) {
                        statusStrip.error(Errors.describeRoot(ex));
                    }
                }
            };
            worker.execute();
        };

        debouncer = new Timers.Debouncer(250, runAsync);
        DocumentListener autoTrigger = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { debouncer.trigger(); }
        };
        jsonArea.getDocument().addDocumentListener(autoTrigger);
        pathField.getDocument().addDocumentListener(autoTrigger);

        executeBtn.addActionListener(e -> runAsync.run());
        pathField.addActionListener(e -> runAsync.run());
        prettyCheck.addActionListener(e -> runAsync.run());
        asPathCheck.addActionListener(e -> runAsync.run());
        commonCombo.addActionListener(e -> {
            int selected = commonCombo.getSelectedIndex();
            if (selected > 0 && selected < exprKeys.length) {
                pathField.setText(exprKeys[selected]);
                runAsync.run();
            }
        });
        sampleBtn.addActionListener(e -> {
            jsonArea.setText(JsonPathService.SAMPLE_JSON);
            jsonArea.setCaretPosition(0);
            pathField.setText("$.store.book[*].author");
            runAsync.run();
        });
        formatBtn.addActionListener(e -> {
            String text = jsonArea.getText();
            if (text != null && !text.trim().isEmpty()) {
                try {
                    jsonArea.setText(JsonFormatter.pretty(text));
                    jsonArea.setCaretPosition(0);
                    statusStrip.clear();
                } catch (Exception ex) {
                    statusStrip.error(I18n.get("tool.jsonpath.status.invalid_json"));
                }
            }
        });
        clearBtn.addActionListener(e -> {
            generation.incrementAndGet();
            if (worker != null) worker.cancel(true);
            jsonArea.setText("");
            debouncer.cancel();
            resultArea.setText("");
            countBadge.setBadge("0", Badges.Tone.NEUTRAL);
            statusStrip.info(I18n.get("tool.jsonpath.status.cleared"));
        });

        runAsync.run();
        return root;
    }

    @Override
    public void closeResources() {
        generation.incrementAndGet();
        if (debouncer != null) debouncer.cancel();
        if (worker != null && !worker.isDone()) worker.cancel(true);
    }
}
