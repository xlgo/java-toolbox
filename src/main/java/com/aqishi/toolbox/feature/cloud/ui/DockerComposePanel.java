package com.aqishi.toolbox.feature.cloud.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.cloud.domain.DockerRunConverter;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Docker Run 转 Docker Compose 转换器面板。
 */
public class DockerComposePanel extends ToolPanel implements ManagedResourceOwner {

    public DockerComposePanel() {
        super(ToolCatalog.DOCKER_CONVERT);
    }

    @Override
    protected JComponent build() {
        StatusStrip statusStrip = new StatusStrip();
        JPanel root = Layouts.page();

        JTextArea input = Fields.area(8, 40);
        input.setText("docker run -d --name nginx-server -p 8080:80 -v /my/data:/usr/share/nginx/html -e TZ=Asia/Shanghai --restart always nginx:latest");

        JTextArea out = Fields.output(10, 40);

        JButton convert = Buttons.primary(I18n.get("devtools.run"));
        JButton copy = Buttons.secondary(I18n.get("devtools.copy"));
        JButton save = Buttons.secondary(I18n.get("cloud.kit.saveCompose"));
        JButton clear = Buttons.ghost(I18n.get("devtools.clear"));

        Buttons.bindCopy(copy, out::getText, statusStrip);

        Card inputCard = Card.flush("Docker Run");
        inputCard.addHeaderAction(clear);
        inputCard.addHeaderAction(convert);
        inputCard.setContent(CodeEditor.wrap(input));
        inputCard.setFooter(Fields.caption("--name / -p / -v / -e / --restart / --network / --privileged / -h"));

        Card outputCard = Card.flush("Docker Compose YAML");
        outputCard.addHeaderAction(save);
        outputCard.addHeaderAction(copy);
        outputCard.setContent(CodeEditor.wrap(out));

        root.add(Layouts.splitHorizontal(inputCard, outputCard, 0.5), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        convert.addActionListener(e -> {
            try {
                out.setText(convertToCompose(input.getText()));
                out.setCaretPosition(0);
                statusStrip.success(I18n.get("devtools.done"));
            } catch (Exception ex) {
                String msg = Errors.describeRoot(ex);
                out.setText("# " + msg);
                statusStrip.error(msg);
            }
        });

        save.addActionListener(e -> {
            if (out.getText().isBlank()) return;
            JFileChooser chooser = new JFileChooser();
            chooser.setSelectedFile(new File("docker-compose.yml"));
            if (chooser.showSaveDialog(getView()) != JFileChooser.APPROVE_OPTION
                    || chooser.getSelectedFile() == null) {
                return;
            }
            File target = chooser.getSelectedFile();
            if (target.exists() && !UIUtils.confirm(getView(),
                    I18n.get("devtools.overwrite"), I18n.get("devtools.save"))) {
                return;
            }
            try {
                Files.writeString(target.toPath(), out.getText(), StandardCharsets.UTF_8);
                statusStrip.success(target.getAbsolutePath());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        });

        clear.addActionListener(e -> {
            input.setText("");
            out.setText("");
            statusStrip.clear();
        });

        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        input.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "compose.convert");
        input.getActionMap().put("compose.convert", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                convert.doClick();
            }
        });

        convert.doClick();
        return root;
    }

    /** 转换失败时抛出异常，由调用方显示；被忽略的参数以 YAML 注释的形式列在结果末尾。 */
    private String convertToCompose(String runCmd) {
        if (runCmd == null || runCmd.trim().isEmpty()) return "";
        DockerRunConverter.Result result = DockerRunConverter.convert(runCmd);
        StringBuilder text = new StringBuilder(result.yaml());
        for (String warning : result.warnings()) {
            text.append("# ").append(warning).append('\n');
        }
        return text.toString();
    }

    @Override
    public void closeResources() {
        // 无持久后台资源需要释放
    }
}
