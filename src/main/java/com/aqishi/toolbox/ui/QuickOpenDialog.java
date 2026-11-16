package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.text.MessageFormat;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import com.aqishi.toolbox.ui.kit.Buttons;

/**
 * 全局命令面板与极速启动器浮动对话框。
 *
 * <p>支持汉字拼音首字母模糊匹配、工具 ID 与关键词检索、常用收藏置顶与最近使用追踪。</p>
 */
public final class QuickOpenDialog extends JDialog {

    private static final int DIALOG_MIN_WIDTH = 520;
    private static final int DIALOG_MAX_WIDTH = 680;
    private static final int DIALOG_MIN_HEIGHT = 360;
    private static final int DIALOG_MAX_HEIGHT = 520;
    private static final String RESULTS_VIEW = "results";
    private static final String EMPTY_VIEW = "empty";

    private final JFrame owner;
    private final ToolNavigationModel navigationModel;
    private final Consumer<String> openCallback;
    private final QuickOpenService service = QuickOpenService.getInstance();

    private final JTextField searchField = new JTextField();
    private final DefaultListModel<QuickOpenService.QuickOpenItem> listModel = new DefaultListModel<>();
    private final JList<QuickOpenService.QuickOpenItem> list = new JList<>(listModel);
    private final JLabel footerStatsLabel = new JLabel();
    private final JPanel resultsView = new JPanel();
    private final CardLayout resultsLayout = new CardLayout();

    private int hoverIndex = -1;

