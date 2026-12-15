package com.aqishi.toolbox.ui.kit;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

class FormGridTest {
    @Test
    void movesLabelsAndTrailingActionsWithoutShrinkingOtherRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextField path = Fields.text("");
            JLabel label = Fields.label("File location");
            JButton browse = Buttons.secondary("Browse files");
            JSpinner count = Fields.spinner(5, 1, 20, 1);
            FormGrid form = new FormGrid().row(label, path, browse, true).rowCompact("Count", count);
            form.setBorder(BorderFactory.createEmptyBorder(3, 5, 7, 5));

            layout(form, 600);
            int natural = form.getHeight();
            assertEquals(path.getX(), count.getX());
            assertEquals(count.getPreferredSize().width, count.getWidth());
            assertTrue(path.getX() + path.getWidth() < browse.getX());
            assertSame(path, label.getLabelFor());

            layout(form, browse.getPreferredSize().width + 30);
            assertTrue(form.getHeight() > natural);
            assertTrue(path.getY() >= label.getY() + label.getHeight());
            assertTrue(browse.getY() >= path.getY() + path.getHeight());
            assertEquals(browse.getPreferredSize(), browse.getSize());
            assertTrue(count.getY() >= browse.getY() + browse.getHeight());
            assertEquals(count.getY() + count.getHeight() + 7, form.getMinimumSize().height);

            layout(form, 600);
            assertEquals(natural, form.getHeight());
        });
    }

    @Test
    void preservesWrappedHeightAndSkipsHiddenRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel label = Fields.label("Description");
            JTextArea text = Fields.area(2, 50);
            JScrollPane editor = Fields.scrollBoxed(text);
            JPanel options = Layouts.wrapRow(Buttons.secondary("First option"),
                    Buttons.secondary("Second option"), Buttons.secondary("Third option"));
            FormGrid form = new FormGrid().row(label, editor, null, true).fullRow(options);

            layout(form, 210);
            assertSame(text, label.getLabelFor());
            assertTrue(options.getHeight() > Tokens.CONTROL_HEIGHT);
            assertEquals(options.getPreferredSize().height, options.getHeight());
            assertEquals(form.getMinimumSize().height, options.getY() + options.getHeight());
            label.setVisible(false);
            editor.setVisible(false);
            layout(form, 210);
            assertEquals(0, options.getY());
            assertEquals(options.getHeight(), form.getHeight());
        });
    }

    private static void layout(FormGrid form, int width) {
        for (int i = 0; i < 3; i++) {
            form.setSize(width, form.getPreferredSize().height);
            form.doLayout();
            for (Component child : form.getComponents()) child.doLayout();
        }
    }
}
