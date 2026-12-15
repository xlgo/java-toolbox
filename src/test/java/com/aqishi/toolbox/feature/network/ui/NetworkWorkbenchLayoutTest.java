package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NetworkWorkbenchLayoutTest {
    @Test
    void resizingKeepsBothSidesUsableWithoutRebuildingTheView() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (ToolPanel panel : List.of(new HttpTestPanel(), new GraphQLPanel(), new SsePanel())) {
                try {
                    JComponent view = panel.getView();
                    JSplitPane split = find(view, JSplitPane.class);
                    assertNotNull(split);
                    for (int width : new int[]{1120, 435, 1120}) {
                        // A short host scrolls vertically to accommodate the page's minimum height.
                        for (int i = 0; i < 3; i++) {
                            view.setSize(width, Math.max(400, view.getMinimumSize().height));
                            layout(view);
                        }
                        assertSame(split, find(view, JSplitPane.class));
                        assertEquals(width == 435 ? JSplitPane.VERTICAL_SPLIT : JSplitPane.HORIZONTAL_SPLIT,
                                split.getOrientation(), panel.getName());
                        for (Component side : List.of(split.getLeftComponent(), split.getRightComponent())) {
                            assertTrue(side.getHeight() >= side.getMinimumSize().height, panel.getName());
                            assertTrue(side.getWidth() >= side.getMinimumSize().width, panel.getName());
                        }
                    }
                } finally {
                    ((ManagedResourceOwner) panel).closeResources();
                }
            }
        });
    }

    @Test
    void collapsingHttpCardsReclaimsSpaceAndPreservesDraftAndDivider() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HttpTestPanel http = new HttpTestPanel();
            try {
                JComponent view = http.getView();
                view.setSize(1100, 600);
                layout(view);
                JSplitPane split = find(view, JSplitPane.class);
                assertNotNull(split);
                split.setDividerLocation(535);
                layout(view);
                Card request = (Card) split.getLeftComponent();
                Card response = (Card) split.getRightComponent();
                CodeEditor headers = find(request, CodeEditor.class);
                assertNotNull(headers);
                headers.getArea().setText("Accept: text/plain");
                int divider = split.getDividerLocation();

                for (Card collapsed : List.of(request, response)) {
                    Card open = collapsed == request ? response : request;
                    int originalWidth = open.getWidth();
                    collapsed.setCollapsed(true);
                    layout(view);
                    assertTrue(open.getWidth() > originalWidth);
                    assertEquals(collapsed.getPreferredSize().height, collapsed.getHeight());

                    collapsed.setCollapsed(false);
                    layout(view);
                    assertSame(split, find(view, JSplitPane.class));
                    assertEquals(divider, split.getDividerLocation());
                    assertSame(headers, find(request, CodeEditor.class));
                    assertEquals("Accept: text/plain", headers.getArea().getText());
                }
            } finally {
                http.closeResources();
            }
        });
    }

    private static void layout(Container component) {
        component.doLayout();
        for (Component child : component.getComponents()) {
            if (child.isVisible() && child instanceof Container nested) layout(nested);
        }
    }

    private static <T> T find(Component component, Class<T> type) {
        if (type.isInstance(component)) return type.cast(component);
        if (component instanceof Container parent) {
            for (Component child : parent.getComponents()) {
                T result = find(child, type);
                if (result != null) return result;
            }
        }
        return null;
    }
}
