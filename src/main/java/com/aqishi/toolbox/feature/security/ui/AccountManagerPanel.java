package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.VaultAccessPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;
import com.aqishi.toolbox.vault.PasswordAccount;
import com.aqishi.toolbox.vault.SecureClipboard;
import com.aqishi.toolbox.vault.VaultCrypto;
import com.aqishi.toolbox.vault.VaultException;
import com.aqishi.toolbox.vault.VaultListener;
import com.aqishi.toolbox.vault.VaultService;
import com.aqishi.toolbox.vault.VaultState;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.Dialog;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.net.URI;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.CompletionException;
import java.util.regex.Pattern;

/** Password records UI backed exclusively by the shared encrypted vault. */
public final class AccountManagerPanel extends ToolPanel implements ManagedResourceOwner {
    private static final String MASK = "********";
    private static final String NO_VALUE = "—";
    private static final String PASSWORD_CHARS =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_=+";

    private final VaultService service;
    private final SecureClipboard clipboard;
    private final List<PasswordAccount> accounts = new ArrayList<>();
    private final VaultListener listener = this::onVaultStateChanged;

    private JTable table;
    private DefaultTableModel model;
    private TableRowSorter<DefaultTableModel> sorter;
    private JTextField search;
    private JComboBox<String> category;
    private JButton edit;
    private JButton delete;
    private JButton copyUser;
    private JButton copyPassword;
    private JButton copyUrl;
    private JButton visit;
    private JLabel detailName;
    private JLabel detailUsername;
    private JLabel detailPassword;
    private JLabel detailUrl;
    private StatusStrip statusStrip;
    private boolean updatingCategory;

    public AccountManagerPanel(VaultService service, SecureClipboard clipboard) {
        super(ToolCatalog.ACCOUNT_MANAGER);
        this.service = Objects.requireNonNull(service, "service");
        this.clipboard = Objects.requireNonNull(clipboard, "clipboard");
    }

