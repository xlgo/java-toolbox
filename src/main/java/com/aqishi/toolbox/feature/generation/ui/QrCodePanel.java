package com.aqishi.toolbox.feature.generation.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.generation.application.ReplicateQrClient;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.infra.secrets.SecretStore;
import com.aqishi.toolbox.infra.secrets.VaultTokenSetting;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import com.google.zxing.*;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.client.j2se.MatrixToImageConfig;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.prefs.Preferences;

/**
 * 二维码生成与识别面板：支持防抖实时生成、容错与边距定制、SVG/PNG 导出、拖放及屏幕框选扫码。
 *
 * <p>AI 艺术二维码相关的后台线程与保险库监听延迟到首次进入 AI 页签时初始化，避免工具箱闲置占用。</p>
 */
public class QrCodePanel extends ToolPanel implements ManagedResourceOwner {

    private static final long AI_DEADLINE_MILLIS = 5 * 60_000L;
    private static final long AI_POLL_INTERVAL_MILLIS = 3_000L;
    private static final int AI_MAX_CONSECUTIVE_FAILURES = 5;

    private final SecretStore secrets;
    private final Preferences prefs = Preferences.userNodeForPackage(QrCodePanel.class);
    private final VaultTokenSetting apiToken;
    private final SecretStore.Listener tokenVaultListener = status -> SwingUtilities.invokeLater(this::onVaultStatus);

    private ExecutorService aiExecutor;
    private volatile Future<?> aiJob;
    private boolean aiResourcesInitialized;
    private String tokenFilledFromVault;

    private JTextArea inputContentArea;
    private JSpinner sizeSpinner;
    private JComboBox<String> eccCombo;
    private JSpinner marginSpinner;
    private JButton fgColorBtn;
    private JButton bgColorBtn;
    private JLabel previewImageLabel;
    private StatusStrip statusStrip;
    private Timers.Debouncer debouncer;

    private Color fgColor = Color.BLACK;
    private Color bgColor = Color.WHITE;
    private BufferedImage currentQrImage;
    private BitMatrix currentBitMatrix;
    private File logoFile;

    private JTextField promptField;
    private JTextField negativePromptField;
    private JPasswordField apiTokenField;
    private JButton generateAiBtn;
    private JLabel tokenHint;

    private JTextArea decodedResultArea;
    private JLabel decodeImageDisplay;

    public QrCodePanel() {
        this(SecretStore.disabled());
    }

    /** @param secrets 保存 API token 的保险库；{@link SecretStore#disabled()} 时不保存 */
    public QrCodePanel(SecretStore secrets) {
        super(ToolCatalog.QRCODE);
        this.secrets = secrets;
        this.apiToken = new VaultTokenSetting(secrets, prefs, "replicate_api_token", "replicate", "api-token");
    }

    private synchronized void ensureAiResources() {
        if (aiResourcesInitialized) {
            return;
        }
        aiResourcesInitialized = true;
        aiExecutor = DaemonThreads.single("qrcode-ai");
        secrets.addListener(tokenVaultListener);
        onVaultStatus();
    }

    @Override
    protected JComponent build() {
        statusStrip = new StatusStrip();
        debouncer = new Timers.Debouncer(180, this::generateQrCode);

        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.setFont(Tokens.fontBody());
        tabbedPane.setBorder(null);
        tabbedPane.addTab("二维码生成器", buildGeneratorPanel());
        tabbedPane.addTab("图片与剪贴板识别", buildDecoderPanel());

        JPanel root = Layouts.box();
        root.add(tabbedPane, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        generateQrCode();
        return root;
    }

    private JPanel buildGeneratorPanel() {
        JPanel panel = Layouts.page();

        inputContentArea = Fields.area(4, 36);
        inputContentArea.setText("https://github.com/aqishi/java-toolbox");
        inputContentArea.setLineWrap(true);
        inputContentArea.setWrapStyleWord(true);
        inputContentArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { debouncer.trigger(); }
        });

        JTabbedPane leftTabs = new JTabbedPane();
        leftTabs.setFont(Tokens.fontBody());
        leftTabs.addTab("普通二维码", buildNormalConfigPanel());
        leftTabs.addTab("AI 艺术二维码", buildAiConfigPanel());
        leftTabs.addChangeListener(e -> {
            if (leftTabs.getSelectedIndex() == 1) {
                ensureAiResources();
            }
        });

