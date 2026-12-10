package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.application.grpc.GrpcInvoker;
import com.aqishi.toolbox.feature.network.domain.grpc.GrpcRequest;
import com.aqishi.toolbox.feature.network.domain.grpc.GrpcResponse;
import com.aqishi.toolbox.feature.network.domain.grpc.ProtoJsonConverter;
import com.aqishi.toolbox.feature.network.domain.grpc.ProtoParser;
import com.aqishi.toolbox.feature.network.domain.grpc.ProtoSchema;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.FormatUtils;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.Descriptors.Descriptor;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * gRPC 调试客户端与工作台。
 *
 * <p>遵循 ui.kit 2.0 规范与 {@link ManagedResourceOwner} 资源管理协议，
 * 支持 Proto 离线解析、服务与 RPC 方法动态检索、入参 JSON 模板自动生成、
 * 一元调用 (Unary) 与服务端流式 (Server Streaming) 推送测试、元数据注入与响应耗时诊断。</p>
 */
public final class GrpcPanel extends ToolPanel implements ManagedResourceOwner {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static final String SAMPLE_PROTO = """
            syntax = "proto3";

            package helloworld;

            // Sample Greeter service
            service Greeter {
              // Send a greeting (unary call)
              rpc SayHello (HelloRequest) returns (HelloReply);
              // Server streaming greeting
              rpc SayHelloStream (HelloRequest) returns (stream HelloReply);
            }

            message HelloRequest {
              string name = 1;
              int32 age = 2;
              repeated string tags = 3;
            }

            message HelloReply {
              string message = 1;
              int64 timestamp = 2;
            }
            """;

    private final GrpcInvoker invoker = new GrpcInvoker();
    private Runnable activeCallCanceller;
    private CompletableFuture<GrpcResponse> activeFuture;
    private long invocationId;

    private ProtoSchema currentSchema;

    // --- 顶栏控件 ---
    private JTextField hostField;
    private JSpinner portSpinner;
    private JCheckBox tlsCheck;
    private JSpinner timeoutSpinner;
    private Badges.BadgeLabel statusBadge;
    private JButton invokeBtn;
    private JButton cancelBtn;

    // --- 左侧请求卡片控件 ---
    private JTextArea protoArea;
    private JComboBox<String> serviceCombo;
    private JComboBox<String> methodCombo;
    private JLabel rpcTypeLabel;
    private JTextArea requestJsonArea;
    private DefaultTableModel headersTableModel;
    private JTable headersTable;

    // --- 右侧结果卡片控件 ---
    private Badges.BadgeLabel resultStatusBadge;
    private JLabel durationLabel;
    private JTextArea responseJsonArea;
    private DefaultTableModel streamTableModel;
    private JTable streamTable;
    private DefaultTableModel trailersTableModel;
    private JTable trailersTable;
    private StatusStrip statusStrip;

    public GrpcPanel() {
        super(ToolCatalog.GRPC_CLIENT);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        // 1. 顶栏：连接配置与控制
        Card topCard = buildTopCard();

        // 2. 中间 Split：左侧配置 / 右侧响应
        JPanel leftCard = buildLeftRequestCard();
        JPanel rightCard = buildRightResponseCard();
        JSplitPane split = Layouts.splitHorizontal(leftCard, rightCard, 0.5, 0.5);

        root.add(topCard, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        // 默认解析示例 Proto 并更新 UI
        parseProtoContent(false);

        return root;
    }

    private Card buildTopCard() {
        hostField = Fields.mono("localhost");
        hostField.setColumns(14);
        portSpinner = Fields.spinner(50051, 1, 65535, 1);
        tlsCheck = Fields.check(I18n.get("tool.grpc.tls"), false);
        timeoutSpinner = Fields.spinner(15, 1, 300, 1);

        statusBadge = Badges.neutral(I18n.get("tool.grpc.status.idle"));
        invokeBtn = Buttons.primary(I18n.get("tool.grpc.btn.invoke"), WorkbenchIcons.play());
        invokeBtn.addActionListener(e -> executeRpcCall());

        cancelBtn = Buttons.danger(I18n.get("tool.grpc.btn.cancel"), WorkbenchIcons.stop());
        cancelBtn.setEnabled(false);
        cancelBtn.addActionListener(e -> cancelActiveCall());

        JPanel addressRow = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                Fields.label(I18n.get("tool.grpc.host")),
                hostField,
                Fields.label(I18n.get("tool.grpc.port")),
                portSpinner,
                tlsCheck,
                Fields.label(I18n.get("tool.grpc.timeout")),
                timeoutSpinner,
                Fields.label("s")
        );

        Card topCard = Card.flush(I18n.get("tool.grpc.config.title"));
        topCard.addHeaderStatus(statusBadge);
        topCard.addHeaderAction(cancelBtn);
        topCard.addHeaderAction(invokeBtn);
        topCard.setContent(addressRow);
        return topCard;
    }

