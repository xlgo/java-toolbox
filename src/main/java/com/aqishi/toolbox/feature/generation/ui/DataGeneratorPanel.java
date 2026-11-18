package com.aqishi.toolbox.feature.generation.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import java.awt.*;

/**
 * 统一数据生成器面板：聚合随机密码、批量 UUID 与模拟测试数据集工具。
 */
public class DataGeneratorPanel extends ToolPanel implements ManagedResourceOwner {

    private PasswordPanel passwordPanel;
    private UuidPanel uuidPanel;
    private RandomNumberPanel mockPanel;

    public DataGeneratorPanel() {
        super(ToolCatalog.DATA_GENERATOR);
    }

    @Override
    protected JComponent build() {
        passwordPanel = new PasswordPanel();
        uuidPanel = new UuidPanel();
        mockPanel = new RandomNumberPanel();

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(Tokens.fontBody());
        tabs.setBorder(null);
        tabs.addTab(I18n.get("gen.kit.data.tabPassword"), passwordPanel.build());
        tabs.addTab(I18n.get("gen.kit.data.tabUuid"), uuidPanel.build());
        tabs.addTab(I18n.get("gen.kit.data.tabMock"), mockPanel.build());

        JPanel root = Layouts.box();
        root.add(tabs, BorderLayout.CENTER);
        return root;
    }

    @Override
    public void closeResources() {
        if (passwordPanel != null) passwordPanel.closeResources();
        if (uuidPanel != null) uuidPanel.closeResources();
        if (mockPanel != null) mockPanel.closeResources();
    }
}
