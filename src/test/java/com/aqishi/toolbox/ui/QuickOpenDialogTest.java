package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.catalog.ToolRegistry;
import com.aqishi.toolbox.catalog.ToolboxContext;
import com.aqishi.toolbox.util.ConfigManager;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.vault.VaultBootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class QuickOpenDialogTest {

    private JFrame testFrame;
    private ToolNavigationModel navigationModel;

    @BeforeEach
    void setUp() throws Exception {
        VaultBootstrap.Components components = VaultBootstrap.createDefault();
        ToolboxContext context = new ToolboxContext(components.getService(), components.getClipboard());
        ToolRegistry registry = ToolRegistry.createDefault();
        List<ToolPanel> tools = registry.createAll(context);
        navigationModel = new ToolNavigationModel(tools);
        ConfigManager.set("quickopen.favorites", "");
        ConfigManager.set("quickopen.recents", "");

        SwingUtilities.invokeAndWait(() -> {
            testFrame = new JFrame();
            testFrame.setSize(800, 600);
            testFrame.setLocationRelativeTo(null);
        });
    }

    @AfterEach
    void tearDown() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            if (testFrame != null) {
                testFrame.dispose();
            }
        });
    }

    @Test
    void dialogInitializesAndFiltersByPinyin() throws Exception {
        AtomicReference<String> openedTool = new AtomicReference<>();
        AtomicReference<QuickOpenDialog> dialogRef = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            QuickOpenDialog dialog = new QuickOpenDialog(testFrame, navigationModel, openedTool::set);
            dialogRef.set(dialog);

            JTextField searchField = find(dialog.getContentPane(), JTextField.class);
            assertNotNull(searchField);

            // 初始时包含分类头和工具条目
            // 输入拼音 "sjc" 进行搜索
            searchField.setText("sjc");

            // 搜索结果应当至少包含 timestamp 工具
            List<QuickOpenService.QuickOpenItem> results =
                    QuickOpenService.getInstance().search("sjc", navigationModel);
            assertFalse(results.isEmpty());
            boolean matchedTimestamp = results.stream()
                    .anyMatch(item -> "timestamp".equals(item.getToolId()));
            assertTrue(matchedTimestamp);

            dialog.dispose();
        });
    }

    @Test
    void favoritesTogglePersistsAndUpdatesState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuickOpenService service = QuickOpenService.getInstance();
            assertFalse(service.isFavorite("json.format"));

            service.toggleFavorite("json.format");
            assertTrue(service.isFavorite("json.format"));

            QuickOpenDialog dialog = new QuickOpenDialog(testFrame, navigationModel, id -> { });
            List<QuickOpenService.QuickOpenItem> defaultItems = service.search("", navigationModel);
            boolean hasFavoriteHeader = defaultItems.stream()
                    .anyMatch(QuickOpenService.QuickOpenItem::isHeader);
            assertTrue(hasFavoriteHeader);

            service.toggleFavorite("json.format");
            assertFalse(service.isFavorite("json.format"));
            dialog.dispose();
        });
    }

    @Test
    void emptySearchShowsGuidanceAndCanBeCleared() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuickOpenDialog dialog = new QuickOpenDialog(testFrame, navigationModel, id -> { });
            JTextField searchField = find(dialog.getContentPane(), JTextField.class);
            JList<?> resultList = find(dialog.getContentPane(), JList.class);
            assertNotNull(resultList);

            searchField.setText("zzzz-no-such-tool");
            assertEquals(0, resultList.getModel().getSize());
            assertNotNull(findLabel(dialog.getContentPane(), I18n.get("quickopen.hint.empty")));
            JButton clear = findButton(
                    dialog.getContentPane(), I18n.get("quickopen.action.clear"));
            assertNotNull(clear);

            clear.doClick();
            assertEquals("", searchField.getText());
            assertTrue(resultList.getModel().getSize() > 0);
            dialog.dispose();
        });
    }

    private static JLabel findLabel(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JLabel label && text.equals(label.getText())) return label;
            if (child instanceof Container container) {
                JLabel nested = findLabel(container, text);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static JButton findButton(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JButton button && text.equals(button.getText())) return button;
            if (child instanceof Container container) {
                JButton nested = findButton(container, text);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static <T extends Component> T find(Container root, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof Container) {
                T nested = find((Container) child, type);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
