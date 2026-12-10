package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;

import static org.junit.jupiter.api.Assertions.*;

class GrpcPanelTest {

    @Test
    void invalidMetadataLeavesCallControlsReadyForRetry() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GrpcPanel panel = new GrpcPanel();
            panel.getView();
            try {
                field(panel, "headersTableModel", DefaultTableModel.class).addRow(new Object[]{"bad key", "value"});
                JButton invoke = field(panel, "invokeBtn", JButton.class);
                invoke.doClick(0);

                assertTrue(invoke.isEnabled());
                assertFalse(field(panel, "cancelBtn", JButton.class).isEnabled());
                assertTrue(field(panel, "responseJsonArea", JTextArea.class).getText().contains("bad key"));
            } finally {
                panel.closeResources();
            }
        });
    }

    private static <T> T field(GrpcPanel panel, String name, Class<T> type) {
        try {
            var field = GrpcPanel.class.getDeclaredField(name);
            field.setAccessible(true);
            return type.cast(field.get(panel));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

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
