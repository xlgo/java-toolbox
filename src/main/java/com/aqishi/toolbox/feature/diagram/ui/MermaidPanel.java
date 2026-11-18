package com.aqishi.toolbox.feature.diagram.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Mermaid 绘图面板：支持可配置渲染端点、代码高亮编辑、Ctrl+Enter 渲染、画布缩放/平移与 PNG/SVG 导出。
 */
public class MermaidPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String DEFAULT_ENDPOINT = "https://mermaid.ink";

    private JTextArea codeArea;
    private JTextField endpointField;
    private ImagePreviewPanel previewPanel;
    private JComboBox<String> templateCombo;
    private JButton renderBtn;
    private JButton exportBtn;
    private JButton exportSvgBtn;
    private JButton copyImgBtn;
    private JProgressBar progressBar;
    private StatusStrip statusStrip;
    private SwingWorker<?, ?> activeWorker;

    private static final Map<String, String> TEMPLATES = new LinkedHashMap<>();
    static {
        TEMPLATES.put("流程图 (Flowchart)",
                "graph TD\n" +
                "    A[开始] --> B{是否继续?}\n" +
                "    B -- 是 --> C[运行程序]\n" +
                "    B -- 否 --> D[退出结束]\n" +
                "    C --> A");
        TEMPLATES.put("时序图 (Sequence)",
                "sequenceDiagram\n" +
                "    actor 客户端\n" +
                "    actor 服务端\n" +
                "    客户端->>服务端: 发送 HTTP 请求 (GET)\n" +
                "    服务端-->>客户端: 返回 JSON 数据 (200 OK)");
        TEMPLATES.put("类图 (Class)",
                "classDiagram\n" +
                "    class Animal {\n" +
                "        +int age\n" +
                "        +isMammal()\n" +
                "    }\n" +
                "    class Duck {\n" +
                "        +String beakColor\n" +
                "        +swim()\n" +
                "    }\n" +
                "    Animal <|-- Duck");
        TEMPLATES.put("状态图 (State)",
                "stateDiagram-v2\n" +
                "    [*] --> 空闲\n" +
                "    空闲 --> 运行中 : 启动\n" +
                "    运行中 --> 空闲 : 停止\n" +
                "    运行中 --> 错误 : 异常发生\n" +
                "    错误 --> [*]");
        TEMPLATES.put("甘特图 (Gantt)",
                "gantt\n" +
                "    title 项目进度开发规划\n" +
                "    dateFormat  YYYY-MM-DD\n" +
                "    section 需求与设计\n" +
                "    需求分析          :a1, 2026-07-10, 5d\n" +
                "    架构设计          :after a1, 3d\n" +
                "    section 编码与测试\n" +
                "    核心编码实现       :2026-07-18, 10d\n" +
                "    系统集成测试       : 5d");
        TEMPLATES.put("饼图 (Pie)",
                "pie title 2026年技术框架使用分布\n" +
                "    \"Spring Boot\" : 45\n" +
                "    \"Vue 3 / React\" : 30\n" +
                "    \"Python AI\" : 15\n" +
                "    \"Go / Rust\" : 10");
    }

    public MermaidPanel() {
        super(ToolCatalog.MERMAID);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        endpointField = Fields.mono(DEFAULT_ENDPOINT);
        JLabel privacyNote = Fields.caption(I18n.get("diagram.kit.mermaid.privacyNote"));
        Card endpointCard = Card.titled(I18n.get("diagram.kit.mermaid.endpoint"));
        endpointCard.setContent(Layouts.stack(Tokens.SPACE_XS, endpointField, privacyNote));

        codeArea = Fields.area(12, 40);
        codeArea.setText(TEMPLATES.get("流程图 (Flowchart)"));

        templateCombo = Fields.combo(TEMPLATES.keySet().toArray(new String[0]));
        JPanel templateRow = Layouts.box(Tokens.SPACE_SM, 0);
        templateRow.add(Fields.label("图表模板:"), BorderLayout.WEST);
        templateRow.add(templateCombo, BorderLayout.CENTER);

        progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setVisible(false);

        renderBtn = Buttons.primary("渲染图表", WorkbenchIcons.play());
        exportBtn = Buttons.secondary("导出图片", WorkbenchIcons.download());
        exportSvgBtn = Buttons.secondary(I18n.get("diagram.kit.mermaid.exportSvg"), WorkbenchIcons.download());
        copyImgBtn = Buttons.ghost(I18n.get("diagram.kit.mermaid.copyImg"), WorkbenchIcons.copy());
        exportBtn.setEnabled(false);
        copyImgBtn.setEnabled(false);

        JPanel editorFooter = Layouts.stack(Tokens.SPACE_SM,
                templateRow,
                Layouts.wrapRow(renderBtn, exportBtn, exportSvgBtn),
                progressBar);
        editorFooter.setBorder(BorderFactory.createEmptyBorder(
                Tokens.SPACE_MD, Tokens.CARD_PADDING, Tokens.CARD_PADDING, Tokens.CARD_PADDING));

        Card editorCard = Card.flush("Mermaid 源码编辑");
        JPanel editorBody = Layouts.box();
        editorBody.add(CodeEditor.wrap(codeArea, true), BorderLayout.CENTER);
        editorBody.add(editorFooter, BorderLayout.SOUTH);
        editorCard.setContent(editorBody);

        previewPanel = new ImagePreviewPanel();
        JScrollPane previewScroll = Fields.scroll(previewPanel);
        JButton fitBtn = Buttons.ghost(I18n.get("diagram.kit.fitView"));
        Card previewCard = Card.flush("图表渲染预览");
        previewCard.addHeaderAction(fitBtn);
        previewCard.addHeaderAction(copyImgBtn);
        previewCard.setContent(previewScroll);

        JViewport viewport = previewScroll.getViewport();
        MouseAdapter dragScrollAdapter = new MouseAdapter() {
            private Point originOnScreen;
            private Point viewPositionAtStart;

            @Override
            public void mousePressed(MouseEvent e) {
                if (previewPanel.getImage() != null && SwingUtilities.isLeftMouseButton(e)) {
                    originOnScreen = e.getLocationOnScreen();
                    viewPositionAtStart = viewport.getViewPosition();
                    previewPanel.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                previewPanel.setCursor(Cursor.getPredefinedCursor(
                        previewPanel.getImage() != null ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (originOnScreen != null && viewPositionAtStart != null && previewPanel.getImage() != null) {
                    Point cur = e.getLocationOnScreen();
                    int nx = Math.max(0, Math.min(previewPanel.getWidth() - viewport.getWidth(),
                            viewPositionAtStart.x - (cur.x - originOnScreen.x)));
                    int ny = Math.max(0, Math.min(previewPanel.getHeight() - viewport.getHeight(),
                            viewPositionAtStart.y - (cur.y - originOnScreen.y)));
                    viewport.setViewPosition(new Point(nx, ny));
                }
            }
        };
        previewPanel.addMouseListener(dragScrollAdapter);
        previewPanel.addMouseMotionListener(dragScrollAdapter);
        previewPanel.addMouseWheelListener(e -> {
            if (e.isControlDown() && previewPanel.getImage() != null) {
                double factor = e.getWheelRotation() < 0 ? 1.15 : 0.87;
                previewPanel.setZoom(previewPanel.zoom * factor);
                e.consume();
            }
        });

        fitBtn.addActionListener(e -> {
            if (previewPanel.getImage() != null) {
                previewPanel.fitToViewport(viewport.getExtentSize());
            }
        });

        JSplitPane splitPane = Layouts.splitHorizontal(editorCard, previewCard, 0.0);
        splitPane.setDividerLocation(360);

        root.add(endpointCard, BorderLayout.NORTH);
        root.add(splitPane, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        codeArea.getInputMap(JComponent.WHEN_FOCUSED)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), "renderMermaid");
        codeArea.getActionMap().put("renderMermaid", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { triggerRender(); }
        });

        templateCombo.addActionListener(e -> {
            String key = (String) templateCombo.getSelectedItem();
            if (key == null || !TEMPLATES.containsKey(key)) return;
            String template = TEMPLATES.get(key);
            String current = codeArea.getText();
            if (!current.trim().isEmpty() && !current.equals(template) && !TEMPLATES.containsValue(current)
                    && !UIUtils.confirm(getView(), I18n.get("tool.mermaid.replaceConfirm"), I18n.get("tool.mermaid.replaceConfirm.title"))) {
                return;
            }
            codeArea.setText(template);
        });

        renderBtn.addActionListener(e -> triggerRender());
        exportBtn.addActionListener(e -> triggerExportPng());
        exportSvgBtn.addActionListener(e -> triggerExportSvg());
        copyImgBtn.addActionListener(e -> copyPreviewImage());

        return root;
    }

    private String normalizedEndpoint() {
        String base = endpointField.getText().trim();
        if (base.isEmpty()) base = DEFAULT_ENDPOINT;
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private void cancelActiveWorker() {
        if (activeWorker != null && !activeWorker.isDone()) {
            activeWorker.cancel(true);
        }
    }

    private void triggerRender() {
        String code = codeArea.getText().trim();
        if (code.isEmpty()) {
            statusStrip.warn("请输入有效的 Mermaid 代码！");
            return;
        }
        cancelActiveWorker();
        renderBtn.setEnabled(false);
        exportBtn.setEnabled(false);
        copyImgBtn.setEnabled(false);
        progressBar.setVisible(true);
        statusStrip.info("...");

        final String endpoint = normalizedEndpoint();
        SwingWorker<BufferedImage, Void> worker = new SwingWorker<>() {
            private String errorMsg;

            @Override
            protected BufferedImage doInBackground() throws Exception {
                String base64Code = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(code.getBytes(StandardCharsets.UTF_8));
                URL url = new URL(endpoint + "/img/" + base64Code + "?bgColor=white");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                try {
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(12000);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                    int responseCode = conn.getResponseCode();
                    if (responseCode == HttpURLConnection.HTTP_OK) {
                        try (InputStream is = conn.getInputStream()) {
                            byte[] bytes = is.readAllBytes();
                            return ImageIO.read(new ByteArrayInputStream(bytes));
                        }
                    }
                    errorMsg = "HTTP " + responseCode;
                    return null;
                } finally {
                    conn.disconnect();
                }
            }

            @Override
            protected void done() {
                if (activeWorker != this) return;
                renderBtn.setEnabled(true);
                progressBar.setVisible(false);
                if (isCancelled()) return;
                try {
                    BufferedImage img = get();
                    if (img != null) {
                        previewPanel.setImage(img);
                        previewPanel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                        exportBtn.setEnabled(true);
                        copyImgBtn.setEnabled(true);
                        statusStrip.success(img.getWidth() + "x" + img.getHeight());
                    } else {
                        previewPanel.setImage(null);
                        statusStrip.error(errorMsg != null ? errorMsg : "网络请求出现异常，无法渲染图表。");
                    }
                } catch (Exception ex) {
                    Errors.ignored("MermaidPanel.render", ex);
                    previewPanel.setImage(null);
                    statusStrip.error(String.valueOf(ex.getMessage()));
                }
            }
        };
        activeWorker = worker;
        worker.execute();
    }

    private void triggerExportPng() {
        BufferedImage image = previewPanel.getImage();
        if (image == null) {
            statusStrip.warn("当前没有可导出的图表！");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("mermaid_chart.png"));
        chooser.setFileFilter(new FileNameExtensionFilter("PNG (*.png)", "png"));
        if (chooser.showSaveDialog(getView()) != JFileChooser.APPROVE_OPTION) return;
        File dest = chooser.getSelectedFile();
        if (!dest.getName().toLowerCase().endsWith(".png")) {
            dest = new File(dest.getParentFile(), dest.getName() + ".png");
        }
        final File finalDest = dest;
        cancelActiveWorker();
        SwingWorker<Void, Void> worker = new SwingWorker<>() {
            @Override protected Void doInBackground() throws Exception { ImageIO.write(image, "png", finalDest); return null; }
            @Override protected void done() {
                if (activeWorker != this || isCancelled()) return;
                try { get(); statusStrip.success(finalDest.getName()); }
                catch (Exception ex) { statusStrip.error(String.valueOf(ex.getMessage())); }
            }
        };
        activeWorker = worker;
        worker.execute();
    }

    private void triggerExportSvg() {
        String code = codeArea.getText().trim();
        if (code.isEmpty()) {
            statusStrip.warn("请输入有效的 Mermaid 代码！");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("mermaid_chart.svg"));
        chooser.setFileFilter(new FileNameExtensionFilter("SVG (*.svg)", "svg"));
        if (chooser.showSaveDialog(getView()) != JFileChooser.APPROVE_OPTION) return;
        File dest = chooser.getSelectedFile();
        if (!dest.getName().toLowerCase().endsWith(".svg")) {
            dest = new File(dest.getParentFile(), dest.getName() + ".svg");
        }
        final File finalDest = dest;
        final String endpoint = normalizedEndpoint();
        cancelActiveWorker();
        progressBar.setVisible(true);
        SwingWorker<Void, Void> worker = new SwingWorker<>() {
            @Override
            protected Void doInBackground() throws Exception {
                String base64Code = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(code.getBytes(StandardCharsets.UTF_8));
                URL url = new URL(endpoint + "/svg/" + base64Code);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                try {
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(12000);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                    int codeResp = conn.getResponseCode();
                    if (codeResp != HttpURLConnection.HTTP_OK) {
                        throw new IllegalStateException("HTTP " + codeResp);
                    }
                    try (InputStream is = conn.getInputStream()) {
                        Files.write(finalDest.toPath(), is.readAllBytes());
                    }
                } finally {
                    conn.disconnect();
                }
                return null;
            }

            @Override
            protected void done() {
                if (activeWorker != this) return;
                progressBar.setVisible(false);
                if (isCancelled()) return;
                try {
                    get();
                    statusStrip.success(finalDest.getName());
                } catch (Exception ex) {
                    statusStrip.error(String.valueOf(ex.getMessage()));
                }
            }
        };
        activeWorker = worker;
        worker.execute();
    }

    private void copyPreviewImage() {
        BufferedImage image = previewPanel.getImage();
        if (image == null) return;
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new Transferable() {
            @Override public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{DataFlavor.imageFlavor}; }
            @Override public boolean isDataFlavorSupported(DataFlavor flavor) { return DataFlavor.imageFlavor.equals(flavor); }
            @Override public Object getTransferData(DataFlavor flavor) { return image; }
        }, null);
        statusStrip.success(I18n.get("diagram.kit.mermaid.copyImg"));
    }

    @Override
    public void closeResources() {
        cancelActiveWorker();
    }

    private static class ImagePreviewPanel extends JPanel {
        private BufferedImage image;
        private double zoom = 1.0;

        ImagePreviewPanel() {
            setBackground(Tokens.cardBackground());
            setOpaque(true);
        }

        void setZoom(double nextZoom) {
            this.zoom = Math.max(0.25, Math.min(4.0, nextZoom));
            updatePreferredSize();
            revalidate();
            repaint();
        }

        void fitToViewport(Dimension viewSize) {
            if (image == null || viewSize.width <= 40 || viewSize.height <= 40) return;
            double sx = (viewSize.width - 40.0) / image.getWidth();
            double sy = (viewSize.height - 40.0) / image.getHeight();
            setZoom(Math.min(1.0, Math.min(sx, sy)));
        }

        void setImage(BufferedImage img) {
            this.image = img;
            this.zoom = 1.0;
            if (img != null) {
                setBackground(Color.WHITE);
                updatePreferredSize();
            } else {
                setBackground(Tokens.cardBackground());
                setPreferredSize(new Dimension(100, 100));
            }
            revalidate();
            repaint();
        }

        private void updatePreferredSize() {
            if (image != null) {
                int w = (int) Math.ceil(image.getWidth() * zoom) + 40;
                int h = (int) Math.ceil(image.getHeight() * zoom) + 40;
                setPreferredSize(new Dimension(w, h));
            }
        }

        BufferedImage getImage() {
            return image;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (image != null) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int dw = (int) Math.round(image.getWidth() * zoom);
                int dh = (int) Math.round(image.getHeight() * zoom);
                int x = Math.max(20, (getWidth() - dw) / 2);
                int y = Math.max(20, (getHeight() - dh) / 2);
                g2.drawImage(image, x, y, dw, dh, null);
                g2.dispose();
            } else {
                g.setColor(Tokens.mutedForeground());
                g.setFont(Tokens.fontBody());
                String text = "暂未生成图表，请在左侧编辑代码后点击“渲染图表”。";
                FontMetrics fm = g.getFontMetrics();
                int tx = Math.max(20, (getWidth() - fm.stringWidth(text)) / 2);
                int ty = getHeight() / 2;
                g.drawString(text, tx, ty);
            }
        }
    }
}