    private JPanel buildLeftRequestCard() {
        JTabbedPane leftTabs = new JTabbedPane();

        // Tab 1: Proto 模式定义
        protoArea = Fields.area(12, 40);
        protoArea.setFont(Tokens.fontMono());
        protoArea.setText(SAMPLE_PROTO);

        JButton parseBtn = Buttons.snug(I18n.get("tool.grpc.proto.parse"), WorkbenchIcons.refresh());
        parseBtn.addActionListener(e -> parseProtoContent(true));

        JButton loadSampleBtn = Buttons.snug(I18n.get("tool.grpc.proto.sample"));
        loadSampleBtn.addActionListener(e -> {
            protoArea.setText(SAMPLE_PROTO);
            parseProtoContent(true);
        });

        JButton importBtn = Buttons.snug(I18n.get("tool.grpc.proto.import"));
        importBtn.addActionListener(e -> importProtoFile());

        JPanel protoToolBar = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, loadSampleBtn, importBtn, parseBtn);
        JPanel protoPanel = Layouts.box(0, Tokens.SPACE_XS);
        protoPanel.add(protoToolBar, BorderLayout.NORTH);
        protoPanel.add(CodeEditor.wrap(protoArea, true), BorderLayout.CENTER);
        leftTabs.addTab(I18n.get("tool.grpc.tab.proto"), protoPanel);

        // Tab 2: RPC 方法与请求体配置
        JPanel rpcConfigPanel = buildRpcMethodAndPayloadPanel();
        leftTabs.addTab(I18n.get("tool.grpc.tab.payload"), rpcConfigPanel);

        // Tab 3: 请求元数据 (Headers)
        JPanel headersPanel = buildHeadersPanel();
        leftTabs.addTab(I18n.get("tool.grpc.tab.headers"), headersPanel);

