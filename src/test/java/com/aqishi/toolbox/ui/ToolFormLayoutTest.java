package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.feature.generation.ui.PasswordPanel;
import com.aqishi.toolbox.feature.security.ui.AsymmetricPanel;
import com.aqishi.toolbox.feature.security.ui.CryptoPanel;
import com.aqishi.toolbox.feature.security.ui.SymmetricPanel;
import com.aqishi.toolbox.util.I18n;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ToolFormLayoutTest {
    @Test
    void compactCryptoPagesKeepTheirEditorsUsableAfterResizing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (ToolPanel panel : new ToolPanel[] {new CryptoPanel(), new SymmetricPanel(), new AsymmetricPanel()}) {
                JComponent view = panel.getView();
                for (int width : new int[]{1040, 430, 560, 1040}) {
                    for (int pass = 0; pass < 5; pass++) {
                        view.setSize(width, Math.max(380, view.getMinimumSize().height));
                        visible(view, Container.class).forEach(Container::doLayout);
                    }
                    if (panel instanceof SymmetricPanel) {
                        JSplitPane split = visible(view, JSplitPane.class).findFirst().orElseThrow();
                        assertEquals(width > 760 ? JSplitPane.HORIZONTAL_SPLIT : JSplitPane.VERTICAL_SPLIT,
                                split.getOrientation());
                    }
                    visible(view, JTextArea.class).forEach(area -> {
                        JViewport viewport = (JViewport) area.getParent();
                        int lineHeight = area.getFontMetrics(area.getFont()).getHeight();
                        assertTrue(viewport.getHeight() >= lineHeight + area.getInsets().top,
                                () -> panel.getName() + " at " + width + ": " + viewport.getSize());
                    });
                }
            }
        });
    }

    @Test
    void hashComparisonReturnsToSingleOutputAfterRunningAnAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JComponent view = new CryptoPanel().getView();
            JTextArea input = visible(view, JTextArea.class).filter(JTextArea::isEditable).findFirst().orElseThrow();
            JButton copy = visible(view, JButton.class)
                    .filter(b -> I18n.get("devtools.copy").equals(b.getText())).findFirst().orElseThrow();
            assertFalse(copy.isEnabled());
            input.setText("abc");
            JToggleButton compare = visible(view, JToggleButton.class)
                    .filter(b -> I18n.get("security.crypto.liveTableTitle").equals(b.getText()))
                    .findFirst().orElseThrow();
            compare.doClick(0);
            assertTrue(visible(view, JTable.class).findFirst().isPresent());
            visible(view, JButton.class).filter(b -> "Base64+".equals(b.getText())).findFirst().orElseThrow().doClick(0);
            assertFalse(compare.isSelected());
            assertEquals("YWJj", visible(view, JTextArea.class)
                    .filter(t -> !t.isEditable()).findFirst().orElseThrow().getText());
            assertTrue(copy.isVisible() && copy.isEnabled());
        });
    }

    @Test
    void symmetricOptionsFollowModeAndRetainDrafts() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JComponent view = new SymmetricPanel().getView();
            JComboBox<?> mode = visible(view, JComboBox.class)
                    .filter(box -> "GCM".equals(box.getSelectedItem())).findFirst().orElseThrow();
            JCheckBox customIv = visible(view, JCheckBox.class)
                    .filter(box -> I18n.get("security.symmetric.customIv").equals(box.getText()))
                    .findFirst().orElseThrow();
            JTextField aad = visible(view, JTextField.class)
                    .filter(field -> I18n.get("security.symmetric.aadTip").equals(field.getToolTipText()))
                    .findFirst().orElseThrow();
            aad.setText("draft");
            customIv.doClick(0);
            assertEquals(2, visible(view, JTextField.class).count());
            mode.setSelectedItem("CBC");
            assertFalse(aad.isVisible());
            mode.setSelectedItem("ECB");
            assertFalse(customIv.isVisible());
            mode.setSelectedItem("GCM");
            assertTrue(aad.isVisible());
            assertEquals("draft", aad.getText());
        });
    }

    @Test
    void passwordLengthCanBeTypedOrAdjustedWithTheSlider() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PasswordPanel panel = new PasswordPanel();
            try {
                JComponent view = panel.build();
                JSlider slider = visible(view, JSlider.class).findFirst().orElseThrow();
                JSpinner length = visible(view, JSpinner.class)
                        .filter(s -> I18n.get("gen.kit.pwd.length").equals(s.getAccessibleContext().getAccessibleName()))
                        .findFirst().orElseThrow();
                length.setValue(23);
                assertEquals(23, slider.getValue());
                slider.setValue(32);
                assertEquals(32, length.getValue());
                visible(view, JButton.class).filter(b -> I18n.get("gen.kit.pwd.generate").equals(b.getText()))
                        .findFirst().orElseThrow().doClick(0);
                assertEquals(32, visible(view, JTextArea.class).findFirst().orElseThrow().getText().length());
            } finally {
                panel.closeResources();
            }
        });
    }

    private static <T> Stream<T> visible(Component root, Class<T> type) {
        if (!root.isVisible()) return Stream.empty();
        Stream<T> self = type.isInstance(root) ? Stream.of(type.cast(root)) : Stream.empty();
        return root instanceof Container panel
                ? Stream.concat(self, Arrays.stream(panel.getComponents()).flatMap(c -> visible(c, type)))
                : self;
    }
}
