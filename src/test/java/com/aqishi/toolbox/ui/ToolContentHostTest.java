package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.catalog.LazyToolPanel;
import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.ui.JsonPanel;
import com.aqishi.toolbox.feature.codec.ui.XmlPanel;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolContentHostTest {

    @Test
    void mountsOnlyTheSelectedToolAndBuildsItOnce() {
        AtomicInteger firstBuilds = new AtomicInteger();
        AtomicInteger secondBuilds = new AtomicInteger();
        ToolPanel first = tool("first", firstBuilds);
        ToolPanel second = tool("second", secondBuilds);
        ToolContentHost host = new ToolContentHost(Arrays.asList(first, second));

        assertEquals(0, host.getComponentCount());
        assertTrue(host.showTool("first"));
        assertEquals(1, firstBuilds.get());
        assertEquals(0, secondBuilds.get());
        assertTrue(host.showTool("first"));
        assertEquals(1, firstBuilds.get());
        assertTrue(host.showTool("second"));
        assertEquals(1, secondBuilds.get());
        assertEquals(2, host.getComponentCount());
    }

    @Test
    void evictsUnusedFormatterWhileKeepingAnEditedDraft() throws Exception {
        CountDownLatch xmlReady = new CountDownLatch(1);
        JsonPanel draft = new JsonPanel();
        ToolPanel json = new LazyToolPanel(ToolCatalog.JSON_FORMAT, () -> draft);
        ToolPanel xml = new LazyToolPanel(ToolCatalog.XML_FORMAT, () -> new XmlPanel() {
            @Override
            protected void onFormattingSucceeded(String prettySource) {
                xmlReady.countDown();
            }
        });
        List<ToolPanel> tools = new ArrayList<>(List.of(json, xml));
        for (int index = 0; index < 11; index++) {
            tools.add(tool("test-tool-" + index, new AtomicInteger()));
        }
        ToolContentHost host = new ToolContentHost(tools);

        SwingUtilities.invokeAndWait(() -> {
            host.showTool(json.getName());
            draft.formatTextWithReturn("{\"draft\":true}", null, null);
            host.showTool(xml.getName());
        });
        assertTrue(xmlReady.await(5, TimeUnit.SECONDS));

        SwingUtilities.invokeAndWait(() -> {
            tools.subList(2, tools.size()).forEach(tool -> host.showTool(tool.getName()));
            assertEquals(12, host.getComponentCount());
            assertTrue(host.isMounted(json.getName()));
            assertFalse(host.isMounted(xml.getName()));
            assertFalse(xml.isViewBuilt());
        });
    }

    @Test
    void ignoresUnknownToolWithoutChangingMountedViews() {
        ToolContentHost host = new ToolContentHost(
                Arrays.asList(tool("known", new AtomicInteger())));

        assertFalse(host.showTool("missing"));
        assertEquals(0, host.getComponentCount());
    }

    private static ToolPanel tool(String id, AtomicInteger builds) {
        return new ToolPanel(TestDescriptors.of("group", id)) {
            @Override
            protected JComponent build() {
                builds.incrementAndGet();
                return new JPanel();
            }
        };
    }
}
