package com.aqishi.toolbox.feature.cloud.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.cloud.domain.K8sManifestDiff;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Kubernetes 多文档 Manifest 结构化差异对比面板。
 *
 * <p>按 kind/namespace/name 对齐多资源 YAML 文档，自动过滤运行时状态与元数据噪声，
 * 精确呈现资源级增删与字段级结构化差异。</p>
 */
public final class K8sManifestDiffPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String SAMPLE_BEFORE =
            "apiVersion: apps/v1\n"
                    + "kind: Deployment\n"
                    + "metadata:\n"
                    + "  name: order-service\n"
                    + "  namespace: prod\n"
                    + "  resourceVersion: '123456'\n"
                    + "spec:\n"
                    + "  replicas: 2\n"
                    + "  template:\n"
                    + "    spec:\n"
                    + "      containers:\n"
                    + "      - name: app\n"
                    + "        image: order-svc:1.0.0\n"
                    + "        env:\n"
                    + "        - name: ENV\n"
                    + "          value: prod\n"
                    + "---\n"
                    + "apiVersion: v1\n"
                    + "kind: ConfigMap\n"
                    + "metadata:\n"
                    + "  name: legacy-config\n"
                    + "  namespace: prod\n"
                    + "data:\n"
                    + "  oldKey: oldValue\n";

    private static final String SAMPLE_AFTER =
            "apiVersion: apps/v1\n"
                    + "kind: Deployment\n"
                    + "metadata:\n"
                    + "  name: order-service\n"
                    + "  namespace: prod\n"
                    + "spec:\n"
                    + "  replicas: 4\n"
                    + "  template:\n"
                    + "    spec:\n"
                    + "      containers:\n"
                    + "      - name: app\n"
                    + "        image: order-svc:1.1.0\n"
                    + "        env:\n"
                    + "        - name: ENV\n"
                    + "          value: prod\n"
                    + "        - name: LOG_LEVEL\n"
                    + "          value: INFO\n"
                    + "---\n"
                    + "apiVersion: v1\n"
                    + "kind: Service\n"
                    + "metadata:\n"
                    + "  name: order-service\n"
                    + "  namespace: prod\n"
                    + "spec:\n"
                    + "  ports:\n"
                    + "  - port: 8080\n"
                    + "    targetPort: 8080\n";

    private JTextArea beforeInput;
    private JTextArea afterInput;
    private JTextArea outputArea;

    private JCheckBox filterNoiseCheck;
    private JTextField customIgnoreField;
    private JTextField filterKeywordField;

    private JButton runButton;
    private JButton cancelButton;
    private StatusStrip statusStrip;

    private SwingWorker<String, Void> worker;

    public K8sManifestDiffPanel() {
        super(ToolCatalog.K8S_MANIFEST_DIFF);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        beforeInput = Fields.area(10, 35);
        beforeInput.setLineWrap(false);
        afterInput = Fields.area(10, 35);
        afterInput.setLineWrap(false);
        outputArea = Fields.output(12, 45);
        outputArea.setLineWrap(false);

        filterNoiseCheck = Fields.check(I18n.get("cloud.kit.diff.ignoreMeta"), true);
        filterNoiseCheck.setToolTipText(I18n.get("k8s.diff.filterNoise"));
        customIgnoreField = Fields.text("");
        filterKeywordField = Fields.text("");

        runButton = Buttons.primary(I18n.get("devtools.run"), WorkbenchIcons.play());
        cancelButton = Buttons.secondary(I18n.get("devtools.cancel"), WorkbenchIcons.stop());

        FormGrid options = new FormGrid();
        options.row("", filterNoiseCheck);
        options.row(I18n.get("k8s.diff.customIgnore"), customIgnoreField);
        options.row(I18n.get("k8s.diff.filterKeyword"), filterKeywordField);
        options.fullRow(Fields.note(I18n.get("k8s.diff.hint")));

        Card optionsCard = Card.collapsible(I18n.get("tool.netdiag.label.options"));
        optionsCard.setContent(options);

        // Before 输入卡片
        Card beforeCard = Card.flush(I18n.get("k8s.diff.before"));
        beforeCard.setContent(CodeEditor.wrap(beforeInput, true).enableFileDrop(2_000_000, statusStrip::error));
        JButton loadBefore = Buttons.snug(I18n.get("devtools.open"), WorkbenchIcons.folder());
        loadBefore.addActionListener(e -> loadFile(beforeInput));
        JButton sampleBtn = Buttons.snug(I18n.get("devtools.sample"));
        sampleBtn.addActionListener(e -> {
            beforeInput.setText(SAMPLE_BEFORE);
            beforeInput.setCaretPosition(0);
            afterInput.setText(SAMPLE_AFTER);
            afterInput.setCaretPosition(0);
            statusStrip.clear();
        });
        JButton swapBtn = Buttons.snug(I18n.get("cloud.kit.diff.swap"));
        swapBtn.addActionListener(e -> {
            String tmp = beforeInput.getText();
            beforeInput.setText(afterInput.getText());
            beforeInput.setCaretPosition(0);
            afterInput.setText(tmp);
            afterInput.setCaretPosition(0);
            statusStrip.clear();
        });
        beforeCard.addHeaderAction(loadBefore);
        beforeCard.addHeaderAction(sampleBtn);
        beforeCard.addHeaderAction(swapBtn);

        // After 输入卡片
        Card afterCard = Card.flush(I18n.get("k8s.diff.after"));
        afterCard.setContent(CodeEditor.wrap(afterInput, true).enableFileDrop(2_000_000, statusStrip::error));
        JButton loadAfter = Buttons.snug(I18n.get("devtools.open"), WorkbenchIcons.folder());
        loadAfter.addActionListener(e -> loadFile(afterInput));
        JButton clearBtn = Buttons.snug(I18n.get("devtools.clear"), WorkbenchIcons.clear());
        clearBtn.addActionListener(e -> {
            beforeInput.setText("");
            afterInput.setText("");
            outputArea.setText("");
            statusStrip.clear();
        });
        afterCard.addHeaderAction(loadAfter);
        afterCard.addHeaderAction(clearBtn);

        Component inputSplit = Layouts.splitHorizontal(beforeCard, afterCard, 0.5, 0.5);
        inputSplit.setMinimumSize(new Dimension(200, 150));

        // Output 输出卡片
        Card resultCard = Card.flush(I18n.get("devtools.output"));
        resultCard.setContent(CodeEditor.wrap(outputArea, true));
        JButton copyBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, outputArea::getText, statusStrip);
        JButton saveBtn = Buttons.snug(I18n.get("devtools.save"), WorkbenchIcons.download());
        saveBtn.addActionListener(e -> saveOutputFile());
        resultCard.addHeaderAction(copyBtn);
        resultCard.addHeaderAction(saveBtn);
        resultCard.setMinimumSize(new Dimension(200, 150));

        Component mainSplit = Layouts.splitVertical(inputSplit, resultCard, 0.45);

        // 底部状态与动作栏
        JPanel actions = Layouts.box(Tokens.SPACE_MD, 0);
        actions.add(statusStrip, BorderLayout.CENTER);
        actions.add(Layouts.wrapRow(cancelButton, runButton), BorderLayout.EAST);

        root.add(optionsCard, BorderLayout.NORTH);
        root.add(mainSplit, BorderLayout.CENTER);
        root.add(actions, BorderLayout.SOUTH);

        cancelButton.setEnabled(false);
        cancelButton.addActionListener(e -> {
            if (worker != null) {
                worker.cancel(true);
            }
        });

        runButton.addActionListener(e -> executeDiff());

        // Ctrl/Cmd + Enter 快捷触发对比
        KeyStroke runKey = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        Action runAction = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                executeDiff();
            }
        };
        root.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(runKey, "k8s.diff.run");
        root.getActionMap().put("k8s.diff.run", runAction);

        beforeInput.setText(SAMPLE_BEFORE);
        beforeInput.setCaretPosition(0);
        afterInput.setText(SAMPLE_AFTER);
        afterInput.setCaretPosition(0);

        return root;
    }

    private void executeDiff() {
        if (worker != null) return;

        String bText = beforeInput.getText();
        String aText = afterInput.getText();
        boolean noise = filterNoiseCheck.isSelected();
        String customStr = customIgnoreField.getText();
        String kw = filterKeywordField.getText();

        Set<String> customIgnored = new HashSet<>();
        if (customStr != null && !customStr.isBlank()) {
            customIgnored.addAll(Arrays.asList(customStr.split("[,;\\s]+")));
        }

        runButton.setEnabled(false);
        cancelButton.setEnabled(true);
        statusStrip.info(I18n.get("devtools.working"));

        worker = new SwingWorker<>() {
            @Override
            protected String doInBackground() {
                return new K8sManifestDiff().compareToReport(bText, aText, noise, customIgnored, kw);
            }

            @Override
            protected void done() {
                try {
                    if (!isCancelled()) {
                        outputArea.setText(get());
                        outputArea.setCaretPosition(0);
                        statusStrip.success(I18n.get("devtools.done"));
                    } else {
                        statusStrip.warn(I18n.get("devtools.cancelled"));
                    }
                } catch (Exception error) {
                    statusStrip.error(Errors.describeRoot(error));
                } finally {
                    worker = null;
                    runButton.setEnabled(true);
                    cancelButton.setEnabled(false);
                }
            }
        };
        worker.execute();
    }

    private void loadFile(JTextArea target) {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(target) != JFileChooser.APPROVE_OPTION) return;
        Path path = chooser.getSelectedFile().toPath();
        try {
            if (Files.size(path) > 2_000_000) {
                throw new IllegalArgumentException(I18n.get("devtools.inputLimit"));
            }
            target.setText(Files.readString(path));
            target.setCaretPosition(0);
            statusStrip.clear();
        } catch (Exception error) {
            statusStrip.error(Errors.describeRoot(error));
        }
    }

    private void saveOutputFile() {
        if (outputArea.getText().isBlank()) return;
        JFileChooser chooser = new JFileChooser();
        if (chooser.showSaveDialog(outputArea) != JFileChooser.APPROVE_OPTION) return;
        Path path = chooser.getSelectedFile().toPath();
        try {
            new com.aqishi.toolbox.vault.AtomicFiles()
                    .write(path, outputArea.getText().getBytes(StandardCharsets.UTF_8));
            statusStrip.success(I18n.get("devtools.saved"));
        } catch (Exception error) {
            statusStrip.error(Errors.describeRoot(error));
        }
    }

    @Override
    public void closeResources() {
        if (worker != null) {
            worker.cancel(true);
        }
    }
}
