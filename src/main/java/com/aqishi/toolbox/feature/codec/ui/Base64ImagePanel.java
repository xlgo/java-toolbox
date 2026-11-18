package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.concurrency.DaemonThreads;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;

/**
 * Base64 图片互转工作台：
 * 懒初始化守护线程池、支持拖拽图片文件与 Ctrl+V 粘贴截图、实时尺寸元数据展示及 PNG/JPEG 多格式导出。
 */
public class Base64ImagePanel extends ToolPanel implements ManagedResourceOwner {

    private static final long MAX_IMAGE_BYTES = 32L * 1024 * 1024;
    private static final int DISPLAY_LIMIT = 5000;

    private volatile ExecutorService imageWorker;
    private StatusStrip statusStrip;

    // 图片转 Base64
    private JLabel uploadPreview;
    private JLabel uploadMetaLabel;
    private JTextArea base64Output;
    private JButton selectImgBtn;
    private byte[] loadedImageBytes;
    private String loadedImageFormat = "png";
    private String fullBase64Output = "";

    // Base64 转图片
    private JTextArea base64Input;
    private JLabel downloadPreview;
    private JLabel downloadMetaLabel;
    private byte[] decodedImageBytes;

    public Base64ImagePanel() {
        super(ToolCatalog.BASE64_IMAGE);
    }

    private ExecutorService getWorker() {
        ExecutorService current = imageWorker;
        if (current == null || current.isShutdown()) {
            synchronized (this) {
                current = imageWorker;
                if (current == null || current.isShutdown()) {
                    current = DaemonThreads.single("base64-image");
                    imageWorker = current;
                }
            }
        }
        return current;
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        // ===== 左半部：图片 -> Base64 =====
        uploadPreview = new JLabel(I18n.get("codec.kit.image.dropHint"), SwingConstants.CENTER);
        uploadPreview.setPreferredSize(new Dimension(220, 190));
        uploadMetaLabel = Fields.caption(" ");
        uploadMetaLabel.setHorizontalAlignment(SwingConstants.CENTER);

        base64Output = Fields.output(8, 20);
        base64Output.setLineWrap(false);

        selectImgBtn = Buttons.primary("选择图片...", WorkbenchIcons.folder());
        JButton clearLeftBtn = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());
        JButton copyBase64Btn = Buttons.ghost("复制 Base64", WorkbenchIcons.copy());
        Buttons.bindCopy(copyBase64Btn, () -> fullBase64Output, statusStrip);

        JPanel uploadBody = Layouts.box(0, Tokens.SPACE_XS);
        uploadBody.add(transparentScroll(uploadPreview), BorderLayout.CENTER);
        uploadBody.add(uploadMetaLabel, BorderLayout.SOUTH);

        Card uploadPreviewCard = Card.flush("图片 转 Base64");
        uploadPreviewCard.setContent(uploadBody);
        uploadPreviewCard.addHeaderAction(clearLeftBtn);
        uploadPreviewCard.addHeaderAction(selectImgBtn);

        Card base64OutCard = Card.flush("输出 Base64 String");
        base64OutCard.setContent(Fields.scroll(base64Output));
        base64OutCard.addHeaderAction(copyBase64Btn);

        JPanel leftPanel = Layouts.box(0, Tokens.SPACE_LG);
        leftPanel.add(uploadPreviewCard, BorderLayout.NORTH);
        leftPanel.add(base64OutCard, BorderLayout.CENTER);

        // ===== 右半部：Base64 -> 图片 =====
        downloadPreview = new JLabel("输入 Base64 并点击解析后在此预览", SwingConstants.CENTER);
        downloadPreview.setPreferredSize(new Dimension(220, 190));
        downloadMetaLabel = Fields.caption(" ");
        downloadMetaLabel.setHorizontalAlignment(SwingConstants.CENTER);

        base64Input = Fields.area(8, 20);
        base64Input.setLineWrap(false);

        JButton parseBtn = Buttons.primary("解析并预览", WorkbenchIcons.play());
        JButton savePngBtn = Buttons.secondary(I18n.get("codec.kit.image.exportPng"), WorkbenchIcons.download());
        JButton saveJpgBtn = Buttons.secondary(I18n.get("codec.kit.image.exportJpg"), WorkbenchIcons.download());
        JButton clearRightBtn = Buttons.ghost("清空", WorkbenchIcons.clear());

        JPanel downloadBody = Layouts.box(0, Tokens.SPACE_XS);
        downloadBody.add(transparentScroll(downloadPreview), BorderLayout.CENTER);
        downloadBody.add(downloadMetaLabel, BorderLayout.SOUTH);

        Card downloadPreviewCard = Card.flush("Base64 转 图片");
        downloadPreviewCard.setContent(downloadBody);
        downloadPreviewCard.addHeaderAction(savePngBtn);
        downloadPreviewCard.addHeaderAction(saveJpgBtn);

