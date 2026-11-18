package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.codec.domain.ProtobufRawDecoder;
import com.aqishi.toolbox.feature.codec.domain.ProtobufRawDecoder.*;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Protobuf 原始解码工具面板（无需 .proto 定义文件）。
 *
 * <p>支持 Hex / Base64 文本、二进制 {@code .pb/.bin} 文件拖放加载与可选 gRPC 5 字节帧头剥离，
 * 提供字段结构树与原始文本双视图展示。</p>
 */
public final class ProtobufDecodePanel extends ToolPanel implements ManagedResourceOwner {

    // 示例 Hex：
    // field 1 (varint): 150
    // field 2 (string): "testing"
    // field 3 (message): { field 1 (varint): 42 }
    private static final String SAMPLE =
            "08 96 01 12 07 74 65 73 74 69 6e 67 1a 02 08 2a";

    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final int TEXT_INPUT_LIMIT = 2_000_000;
    private static final int BINARY_PROBE_LIMIT = 4096;

    private TextWorkbench workbench;
    private JCheckBox stripGrpcCheck;
    private JTree protoTree;
    private DefaultMutableTreeNode rootNode;
    private DefaultTreeModel treeModel;

    private final AtomicReference<SwingWorker<?, ?>> fileWorker = new AtomicReference<>();
    private final AtomicLong fileGeneration = new AtomicLong();
    private final AtomicReference<DecodeSnapshot> lastSnapshot = new AtomicReference<>();

    private record DecodeSnapshot(String input, boolean stripGrpc, DecodeReport report) {
    }

    private static final class ProtoTreeNode extends CodeFolderNode {
        final String copyValue;

        ProtoTreeNode(String openText, String closeText, String copyValue) {
            super(openText, closeText);
            this.copyValue = copyValue;
        }
    }

    public ProtobufDecodePanel() {
        super(ToolCatalog.PROTOBUF_DECODE);
    }

    @Override
    protected JComponent build() {
        stripGrpcCheck = Fields.check(I18n.get("codec.kit.proto.stripGrpc"), false);
        FormGrid options = new FormGrid();
        options.fullRow(Layouts.wrapRow(Tokens.SPACE_MD, Tokens.SPACE_XS,
                stripGrpcCheck, Fields.note(I18n.get("proto.hint"))));

        workbench = new TextWorkbench(
                options,
                () -> {
                    String input = workbench.input.getText();
                    boolean stripGrpc = stripGrpcCheck.isSelected();
                    return () -> decodeTask(input, stripGrpc);
                },
                SAMPLE
        ).enableLive(false)
                .setFileLoader(this::loadFileAsync)
                .setStructuredResultView(I18n.get("codec.kit.treeView"), buildTreeView())
                .onResult(this::refreshTreeView);

        stripGrpcCheck.addActionListener(e -> {
            if (!workbench.input.getText().isBlank()) {
                workbench.triggerRunNow();
            }
        });

        SwingUtilities.invokeLater(() -> {
            if (!workbench.input.getText().isBlank()) {
                workbench.triggerRunNow();
            }
        });

        JPanel root = Layouts.page();
        root.add(workbench);
        return root;
    }

