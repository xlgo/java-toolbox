package com.aqishi.toolbox.feature.security.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.security.domain.OtpUtils;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.VaultAccessPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.ConfigManager;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;
import com.aqishi.toolbox.vault.SecureClipboard;
import com.aqishi.toolbox.vault.TotpAccount;
import com.aqishi.toolbox.vault.VaultCrypto;
import com.aqishi.toolbox.vault.VaultException;
import com.aqishi.toolbox.vault.VaultListener;
import com.aqishi.toolbox.vault.VaultService;
import com.aqishi.toolbox.vault.VaultState;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dialog;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** TOTP accounts UI backed exclusively by the shared encrypted vault. */
public final class TotpPanel extends ToolPanel implements ManagedResourceOwner {
    private static final float CODE_FONT_SIZE = 28f;

    private final VaultService service;
    private final SecureClipboard clipboard;
    private final List<TotpAccount> accounts = new ArrayList<>();
    private final List<AccountCard> cards = new ArrayList<>();
    private final VaultListener listener = this::onVaultStateChanged;

    private JPanel rootPanel;
    private JPanel grid;
    private JScrollPane scroll;
    private JTextField searchField;
    private JCheckBox showDirectly;
    private StatusStrip statusStrip;
    private javax.swing.Timer refreshTimer;
    private boolean globalShowDirectly;

    public TotpPanel(VaultService service, SecureClipboard clipboard) {
        super(ToolCatalog.TOTP_AUTHENTICATOR);
        this.service = Objects.requireNonNull(service, "service");
        this.clipboard = Objects.requireNonNull(clipboard, "clipboard");
    }

