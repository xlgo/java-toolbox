package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.feature.network.application.OpenApiRequestExecutor;
import com.aqishi.toolbox.feature.network.domain.OpenApiService;
import com.aqishi.toolbox.feature.network.domain.OpenApiSpec;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.catalog.LazyToolPanel;
import com.aqishi.toolbox.ui.MainFrame;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.List;

/**
 * OpenAPI / Swagger 接口工作台。
 * 支持 OpenAPI 3.x / Swagger 2.0 规范解析、分组导航、全局 Bearer Token、参数调试、cURL 导出与 HTTP 客户端联动。
 */
public class OpenApiPanel extends ToolPanel implements ManagedResourceOwner {

    private volatile OpenApiService service;
    private OpenApiSpec currentSpec;

    // 顶部导入与源数据组件
    private JTextField urlInput;
    private JTextArea specArea;

    // 左侧导航
    private JTextField searchField;
    private DefaultListModel<OpenApiSpec.ApiEndpoint> endpointListModel;
    private JList<OpenApiSpec.ApiEndpoint> endpointList;
    private List<OpenApiSpec.ApiEndpoint> allEndpoints = new ArrayList<>();

    // 右侧调试工作区
    private JComboBox<String> serverCombo;
    private JTextField globalTokenField;
    private JLabel methodLabel;
    private JTextField pathField;
    private JButton sendBtn;
    private JButton cancelBtn;
    private SwingWorker<String[], Void> requestWorker;
    private JButton copyCurlBtn;
    private JTabbedPane detailTabs;

    // 参数表格 (Type, Name, Required, Value, Description)
    private DefaultTableModel paramsTableModel;
    private JTable paramsTable;

    // 请求体与响应
    private JTextArea requestBodyArea;
    private JTextArea responseBodyArea;
    private JTextArea responseHeadersArea;
    private JLabel statusLabel;
    /** 导入卡片内的常驻状态条：加载/解析/复制等轻量反馈一律内联，不弹对话框 */
    private JLabel importStatusLabel;
    private JTextArea docSummaryArea;
    private StatusStrip statusStrip;

    public OpenApiPanel() {
        this(ToolCatalog.OPENAPI_WORKBENCH, null);
    }

    public OpenApiPanel(OpenApiService service) {
        this(ToolCatalog.OPENAPI_WORKBENCH, Objects.requireNonNull(service, "service"));
    }

    public OpenApiPanel(ToolDescriptor descriptor, OpenApiService service) {
        super(Objects.requireNonNull(descriptor, "descriptor"));
        this.service = service;
    }

    private OpenApiService getService() {
        OpenApiService s = this.service;
        if (s == null) {
            synchronized (this) {
                s = this.service;
                if (s == null) {
                    s = new OpenApiService();
                    this.service = s;
                }
            }
        }
        return s;
    }

    @Override
    public void closeResources() {
        Runnable close = () -> {
            if (requestWorker != null) requestWorker.cancel(true);
        };
        if (SwingUtilities.isEventDispatchThread()) close.run();
        else SwingUtilities.invokeLater(close);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        // ================= 1. 顶部规范导入卡片 =================
        Card importCard = Card.collapsible(I18n.get("tool.openapi.import.title", "导入 OpenAPI / Swagger 规范"));

        urlInput = Fields.mono("http://localhost:8080/v3/api-docs");
        urlInput.putClientProperty("JTextField.placeholderText", "http://localhost:8080/v3/api-docs");

        JButton fetchBtn = Buttons.primary(I18n.get("tool.openapi.btn.fetch", "抓取在线规范"));
        JButton parseBtn = Buttons.secondary(I18n.get("tool.openapi.btn.parse", "解析文本规范"));
        JButton sampleBtn = Buttons.secondary(I18n.get("tool.openapi.btn.sample", "加载示例"));
        JButton fileBtn = Buttons.ghost(I18n.get("tool.openapi.btn.file", "从文件读取"));

        fetchBtn.addActionListener(e -> fetchRemote());
        parseBtn.addActionListener(e -> parseCurrentText());
        sampleBtn.addActionListener(e -> loadSample());
        fileBtn.addActionListener(e -> chooseFile());

        JPanel urlBar = Layouts.box(Tokens.SPACE_SM, 0);
        urlBar.add(urlInput, BorderLayout.CENTER);
        urlBar.add(Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, fetchBtn, fileBtn, sampleBtn, parseBtn), BorderLayout.EAST);