    private JComponent buildTreeView() {
        rootNode = new DefaultMutableTreeNode("protobuf");
        treeModel = new DefaultTreeModel(rootNode);
        protoTree = new JTree(treeModel);
        protoTree.setRootVisible(true);
        protoTree.setShowsRootHandles(true);
        protoTree.setRowHeight(24);
        protoTree.setFont(Tokens.fontMono());
        protoTree.setCellRenderer(new CodeTreeCellRenderer());

        protoTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    TreePath path = protoTree.getPathForLocation(e.getX(), e.getY());
                    if (path != null && path.getLastPathComponent() instanceof DefaultMutableTreeNode node
                            && node.getUserObject() instanceof ProtoTreeNode pNode
                            && pNode.copyValue != null && !pNode.copyValue.isEmpty()) {
                        UIUtils.copyToClipboard(pNode.copyValue);
                        workbench.getStatusStrip().info(I18n.get("kit.editor.copied"));
                    }
                }
            }
        });

        JButton expandAllBtn = Buttons.ghost(I18n.get("codec.kit.expandAll"));
        JButton collapseAllBtn = Buttons.ghost(I18n.get("codec.kit.collapseAll"));
        expandAllBtn.addActionListener(e -> setAllExpanded(true));
        collapseAllBtn.addActionListener(e -> setAllExpanded(false));

        JPanel panel = Layouts.box(0, Tokens.SPACE_XS);
        panel.add(Layouts.wrapRow(Tokens.SPACE_XS, 0, expandAllBtn, collapseAllBtn), BorderLayout.NORTH);
        panel.add(Fields.scroll(protoTree), BorderLayout.CENTER);
        return panel;
    }

    private String decodeTask(String input, boolean stripGrpc) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException(I18n.get("proto.empty"));
        }
        if (input.length() > TEXT_INPUT_LIMIT) {
            throw new IllegalArgumentException(I18n.get("devtools.inputLimit"));
        }
        byte[] raw = ProtobufRawDecoder.parseInputBytes(input);
        if (raw.length == 0) {
            throw new IllegalArgumentException(I18n.get("proto.empty"));
        }
        if (raw.length > MAX_BYTES) {
            throw new IllegalArgumentException(I18n.get("proto.byteLimit", MAX_BYTES));
        }

        byte[] payload = maybeStripGrpcFrame(raw, stripGrpc);
        ProtobufRawDecoder decoder = new ProtobufRawDecoder();
        String textInput = payload == raw ? input : toHex(payload, false);
        String formatted = decoder.decode(textInput);
        DecodeReport report = decoder.decodeBytes(payload);
        lastSnapshot.set(new DecodeSnapshot(input, stripGrpc, report));
        return formatted;
    }

    static byte[] maybeStripGrpcFrame(byte[] raw, boolean stripGrpc) {
        if (!stripGrpc || raw.length < 5) {
            return raw;
        }
        int flag = raw[0] & 0xFF;
        long frameLen = ((raw[1] & 0xFFL) << 24)
                | ((raw[2] & 0xFFL) << 16)
                | ((raw[3] & 0xFFL) << 8)
                | (raw[4] & 0xFFL);
        if ((flag == 0 || flag == 1) && frameLen >= 0 && 5L + frameLen == raw.length) {
            byte[] stripped = new byte[(int) frameLen];
            System.arraycopy(raw, 5, stripped, 0, (int) frameLen);
            return stripped;
        }
        return raw;
    }

    private void loadFileAsync(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return;
        }
        long ticket = fileGeneration.incrementAndGet();
        SwingWorker<?, ?> prev = fileWorker.getAndSet(null);
        if (prev != null) {
            prev.cancel(true);
        }

        SwingWorker<byte[], Void> worker = new SwingWorker<>() {
            @Override
            protected byte[] doInBackground() throws IOException {
                try (InputStream in = Files.newInputStream(path)) {
                    byte[] bytes = in.readNBytes(MAX_BYTES + 1);
                    if (bytes.length > MAX_BYTES) {
                        throw new IllegalArgumentException(I18n.get("proto.byteLimit", MAX_BYTES));
                    }
                    return bytes;
                }
            }

            @Override
            protected void done() {
                if (isCancelled() || ticket != fileGeneration.get()) {
                    return;
                }
                fileWorker.compareAndSet(this, null);
                try {
                    byte[] bytes = get();
                    if (isBinaryPayload(path, bytes)) {
                        boolean spaced = bytes.length * 3 <= TEXT_INPUT_LIMIT;
                        workbench.input.setText(toHex(bytes, spaced));
                        workbench.input.setCaretPosition(0);
                        workbench.getStatusStrip().info(I18n.get("codec.kit.proto.loadedBin", bytes.length));
                    } else {
                        workbench.input.setText(new String(bytes, StandardCharsets.UTF_8));
                        workbench.input.setCaretPosition(0);
                    }
                    if (!workbench.input.getText().isBlank()) {
                        workbench.triggerRunNow();
                    }
                } catch (Exception error) {
                    Throwable cause = error.getCause() != null ? error.getCause() : error;
                    workbench.getStatusStrip().error(Errors.describeRoot(cause));
                }
            }
        };
        fileWorker.set(worker);
        worker.execute();
    }

    private static boolean isBinaryPayload(Path path, byte[] bytes) {
        String name = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".pb") || name.endsWith(".bin") || name.endsWith(".protobin") || name.endsWith(".raw")) {
            return true;
        }
        int probe = Math.min(bytes.length, BINARY_PROBE_LIMIT);
        for (int i = 0; i < probe; i++) {
            int b = bytes[i] & 0xFF;
            if ((b < 0x20 && b != '\t' && b != '\n' && b != '\r') || b >= 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static String toHex(byte[] bytes, boolean spaced) {
        StringBuilder sb = new StringBuilder(bytes.length * (spaced ? 3 : 2));
        for (int i = 0; i < bytes.length; i++) {
            if (spaced && i > 0) {
                sb.append(' ');
            }
            sb.append(String.format(Locale.ROOT, "%02X", bytes[i] & 0xFF));
        }
        return sb.toString();
    }

    private void refreshTreeView(String rawOutput) {
        rootNode.removeAllChildren();
        if (rawOutput == null || rawOutput.isBlank()) {
            rootNode.setUserObject("protobuf");
            treeModel.reload();
            return;
        }
        DecodeSnapshot snapshot = lastSnapshot.get();
        String input = workbench.input.getText();
        boolean stripGrpc = stripGrpcCheck.isSelected();
        DecodeReport report = null;
        if (snapshot != null && snapshot.stripGrpc() == stripGrpc && input.equals(snapshot.input())) {
            report = snapshot.report();
        } else {
            try {
                byte[] payload = maybeStripGrpcFrame(ProtobufRawDecoder.parseInputBytes(input), stripGrpc);
                report = new ProtobufRawDecoder().decodeBytes(payload);
            } catch (Exception ignored) {
            }
        }
        if (report == null || report.rootFields().isEmpty()) {
            rootNode.setUserObject("protobuf");
            treeModel.reload();
            return;
        }
        String summary = "<html><font color='" + CodeTreeCellRenderer.C_MUTED + "'>protobuf ("
                + report.byteCount() + " B, " + report.fieldCount() + " fields, depth "
                + report.maxDepth() + ")</font></html>";
        rootNode.setUserObject(new ProtoTreeNode(summary, summary, ""));
        appendFields(rootNode, report.rootFields());
        treeModel.reload();
        setAllExpanded(true);
    }

    private static void appendFields(DefaultMutableTreeNode parent, List<ProtoField> fields) {
        for (ProtoField field : fields) {
            ProtoValue val = field.value();
            String prefix = "<html><font color='" + CodeTreeCellRenderer.C_KEY + "'>#"
                    + field.fieldNumber() + "</font> <font color='" + CodeTreeCellRenderer.C_MUTED
                    + "'>[" + escapeHtml(field.wireType().name().toLowerCase(Locale.ROOT)) + "]</font> ";
            if (val instanceof MessageValue mv) {
                String open = prefix + "{</html>";
                String close = prefix + "{ ... " + mv.fields().size() + " fields }</html>";
                DefaultMutableTreeNode child = new DefaultMutableTreeNode(new ProtoTreeNode(open, close, ""));
                appendFields(child, mv.fields());
                parent.add(child);
            } else if (val instanceof VarintValue vi) {
                String rawStr = String.valueOf(vi.rawValue());
                String extra = "";
                if (vi.zigzagValue() != vi.rawValue()) {
                    extra += ", zigzag: " + vi.zigzagValue();
                }
                if (vi.rawValue() == 0 || vi.rawValue() == 1) {
                    extra += ", bool: " + vi.asBool();
                }
                String html = prefix + "<font color='" + CodeTreeCellRenderer.C_NUM + "'>" + rawStr
                        + "</font>" + (extra.isEmpty() ? ""
                        : " <font color='" + CodeTreeCellRenderer.C_MUTED + "'>(" + escapeHtml(extra.substring(2)) + ")</font>")
                        + "</html>";
                parent.add(new DefaultMutableTreeNode(new ProtoTreeNode(html, html, rawStr)));
            } else if (val instanceof Fixed64Value f64) {
                String rawStr = String.valueOf(f64.doubleVal());
                String html = prefix + "<font color='" + CodeTreeCellRenderer.C_NUM + "'>"
                        + escapeHtml(rawStr) + "</font> <font color='" + CodeTreeCellRenderer.C_MUTED + "'>("
                        + escapeHtml(f64.hex()) + ")</font></html>";
                parent.add(new DefaultMutableTreeNode(new ProtoTreeNode(html, html, rawStr)));
            } else if (val instanceof Fixed32Value f32) {
                String rawStr = String.valueOf(f32.floatVal());
                String html = prefix + "<font color='" + CodeTreeCellRenderer.C_NUM + "'>"
                        + escapeHtml(rawStr) + "</font> <font color='" + CodeTreeCellRenderer.C_MUTED + "'>("
                        + escapeHtml(f32.hex()) + ")</font></html>";
                parent.add(new DefaultMutableTreeNode(new ProtoTreeNode(html, html, rawStr)));
            } else if (val instanceof BytesValue bv) {
                String str = bv.asUtf8String();
                if (str != null) {
                    String preview = str.length() > 160 ? str.substring(0, 160) + "..." : str;
                    String html = prefix + "<font color='" + CodeTreeCellRenderer.C_STR + "'>\""
                            + escapeHtml(preview) + "\"</font> <font color='" + CodeTreeCellRenderer.C_MUTED
                            + "'>(" + bv.bytes().length + " B)</font></html>";
                    parent.add(new DefaultMutableTreeNode(new ProtoTreeNode(html, html, str)));
                } else if (bv.asPackedVarints() != null) {
                    String packed = String.valueOf(bv.asPackedVarints());
                    String html = prefix + "<font color='" + CodeTreeCellRenderer.C_NUM + "'>"
                            + escapeHtml(packed) + "</font> <font color='" + CodeTreeCellRenderer.C_MUTED
                            + "'>(packed varints, " + bv.bytes().length + " B)</font></html>";
                    parent.add(new DefaultMutableTreeNode(new ProtoTreeNode(html, html, packed)));
                } else {
                    String hex = toHex(bv.bytes(), true);
                    String shown = hex.length() > 96 ? hex.substring(0, 96) + "..." : hex;
                    String html = prefix + "<font color='" + CodeTreeCellRenderer.C_MUTED + "'>["
                            + escapeHtml(shown) + "] (" + bv.bytes().length + " B)</font></html>";
                    parent.add(new DefaultMutableTreeNode(new ProtoTreeNode(html, html, hex)));
                }
            }
        }
    }

    private void setAllExpanded(boolean expand) {
        if (expand) {
            for (int row = 0; row < protoTree.getRowCount(); row++) {
                protoTree.expandRow(row);
            }
        } else {
            for (int row = protoTree.getRowCount() - 1; row >= 1; row--) {
                protoTree.collapseRow(row);
            }
        }
    }

    private static String escapeHtml(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    @Override
    public void closeResources() {
        fileGeneration.incrementAndGet();
        SwingWorker<?, ?> worker = fileWorker.getAndSet(null);
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
        if (workbench != null) {
            workbench.closeResources();
        }
    }
}