        Card inputCard = Card.titled("文本或文本链接 (URL / Text)");
        inputCard.setContent(CodeEditor.wrap(inputContentArea, false));

        JPanel leftCol = Layouts.box(0, Tokens.SPACE_MD);
        leftCol.add(inputCard, BorderLayout.CENTER);
        leftCol.add(leftTabs, BorderLayout.SOUTH);

        previewImageLabel = new JLabel("", SwingConstants.CENTER);
        previewImageLabel.setHorizontalTextPosition(SwingConstants.CENTER);
        previewImageLabel.setVerticalTextPosition(SwingConstants.BOTTOM);

        JButton copyImgBtn = Buttons.secondary("复制图片到剪贴板", WorkbenchIcons.copy());
        copyImgBtn.addActionListener(e -> copyImageToClipboard());
        JButton savePngBtn = Buttons.primary("保存为图片文件 (PNG)", WorkbenchIcons.download());
        savePngBtn.addActionListener(e -> saveImageToFile());
        JButton saveSvgBtn = Buttons.secondary(I18n.get("gen.kit.qr.exportSvg"), WorkbenchIcons.download());
        saveSvgBtn.addActionListener(e -> saveSvgToFile());

        Card previewCard = Card.flush("二维码预览");
        previewCard.setContent(Fields.scroll(previewImageLabel));
        previewCard.setFooter(Layouts.wrapRow(copyImgBtn, savePngBtn, saveSvgBtn));

