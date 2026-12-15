package com.aqishi.toolbox.ui.kit;

import com.aqishi.toolbox.util.I18n;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class TextWorkbenchLayoutTest {
    @Test
    void resizingKeepsTheSelectedViewAndEnoughRoomToReadBothEditors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FormGrid options = new FormGrid().row("Name", Fields.text("")).row("Type", Fields.text(""));
            TextWorkbench workbench = new TextWorkbench(options, () -> () -> "result", "source")
                    .setStructuredResultView("Table", new JLabel("preview"));
            try {
                workbench.output.setText("result");
                workbench.getStatusStrip().error("Long error message ".repeat(100));
                JTabbedPane tabs = find(workbench, JTabbedPane.class);
                tabs.setSelectedIndex(1);
                JSplitPane split = find(workbench, JSplitPane.class);
                for (int width : new int[]{980, 520, 760}) {
                    for (int pass = 0; pass < 3; pass++) {
                        workbench.setSize(width, workbench.getMinimumSize().height);
                        layout(workbench);
                    }
                    assertEquals(width < 720 ? JSplitPane.VERTICAL_SPLIT : JSplitPane.HORIZONTAL_SPLIT,
                            split.getOrientation());
                    assertTrue(split.getLeftComponent().getWidth() >= 300);
                    assertTrue(split.getRightComponent().getWidth() >= 300);
                    assertTrue(workbench.getMinimumSize().width <= width);
                    assertTrue(find(split.getLeftComponent(), CodeEditor.class).getScrollPane()
                            .getViewport().getHeight() >= 40);
                    assertTrue(find(tabs, CodeEditor.class).getScrollPane().getViewport().getHeight() >= 40);
                    assertEquals(1, tabs.getSelectedIndex());
                }

                workbench.setStructuredResultView("Summary", new JLabel("updated"));
                assertEquals("Summary", tabs.getTitleAt(0));
                assertEquals(1, tabs.getSelectedIndex());
                assertEquals("result", workbench.output.getText());
                assertEquals("source", workbench.input.getText());
                int expanded = workbench.getMinimumSize().height;
                ((Card) SwingUtilities.getAncestorOfClass(Card.class, options)).toggleCollapsed();
                assertTrue(workbench.getMinimumSize().height < expanded);
                JButton run = components(workbench).filter(JButton.class::isInstance).map(JButton.class::cast)
                        .filter(button -> I18n.get("devtools.run").equals(button.getText())).findFirst().orElseThrow();
                layout(workbench);
                assertTrue(SwingUtilities.convertPoint(run, 0, run.getHeight(), workbench).y <= split.getY());
            } finally {
                workbench.closeResources();
            }
        });
    }

    private static void layout(Container root) {
        root.doLayout();
        for (Component child : root.getComponents()) {
            if (child.isVisible() && child instanceof Container container) layout(container);
        }
    }

    private static <T> T find(Component root, Class<T> type) {
        return components(root).filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    private static Stream<Component> components(Component root) {
        return root instanceof Container container
                ? Stream.concat(Stream.of(root), Arrays.stream(container.getComponents())
                        .flatMap(TextWorkbenchLayoutTest::components)) : Stream.of(root);
    }
}