        Card base64InCard = Card.flush("输入 Base64 String");
        base64InCard.setContent(Fields.scroll(base64Input));
        base64InCard.addHeaderAction(clearRightBtn);
        base64InCard.addHeaderAction(parseBtn);

        JPanel rightPanel = Layouts.box(0, Tokens.SPACE_LG);
        rightPanel.add(downloadPreviewCard, BorderLayout.NORTH);
        rightPanel.add(base64InCard, BorderLayout.CENTER);

        // 挂载拖拽图片与 Ctrl+V 粘贴系统截图支持
        DropZones.installImageDropAndPaste(root, uploadPreviewCard,
                path -> encodeFileAsync(path.toFile()),
                this::encodeBufferedImageAsync);

        root.add(Layouts.splitHorizontal(leftPanel, rightPanel, 0.5), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        selectImgBtn.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileFilter(new FileNameExtensionFilter("Images (*.png, *.jpg, *.jpeg, *.gif, *.bmp)",
                    "png", "jpg", "jpeg", "gif", "bmp"));
            if (chooser.showOpenDialog(root) == JFileChooser.APPROVE_OPTION) {
                encodeFileAsync(chooser.getSelectedFile());
            }
        });

        clearLeftBtn.addActionListener(e -> {
            loadedImageBytes = null;
            fullBase64Output = "";
            uploadPreview.setIcon(null);
            uploadPreview.setText(I18n.get("codec.kit.image.dropHint"));
            uploadMetaLabel.setText(" ");
            base64Output.setText("");
            statusStrip.clear();
        });

        parseBtn.addActionListener(e -> decodeBase64Async(parseBtn));
        savePngBtn.addActionListener(e -> exportDecodedImage("png"));
        saveJpgBtn.addActionListener(e -> exportDecodedImage("jpeg"));

        clearRightBtn.addActionListener(e -> {
            base64Input.setText("");
            downloadPreview.setIcon(null);
            downloadPreview.setText("输入 Base64 并点击解析后在此预览");
            downloadMetaLabel.setText(" ");
            decodedImageBytes = null;
            statusStrip.clear();
        });

        return root;
    }

    private void encodeFileAsync(File file) {
        if (file.length() > MAX_IMAGE_BYTES) {
            statusStrip.error(String.format("图片过大 (%.1f MB)，超过上限", file.length() / 1048576.0));
            return;
        }
        selectImgBtn.setEnabled(false);
        uploadPreview.setIcon(null);
        uploadPreview.setText("正在处理...");
        getWorker().submit(() -> {
            try {
                String name = file.getName().toLowerCase();
                String fmt = (name.endsWith(".jpg") || name.endsWith(".jpeg")) ? "jpeg"
                        : name.endsWith(".gif") ? "gif" : name.endsWith(".bmp") ? "bmp" : "png";
                byte[] raw = Files.readAllBytes(file.toPath());
                finishImageEncode(raw, fmt);
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    uploadPreview.setText("处理失败");
                    statusStrip.error(Errors.describeRoot(ex));
                    selectImgBtn.setEnabled(true);
                });
            }
        });
    }

    private void encodeBufferedImageAsync(BufferedImage image) {
        if (image == null) return;
        selectImgBtn.setEnabled(false);
        uploadPreview.setIcon(null);
        uploadPreview.setText("正在处理...");
        getWorker().submit(() -> {
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                ImageIO.write(image, "png", out);
                finishImageEncode(out.toByteArray(), "png");
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    uploadPreview.setText("处理失败");
                    statusStrip.error(Errors.describeRoot(ex));
                    selectImgBtn.setEnabled(true);
                });
            }
        });
    }

    private void finishImageEncode(byte[] raw, String fmt) {
        PreviewResult preview = scaleImagePreview(raw, 180, 180);
        String full = "data:image/" + fmt + ";base64," + Base64.getEncoder().encodeToString(raw);
        SwingUtilities.invokeLater(() -> {
            loadedImageFormat = fmt;
            loadedImageBytes = raw;
            fullBase64Output = full;
            if (preview != null) {
                uploadPreview.setText("");
                uploadPreview.setIcon(preview.icon);
                uploadMetaLabel.setText(I18n.get("codec.kit.image.meta",
                        String.valueOf(preview.width), String.valueOf(preview.height), fmt.toUpperCase(), formatBytes(raw.length)));
            } else {
                uploadPreview.setText("加载图片失败");
            }
            if (full.length() > DISPLAY_LIMIT) {
                base64Output.setText(full.substring(0, DISPLAY_LIMIT)
                        + "\n\n... (共 " + full.length() + " 字符)");
            } else {
                base64Output.setText(full);
            }
            selectImgBtn.setEnabled(true);
            statusStrip.success(fmt.toUpperCase());
        });
    }

    private void decodeBase64Async(JButton parseBtn) {
        String rawInput = base64Input.getText().trim();
        if (rawInput.isEmpty()) {
            statusStrip.warn("请输入 Base64 字符串");
            return;
        }
        if (rawInput.contains("base64,")) {
            rawInput = rawInput.substring(rawInput.indexOf("base64,") + 7);
        }
        final String data = rawInput.replaceAll("\\s+", "");
        parseBtn.setEnabled(false);
        downloadPreview.setIcon(null);
        downloadPreview.setText("正在解码...");
        getWorker().submit(() -> {
            try {
                byte[] raw = Base64.getDecoder().decode(data);
                PreviewResult preview = scaleImagePreview(raw, 180, 180);
                SwingUtilities.invokeLater(() -> {
                    decodedImageBytes = raw;
                    if (preview != null) {
                        downloadPreview.setText("");
                        downloadPreview.setIcon(preview.icon);
                        downloadMetaLabel.setText(I18n.get("codec.kit.image.meta",
                                String.valueOf(preview.width), String.valueOf(preview.height),
                                preview.format.toUpperCase(), formatBytes(raw.length)));
                        statusStrip.success(preview.format.toUpperCase());
                    } else {
                        downloadPreview.setText("无法解析该图片");
                    }
                    parseBtn.setEnabled(true);
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    downloadPreview.setText("解析失败");
                    statusStrip.error(Errors.describeRoot(ex));
                    parseBtn.setEnabled(true);
                });
            }
        });
    }

    private void exportDecodedImage(String targetFormat) {
        if (decodedImageBytes == null) {
            statusStrip.warn("请先输入并成功解析图片");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        String ext = "jpeg".equalsIgnoreCase(targetFormat) ? "jpg" : "png";
        chooser.setSelectedFile(new File("decoded_image." + ext));
        if (chooser.showSaveDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            try {
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(decodedImageBytes));
                if (img == null) {
                    Files.write(chooser.getSelectedFile().toPath(), decodedImageBytes);
                } else {
                    if ("jpeg".equalsIgnoreCase(targetFormat) && img.getColorModel().hasAlpha()) {
                        BufferedImage opaque = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
                        Graphics2D g2 = opaque.createGraphics();
                        g2.setColor(Color.WHITE);
                        g2.fillRect(0, 0, opaque.getWidth(), opaque.getHeight());
                        g2.drawImage(img, 0, 0, null);
                        g2.dispose();
                        img = opaque;
                    }
                    ImageIO.write(img, targetFormat, chooser.getSelectedFile());
                }
                statusStrip.success(chooser.getSelectedFile().getName());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }

    private static JScrollPane transparentScroll(Component view) {
        JScrollPane scroll = Fields.scroll(view);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        return scroll;
    }

    private PreviewResult scaleImagePreview(byte[] bytes, int maxW, int maxH) {
        ImageInputStream iis = null;
        ImageReader reader = null;
        try {
            iis = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes));
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) return null;

            reader = readers.next();
            String fmt = reader.getFormatName();
            reader.setInput(iis, false, false);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);

            int subsample = 1;
            while (width / subsample > maxW * 2 || height / subsample > maxH * 2) {
                subsample *= 2;
            }
            ImageReadParam param = reader.getDefaultReadParam();
            if (subsample > 1) param.setSourceSubsampling(subsample, subsample, 0, 0);

            BufferedImage img = reader.read(0, param);
            if (img == null) return null;
            int iw = img.getWidth();
            int ih = img.getHeight();
            double ratio = Math.min((double) maxW / iw, (double) maxH / ih);
            ImageIcon icon;
            if (ratio < 1.0) {
                Image scaled = img.getScaledInstance((int) (iw * ratio), (int) (ih * ratio), Image.SCALE_SMOOTH);
                img.flush();
                icon = new ImageIcon(scaled);
            } else {
                icon = new ImageIcon(img);
            }
            return new PreviewResult(icon, width, height, fmt == null ? "png" : fmt);
        } catch (Exception e) {
            return null;
        } finally {
            if (reader != null) reader.dispose();
            if (iis != null) try { iis.close(); } catch (Exception ignored) { Errors.ignored("关闭图片流失败", ignored); }
        }
    }

    private static String formatBytes(int len) {
        return len < 1024 ? len + " B" : String.format("%.1f KB", len / 1024.0);
    }

    @Override
    public void closeResources() {
        loadedImageBytes = null;
        decodedImageBytes = null;
        fullBase64Output = "";
        if (uploadPreview != null) uploadPreview.setIcon(null);
        if (downloadPreview != null) downloadPreview.setIcon(null);
        DaemonThreads.shutdownQuietly(imageWorker);
    }

    private record PreviewResult(ImageIcon icon, int width, int height, String format) {
    }
}