    @Override
    protected JComponent build() {
        statusStrip = new StatusStrip();
        JPanel root = Layouts.page();
        root.add(Layouts.splitHorizontal(buildListCard(), buildDetailCard(), 0.7), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        service.addListener(listener);
        refreshFromService();
        return new VaultAccessPanel(service, root);
    }

    @Override
    public void closeResources() {
        service.removeListener(listener);
    }

    private JComponent buildListCard() {
        search = Fields.text("", "搜索名称、账号或网址");
        search.getAccessibleContext().setAccessibleName("搜索账号");
        category = Fields.combo(new String[0], 140);

        ActionBar filters = new ActionBar();
        filters.left(Fields.label("搜索："));
        filters.left(search);
        filters.right(Fields.label("分类："));
        filters.right(category);
        JPanel filterRow = Layouts.box();
        filterRow.add(filters, BorderLayout.CENTER);
        filterRow.setBorder(BorderFactory.createCompoundBorder(
                KitBorders.lineSubtle(0, 0, 1, 0),
                KitBorders.padding(Tokens.SPACE_SM, Tokens.CARD_PADDING,
                        Tokens.SPACE_SM, Tokens.CARD_PADDING)));

        model = new DefaultTableModel(
                new Object[]{"名称", "账号", "密码", "网址"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        table = new JTable(model);
        Tables.style(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                updateActions();
                service.touch();
            }
        });
        installTableContextMenu();

        JPanel body = Layouts.box();
        body.add(filterRow, BorderLayout.NORTH);
        body.add(Fields.scroll(table), BorderLayout.CENTER);

        JButton add = Buttons.primary("添加");
        edit = Buttons.secondary("编辑");
        delete = Buttons.danger("删除");
        add.addActionListener(event -> showEditor(null, -1));
        edit.addActionListener(event -> editSelected());
        delete.addActionListener(event -> deleteSelected());

        Card card = Card.flush("账号列表");
        card.setContent(body);
        card.addHeaderAction(delete);
        card.addHeaderAction(edit);
        card.addHeaderAction(add);

        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent event) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent event) { applyFilter(); }
        });
        category.addActionListener(event -> {
            if (!updatingCategory) applyFilter();
        });
        return card;
    }

    private void installTableContextMenu() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem miCopyUser = new JMenuItem(I18n.get("security.account.copyUser"));
        miCopyUser.addActionListener(e -> copySelected(1));
        JMenuItem miCopyPass = new JMenuItem(I18n.get("security.account.copyPass"));
        miCopyPass.addActionListener(e -> copySelected(2));
        JMenuItem miCopyUrl = new JMenuItem(I18n.get("security.account.copyUrl"));
        miCopyUrl.addActionListener(e -> copySelected(3));
        JMenuItem miEdit = new JMenuItem("编辑");
        miEdit.addActionListener(e -> editSelected());
        JMenuItem miDelete = new JMenuItem("删除");
        miDelete.addActionListener(e -> deleteSelected());
        menu.add(miCopyUser);
        menu.add(miCopyPass);
        menu.add(miCopyUrl);
        menu.addSeparator();
        menu.add(miEdit);
        menu.add(miDelete);

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    editSelected();
                }
            }

            @Override
            public void mousePressed(MouseEvent e) { maybePopup(e); }

            @Override
            public void mouseReleased(MouseEvent e) { maybePopup(e); }

            private void maybePopup(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    int row = table.rowAtPoint(e.getPoint());
                    if (row >= 0) {
                        table.setRowSelectionInterval(row, row);
                        menu.show(table, e.getX(), e.getY());
                    }
                }
            }
        });
    }

    private JComponent buildDetailCard() {
        detailName = detailValue();
        detailUsername = detailValue();
        detailPassword = detailValue();
        detailUrl = detailValue();

        FormGrid form = new FormGrid();
        form.row("名称：", detailName);
        form.row("账号：", detailUsername);
        form.row("密码：", detailPassword);
        form.row("网址：", detailUrl);

        copyUser = Buttons.secondary("复制账号", WorkbenchIcons.copy());
        copyPassword = Buttons.secondary("复制密码", WorkbenchIcons.copy());
        copyUrl = Buttons.secondary("复制网址", WorkbenchIcons.copy());
        visit = Buttons.secondary("打开网址");
        copyUser.addActionListener(event -> copySelected(1));
        copyPassword.addActionListener(event -> copySelected(2));
        copyUrl.addActionListener(event -> copySelected(3));
        visit.addActionListener(event -> visitSelected());
        JPanel actions = Layouts.rows(Tokens.SPACE_SM,
                Layouts.columns(Tokens.SPACE_SM, copyUser, copyPassword),
                Layouts.columns(Tokens.SPACE_SM, copyUrl, visit));

        JPanel body = Layouts.box();
        body.add(Layouts.stack(Tokens.SPACE_LG, form, actions), BorderLayout.NORTH);

        Card card = Card.titled("账号详情", "只读预览，密码不显示明文");
        card.setContent(body);
        updateActions();
        return card;
    }

    private static JLabel detailValue() {
        JLabel label = new JLabel(NO_VALUE);
        label.setFont(Tokens.fontBody());
        label.setForeground(Tokens.foreground());
        return label;
    }

    private void onVaultStateChanged(VaultState state) {
        Runnable refresh = this::refreshFromService;
        if (SwingUtilities.isEventDispatchThread()) refresh.run();
        else SwingUtilities.invokeLater(refresh);
    }

    private void refreshFromService() {
        accounts.clear();
        if (service.getState() == VaultState.UNLOCKED) {
            accounts.addAll(service.getPasswordAccounts());
        }
        if (model == null) return;
        model.setRowCount(0);
        for (PasswordAccount account : accounts) {
            model.addRow(new Object[]{account.getName(), account.getUsername(),
                    MASK, account.getUrl()});
        }
        refreshCategories();
        updateActions();
    }

    private void refreshCategories() {
        if (category == null) return;
        Object selected = category.getSelectedItem();
        TreeSet<String> domains = new TreeSet<>();
        for (PasswordAccount account : accounts) {
            String host = extractCategoryKey(account);
            if (!host.isEmpty()) {
                domains.add(host);
            }
        }
        String allLabel = I18n.get("security.account.allCategory");
        DefaultComboBoxModel<String> categories = new DefaultComboBoxModel<>();
        categories.addElement(allLabel);
        for (String domain : domains) {
            categories.addElement(domain);
        }
        updatingCategory = true;
        category.setModel(categories);
        category.setSelectedItem(selected == null ? allLabel : selected);
        if (category.getSelectedIndex() < 0) category.setSelectedIndex(0);
        updatingCategory = false;
        applyFilter();
    }

    private static String extractCategoryKey(PasswordAccount account) {
        String url = account.getUrl() == null ? "" : account.getUrl().trim();
        if (!url.isEmpty()) {
            try {
                URI uri = new URI(url.contains("://") ? url : "https://" + url);
                if (uri.getHost() != null && !uri.getHost().isBlank()) {
                    return uri.getHost().toLowerCase();
                }
            } catch (Exception ignored) {
                // 回落至账号前缀分类
            }
        }
        return account.getName() == null ? "" : account.getName().trim();
    }

    private void applyFilter() {
        if (sorter == null) return;
        List<RowFilter<Object, Object>> filters = new ArrayList<>();
        String query = search == null ? "" : search.getText().trim();
        if (!query.isEmpty()) {
            filters.add(RowFilter.regexFilter("(?i)" + Pattern.quote(query), 0, 1, 3));
        }
        String allLabel = I18n.get("security.account.allCategory");
        Object selected = category == null ? null : category.getSelectedItem();
        if (selected != null && !allLabel.equals(selected)) {
            String token = selected.toString();
            filters.add(RowFilter.regexFilter("(?i)" + Pattern.quote(token), 0, 3));
        }
        sorter.setRowFilter(filters.isEmpty() ? null : RowFilter.andFilter(filters));
        service.touch();
    }

    private void editSelected() {
        int row = selectedModelRow();
        if (row >= 0) {
            showEditor(accounts.get(row), row);
        }
    }

    private void showEditor(PasswordAccount account, int index) {
        service.touch();
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(getView()),
                account == null ? "添加账号" : "编辑账号", Dialog.ModalityType.APPLICATION_MODAL);
        JPanel form = Layouts.box(0, Tokens.SPACE_LG);
        form.setOpaque(true);
        form.setBorder(KitBorders.padding(Tokens.SPACE_LG));
        JTextField name = new JTextField(account == null ? "" : account.getName(), 22);
        JTextField username = new JTextField(account == null ? "" : account.getUsername(), 22);
        JPasswordField password = new JPasswordField(account == null ? "" : account.getPassword(), 20);
        char defaultEcho = password.getEchoChar();
        JToggleButton showPassBtn = new JToggleButton(WorkbenchIcons.eye(false));
        showPassBtn.setToolTipText(I18n.get("security.webhook.showSecret"));
        showPassBtn.addActionListener(e -> password.setEchoChar(showPassBtn.isSelected() ? (char) 0 : defaultEcho));
        JButton genPassBtn = Buttons.snug(I18n.get("security.account.generatePass"), WorkbenchIcons.refresh());
        genPassBtn.addActionListener(e -> {
            password.setText(generateStrongPassword(16));
            showPassBtn.setSelected(true);
            password.setEchoChar((char) 0);
        });
        JPanel passRow = Layouts.wrapRow(Tokens.SPACE_XS, 0, password, showPassBtn, genPassBtn);

        JTextField url = new JTextField(account == null ? "" : account.getUrl(), 22);
        FormGrid fields = new FormGrid();
        fields.row("名称：", name);
        fields.row("账号：", username);
        fields.row("密码：", passRow);
        fields.row("网址：", url);
        form.add(fields, BorderLayout.CENTER);
        JButton save = Buttons.primary("保存");
        ActionBar actions = new ActionBar();
        actions.right(save);
        form.add(actions, BorderLayout.SOUTH);
        dialog.getRootPane().setDefaultButton(save);
        dialog.getRootPane().registerKeyboardAction(
                e -> dialog.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        save.addActionListener(event -> {
            String label = name.getText().trim();
            if (label.isEmpty()) {
                UIUtils.error(name, "名称不能为空");
                return;
            }
            char[] passwordChars = password.getPassword();
            String passwordValue = new String(passwordChars);
            VaultCrypto.wipe(passwordChars);
            PasswordAccount changed = new PasswordAccount(
                    label, username.getText().trim(), passwordValue, url.getText().trim());
            List<PasswordAccount> copy = new ArrayList<>(service.getPasswordAccounts());
            if (index < 0) copy.add(changed); else copy.set(index, changed);
            save.setEnabled(false);
            service.replacePasswordAccounts(copy).whenComplete((ignored, error) ->
                    SwingUtilities.invokeLater(() -> {
                        refreshFromService();
                        if (error == null) dialog.dispose();
                        else {
                            save.setEnabled(true);
                            showSaveError(error);
                        }
                    }));
        });
        dialog.setContentPane(form);
        dialog.pack();
        dialog.setResizable(false);
        dialog.setLocationRelativeTo(getView());
        dialog.setVisible(true);
    }

    private static String generateStrongPassword(int length) {
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(PASSWORD_CHARS.charAt(random.nextInt(PASSWORD_CHARS.length())));
        }
        return sb.toString();
    }

    private void deleteSelected() {
        int row = selectedModelRow();
        if (row < 0) return;
        PasswordAccount account = accounts.get(row);
        if (!UIUtils.confirm(getView(), "确定删除账号 [" + account.getName() + "]？", "确认删除")) return;
        List<PasswordAccount> copy = new ArrayList<>(service.getPasswordAccounts());
        copy.remove(row);
        service.replacePasswordAccounts(copy).whenComplete((ignored, error) ->
                SwingUtilities.invokeLater(() -> {
                    refreshFromService();
                    if (error != null) showSaveError(error);
                }));
    }

    private void copySelected(int column) {
        int row = selectedModelRow();
        if (row < 0) return;
        PasswordAccount account = accounts.get(row);
        String value = column == 1 ? account.getUsername()
                : column == 2 ? account.getPassword() : account.getUrl();
        try {
            clipboard.copySensitive(value);
            service.touch();
            if (statusStrip != null) {
                statusStrip.success(I18n.get("kit.editor.copied"));
            }
        } catch (VaultException error) {
            UIUtils.error(getView(), I18n.get("vault.clipboard.error"));
        }
    }

    private void visitSelected() {
        int row = selectedModelRow();
        if (row < 0) return;
        String url = accounts.get(row).getUrl().trim();
        if (url.isEmpty()) return;
        try {
            URI uri = new URI(url.contains("://") ? url : "https://" + url);
            Desktop.getDesktop().browse(uri);
            service.touch();
        } catch (Exception error) {
            UIUtils.error(getView(), "无法打开网址");
        }
    }

    private int selectedModelRow() {
        if (table == null || table.getSelectedRow() < 0) return -1;
        return table.convertRowIndexToModel(table.getSelectedRow());
    }

    private void updateActions() {
        int row = selectedModelRow();
        boolean selected = row >= 0 && row < accounts.size();
        for (JButton button : Arrays.asList(
                edit, delete, copyUser, copyPassword, copyUrl, visit)) {
            if (button != null) button.setEnabled(selected);
        }
        updateDetail(selected ? accounts.get(row) : null);
    }

    private void updateDetail(PasswordAccount account) {
        if (detailName == null) return;
        detailName.setText(account == null ? NO_VALUE : account.getName());
        detailUsername.setText(account == null ? NO_VALUE : account.getUsername());
        detailPassword.setText(account == null ? NO_VALUE : MASK);
        detailUrl.setText(account == null ? NO_VALUE : account.getUrl());
    }

    private void showSaveError(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null
                ? error.getCause() : error;
        String detail = cause == null ? "" : Errors.describeRoot(cause);
        UIUtils.error(getView(), detail.isBlank() ? I18n.get("vault.error.generic") : detail);
    }
}
