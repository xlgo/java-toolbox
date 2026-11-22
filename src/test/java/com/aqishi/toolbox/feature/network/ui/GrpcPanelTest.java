package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import org.junit.jupiter.api.Test;

import javax.swing.*;

import static org.junit.jupiter.api.Assertions.*;

class GrpcPanelTest {

    @Test
    void testPanelDescriptorAndLifecycle() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GrpcPanel panel = new GrpcPanel();
            assertEquals(ToolCatalog.GRPC_CLIENT, panel.getDescriptor());

            JComponent component = panel.getView();
            assertNotNull(component);

            // 验证幂等资源清理
            panel.closeResources();
            panel.closeResources();
        });
    }
}
