package com.aqishi.toolbox.feature.generation.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.generation.domain.JsonDtoGenerator;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.util.*;

/**
 * JSON 转 Java DTO 面板：实时推断结构，支持 Bean / Lombok / Record、多序列化库及 Validation 注解。
 */
public final class JsonDtoPanel extends ToolPanel implements ManagedResourceOwner {
    private TextWorkbench workbench;

    public JsonDtoPanel() {
        super(ToolCatalog.JSON_DTO);
    }

    @Override
    protected JComponent build() {
        JTextField name = Fields.text("ResponseDto");
        JTextField pkg = Fields.text("com.example.dto");
        JTextField rename = Fields.text("");
        JComboBox<JsonDtoGenerator.Style> style = new JComboBox<>(JsonDtoGenerator.Style.values());
        JComboBox<JsonDtoGenerator.JsonLib> jsonLib = new JComboBox<>(JsonDtoGenerator.JsonLib.values());
        jsonLib.setSelectedItem(JsonDtoGenerator.JsonLib.JACKSON);
        JCheckBox validation = Fields.check(I18n.get("gen.kit.ddl.validation"), false);

        FormGrid form = new FormGrid();
        form.row(I18n.get("dto.class"), name, style);
        form.row(I18n.get("dto.package"), pkg);
        form.row(I18n.get("gen.kit.json.styleLabel"), Layouts.wrapRow(jsonLib, validation));
        form.row(I18n.get("dto.rename"), rename);
        form.fullRow(Fields.note(I18n.get("dto.hint")));

        workbench =
                new TextWorkbench(
                        form,
                        () -> {
                            String source = workbench.input.getText();
                            Map<String, String> names = new LinkedHashMap<>();
                            for (String line : rename.getText().split(";")) {
                                if (line.isBlank()) continue;
                                int eq = line.indexOf('=');
                                if (eq <= 0)
                                    throw new IllegalArgumentException(I18n.get("dto.renameInvalid"));
                                names.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                            }
                            var options =
                                    new JsonDtoGenerator.Options(
                                            pkg.getText().trim(),
                                            name.getText().trim(),
                                            (JsonDtoGenerator.Style) style.getSelectedItem(),
                                            (JsonDtoGenerator.JsonLib) jsonLib.getSelectedItem(),
                                            validation.isSelected(),
                                            names);
                            return () -> new JsonDtoGenerator().generate(source, options);
                        },
                        "{\"request_id\":\"r-1\",\"users\":[{\"id\":1,\"name\":\"Alice\"},{\"id\":2147483648,\"active\":true}],\"total\":2}");
        workbench.enableLive(true);

        style.addActionListener(e -> workbench.triggerRunNow());
        jsonLib.addActionListener(e -> workbench.triggerRunNow());
        validation.addActionListener(e -> workbench.triggerRunNow());

        JPanel root = Layouts.page();
        root.add(workbench);
        return root;
    }

    @Override
    public void closeResources() {
        if (workbench != null) workbench.closeResources();
    }
}