    public QuickOpenDialog(
            JFrame owner,
            ToolNavigationModel navigationModel,
            Consumer<String> openCallback) {
        super(owner, true);
        this.owner = Objects.requireNonNull(owner, "owner");
        this.navigationModel = Objects.requireNonNull(navigationModel, "navigationModel");
        this.openCallback = Objects.requireNonNull(openCallback, "openCallback");

        setUndecorated(true);
        setSize(DIALOG_MIN_WIDTH, 440);
        getRootPane().setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Tokens.border(), 1),
                BorderFactory.createEmptyBorder(0, 0, 0, 0)));

        initUi();
        installKeyBindings();
        installWindowListeners();

        // 默认载入列表并计算位置
        refreshItems("");
        positionDialog();
    }

    private void positionDialog() {
        int width = DIALOG_MIN_WIDTH;
        int height = 440;
        if (owner.isShowing()) {
            width = Math.min(DIALOG_MAX_WIDTH, Math.max(DIALOG_MIN_WIDTH, owner.getWidth() - 96));
            height = Math.min(DIALOG_MAX_HEIGHT, Math.max(DIALOG_MIN_HEIGHT, owner.getHeight() - 120));
        }
        setSize(width, height);
        if (!owner.isShowing()) {
            setLocationRelativeTo(null);
            return;
        }

        Point ownerLoc = owner.getLocationOnScreen();
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int x = ownerLoc.x + Math.max(0, (owner.getWidth() - width) / 2);
        int y = ownerLoc.y + Math.max(40, (int) (owner.getHeight() * 0.15));
        x = Math.max(screen.x + 16, Math.min(x, screen.x + screen.width - width - 16));
        y = Math.max(screen.y + 16, Math.min(y, screen.y + screen.height - height - 16));
        setLocation(x, y);
    }

    private void initUi() {
        JPanel contentPane = new JPanel(new BorderLayout(0, 0));
        contentPane.setBackground(Tokens.cardBackground());
        setContentPane(contentPane);

        // ---------------- 顶部搜索条
        JPanel headerPanel = new JPanel(new BorderLayout(Tokens.SPACE_SM, 0));
        headerPanel.setBackground(Tokens.cardBackground());
        headerPanel.setBorder(BorderFactory.createCompoundBorder(
                KitBorders.line(0, 0, 1, 0),
                new EmptyBorder(12, 14, 12, 14)));

        searchField.putClientProperty("JTextField.leadingIcon", WorkbenchIcons.search());
        searchField.putClientProperty("JTextField.showClearButton", true);
        searchField.putClientProperty("JTextField.placeholderText", I18n.get("quickopen.search.placeholder"));
        searchField.setFont(Tokens.fontBody().deriveFont(14f));
        searchField.setPreferredSize(new Dimension(0, Tokens.CONTROL_HEIGHT));

        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                onQueryChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                onQueryChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                onQueryChanged();
            }
        });

        headerPanel.add(searchField, BorderLayout.CENTER);
        contentPane.add(headerPanel, BorderLayout.NORTH);

        // ---------------- 中部列表
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new QuickOpenCellRenderer());
        list.setBackground(Tokens.cardBackground());
        list.setBorder(BorderFactory.createEmptyBorder());

        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (index < 0 || index >= listModel.size()) {
                    return;
                }
                QuickOpenService.QuickOpenItem item = listModel.get(index);
                if (item.isHeader()) {
                    return;
                }
                if (e.getX() >= list.getWidth() - 40) {
                    String toolId = item.getToolId();
                    service.toggleFavorite(toolId);
                    refreshItems(searchField.getText());
                    selectToolById(toolId);
                    return;
                }
                list.setSelectedIndex(index);
                activateCurrentSelection();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (hoverIndex != -1) {
                    hoverIndex = -1;
                    list.repaint();
                }
            }
        });

        list.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (index != hoverIndex) {
                    hoverIndex = index;
                    list.repaint();
                }
            }
        });

        JScrollPane scrollPane = new JScrollPane(list);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.getVerticalScrollBar().setUnitIncrement(24);

        resultsView.setLayout(resultsLayout);
        resultsView.setBackground(Tokens.cardBackground());
        resultsView.add(scrollPane, RESULTS_VIEW);
        resultsView.add(buildEmptyState(), EMPTY_VIEW);
        contentPane.add(resultsView, BorderLayout.CENTER);

        // ---------------- 底部操作说明栏
        JPanel footerPanel = new JPanel(new BorderLayout(Tokens.SPACE_MD, 0));
        footerPanel.setBackground(Tokens.cardHeaderBackground());
        footerPanel.setBorder(BorderFactory.createCompoundBorder(
                KitBorders.line(1, 0, 0, 0),
                new EmptyBorder(8, 14, 8, 14)));

        footerStatsLabel.setFont(Tokens.fontCaption());
        footerStatsLabel.setForeground(Tokens.mutedForeground());

        JLabel shortcutsLabel = new JLabel(I18n.get("quickopen.footer.shortcuts"));
        shortcutsLabel.setFont(Tokens.fontCaption());
        shortcutsLabel.setForeground(Tokens.mutedForeground());

        footerPanel.add(footerStatsLabel, BorderLayout.WEST);
        footerPanel.add(shortcutsLabel, BorderLayout.EAST);
        contentPane.add(footerPanel, BorderLayout.SOUTH);
    }

    private JPanel buildEmptyState() {
        JPanel state = new JPanel();
        state.setOpaque(true);
        state.setBackground(Tokens.cardBackground());
        state.setLayout(new BoxLayout(state, BoxLayout.Y_AXIS));
        state.setBorder(new EmptyBorder(48, 24, 48, 24));

        JLabel icon = new JLabel(WorkbenchIcons.search());
        icon.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel title = new JLabel(localized("quickopen.hint.empty", "No matching tools found"));
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        title.setFont(Tokens.fontTitle());
        title.setForeground(Tokens.foreground());
        JLabel hint = new JLabel(localized(
                "quickopen.empty.hint", "Try a tool name, pinyin initials or a keyword"));
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);
        hint.setFont(Tokens.fontCaption());
        hint.setForeground(Tokens.mutedForeground());
        JButton clear = Buttons.secondary(localized("quickopen.action.clear", "Clear search"));
        clear.setAlignmentX(Component.CENTER_ALIGNMENT);
        clear.addActionListener(event -> {
            searchField.setText("");
            searchField.requestFocusInWindow();
        });

        state.add(Box.createVerticalGlue());
        state.add(icon);
        state.add(Box.createVerticalStrut(Tokens.SPACE_MD));
        state.add(title);
        state.add(Box.createVerticalStrut(Tokens.SPACE_XS));
        state.add(hint);
        state.add(Box.createVerticalStrut(Tokens.SPACE_LG));
        state.add(clear);
        state.add(Box.createVerticalGlue());
        return state;
    }

    private static String localized(String key, String fallback) {
        String value = I18n.get(key);
        return value == null || value.equals(key) ? fallback : value;
    }

    private void onQueryChanged() {
        refreshItems(searchField.getText());
    }

    private void refreshItems(String query) {
        String trimmed = query == null ? "" : query.trim();
        List<QuickOpenService.QuickOpenItem> items = service.search(trimmed, navigationModel);

        listModel.clear();
        for (QuickOpenService.QuickOpenItem item : items) {
            listModel.addElement(item);
        }
        resultsLayout.show(resultsView,
                !trimmed.isEmpty() && items.isEmpty() ? EMPTY_VIEW : RESULTS_VIEW);

        // 更新状态统计
        int toolCount = 0;
        for (QuickOpenService.QuickOpenItem item : items) {
            if (!item.isHeader()) {
                toolCount++;
            }
        }

        if (trimmed.isEmpty()) {
            int favCount = service.getFavorites().size();
            int recCount = service.getRecents().size();
            footerStatsLabel.setText(MessageFormat.format(
                    I18n.get("quickopen.footer.stats"), toolCount, favCount, recCount));
        } else {
            footerStatsLabel.setText(MessageFormat.format(
                    I18n.get("quickopen.footer.matched"), toolCount));
        }

        // 默认选中第一个可用工具项
        selectFirstTool();
    }

    private void selectFirstTool() {
        for (int i = 0; i < listModel.size(); i++) {
            if (!listModel.get(i).isHeader()) {
                list.setSelectedIndex(i);
                list.ensureIndexIsVisible(i);
                return;
            }
        }
        list.clearSelection();
    }

    private void selectToolIndex(int targetIndex) {
        if (targetIndex >= 0 && targetIndex < listModel.size()) {
            if (!listModel.get(targetIndex).isHeader()) {
                list.setSelectedIndex(targetIndex);
                list.ensureIndexIsVisible(targetIndex);
            } else {
                selectFirstTool();
            }
        }
    }

    private void selectToolById(String toolId) {
        for (int i = 0; i < listModel.size(); i++) {
            QuickOpenService.QuickOpenItem item = listModel.get(i);
            if (!item.isHeader() && Objects.equals(toolId, item.getToolId())) {
                list.setSelectedIndex(i);
                list.ensureIndexIsVisible(i);
                return;
            }
        }
        selectFirstTool();
    }

    private void moveSelection(int direction) {
        int current = list.getSelectedIndex();
        int size = listModel.size();
        if (size == 0) {
            return;
        }

        int next = current + direction;
        while (next >= 0 && next < size) {
            if (!listModel.get(next).isHeader()) {
                list.setSelectedIndex(next);
                list.ensureIndexIsVisible(next);
                return;
            }
            next += direction;
        }
    }

    private void toggleCurrentFavorite() {
        QuickOpenService.QuickOpenItem selected = list.getSelectedValue();
        if (selected != null && !selected.isHeader()) {
            String toolId = selected.getToolId();
            service.toggleFavorite(toolId);
            refreshItems(searchField.getText());
            selectToolById(toolId);
        }
    }

    private void activateCurrentSelection() {
        QuickOpenService.QuickOpenItem selected = list.getSelectedValue();
        if (selected != null && !selected.isHeader()) {
            String toolId = selected.getToolId();
            dispose();
            SwingUtilities.invokeLater(() -> openCallback.accept(toolId));
        }
    }

    private void installKeyBindings() {
        Action previous = new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { moveSelection(-1); }
        };
        Action next = new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { moveSelection(1); }
        };
        Action open = new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { activateCurrentSelection(); }
        };
        Action favorite = new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { toggleCurrentFavorite(); }
        };
        Action close = new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { dispose(); }
        };

        KeyStroke up = KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0);
        KeyStroke down = KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0);
        KeyStroke enter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0);
        KeyStroke escape = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
        KeyStroke ctrlD = KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK);
        KeyStroke metaD = KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.META_DOWN_MASK);

        bind(searchField, JComponent.WHEN_FOCUSED, up, "quickopen.previous", previous);
        bind(searchField, JComponent.WHEN_FOCUSED, down, "quickopen.next", next);
        bind(searchField, JComponent.WHEN_FOCUSED, enter, "quickopen.open", open);
        bind(list, JComponent.WHEN_FOCUSED, up, "quickopen.previous", previous);
        bind(list, JComponent.WHEN_FOCUSED, down, "quickopen.next", next);
        bind(list, JComponent.WHEN_FOCUSED, enter, "quickopen.open", open);
        bind(getRootPane(), JComponent.WHEN_IN_FOCUSED_WINDOW,
                enter, "quickopen.open", open);
        bind(getRootPane(), JComponent.WHEN_IN_FOCUSED_WINDOW,
                escape, "quickopen.close", close);
        bind(getRootPane(), JComponent.WHEN_IN_FOCUSED_WINDOW,
                ctrlD, "quickopen.favorite", favorite);
        bind(getRootPane(), JComponent.WHEN_IN_FOCUSED_WINDOW,
                metaD, "quickopen.favorite", favorite);
    }

    private static void bind(
            JComponent component, int condition, KeyStroke stroke, String key, Action action) {
        component.getInputMap(condition).put(stroke, key);
        component.getActionMap().put(key, action);
    }

    private void installWindowListeners() {
        addWindowFocusListener(new WindowAdapter() {
            @Override
            public void windowLostFocus(WindowEvent e) {
                dispose();
            }
        });
    }

    // ---------------------------------------------------------------- 单元格渲染器

    private final class QuickOpenCellRenderer implements ListCellRenderer<QuickOpenService.QuickOpenItem> {

        private final JPanel headerPanel = new JPanel(new BorderLayout());
        private final JLabel headerTitle = new JLabel();

        private final JPanel toolPanel = new JPanel(new BorderLayout(Tokens.SPACE_SM, 0));
        private final JLabel iconLabel = new JLabel();
        private final JLabel titleLabel = new JLabel();
        private final JLabel groupBadgeLabel = new JLabel();
        private final JLabel keywordLabel = new JLabel();
        private final JLabel starLabel = new JLabel();
        private final JPanel centerPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, Tokens.SPACE_SM, 0));

        public QuickOpenCellRenderer() {
            // 分组头部面板
            headerPanel.setOpaque(true);
            headerPanel.setBackground(Tokens.cardHeaderBackground());
            headerPanel.setBorder(BorderFactory.createCompoundBorder(
                    KitBorders.line(0, 0, 1, 0),
                    new EmptyBorder(4, 14, 4, 14)));
            headerTitle.setFont(Tokens.fontCaption().deriveFont(Font.BOLD));
            headerTitle.setForeground(Tokens.mutedForeground());
            headerPanel.add(headerTitle, BorderLayout.WEST);

            // 工具项面板
            toolPanel.setOpaque(true);
            toolPanel.setBorder(new EmptyBorder(8, 14, 8, 14));

            titleLabel.setFont(Tokens.fontBodyStrong());
            groupBadgeLabel.setFont(Tokens.fontCaption());
            groupBadgeLabel.setForeground(Tokens.mutedForeground());

            keywordLabel.setFont(Tokens.fontCaption());
            keywordLabel.setForeground(Tokens.mutedForeground());

            centerPanel.setOpaque(false);
            centerPanel.add(titleLabel);
            centerPanel.add(groupBadgeLabel);
            centerPanel.add(keywordLabel);

            toolPanel.add(iconLabel, BorderLayout.WEST);
            toolPanel.add(centerPanel, BorderLayout.CENTER);
            toolPanel.add(starLabel, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(
                JList<? extends QuickOpenService.QuickOpenItem> list,
                QuickOpenService.QuickOpenItem item,
                int index,
                boolean isSelected,
                boolean cellHasFocus) {
            if (item == null) {
                return new JLabel();
            }

            if (item.isHeader()) {
                headerTitle.setText(item.getTitle());
                return headerPanel;
            }

            titleLabel.setText(item.getTitle());
            groupBadgeLabel.setText("[" + item.getGroupTitle() + "]");

            if (item.getMatchedKeyword() != null && !item.getMatchedKeyword().isEmpty()) {
                keywordLabel.setText(MessageFormat.format(
                        I18n.get("quickopen.match.keyword"), item.getMatchedKeyword()));
                keywordLabel.setVisible(true);
            } else {
                keywordLabel.setText("");
                keywordLabel.setVisible(false);
            }

            iconLabel.setIcon(WorkbenchIcons.category(item.getGroupId()));
            starLabel.setIcon(WorkbenchIcons.star(item.isFavorite()));
            starLabel.setToolTipText(item.isFavorite()
                    ? I18n.get("quickopen.action.unfavorite")
                    : I18n.get("quickopen.action.favorite"));

            Color bg;
            Color fg;
            Color muted;
            if (isSelected) {
                bg = Tokens.accentSoft();
                fg = Tokens.selectionForeground();
                muted = Tokens.blend(fg, bg, 0.28f);
            } else {
                bg = index == hoverIndex ? Tokens.hoverBackground() : Tokens.cardBackground();
                fg = Tokens.foreground();
                muted = Tokens.mutedForeground();
            }
            titleLabel.setForeground(fg);
            iconLabel.setForeground(muted);
            starLabel.setForeground(muted);
            groupBadgeLabel.setForeground(muted);
            keywordLabel.setForeground(muted);
            toolPanel.setBackground(bg);
            return toolPanel;
        }
    }
}