        panel.add(Layouts.splitHorizontal(leftCol, previewCard, 0.45, 0.45), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildNormalConfigPanel() {
        sizeSpinner = Fields.spinner(260, 100, 800, 20);
        sizeSpinner.addChangeListener(e -> debouncer.trigger());
        eccCombo = Fields.combo(new String[]{"L (7%)", "M (15%)", "Q (25%)", "H (30%)"}, 120);
        eccCombo.setSelectedIndex(1);
        eccCombo.addActionListener(e -> debouncer.trigger());
        marginSpinner = Fields.spinner(1, 0, 4, 1);
        marginSpinner.addChangeListener(e -> debouncer.trigger());

        fgColorBtn = Buttons.secondary("前景色");
        fgColorBtn.addActionListener(e -> {
            Color chosen = JColorChooser.showDialog(getView(), "选择前景色", fgColor);
            if (chosen != null) {
                fgColor = chosen;
                generateQrCode();
            }
        });
        bgColorBtn = Buttons.secondary("背景色");
        bgColorBtn.addActionListener(e -> {
            Color chosen = JColorChooser.showDialog(getView(), "选择背景色", bgColor);
            if (chosen != null) {
                bgColor = chosen;
                generateQrCode();
            }
        });

        JButton logoBtn = Buttons.secondary("选择图片...");
        logoBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
                logoFile = fc.getSelectedFile();
                logoBtn.setText(logoFile.getName());
                generateQrCode();
            }
        });
        JButton clearLogoBtn = Buttons.ghost(I18n.get("devtools.clear"));
        clearLogoBtn.addActionListener(e -> {
            logoFile = null;
            logoBtn.setText("选择图片...");
            generateQrCode();
        });

        FormGrid form = new FormGrid();
        form.row("图片尺寸 (px):", Layouts.wrapRow(sizeSpinner));
        form.row(I18n.get("gen.kit.qr.ecc"), Layouts.wrapRow(eccCombo, Fields.label(I18n.get("gen.kit.qr.margin")), marginSpinner));
        form.row("颜色配置:", Layouts.wrapRow(fgColorBtn, bgColorBtn));
        form.row("中心Logo (可选):", Layouts.wrapRow(logoBtn, clearLogoBtn));
        return form;
    }

    private JPanel buildAiConfigPanel() {
        promptField = Fields.text("A sprawling isometric futuristic city, highly detailed, vibrant colors");
        negativePromptField = Fields.text("ugly, disfigured, low quality, blurry, nsfw");
        String initialToken = apiToken.current();
        apiTokenField = new JPasswordField(initialToken);
        tokenFilledFromVault = apiToken.persistent() && !initialToken.isEmpty() ? initialToken : null;

        tokenHint = Fields.caption("");
        refreshTokenHint();

        generateAiBtn = Buttons.primary("生成 AI 艺术二维码");
        generateAiBtn.addActionListener(e -> generateAiQrCode());

        FormGrid form = new FormGrid();
        form.row("Prompt:", promptField);
        form.row("Negative Prompt:", negativePromptField);
        form.row("Replicate API Token:", apiTokenField);
        form.fullRow(tokenHint);

        JPanel panel = Layouts.box(0, Tokens.SPACE_SM);
        panel.setBorder(KitBorders.padding(Tokens.SPACE_SM));
        panel.add(form, BorderLayout.CENTER);
        panel.add(Layouts.wrapRow(generateAiBtn), BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildDecoderPanel() {
        JPanel panel = Layouts.page();

        JButton loadFileBtn = Buttons.primary("打开图片文件...", WorkbenchIcons.folder());
        JButton pasteClipBtn = Buttons.secondary(I18n.get("gen.kit.qr.pasteScan"), WorkbenchIcons.paste());
        JButton screenScanBtn = Buttons.secondary(I18n.get("gen.kit.qr.screenScan"), WorkbenchIcons.camera());

        decodeImageDisplay = new JLabel(I18n.get("gen.kit.qr.dropHint"), SwingConstants.CENTER);
        decodeImageDisplay.setFont(Tokens.fontBody());
        decodeImageDisplay.setForeground(Tokens.mutedForeground());
        DropZones.installSingleFileDrop(decodeImageDisplay, this::decodeFile);

        decodedResultArea = Fields.output(6, 40);
        JButton copyDecodedBtn = Buttons.secondary(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyDecodedBtn, decodedResultArea::getText, statusStrip);

        Card dropCard = Card.flush(I18n.get("gen.kit.qr.dropHint"));
        dropCard.addHeaderAction(loadFileBtn);
        dropCard.addHeaderAction(pasteClipBtn);
        dropCard.addHeaderAction(screenScanBtn);
        dropCard.setContent(Fields.scroll(decodeImageDisplay));

        Card resCard = Card.flush("解码结果");
        resCard.addHeaderAction(copyDecodedBtn);
        resCard.setContent(CodeEditor.wrap(decodedResultArea, true));

        loadFileBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
                decodeFile(fc.getSelectedFile().toPath());
            }
        });
        pasteClipBtn.addActionListener(e -> decodeClipboard());
        screenScanBtn.addActionListener(e -> startScreenRegionScan());

        panel.add(Layouts.splitVertical(dropCard, resCard, 0.58, 0.58), BorderLayout.CENTER);
        return panel;
    }

    private void decodeFile(Path path) {
        try {
            BufferedImage img = ImageIO.read(path.toFile());
            if (img != null) {
                decodeImage(img);
            } else {
                statusStrip.warn(I18n.get("wechat.send.invalid"));
            }
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void decodeClipboard() {
        try {
            Transferable tr = Toolkit.getDefaultToolkit().getSystemClipboard().getContents(null);
            if (tr != null && tr.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                Image img = (Image) tr.getTransferData(DataFlavor.imageFlavor);
                BufferedImage bImg = new BufferedImage(img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB);
                Graphics2D bGr = bImg.createGraphics();
                bGr.drawImage(img, 0, 0, null);
                bGr.dispose();
                decodeImage(bImg);
            } else if (tr != null && tr.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                String str = (String) tr.getTransferData(DataFlavor.stringFlavor);
                decodedResultArea.setText(str);
                statusStrip.info(I18n.get("tool.idtoolkit.gen.status.done", "1"));
            } else {
                statusStrip.warn(I18n.get("wechat.send.invalid"));
            }
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    /** 抓取全屏快照并开启无边框拖拽选区窗口进行屏幕二维码识别，Esc 取消 */
    private void startScreenRegionScan() {
        try {
            java.awt.Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            Rectangle fullRect = new Rectangle(screen);
            BufferedImage screenshot = new Robot().createScreenCapture(fullRect);

            JWindow overlay = new JWindow(SwingUtilities.getWindowAncestor(getView()));
            overlay.setBounds(fullRect);
            overlay.setAlwaysOnTop(true);

            final Point[] startPt = new Point[1];
            final Point[] endPt = new Point[1];

            JComponent canvas = new JComponent() {
                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.drawImage(screenshot, 0, 0, null);
                    g2.setColor(new Color(0, 0, 0, 95));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    if (startPt[0] != null && endPt[0] != null) {
                        Rectangle sel = normalizeRect(startPt[0], endPt[0]);
                        if (sel.width > 2 && sel.height > 2) {
                            g2.drawImage(screenshot, sel.x, sel.y, sel.x + sel.width, sel.y + sel.height,
                                    sel.x, sel.y, sel.x + sel.width, sel.y + sel.height, null);
                            g2.setColor(Tokens.accent());
                            g2.setStroke(new BasicStroke(2f));
                            g2.drawRect(sel.x, sel.y, sel.width, sel.height);
                        }
                    }
                    g2.dispose();
                }
            };
            canvas.setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
            canvas.setFocusable(true);
            MouseAdapter selector = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isRightMouseButton(e)) {
                        overlay.dispose();
                        return;
                    }
                    startPt[0] = e.getPoint();
                    endPt[0] = e.getPoint();
                    canvas.repaint();
                }
                @Override public void mouseDragged(MouseEvent e) {
                    endPt[0] = e.getPoint();
                    canvas.repaint();
                }
                @Override public void mouseReleased(MouseEvent e) {
                    if (startPt[0] == null || endPt[0] == null) {
                        overlay.dispose();
                        return;
                    }
                    Rectangle sel = normalizeRect(startPt[0], endPt[0]);
                    overlay.dispose();
                    if (sel.width >= 12 && sel.height >= 12) {
                        BufferedImage region = screenshot.getSubimage(sel.x, sel.y, sel.width, sel.height);
                        decodeImage(region);
                    }
                }
            };
            canvas.addMouseListener(selector);
            canvas.addMouseMotionListener(selector);
            canvas.addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE) overlay.dispose();
                }
            });

            overlay.setContentPane(canvas);
            overlay.setVisible(true);
            canvas.requestFocusInWindow();
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private static Rectangle normalizeRect(Point a, Point b) {
        int x = Math.min(a.x, b.x);
        int y = Math.min(a.y, b.y);
        return new Rectangle(x, y, Math.abs(b.x - a.x), Math.abs(b.y - a.y));
    }

    private void onVaultStatus() {
        if (apiTokenField == null) return;
        if (apiToken.persistent()) {
            apiToken.migrate().whenComplete((moved, error) -> {
                if (error != null) Errors.ignored("Replicate token migration failed", error);
                SwingUtilities.invokeLater(this::refreshTokenHint);
            });
            if (apiTokenField.getPassword().length == 0) {
                String stored = apiToken.current();
                apiTokenField.setText(stored);
                tokenFilledFromVault = stored.isEmpty() ? null : stored;
            }
        } else if (tokenFilledFromVault != null
                && tokenFilledFromVault.equals(new String(apiTokenField.getPassword()))) {
            apiTokenField.setText("");
            tokenFilledFromVault = null;
        }
        refreshTokenHint();
    }

    private void refreshTokenHint() {
        if (tokenHint == null) return;
        SecretStore.Status status = apiToken.store().status();
        String key = status == SecretStore.Status.UNLOCKED ? "tool.qrcode.token.inVault"
                : apiToken.hasLegacyPlaintext() ? "tool.qrcode.token.legacy"
                : status == SecretStore.Status.LOCKED ? "tool.qrcode.token.sessionOnly"
                : "tool.qrcode.token.noVault";
        tokenHint.setText(I18n.get(key));
    }

    private ErrorCorrectionLevel selectedEcc() {
        if (logoFile != null && logoFile.exists()) {
            return ErrorCorrectionLevel.H;
        }
        return switch (eccCombo.getSelectedIndex()) {
            case 0 -> ErrorCorrectionLevel.L;
            case 2 -> ErrorCorrectionLevel.Q;
            case 3 -> ErrorCorrectionLevel.H;
            default -> ErrorCorrectionLevel.M;
        };
    }

    private void generateQrCode() {
        String text = inputContentArea.getText();
        if (text == null || text.trim().isEmpty()) text = "Java Toolbox";

        int size = ((Number) sizeSpinner.getValue()).intValue();
        int margin = ((Number) marginSpinner.getValue()).intValue();
        try {
            QRCodeWriter qrCodeWriter = new QRCodeWriter();
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.MARGIN, margin);
            hints.put(EncodeHintType.ERROR_CORRECTION, selectedEcc());

            currentBitMatrix = qrCodeWriter.encode(text, BarcodeFormat.QR_CODE, size, size, hints);
            MatrixToImageConfig config = new MatrixToImageConfig(fgColor.getRGB(), bgColor.getRGB());
            currentQrImage = MatrixToImageWriter.toBufferedImage(currentBitMatrix, config);

            if (logoFile != null && logoFile.exists()) {
                try {
                    BufferedImage logo = ImageIO.read(logoFile);
                    if (logo != null) {
                        Graphics2D g2 = currentQrImage.createGraphics();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        int logoWidth = size / 5;
                        int logoHeight = (int) ((double) logo.getHeight() / logo.getWidth() * logoWidth);
                        int x = (size - logoWidth) / 2;
                        int y = (size - logoHeight) / 2;
                        g2.setColor(bgColor);
                        g2.fillRoundRect(x - 4, y - 4, logoWidth + 8, logoHeight + 8, 12, 12);
                        g2.drawImage(logo, x, y, logoWidth, logoHeight, null);
                        g2.dispose();
                    }
                } catch (Exception ignored) {
                    Errors.ignored("QR logo load failed", ignored);
                }
            }
            previewImageLabel.setIcon(new ImageIcon(currentQrImage));
            previewImageLabel.setText(size + " x " + size + " px");
            statusStrip.clear();
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void decodeImage(BufferedImage img) {
        if (img == null) return;
        try {
            decodeImageDisplay.setIcon(new ImageIcon(img.getScaledInstance(200, 200, Image.SCALE_SMOOTH)));
            decodeImageDisplay.setText("");

            LuminanceSource source = new BufferedImageLuminanceSource(img);
            Map<DecodeHintType, Object> hints = new HashMap<>();
            hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);

            Result result;
            try {
                result = new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(source)), hints);
            } catch (NotFoundException e1) {
                try {
                    result = new MultiFormatReader().decode(
                            new BinaryBitmap(new com.google.zxing.common.GlobalHistogramBinarizer(source)), hints);
                } catch (NotFoundException e2) {
                    result = new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(source.invert())), hints);
                }
            }
            decodedResultArea.setText(result.getText());
            statusStrip.success(result.getBarcodeFormat().name());
        } catch (NotFoundException e) {
            decodedResultArea.setText("");
            statusStrip.warn("未能识别出二维码或条形码");
        } catch (Exception ex) {
            statusStrip.error(Errors.describeRoot(ex));
        }
    }

    private void generateAiQrCode() {
        ensureAiResources();
        String token = new String(apiTokenField.getPassword());
        if (token.trim().isEmpty()) {
            statusStrip.warn("请提供 Replicate API Token");
            return;
        }
        apiToken.remember(token).whenComplete((ignored, error) -> {
            if (error != null) Errors.ignored("Unable to save Replicate token", error);
            SwingUtilities.invokeLater(this::refreshTokenHint);
        });

        String text = inputContentArea.getText().trim();
        if (text.isEmpty()) {
            statusStrip.warn(I18n.get("wechat.send.invalid"));
            return;
        }

        String prompt = promptField.getText().trim();
        String negativePrompt = negativePromptField.getText().trim();
        generateAiBtn.setEnabled(false);
        previewImageLabel.setIcon(null);
        previewImageLabel.setText("...");
        statusStrip.info(I18n.get("docker.working"));

        cancelAiJob();
        aiJob = aiExecutor.submit(() -> runAiJob(token, text, prompt, negativePrompt));
    }

    private void runAiJob(String token, String text, String prompt, String negativePrompt) {
        ReplicateQrClient client = new ReplicateQrClient(token);
        try {
            java.net.URI statusUrl = client.submit(text, prompt, negativePrompt);
            long deadline = System.currentTimeMillis() + AI_DEADLINE_MILLIS;
            int failures = 0;
            while (true) {
                Thread.sleep(AI_POLL_INTERVAL_MILLIS);
                if (System.currentTimeMillis() > deadline) {
                    finishAi(null, "Replicate timeout");
                    return;
                }
                ReplicateQrClient.Status status;
                try {
                    status = client.poll(statusUrl);
                    failures = 0;
                } catch (ReplicateQrClient.ReplicateException error) {
                    if (!error.isRetryable() || ++failures >= AI_MAX_CONSECUTIVE_FAILURES) throw error;
                    continue;
                }
                if (status.state() == ReplicateQrClient.State.SUCCEEDED) {
                    BufferedImage image = ImageIO.read(new java.io.ByteArrayInputStream(client.download(status.imageUrl())));
                    finishAi(image, image == null ? "Invalid image" : null);
                    return;
                }
                if (status.state() == ReplicateQrClient.State.FAILED) {
                    finishAi(null, String.valueOf(status.error()));
                    return;
                }
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (Exception error) {
            finishAi(null, Errors.describeRoot(error));
        }
    }

    private void finishAi(BufferedImage image, String error) {
        SwingUtilities.invokeLater(() -> {
            generateAiBtn.setEnabled(true);
            if (image != null) {
                currentQrImage = image;
                previewImageLabel.setIcon(new ImageIcon(image.getScaledInstance(350, 350, Image.SCALE_SMOOTH)));
                previewImageLabel.setText("");
                statusStrip.success(I18n.get("docker.success"));
            } else {
                previewImageLabel.setText("");
                statusStrip.error(error);
            }
        });
    }

    private void copyImageToClipboard() {
        if (currentQrImage == null) return;
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new TransferableImage(currentQrImage), null);
        statusStrip.success(I18n.get("portscan.copied"));
    }

    private void saveImageToFile() {
        if (currentQrImage == null) return;
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("qrcode.png"));
        if (fc.showSaveDialog(getView()) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
            try {
                ImageIO.write(currentQrImage, "PNG", fc.getSelectedFile());
                statusStrip.success(fc.getSelectedFile().getName());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }

    private void saveSvgToFile() {
        if (currentBitMatrix == null) return;
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("qrcode.svg"));
        if (fc.showSaveDialog(getView()) == JFileChooser.APPROVE_OPTION && fc.getSelectedFile() != null) {
            try {
                int w = currentBitMatrix.getWidth();
                int h = currentBitMatrix.getHeight();
                String bgHex = String.format("#%06X", bgColor.getRGB() & 0xFFFFFF);
                String fgHex = String.format("#%06X", fgColor.getRGB() & 0xFFFFFF);
                StringBuilder svg = new StringBuilder();
                svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
                        .append(w).append(' ').append(h).append("\" shape-rendering=\"crispEdges\">\n");
                svg.append("  <rect width=\"100%\" height=\"100%\" fill=\"").append(bgHex).append("\"/>\n");
                svg.append("  <path fill=\"").append(fgHex).append("\" d=\"");
                for (int y = 0; y < h; y++) {
                    int x = 0;
                    while (x < w) {
                        if (!currentBitMatrix.get(x, y)) {
                            x++;
                            continue;
                        }
                        int run = 1;
                        while (x + run < w && currentBitMatrix.get(x + run, y)) run++;
                        svg.append('M').append(x).append(',').append(y).append('h').append(run).append("v1h-").append(run).append('z');
                        x += run;
                    }
                }
                svg.append("\"/>\n</svg>\n");
                Files.writeString(fc.getSelectedFile().toPath(), svg.toString(), StandardCharsets.UTF_8);
                statusStrip.success(fc.getSelectedFile().getName());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }

    private void cancelAiJob() {
        Future<?> running = aiJob;
        aiJob = null;
        if (running != null) running.cancel(true);
    }

    @Override
    public void closeResources() {
        if (debouncer != null) debouncer.cancel();
        if (aiResourcesInitialized) {
            secrets.removeListener(tokenVaultListener);
            cancelAiJob();
            if (aiExecutor != null) DaemonThreads.shutdownQuietly(aiExecutor);
        }
    }

    private static final class TransferableImage implements Transferable {
        private final Image image;
        TransferableImage(Image image) { this.image = image; }
        @Override public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{DataFlavor.imageFlavor}; }
        @Override public boolean isDataFlavorSupported(DataFlavor flavor) { return DataFlavor.imageFlavor.equals(flavor); }
        @Override public Object getTransferData(DataFlavor flavor) {
            return DataFlavor.imageFlavor.equals(flavor) ? image : null;
        }
    }
}
