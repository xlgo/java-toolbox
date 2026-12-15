package com.aqishi.toolbox.ui.kit;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ResponsiveLayoutTest {
    @Test
    void headerActionsWrapWithoutCoveringTheTitleOrLosingThePrimaryAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Card card = Card.collapsible("Configure and validate the incoming document");
            JButton start = Buttons.primary("Run");
            JButton restore = Buttons.secondary("Restore defaults");
            JButton clear = Buttons.snug("Clear");
            card.addHeaderAction(restore).addHeaderAction(clear).addHeaderAction(start);
            card.addHeaderStatus(new JLabel("Ready"));
            for (int width : new int[] {860, 298, 440, 860}) {
                start.setText(width == 298 ? "Run checks" : "Run");
                clear.setVisible(width != 440);
                for (int pass = 0; pass < 3; pass++) {
                    card.setSize(width, card.getPreferredSize().height);
                    layout(card);
                }
                ActionBar bar = (ActionBar) start.getParent();
                assertTrue(bar.getHeight() >= bar.getPreferredSize().height);
                assertWithin(bar);
                assertEquals(start.getPreferredSize(), start.getSize());
                assertEquals(bar.getWidth(), start.getX() + start.getWidth());
                if (width == 298) assertTrue(start.getY() > 0);
                if (width == 860) assertEquals(restore.getY(), start.getY());
            }
            JButton disclosure = (JButton) ((Container) restore.getParent().getComponent(0)).getComponent(0);
            assertTrue(disclosure.isFocusable());
            assertNotNull(disclosure.getAccessibleContext().getAccessibleName());
            disclosure.doClick(0);
            assertTrue(card.isCollapsed());
            assertTrue(start.isVisible());
        });
    }

    @Test
    void shrinksSearchBeforeWrappingAndCentersMixedHeightControls() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextField query = Fields.text("");
            JButton find = Buttons.primary("Find");
            JButton next = Buttons.secondary("Next");
            ActionBar bar = new ActionBar().left(query).right(find).right(next);
            int width = find.getPreferredSize().width + next.getPreferredSize().width + 144;
            bar.setSize(width, bar.getPreferredSize().height);
            bar.doLayout();
            assertEquals(128, query.getWidth());
            assertEquals(query.getY(), next.getY());
            assertWithin(bar);

            JLabel label = new JLabel("Name");
            JPanel row = Layouts.wrapRow(label, query);
            row.setSize(500, 32);
            row.doLayout();
            assertEquals(query.getY() + query.getHeight() / 2, label.getY() + label.getHeight() / 2, 1);
            row.setSize(210, 90);
            row.doLayout();
            assertTrue(row.getMinimumSize().height >= query.getY() + query.getHeight());
        });
    }

    @Test
    void splitKeepsSeparateDividerPositionsAndRespectsPanelMinimums() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel first = new JPanel();
            JPanel second = new JPanel();
            first.setMinimumSize(new Dimension(250, 180));
            second.setMinimumSize(new Dimension(240, 100));
            JSplitPane split = Layouts.adaptiveSplit(first, second, 720, 0.5, 0.4);
            split.setSize(1012, 500);
            split.doLayout();
            split.setDividerLocation(585);
            split.doLayout();
            split.setSize(528, 312);
            split.doLayout();
            assertEquals(JSplitPane.VERTICAL_SPLIT, split.getOrientation());
            assertEquals(180, first.getHeight(), 1);
            split.setDividerLocation(195);
            split.doLayout();
            split.setSize(1012, 600);
            split.doLayout();
            assertEquals(585, first.getWidth(), 1);
            split.setSize(528, 412);
            split.doLayout();
            assertEquals(260, first.getHeight(), 1);
        });
    }

    private static void assertWithin(Container parent) {
        Component[] visible = Arrays.stream(parent.getComponents()).filter(Component::isVisible).toArray(Component[]::new);
        for (int i = 0; i < visible.length; i++) {
            Rectangle bounds = visible[i].getBounds();
            assertTrue(new Rectangle(parent.getSize()).contains(bounds), bounds::toString);
            for (int j = 0; j < i; j++) assertFalse(bounds.intersects(visible[j].getBounds()));
        }
    }

    private static void layout(Container component) {
        component.doLayout();
        for (Component child : component.getComponents()) {
            if (child instanceof Container container && child.isVisible()) layout(container);
        }
    }
}