        Card leftCard = Card.flush(I18n.get("tool.grpc.request.title"));
        leftCard.setContent(leftTabs);
        return leftCard;
    }

    private JPanel buildRpcMethodAndPayloadPanel() {
        serviceCombo = Fields.combo(new String[0], 200);
        methodCombo = Fields.combo(new String[0], 200);
        rpcTypeLabel = Badges.neutral(I18n.get("tool.grpc.rpc.unary"));

        serviceCombo.addActionListener(e -> onServiceSelected());
        methodCombo.addActionListener(e -> onMethodSelected());

        JButton genJsonBtn = Buttons.snug(I18n.get("tool.grpc.btn.genJson"));
        genJsonBtn.addActionListener(e -> generateDefaultJson());

        JButton formatJsonBtn = Buttons.snug(I18n.get("tool.grpc.btn.formatJson"));
        formatJsonBtn.addActionListener(e -> formatRequestJson());

        JPanel rpcSelectorBar = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                Fields.label(I18n.get("tool.grpc.service")),
                serviceCombo,
                Fields.label(I18n.get("tool.grpc.method")),
                methodCombo,
                rpcTypeLabel,
                genJsonBtn,
                formatJsonBtn
        );

        requestJsonArea = Fields.area(12, 40);
        requestJsonArea.setFont(Tokens.fontMono());
        requestJsonArea.setText("{\n}");

        // 支持 Ctrl+Enter 快捷发起调用
        int shortcutMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, shortcutMask);
        requestJsonArea.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "grpc.invoke");
        requestJsonArea.getActionMap().put("grpc.invoke", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                executeRpcCall();
            }
        });

        JPanel panel = Layouts.box(0, Tokens.SPACE_XS);
        panel.add(rpcSelectorBar, BorderLayout.NORTH);
        panel.add(CodeEditor.wrap(requestJsonArea, true), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildHeadersPanel() {
        String[] cols = {I18n.get("ui.http.headerName"), I18n.get("ui.http.headerValue")};
        headersTableModel = new DefaultTableModel(cols, 0);
        headersTable = new JTable(headersTableModel);
        Tables.style(headersTable);
        headersTable.setFont(Tokens.fontMono());

        JButton addBtn = Buttons.snug(I18n.get("devtools.add"));
        addBtn.addActionListener(e -> headersTableModel.addRow(new Object[]{"authorization", "Bearer token"}));

        JButton delBtn = Buttons.snug(I18n.get("devtools.remove"));
        delBtn.addActionListener(e -> {
            int row = headersTable.getSelectedRow();
            if (row >= 0) headersTableModel.removeRow(row);
        });

        JPanel bar = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, addBtn, delBtn);
        JPanel p = Layouts.box(0, Tokens.SPACE_XS);
        p.add(bar, BorderLayout.NORTH);
        p.add(Fields.scroll(headersTable), BorderLayout.CENTER);
        return p;
    }

    private JPanel buildRightResponseCard() {
        resultStatusBadge = Badges.neutral(I18n.get("tool.grpc.status.none"));
        durationLabel = Fields.caption("");

        JButton copyBtn = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, () -> responseJsonArea.getText(), statusStrip);

        JButton clearBtn = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());
        clearBtn.addActionListener(e -> clearResults());

        JTabbedPane rightTabs = new JTabbedPane();

        // Tab 1: 响应 JSON
        responseJsonArea = Fields.output(14, 40);
        responseJsonArea.setFont(Tokens.fontMono());
        rightTabs.addTab(I18n.get("tool.grpc.tab.response"), Fields.scroll(responseJsonArea));

        // Tab 2: 流式消息列表 (Server Streaming)
        String[] streamCols = {"#", I18n.get("tool.grpc.stream.time"), I18n.get("tool.grpc.stream.preview")};
        streamTableModel = new DefaultTableModel(streamCols, 0);
        streamTable = new JTable(streamTableModel);
        Tables.style(streamTable);
        streamTable.setFont(Tokens.fontMono());
        rightTabs.addTab(I18n.get("tool.grpc.tab.stream"), Fields.scroll(streamTable));

        // Tab 3: Trailers 与响应元数据
        String[] trailerCols = {I18n.get("tool.grpc.trailer.key"), I18n.get("tool.grpc.trailer.value")};
        trailersTableModel = new DefaultTableModel(trailerCols, 0);
        trailersTable = new JTable(trailersTableModel);
        Tables.style(trailersTable);
        trailersTable.setFont(Tokens.fontMono());
        rightTabs.addTab(I18n.get("tool.grpc.tab.trailers"), Fields.scroll(trailersTable));

        Card rightCard = Card.flush(I18n.get("tool.grpc.response.title"));
        rightCard.addHeaderStatus(resultStatusBadge);
        rightCard.addHeaderStatus(durationLabel);
        rightCard.addHeaderAction(clearBtn);
        rightCard.addHeaderAction(copyBtn);
        rightCard.setContent(rightTabs);
        return rightCard;
    }

    private void parseProtoContent(boolean notifySuccess) {
        String content = protoArea.getText();
        try {
            currentSchema = ProtoParser.parse(content);
            updateServiceDropdown();
            if (notifySuccess) {
                statusStrip.success(I18n.get("tool.grpc.proto.parseSuccess",
                        currentSchema.getServices().size(), currentSchema.getMessages().size()));
            }
        } catch (Exception ex) {
            currentSchema = null;
            updateServiceDropdown();
            statusStrip.warn(I18n.get("tool.grpc.proto.parseFailed", ex.getMessage()));
        }
    }

    private void updateServiceDropdown() {
        serviceCombo.removeAllItems();
        if (currentSchema == null || currentSchema.getServices().isEmpty()) {
            methodCombo.removeAllItems();
            return;
        }
        for (String sName : currentSchema.getServices().keySet()) {
            serviceCombo.addItem(sName);
        }
        if (serviceCombo.getItemCount() > 0) {
            serviceCombo.setSelectedIndex(0);
        }
    }

    private void onServiceSelected() {
        methodCombo.removeAllItems();
        String selectedService = (String) serviceCombo.getSelectedItem();
        if (selectedService == null || currentSchema == null) return;

        ProtoSchema.ProtoService service = currentSchema.getServices().get(selectedService);
        if (service == null) return;

        for (ProtoSchema.ProtoMethod m : service.methods()) {
            methodCombo.addItem(m.name());
        }
        if (methodCombo.getItemCount() > 0) {
            methodCombo.setSelectedIndex(0);
        }
    }

    private void onMethodSelected() {
        ProtoSchema.ProtoMethod method = getSelectedMethod();
        if (method == null) {
            rpcTypeLabel.setText(I18n.get("tool.grpc.rpc.unary"));
            return;
        }
        if (method.serverStreaming()) {
            rpcTypeLabel.setText(I18n.get("tool.grpc.rpc.serverStream"));
        } else {
            rpcTypeLabel.setText(I18n.get("tool.grpc.rpc.unary"));
        }
    }

    private ProtoSchema.ProtoMethod getSelectedMethod() {
        String sName = (String) serviceCombo.getSelectedItem();
        String mName = (String) methodCombo.getSelectedItem();
        if (sName == null || mName == null || currentSchema == null) return null;
        ProtoSchema.ProtoService service = currentSchema.getServices().get(sName);
        return service != null ? service.findMethod(mName) : null;
    }

    private void generateDefaultJson() {
        ProtoSchema.ProtoMethod method = getSelectedMethod();
        if (method == null) {
            statusStrip.warn(I18n.get("tool.grpc.warn.noMethod"));
            return;
        }
        try {
            requestJsonArea.setText(ProtoJsonConverter.generateSampleJson(currentSchema, method.inputType()));
            statusStrip.info(I18n.get("tool.grpc.json.genSuccess", method.inputType()));
        } catch (IllegalArgumentException | IOException error) {
            statusStrip.error(I18n.get("tool.grpc.warn.encodeFailed", Errors.describeRoot(error)));
        }
    }

    private void formatRequestJson() {
        String text = requestJsonArea.getText().trim();
        if (text.isEmpty()) return;
        try {
            ObjectMapper mapper = Json.mapper();
            Object obj = mapper.readValue(text, Object.class);
            requestJsonArea.setText(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(obj));
        } catch (Exception e) {
            statusStrip.warn(I18n.get("tool.grpc.warn.invalidJson", e.getMessage()));
        }
    }

    private void importProtoFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.get("tool.grpc.proto.import"));
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Proto Files (*.proto)", "proto"));
        if (chooser.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            File f = chooser.getSelectedFile();
            try {
                String content = Files.readString(f.toPath());
                protoArea.setText(content);
                parseProtoContent(true);
            } catch (Exception e) {
                statusStrip.error(I18n.get("tool.grpc.proto.readFailed", e.getMessage()));
            }
        }
    }

    private void executeRpcCall() {
        if (activeFuture != null) {
            return;
        }
        String host = hostField.getText().trim();
        if (host.isEmpty()) {
            statusStrip.warn(I18n.get("tool.grpc.warn.noHost"));
            return;
        }
        int port = (int) portSpinner.getValue();
        boolean useTls = tlsCheck.isSelected();
        int timeout = (int) timeoutSpinner.getValue();

        ProtoSchema.ProtoMethod method = getSelectedMethod();
        if (method == null) {
            statusStrip.warn(I18n.get("tool.grpc.warn.noMethod"));
            return;
        }
        if (method.clientStreaming()) {
            statusStrip.warn(I18n.get("tool.grpc.warn.clientStreaming"));
            return;
        }
        ProtoSchema.ProtoService service = currentSchema.getServices().get((String) serviceCombo.getSelectedItem());
        if (service == null) return;

        byte[] requestBytes;
        Descriptor responseType;
        try {
            requestBytes = ProtoJsonConverter.jsonToProtobuf(currentSchema, method.inputType(), requestJsonArea.getText().trim());
            responseType = currentSchema.messageDescriptor(method.outputType());
        } catch (Exception e) {
            statusStrip.error(I18n.get("tool.grpc.warn.encodeFailed", e.getMessage()));
            return;
        }

        Map<String, String> metadata = new LinkedHashMap<>();
        if (headersTable.isEditing() && !headersTable.getCellEditor().stopCellEditing()) {
            return;
        }
        for (int i = 0; i < headersTableModel.getRowCount(); i++) {
            String k = Objects.toString(headersTableModel.getValueAt(i, 0), "").trim();
            String v = Objects.toString(headersTableModel.getValueAt(i, 1), "");
            if (!k.isEmpty()) {
                metadata.put(k, v);
            }
        }

        GrpcRequest request = new GrpcRequest(
                host, port, useTls, service.fullServiceName(), method.name(),
                timeout, metadata, requestBytes, method.serverStreaming()
        );

        clearResults();
        long id = ++invocationId;
        CompletableFuture<GrpcResponse> future;
        try {
            future = invoker.invoke(
                    request,
                    (index, msgBytes) -> {
                        String preview = decodeResponse(responseType, msgBytes).replace('\n', ' ').trim();
                        SwingUtilities.invokeLater(() -> {
                            if (invocationId == id && activeFuture != null) {
                                streamTableModel.addRow(new Object[]{index, LocalTime.now().format(TIME_FMT), preview});
                            }
                        });
                    },
                    canceller -> activeCallCanceller = canceller
            );
        } catch (RuntimeException error) {
            activeCallCanceller = null;
            showCallError(error);
            return;
        }

        activeFuture = future;
        invokeBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        statusBadge.setText(I18n.get("tool.grpc.status.invoking"));
        statusStrip.info(I18n.get("tool.grpc.status.invoking"));

        future.whenComplete((resp, err) -> SwingUtilities.invokeLater(() -> {
            if (activeFuture != future) {
                return;
            }
            resetCallControls();
            if (err != null) {
                showCallError(err);
                return;
            }

            durationLabel.setText(resp.durationMs() + " ms");
            if (resp.isSuccess()) {
                resultStatusBadge.setBadge("OK (0)", Badges.Tone.SUCCESS);
                statusStrip.success(I18n.get("tool.grpc.call.success", resp.durationMs()));
            } else {
                resultStatusBadge.setBadge(resp.statusName() + " (" + resp.statusCode() + ")", Badges.Tone.DANGER);
                statusStrip.warn(I18n.get("tool.grpc.call.warnStatus", resp.statusName(), resp.statusDescription()));
            }

            // 展示响应 JSON
            if (resp.isSuccess() || resp.responseBytes().length > 0) {
                responseJsonArea.setText(decodeResponse(responseType, resp.responseBytes()));
            }

            // 展示 Trailers
            trailersTableModel.setRowCount(0);
            for (Map.Entry<String, String> entry : resp.trailers().entrySet()) {
                trailersTableModel.addRow(new Object[]{entry.getKey(), entry.getValue()});
            }
        }));
    }

    private static String decodeResponse(Descriptor responseType, byte[] bytes) {
        try {
            return ProtoJsonConverter.protobufToJson(responseType, bytes);
        } catch (IOException error) {
            return I18n.get("tool.grpc.warn.decodeFailed", Errors.describeRoot(error));
        }
    }

    private void showCallError(Throwable error) {
        resultStatusBadge.setBadge("ERROR", Badges.Tone.DANGER);
        String detail = Errors.describeRoot(error);
        responseJsonArea.setText(detail);
        statusStrip.error(I18n.get("tool.grpc.call.failed", detail));
    }

    private void cancelActiveCall() {
        Runnable canceller = activeCallCanceller;
        CompletableFuture<GrpcResponse> future = activeFuture;
        if (future == null) {
            return;
        }
        resetCallControls();
        if (canceller != null) {
            canceller.run();
        }
        future.cancel(true);
        statusStrip.info(I18n.get("tool.grpc.call.cancelled"));
    }

    private void resetCallControls() {
        activeFuture = null;
        activeCallCanceller = null;
        invokeBtn.setEnabled(true);
        cancelBtn.setEnabled(false);
        statusBadge.setText(I18n.get("tool.grpc.status.idle"));
    }

    private void clearResults() {
        resultStatusBadge.setBadge(I18n.get("tool.grpc.status.none"), Badges.Tone.NEUTRAL);
        durationLabel.setText("");
        responseJsonArea.setText("");
        streamTableModel.setRowCount(0);
        trailersTableModel.setRowCount(0);
    }

    @Override
    public void closeResources() {
        cancelActiveCall();
        invoker.close();
    }
}