        specArea = Fields.area(4, 30);
        specArea.setText(OpenApiService.SAMPLE_SPEC);
        CodeEditor specEditor = CodeEditor.wrap(specArea, false)
                .enableFileDrop(2_000_000, msg -> showImportStatus(msg, true));

        FormGrid importGrid = new FormGrid();
        importGrid.row(I18n.get("tool.openapi.label.url", "文档 URL"), urlBar);
        importGrid.row(I18n.get("tool.openapi.label.spec", "规范原文 (JSON / YAML)"), specEditor);

        importStatusLabel = Fields.caption(I18n.get("tool.openapi.status.ready"));
        importCard.setContent(importGrid);
        importCard.setFooter(importStatusLabel);

        // ================= 2. 主体区：左侧 API 列表 + 右侧调试工作区 =================
        // ----- 左侧：端点导航 -----
        searchField = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filterEndpoints(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filterEndpoints(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filterEndpoints(); }
        });

        endpointListModel = new DefaultListModel<>();
        endpointList = new JList<>(endpointListModel);
        endpointList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        endpointList.setCellRenderer(new EndpointCellRenderer());
        endpointList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                onEndpointSelected(endpointList.getSelectedValue());
            }
        });

        Card listCard = Card.flush(I18n.get("tool.openapi.endpoints.title", "API 端点列表"));
        JPanel listBody = Layouts.box(0, Tokens.SPACE_SM);
        listBody.add(searchField, BorderLayout.NORTH);
        listBody.add(Fields.scroll(endpointList), BorderLayout.CENTER);
        listCard.setContent(listBody);

        // ----- 右侧：详情与调试工作区 -----
        Card workCard = Card.flush(I18n.get("tool.openapi.workbench.title", "接口调试与详情"));
        JPanel workBody = Layouts.box(0, Tokens.SPACE_SM);

        serverCombo = Fields.combo(new String[]{"https://httpbin.org"}, 180);
        serverCombo.setEditable(true);
        globalTokenField = Fields.mono("");
        globalTokenField.putClientProperty("JTextField.placeholderText", I18n.get("network.kit.authToken") + "...");

        methodLabel = new JLabel("GET");
        methodLabel.setFont(Tokens.fontBodyStrong());
        methodLabel.setForeground(Tokens.accent());
        methodLabel.setBorder(BorderFactory.createEmptyBorder(0, Tokens.SPACE_SM, 0, Tokens.SPACE_SM));

        pathField = Fields.mono("/get");
        pathField.setEditable(false);

        sendBtn = Buttons.primary(I18n.get("tool.openapi.btn.send", "发送请求"), WorkbenchIcons.play());
        sendBtn.addActionListener(e -> sendApiRequest());
        cancelBtn = Buttons.secondary(I18n.get("tool.openapi.btn.cancel"), WorkbenchIcons.stop());
        cancelBtn.setEnabled(false);
        cancelBtn.addActionListener(e -> {
            if (requestWorker != null) requestWorker.cancel(true);
        });

        copyCurlBtn = Buttons.secondary(I18n.get("tool.openapi.btn.curl", "复制 cURL"), WorkbenchIcons.copy());
        copyCurlBtn.addActionListener(e -> copyCurl());

        JButton openInHttpBtn = Buttons.ghost(I18n.get("network.kit.openInHttp"));
        openInHttpBtn.addActionListener(e -> openInHttpClient());

        JPanel addressLeft = Layouts.box(Tokens.SPACE_XS, 0);
        addressLeft.add(serverCombo, BorderLayout.WEST);
        addressLeft.add(methodLabel, BorderLayout.CENTER);

        JPanel addressBar = Layouts.box(Tokens.SPACE_SM, 0);
        addressBar.add(addressLeft, BorderLayout.WEST);
        addressBar.add(pathField, BorderLayout.CENTER);
        addressBar.add(Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                sendBtn, cancelBtn, copyCurlBtn, openInHttpBtn), BorderLayout.EAST);

        FormGrid topControls = new FormGrid();
        topControls.fullRow(addressBar);
        topControls.row(I18n.get("network.kit.authToken"), globalTokenField);

        // 选项卡：参数、请求体、响应、文档
        detailTabs = new JTabbedPane();

        // Tab 1: 请求参数
        String[] colNames = {"In", "Name", "Required", "Value", "Type"};
        paramsTableModel = new DefaultTableModel(colNames, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 3;
            }
        };
        paramsTable = new JTable(paramsTableModel);
        Tables.style(paramsTable);
        detailTabs.addTab(I18n.get("tool.openapi.tab.params", "请求参数"), Fields.scroll(paramsTable));

        // Tab 2: 请求体
        requestBodyArea = Fields.area(8, 30);
        JButton formatJsonBtn = Buttons.snug(I18n.get("network.kit.beautify"));
        formatJsonBtn.addActionListener(e -> {
            try {
                requestBodyArea.setText(JsonFormatter.pretty(requestBodyArea.getText()));
            } catch (Exception ignored) {
                Errors.ignored("请求体不是合法 JSON，保持原文不格式化", ignored);
            }
        });
        JPanel reqBodyPanel = Layouts.box(0, Tokens.SPACE_XS);
        JPanel reqBodyHeader = Layouts.wrapRow(formatJsonBtn);
        reqBodyPanel.add(reqBodyHeader, BorderLayout.NORTH);
        reqBodyPanel.add(CodeEditor.wrap(requestBodyArea, true), BorderLayout.CENTER);
        detailTabs.addTab(I18n.get("tool.openapi.tab.body", "请求体 (JSON)"), reqBodyPanel);

        // Tab 3: 响应结果
        JPanel respPanel = Layouts.box(0, Tokens.SPACE_SM);
        statusLabel = Fields.caption(I18n.get("tool.openapi.status.ready"));
        responseBodyArea = Fields.output(8, 30);
        responseHeadersArea = Fields.output(4, 30);

        JSplitPane respSplit = Layouts.splitVertical(
                CodeEditor.wrap(responseBodyArea, true),
                CodeEditor.wrap(responseHeadersArea, false), 0.7, 0.7);
        respPanel.add(statusLabel, BorderLayout.NORTH);
        respPanel.add(respSplit, BorderLayout.CENTER);
        detailTabs.addTab(I18n.get("tool.openapi.tab.response", "响应预览"), respPanel);

        // Tab 4: 接口文档摘要
        docSummaryArea = Fields.output(6, 30);
        detailTabs.addTab(I18n.get("tool.openapi.tab.doc", "接口文档"), CodeEditor.wrap(docSummaryArea, false));

        workBody.add(topControls, BorderLayout.NORTH);
        workBody.add(detailTabs, BorderLayout.CENTER);
        workCard.setContent(workBody);

        JSplitPane splitPane = Layouts.splitHorizontal(listCard, workCard, 0.28, 0.28);

        root.add(importCard, BorderLayout.NORTH);
        root.add(splitPane, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        int mask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, mask);
        root.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(ctrlEnter, "openapi.send");
        root.getActionMap().put("openapi.send", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                sendApiRequest();
            }
        });

        // 初始自动解析预设示例
        SwingUtilities.invokeLater(this::parseCurrentText);
        return root;
    }

    /** 内联显示状态，替代加载/解析/复制类弹窗。 */
    private void showImportStatus(String message, boolean error) {
        if (importStatusLabel != null) {
            importStatusLabel.setText(message);
            importStatusLabel.setForeground(error ? Tokens.danger() : Tokens.accent());
            importStatusLabel.setToolTipText(message);
        }
        if (statusStrip != null) {
            if (error) statusStrip.error(message);
            else statusStrip.info(message);
        }
    }

    private void parseCurrentText() {
        try {
            String text = specArea.getText();
            currentSpec = getService().parse(text);
            allEndpoints = currentSpec.getEndpoints();

            serverCombo.removeAllItems();
            for (String s : currentSpec.getServers()) {
                serverCombo.addItem(s);
            }

            filterEndpoints();
            if (!allEndpoints.isEmpty()) {
                endpointList.setSelectedIndex(0);
            }
            showImportStatus(I18n.get("tool.openapi.status.loaded", allEndpoints.size()), false);
        } catch (Exception ex) {
            showImportStatus(I18n.get("tool.openapi.status.parseFailed", Errors.describeRoot(ex)), true);
        }
    }

    private void fetchRemote() {
        String url = urlInput.getText().trim();
        if (url.isEmpty()) return;
        urlInput.setEnabled(false);
        showImportStatus(I18n.get("tool.openapi.status.fetching"), false);
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return getService().fetchRemoteSpec(url);
            }

            @Override
            protected void done() {
                urlInput.setEnabled(true);
                try {
                    String fetched = get();
                    specArea.setText(fetched);
                    parseCurrentText();
                } catch (Exception ex) {
                    showImportStatus(I18n.get("tool.openapi.status.fetchFailed", Errors.describeRoot(ex)), true);
                }
            }
        }.execute();
    }

    private void loadSample() {
        specArea.setText(OpenApiService.SAMPLE_SPEC);
        parseCurrentText();
    }

    private void chooseFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(I18n.get("devtools.open"));
        if (chooser.showOpenDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            try {
                File file = chooser.getSelectedFile();
                byte[] bytes = Files.readAllBytes(file.toPath());
                specArea.setText(new String(bytes, StandardCharsets.UTF_8));
                parseCurrentText();
            } catch (Exception ex) {
                showImportStatus(I18n.get("tool.openapi.status.readFailed", Errors.describeRoot(ex)), true);
            }
        }
    }

    private void filterEndpoints() {
        String query = searchField.getText().trim().toLowerCase(Locale.ROOT);
        endpointListModel.clear();
        for (OpenApiSpec.ApiEndpoint ep : allEndpoints) {
            if (query.isEmpty()
                    || ep.getPath().toLowerCase(Locale.ROOT).contains(query)
                    || ep.getMethod().toLowerCase(Locale.ROOT).contains(query)
                    || (ep.getSummary() != null && ep.getSummary().toLowerCase(Locale.ROOT).contains(query))
                    || (ep.getTag() != null && ep.getTag().toLowerCase(Locale.ROOT).contains(query))) {
                endpointListModel.addElement(ep);
            }
        }
    }

    private void onEndpointSelected(OpenApiSpec.ApiEndpoint ep) {
        if (ep == null) return;
        methodLabel.setText(ep.getMethod());
        pathField.setText(ep.getPath());

        paramsTableModel.setRowCount(0);
        for (OpenApiSpec.Parameter p : ep.getParameters()) {
            paramsTableModel.addRow(new Object[]{
                    p.getIn(),
                    p.getName(),
                    p.isRequired() ? "*" : "-",
                    p.getExample() != null ? p.getExample() : "",
                    p.getType() + (p.getDescription() != null && !p.getDescription().isEmpty() ? " - " + p.getDescription() : "")
            });
        }

        requestBodyArea.setText(ep.getRequestBodyExample() != null ? ep.getRequestBodyExample() : "");
        requestBodyArea.setCaretPosition(0);

        StringBuilder doc = new StringBuilder();
        doc.append("[").append(ep.getMethod()).append("] ").append(ep.getPath()).append("\n");
        if (ep.getSummary() != null && !ep.getSummary().isEmpty()) {
            doc.append("Summary: ").append(ep.getSummary()).append("\n");
        }
        if (ep.getDescription() != null && !ep.getDescription().isEmpty()) {
            doc.append("Description: ").append(ep.getDescription()).append("\n");
        }
        doc.append("Tag: ").append(ep.getTag()).append("\n\n");
        doc.append("--- Responses ---\n");
        for (OpenApiSpec.ResponseItem r : ep.getResponses()) {
            doc.append("- HTTP ").append(r.getStatusCode()).append(": ").append(r.getDescription()).append("\n");
        }
        docSummaryArea.setText(doc.toString());
        docSummaryArea.setCaretPosition(0);
    }

    private record PreparedRequest(
            OpenApiSpec.ApiEndpoint endpoint,
            String baseUrl,
            Map<String, String> pathParams,
            Map<String, String> queryParams,
            Map<String, String> headers,
            String body) {
    }

    private PreparedRequest prepareRequest() {
        OpenApiSpec.ApiEndpoint ep = endpointList.getSelectedValue();
        if (ep == null) return null;
        if (paramsTable.isEditing() && !paramsTable.getCellEditor().stopCellEditing()) return null;

        String baseUrl = String.valueOf(serverCombo.getSelectedItem());
        Map<String, String> pathParams = new LinkedHashMap<>();
        Map<String, String> queryParams = new LinkedHashMap<>();
        Map<String, String> headers = new LinkedHashMap<>();

        for (int i = 0; i < paramsTableModel.getRowCount(); i++) {
            String in = String.valueOf(paramsTableModel.getValueAt(i, 0));
            String name = String.valueOf(paramsTableModel.getValueAt(i, 1));
            String val = String.valueOf(paramsTableModel.getValueAt(i, 3));
            if (val == null || val.trim().isEmpty()) continue;
            if ("path".equalsIgnoreCase(in)) {
                pathParams.put(name, val.trim());
            } else if ("query".equalsIgnoreCase(in)) {
                queryParams.put(name, val.trim());
            } else if ("header".equalsIgnoreCase(in)) {
                headers.put(name, val.trim());
            }
        }

        String globalToken = globalTokenField == null ? "" : globalTokenField.getText().trim();
        if (!globalToken.isEmpty()
                && headers.keySet().stream().noneMatch("Authorization"::equalsIgnoreCase)) {
            headers.put("Authorization", globalToken.startsWith("Bearer ") ? globalToken : "Bearer " + globalToken);
        }

        String body = requestBodyArea.getText();
        if (body != null && !body.trim().isEmpty()) {
            if (headers.keySet().stream().noneMatch("Content-Type"::equalsIgnoreCase)) {
                headers.put("Content-Type", ep.getRequestContentType() != null ? ep.getRequestContentType() : "application/json");
            }
        }
        return new PreparedRequest(ep, baseUrl, pathParams, queryParams, headers, body);
    }

    private void sendApiRequest() {
        PreparedRequest req = prepareRequest();
        if (req == null) return;

        sendBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        statusLabel.setText(I18n.get("tool.openapi.status.sending"));
        if (statusStrip != null) statusStrip.info(I18n.get("tool.openapi.status.sending"));
        long start = System.currentTimeMillis();

        requestWorker = new SwingWorker<String[], Void>() {
            @Override
            protected String[] doInBackground() throws Exception {
                String fullUrl = getService().buildRequestUrl(
                        req.baseUrl(), req.endpoint().getPath(), req.pathParams(), req.queryParams());
                var response = new OpenApiRequestExecutor().execute(
                        fullUrl, req.endpoint().getMethod(), req.headers(), req.body());
                StringBuilder responseHeaders = new StringBuilder();
                response.headers().forEach((name, values) -> responseHeaders.append(name).append(": ")
                        .append(String.join(", ", values)).append("\n"));
                return new String[]{String.valueOf(response.status()), response.body(), responseHeaders.toString()};
            }

            @Override
            protected void done() {
                sendBtn.setEnabled(true);
                cancelBtn.setEnabled(false);
                requestWorker = null;
                if (isCancelled()) {
                    statusLabel.setText(I18n.get("tool.openapi.status.cancelled"));
                    if (statusStrip != null) statusStrip.neutral(I18n.get("tool.openapi.status.cancelled"));
                    return;
                }
                long cost = System.currentTimeMillis() - start;
                try {
                    String[] result = get();
                    int code = Integer.parseInt(result[0]);
                    String msg = I18n.get("tool.openapi.status.response", code, cost);
                    statusLabel.setText(msg);
                    if (code >= 200 && code < 300) {
                        statusLabel.setForeground(Tokens.success());
                        if (statusStrip != null) statusStrip.success(msg);
                    } else {
                        statusLabel.setForeground(Tokens.danger());
                        if (statusStrip != null) statusStrip.warn(msg);
                    }
                    String prettyBody;
                    try {
                        prettyBody = JsonFormatter.pretty(result[1]);
                    } catch (Exception ex) {
                        prettyBody = result[1];
                    }
                    responseBodyArea.setText(prettyBody);
                    responseBodyArea.setCaretPosition(0);
                    responseHeadersArea.setText(result[2]);
                    if (detailTabs != null && detailTabs.getTabCount() > 2) {
                        detailTabs.setSelectedIndex(2);
                    }
                } catch (Exception ex) {
                    String err = I18n.get("tool.openapi.status.failed", Errors.describeRoot(ex));
                    statusLabel.setText(err);
                    statusLabel.setForeground(Tokens.danger());
                    if (statusStrip != null) statusStrip.error(err);
                }
            }
        };
        requestWorker.execute();
    }

    private void copyCurl() {
        PreparedRequest req = prepareRequest();
        if (req == null) return;
        String curl = getService().buildCurl(
                req.baseUrl(), req.endpoint(), req.pathParams(), req.queryParams(), req.headers(), req.body());
        UIUtils.copyToClipboard(curl);
        showImportStatus(I18n.get("tool.openapi.status.curlCopied"), false);
    }

    private void openInHttpClient() {
        PreparedRequest req = prepareRequest();
        if (req == null) return;
        MainFrame mainFrame = MainFrame.getMainFrame(endpointList);
        if (mainFrame == null) return;
        String curl = getService().buildCurl(
                req.baseUrl(), req.endpoint(), req.pathParams(), req.queryParams(), req.headers(), req.body());
        mainFrame.selectTool(ToolCatalog.HTTP_CLIENT.getId());
        ToolPanel target = mainFrame.findTool(ToolCatalog.HTTP_CLIENT.getId());
        if (target instanceof LazyToolPanel lazy) {
            target = lazy.resolveDelegate();
        }
        if (target != null) {
            target.receivePayload(curl, getName());
        }
    }

    /**
     * 自定义端点列表渲染器：采用 Tokens 语义色适配浅/深色主题。
     */
    private static class EndpointCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof OpenApiSpec.ApiEndpoint ep) {
                String method = ep.getMethod();
                String summary = ep.getSummary();
                setText(String.format("[%s] %s%s", method, ep.getPath(),
                        (summary != null && !summary.isEmpty() ? " - " + summary : "")));
                if (!isSelected) {
                    if ("GET".equalsIgnoreCase(method)) {
                        setForeground(Tokens.success());
                    } else if ("POST".equalsIgnoreCase(method)) {
                        setForeground(Tokens.accent());
                    } else if ("PUT".equalsIgnoreCase(method) || "PATCH".equalsIgnoreCase(method)) {
                        setForeground(Tokens.warning());
                    } else if ("DELETE".equalsIgnoreCase(method)) {
                        setForeground(Tokens.danger());
                    }
                }
            }
            return this;
        }
    }
}