    @Override
    protected JComponent build() {
        globalShowDirectly = Boolean.parseBoolean(ConfigManager.get("totp.show_directly", "true"));
        statusStrip = new StatusStrip();
        rootPanel = Layouts.page();

        searchField = Fields.text("", I18n.get("security.totp.search"));
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { renderFilteredCards(); }
            @Override public void removeUpdate(DocumentEvent e) { renderFilteredCards(); }
            @Override public void changedUpdate(DocumentEvent e) { renderFilteredCards(); }
        });

        grid = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 12));
        grid.setOpaque(false);
        JPanel gridHolder = Layouts.box();
        gridHolder.add(grid, BorderLayout.NORTH);
        scroll = Fields.scrollTransparent(gridHolder);
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) { adjustColumns(); }
        });

        JPanel searchRow = Layouts.box(Tokens.SPACE_SM, 0);
        searchRow.setBorder(BorderFactory.createCompoundBorder(
                KitBorders.lineSubtle(0, 0, 1, 0),
                KitBorders.padding(Tokens.SPACE_SM, Tokens.CARD_PADDING, Tokens.SPACE_SM, Tokens.CARD_PADDING)));
        searchRow.add(searchField, BorderLayout.CENTER);

        JPanel listBody = Layouts.box();
        listBody.add(searchRow, BorderLayout.NORTH);
        listBody.add(scroll, BorderLayout.CENTER);

        Card list = Card.flush("身份验证账户");
        list.setContent(listBody);
        for (JComponent action : buildToolbarActions()) {
            list.addHeaderAction(action);
        }

        // 支持直接向账号网格区拖放图片文件或 Ctrl+V 粘贴剪贴板截图
        DropZones.installImageDropAndPaste(rootPanel, list, this::importQrFile, this::importQrBufferedImage);

        rootPanel.add(list, BorderLayout.CENTER);
        rootPanel.add(statusStrip, BorderLayout.SOUTH);

        refreshTimer = new javax.swing.Timer(250, event -> tick());
        Timers.bindToShowing(rootPanel, refreshTimer, () -> service.getState() == VaultState.UNLOCKED, this::tick);
        service.addListener(listener);
        refreshFromService();
        return new VaultAccessPanel(service, rootPanel);
    }

    private List<JComponent> buildToolbarActions() {
        JButton add = Buttons.primary("手动添加");
        JButton importLink = Buttons.secondary("导入链接");
        JButton importQr = Buttons.secondary(I18n.get("security.totp.importQr"));
        importQr.setToolTipText(I18n.get("security.totp.importQrTip"));
        add.addActionListener(event -> showEditor(null));
        importLink.addActionListener(event -> importLink());
        importQr.addActionListener(event -> chooseQrImageFile());
        showDirectly = Fields.check("直接显示动态验证码", globalShowDirectly);
        showDirectly.addActionListener(event -> {
            globalShowDirectly = showDirectly.isSelected();
            ConfigManager.set("totp.show_directly", Boolean.toString(globalShowDirectly));
            ConfigManager.save();
            service.touch();
            cards.forEach(card -> card.setDefaultVisibility(globalShowDirectly));
        });
        List<JComponent> actions = new ArrayList<>();
        actions.add(showDirectly);
        actions.add(importQr);
        actions.add(importLink);
        actions.add(add);
        return actions;
    }

    private void onVaultStateChanged(VaultState state) {
        Runnable refresh = this::refreshFromService;
        if (SwingUtilities.isEventDispatchThread()) refresh.run();
        else SwingUtilities.invokeLater(refresh);
    }

    private void refreshFromService() {
        accounts.clear();
        if (service.getState() == VaultState.UNLOCKED) {
            accounts.addAll(service.getTotpAccounts());
            Timers.startIfShowing(rootPanel, refreshTimer);
        } else if (refreshTimer != null && refreshTimer.isRunning()) {
            refreshTimer.stop();
        }
        renderFilteredCards();
    }

    private void renderFilteredCards() {
        if (grid == null) return;
        String filter = searchField == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        grid.removeAll();
        cards.clear();
        List<TotpAccount> matched = new ArrayList<>();
        for (TotpAccount account : accounts) {
            if (filter.isEmpty()
                    || (account.getLabel() != null && account.getLabel().toLowerCase(Locale.ROOT).contains(filter))
                    || (account.getIssuer() != null && account.getIssuer().toLowerCase(Locale.ROOT).contains(filter))) {
                matched.add(account);
            }
        }
        if (matched.isEmpty()) {
            grid.setLayout(new GridBagLayout());
            grid.setBorder(KitBorders.padding(60, 20, 60, 20));
            JLabel empty = Fields.caption("暂无身份验证账户，请使用上方按钮添加或导入。");
            grid.add(empty);
        } else {
            grid.setBorder(KitBorders.padding(Tokens.SPACE_MD));
            for (TotpAccount account : matched) {
                AccountCard card = new AccountCard(account);
                cards.add(card);
                grid.add(card);
            }
            adjustColumns();
        }
        grid.revalidate();
        grid.repaint();
    }

    private void adjustColumns() {
        if (grid == null || cards.isEmpty()) return;
        int width = scroll == null ? 0 : scroll.getViewport().getWidth();
        int columns = Math.max(1, width / 290);
        grid.setLayout(new GridLayout(0, columns, 12, 12));
    }

    private void tick() {
        if (service.getState() != VaultState.UNLOCKED) {
            return;
        }
        for (AccountCard card : cards) {
            card.refreshCode();
        }
    }

    private void chooseQrImageFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Images (*.png, *.jpg, *.jpeg, *.bmp)", "png", "jpg", "jpeg", "bmp"));
        if (chooser.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            importQrFile(chooser.getSelectedFile().toPath());
        }
    }

    private void importQrFile(java.nio.file.Path path) {
        try {
            BufferedImage image = ImageIO.read(path.toFile());
            if (image == null) {
                statusStrip.error(I18n.get("security.totp.qrNotFound"));
                return;
            }
            importQrBufferedImage(image);
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void importQrBufferedImage(BufferedImage image) {
        if (image == null) {
            statusStrip.error(I18n.get("security.totp.qrNotFound"));
            return;
        }
        try {
            int w = image.getWidth();
            int h = image.getHeight();
            int[] pixels = image.getRGB(0, 0, w, h, null, 0, w);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w, h, pixels)));
            Result result = new QRCodeReader().decode(bitmap);
            String text = result == null ? "" : result.getText().trim();
            OtpUtils.OtpConfig parsed = OtpUtils.parseOtpAuthUrl(text);
            TotpAccount account = new TotpAccount(
                    UUID.randomUUID().toString(), parsed.label, parsed.secret,
                    parsed.issuer, parsed.algorithm, parsed.digits, parsed.period, true);
            saveAccount(account);
            if (statusStrip != null) {
                statusStrip.success(I18n.get("security.totp.qrImported", parsed.label));
            }
        } catch (Exception ex) {
            if (statusStrip != null) {
                statusStrip.error(I18n.get("security.totp.qrNotFound"));
            }
        }
    }

    private void showQrDialog(TotpAccount account) {
        try {
            String uri = buildOtpAuthUri(account);
            BitMatrix matrix = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 240, 240);
            BufferedImage img = new BufferedImage(240, 240, BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < 240; x++) {
                for (int y = 0; y < 240; y++) {
                    img.setRGB(x, y, matrix.get(x, y) ? 0x000000 : 0xFFFFFF);
                }
            }
            JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(getView()),
                    I18n.get("security.totp.qrDialogTitle", account.getLabel()),
                    Dialog.ModalityType.MODELESS);
            JPanel body = Layouts.box(0, Tokens.SPACE_SM);
            body.setBorder(KitBorders.padding(Tokens.SPACE_LG));
            JLabel pic = new JLabel(new ImageIcon(img), SwingConstants.CENTER);
            body.add(pic, BorderLayout.CENTER);
            JLabel caption = Fields.caption(account.getIssuer().isBlank()
                    ? account.getLabel() : account.getIssuer() + " · " + account.getLabel());
            caption.setHorizontalAlignment(SwingConstants.CENTER);
            body.add(caption, BorderLayout.SOUTH);
            dialog.getRootPane().registerKeyboardAction(
                    e -> dialog.dispose(),
                    KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                    JComponent.WHEN_IN_FOCUSED_WINDOW);
            dialog.setContentPane(body);
            dialog.pack();
            dialog.setLocationRelativeTo(getView());
            dialog.setVisible(true);
        } catch (Exception ex) {
            if (statusStrip != null) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }

    private static String buildOtpAuthUri(TotpAccount account) {
        String issuer = account.getIssuer() == null ? "" : account.getIssuer().trim();
        String labelPart = issuer.isEmpty() ? account.getLabel() : issuer + ":" + account.getLabel();
        StringBuilder sb = new StringBuilder("otpauth://totp/")
                .append(URLEncoder.encode(labelPart, StandardCharsets.UTF_8).replace("+", "%20"))
                .append("?secret=").append(account.getSecret())
                .append("&algorithm=").append(account.getAlgorithm())
                .append("&digits=").append(account.getDigits())
                .append("&period=").append(periodOf(account));
        if (!issuer.isEmpty()) {
            sb.append("&issuer=").append(URLEncoder.encode(issuer, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return sb.toString();
    }

    private void importLink() {
        String input = UIUtils.input(getView(), "粘贴 otpauth://totp/... 链接：", "导入 TOTP", null);
        if (input == null || input.trim().isEmpty()) return;
        try {
            OtpUtils.OtpConfig parsed = OtpUtils.parseOtpAuthUrl(input.trim());
            TotpAccount account = new TotpAccount(
                    UUID.randomUUID().toString(), parsed.label, parsed.secret,
                    parsed.issuer, parsed.algorithm, parsed.digits, parsed.period, true);
            saveAccount(account);
        } catch (Exception error) {
            UIUtils.error(getView(), "导入链接失败，请检查格式");
        }
    }

    private void showEditor(TotpAccount existing) {
        service.touch();
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(getView()),
                existing == null ? "添加验证器账户" : "编辑验证器账户",
                Dialog.ModalityType.APPLICATION_MODAL);
        JPanel form = Layouts.box(0, Tokens.SPACE_LG);
        form.setOpaque(true);
        form.setBorder(KitBorders.padding(Tokens.SPACE_LG));
        JTextField label = Fields.text(existing == null ? "" : existing.getLabel());
        JTextField issuer = Fields.text(existing == null ? "" : existing.getIssuer());
        JTextField secret = Fields.mono(existing == null ? "" : existing.getSecret());
        JComboBox<String> algorithm = Fields.combo(new String[]{"SHA1", "SHA256", "SHA512"}, 120);
        JComboBox<Integer> digits = Fields.combo(new Integer[]{6, 8}, 90);
        JTextField period = Fields.text(
                Integer.toString(existing == null ? 30 : existing.getPeriod()));
        JCheckBox direct = Fields.check("默认显示验证码",
                existing == null || existing.isShowDirectly());
        if (existing != null) {
            algorithm.setSelectedItem(existing.getAlgorithm());
            digits.setSelectedItem(existing.getDigits());
        }
        FormGrid fields = new FormGrid();
        fields.row("名称：", label);
        fields.row("发行方：", issuer);
        fields.row("Base32 密钥：", secret);
        fields.rowCompact("算法：", algorithm);
        fields.rowCompact("位数：", digits);
        fields.row("周期（秒）：", period);
        fields.fullRow(direct);
        form.add(fields, BorderLayout.CENTER);
        JButton save = Buttons.primary("保存");
        ActionBar actions = new ActionBar();
        actions.right(save);
        form.add(actions, BorderLayout.SOUTH);
        dialog.getRootPane().setDefaultButton(save);
        save.addActionListener(event -> {
            String accountLabel = label.getText().trim();
            String accountSecret = secret.getText().replace(" ", "").replace("-", "").toUpperCase();
            int accountPeriod;
            try {
                accountPeriod = Integer.parseInt(period.getText().trim());
                if (accountPeriod <= 0) throw new NumberFormatException();
                if (accountLabel.isEmpty() || OtpUtils.decodeBase32(accountSecret).length == 0) {
                    throw new IllegalArgumentException();
                }
            } catch (Exception error) {
                UIUtils.error(form, "名称、密钥或周期无效");
                return;
            }
            TotpAccount changed = new TotpAccount(
                    existing == null ? UUID.randomUUID().toString() : existing.getId(),
                    accountLabel, accountSecret, issuer.getText().trim(),
                    Objects.toString(algorithm.getSelectedItem(), "SHA1"),
                    (Integer) digits.getSelectedItem(), accountPeriod, direct.isSelected());
            save.setEnabled(false);
            persistAccount(changed).whenComplete((ignored, error) ->
                    SwingUtilities.invokeLater(() -> {
                        refreshFromService();
                        if (error == null) dialog.dispose();
                        else {
                            save.setEnabled(true);
                            UIUtils.error(form, I18n.get("vault.error.generic"));
                        }
                    }));
        });
        dialog.setContentPane(form);
        dialog.pack();
        dialog.setResizable(false);
        dialog.setLocationRelativeTo(getView());
        dialog.setVisible(true);
    }

    private void saveAccount(TotpAccount account) {
        persistAccount(account).whenComplete((ignored, error) ->
                SwingUtilities.invokeLater(() -> {
                    refreshFromService();
                    if (error != null) UIUtils.error(getView(), I18n.get("vault.error.generic"));
                }));
    }

    private java.util.concurrent.CompletableFuture<Void> persistAccount(TotpAccount account) {
        List<TotpAccount> copy = new ArrayList<>(service.getTotpAccounts());
        boolean replaced = false;
        for (int i = 0; i < copy.size(); i++) {
            if (copy.get(i).getId().equals(account.getId())) {
                copy.set(i, account);
                replaced = true;
                break;
            }
        }
        if (!replaced) copy.add(account);
        service.touch();
        return service.replaceTotpAccounts(copy);
    }

    private void deleteAccount(TotpAccount account) {
        if (!UIUtils.confirm(getView(), "确定删除验证器账户 [" + account.getLabel() + "]？", "确认删除")) return;
        List<TotpAccount> copy = new ArrayList<>(service.getTotpAccounts());
        for (Iterator<TotpAccount> iterator = copy.iterator(); iterator.hasNext(); ) {
            if (iterator.next().getId().equals(account.getId())) iterator.remove();
        }
        service.replaceTotpAccounts(copy).whenComplete((ignored, error) ->
                SwingUtilities.invokeLater(() -> {
                    refreshFromService();
                    if (error != null) UIUtils.error(getView(), I18n.get("vault.error.generic"));
                }));
    }

    private String computeCodeForStep(TotpAccount account, long step) {
        byte[] key = null;
        try {
            key = OtpUtils.decodeBase32(account.getSecret());
            return OtpUtils.generateTOTP(key, step, account.getDigits(),
                    "Hmac" + account.getAlgorithm());
        } catch (Exception error) {
            return account.getDigits() == 8 ? "--------" : "------";
        } finally {
            VaultCrypto.wipe(key);
        }
    }

    private String currentCode(TotpAccount account) {
        long step = System.currentTimeMillis() / 1000L / periodOf(account);
        return computeCodeForStep(account, step);
    }

    private void copyCode(TotpAccount account) {
        try {
            clipboard.copySensitive(currentCode(account));
            service.touch();
            if (statusStrip != null) {
                statusStrip.success(I18n.get("kit.editor.copied"));
            }
        } catch (VaultException error) {
            UIUtils.error(getView(), I18n.get("vault.clipboard.error"));
        }
    }

    private final class AccountCard extends Card {
        private final TotpAccount account;
        private final JLabel code = new JLabel("", SwingConstants.CENTER);
        private final JLabel remaining = new JLabel("", SwingConstants.CENTER);
        private final JProgressBar countdown = new JProgressBar();
        private boolean revealed;
        private long cachedStep = -1L;
        private String cachedCode;

        private AccountCard(TotpAccount account) {
            super(account.getLabel(), null);
            this.account = account;
            this.revealed = globalShowDirectly && account.isShowDirectly();

            if (account.getIssuer() != null && !account.getIssuer().isBlank()) {
                addHeaderStatus(Badges.neutral(account.getIssuer()));
            }
            JButton edit = Buttons.ghost("编辑");
            JButton delete = Buttons.danger("删除");
            edit.addActionListener(event -> showEditor(account));
            delete.addActionListener(event -> deleteAccount(account));
            addHeaderAction(edit);
            addHeaderAction(delete);

            code.setFont(Tokens.fontMono().deriveFont(Font.BOLD, CODE_FONT_SIZE));
            code.setForeground(Tokens.foreground());
            countdown.setMinimum(0);
            countdown.setMaximum(periodOf(account));
            countdown.setBorderPainted(false);
            countdown.setStringPainted(false);
            JPanel body = Layouts.box(0, Tokens.SPACE_SM);
            body.add(code, BorderLayout.CENTER);
            body.add(countdown, BorderLayout.SOUTH);
            setContent(body);

            JButton reveal = Buttons.ghost("显示/隐藏");
            JButton qr = Buttons.ghost(I18n.get("security.totp.showQr"));
            JButton copy = Buttons.secondary("复制", WorkbenchIcons.copy());
            reveal.addActionListener(event -> {
                revealed = !revealed;
                service.touch();
                refreshCode();
            });
            qr.addActionListener(event -> showQrDialog(account));
            copy.addActionListener(event -> copyCode(account));

            remaining.setFont(Tokens.fontCaption());
            remaining.setForeground(Tokens.mutedForeground());
            JPanel leftActions = Layouts.wrapRow(Tokens.SPACE_XS, 0, reveal, qr);
            JPanel footer = Layouts.box(Tokens.SPACE_SM, 0);
            footer.add(leftActions, BorderLayout.WEST);
            footer.add(remaining, BorderLayout.CENTER);
            footer.add(copy, BorderLayout.EAST);
            setFooter(footer);
            refreshCode();
        }

        private void refreshCode() {
            int period = periodOf(account);
            long seconds = System.currentTimeMillis() / 1000L;
            long step = seconds / period;
            long left = period - seconds % period;

            String value;
            if (!revealed) {
                value = account.getDigits() == 8 ? "**** ****" : "*** ***";
            } else {
                if (step != cachedStep || cachedCode == null) {
                    cachedCode = computeCodeForStep(account, step);
                    cachedStep = step;
                }
                value = cachedCode;
                if (value.length() == 6) value = value.substring(0, 3) + " " + value.substring(3);
                if (value.length() == 8) value = value.substring(0, 4) + " " + value.substring(4);
            }
            code.setText(value);
            remaining.setText(left + "s");
            countdown.setValue((int) left);

            boolean urgent = left <= 5;
            Color codeFg = urgent ? Tokens.danger() : Tokens.foreground();
            Color barFg = urgent ? Tokens.danger() : Tokens.accent();
            if (!Objects.equals(code.getForeground(), codeFg)) {
                code.setForeground(codeFg);
                remaining.setForeground(urgent ? Tokens.danger() : Tokens.mutedForeground());
                countdown.setForeground(barFg);
            }
        }

        private void setDefaultVisibility(boolean visible) {
            revealed = visible && account.isShowDirectly();
            refreshCode();
        }
    }

    @Override
    public void closeResources() {
        service.removeListener(listener);
        javax.swing.Timer running = refreshTimer;
        refreshTimer = null;
        if (running != null && running.isRunning()) {
            running.stop();
        }
    }

    private static int periodOf(TotpAccount account) {
        return account.getPeriod() > 0 ? account.getPeriod() : 30;
    }
}
