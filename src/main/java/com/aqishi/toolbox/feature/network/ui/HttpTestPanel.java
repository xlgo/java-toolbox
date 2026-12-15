package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.application.OpenApiRequestExecutor;
import com.aqishi.toolbox.feature.network.domain.CurlCommand;
import com.aqishi.toolbox.feature.network.domain.HttpWorkspace;
import com.aqishi.toolbox.feature.network.ssh.domain.RemoteEndpoint;
import com.aqishi.toolbox.feature.network.ssh.domain.SshConnectionConfig;
import com.aqishi.toolbox.feature.network.ssh.infra.SshConfigStore;
import com.aqishi.toolbox.feature.network.ssh.infra.SshTunnelBridge;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.infra.secrets.SecretStore;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.FormatUtils;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TableModelEvent;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.File;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 轻量级 HTTP 接口测试面板。
 * 支持常见 HTTP 方法、Query 参数双向同步表、请求集合与环境变量、SSH 隧道与无弹窗状态反馈。
 */
public class HttpTestPanel extends ToolPanel implements ManagedResourceOwner {

    private JComboBox<String> methodBox;
    private JTextField urlField;
    private JButton sendBtn;
    private JButton cancelBtn;
    private SwingWorker<ResponseData, Void> requestWorker;
    private HttpBodyEditor bodyEditor;
    private final java.util.concurrent.atomic.AtomicLong uploadedBytes = new java.util.concurrent.atomic.AtomicLong();
    private javax.swing.Timer uploadTimer;
    private JButton browseBtn;
    private JCheckBox useSshCheck;
    private JComboBox<SshConnectionConfig> sshCombo;

    private DefaultTableModel queryTableModel;
    private JTable queryTable;
    private boolean syncingQuery;
    private JTextArea reqHeadersArea;
    private JTextArea reqBodyArea;

    private JTabbedPane respTabs;
    private Badges.BadgeLabel httpStatusBadge;
    private StatusStrip statusStrip;
    private JTextArea respBodyArea;
    private JTextArea respHeadersArea;

    private JButton copyRespBtn;
    private JButton saveRespBtn;
    private volatile SshTunnelBridge.BridgeResult activeSshBridge;

    private final SecretStore workspaceSecrets;
    private HttpWorkspaceBar workspace;
    private String requestName = "";
    private boolean requestFavorite;
    private final Runnable sshConfigListener = this::refreshSshConfigs;
    private final SecretStore.Listener workspaceLockListener = state -> {
        if (state != SecretStore.Status.UNLOCKED) SwingUtilities.invokeLater(() -> {
            if (workspace == null) return;
            if (requestWorker != null) requestWorker.cancel(true);
            requestName = "";
            requestFavorite = false;
            urlField.setText("");
            syncQueryTableFromUrl();
            reqHeadersArea.setText("");
            reqBodyArea.setText("");
            respBodyArea.setText("");
            respHeadersArea.setText("");
            copyRespBtn.setEnabled(false);
            if (saveRespBtn != null) saveRespBtn.setEnabled(false);
            if (httpStatusBadge != null) httpStatusBadge.setBadge(I18n.get("ui.http.ready"), Badges.Tone.NEUTRAL);
            statusStrip.neutral(I18n.get("ui.http.ready"));
            if (bodyEditor != null) bodyEditor.apply(com.aqishi.toolbox.feature.network.domain.HttpBody.raw());
        });
    };

    public HttpTestPanel() {
        this(SecretStore.disabled());
    }

    public HttpTestPanel(SecretStore secrets) {
        super(ToolCatalog.HTTP_CLIENT);
        this.workspaceSecrets = secrets;
    }

    private HttpWorkspace.Request captureRequest() {
        return new HttpWorkspace.Request(
                requestName,
                (String) methodBox.getSelectedItem(),
                urlField.getText(),
                reqHeadersArea.getText(),
                reqBodyArea.getText(),
                requestFavorite,
                bodyEditor == null ? com.aqishi.toolbox.feature.network.domain.HttpBody.raw() : bodyEditor.snapshot());
    }

    private void applyRequest(HttpWorkspace.Request r) {
        requestName = r.name();
        requestFavorite = r.favorite();
        methodBox.setSelectedItem(r.method());
        urlField.setText(r.url());
        syncQueryTableFromUrl();
        reqHeadersArea.setText(r.headers());
        reqBodyArea.setText(r.body());
        if (bodyEditor != null) bodyEditor.apply(r.bodySpec());
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("ui.http.ready"));

        methodBox = Fields.combo(new String[]{"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"}, 104);
        methodBox.getAccessibleContext().setAccessibleName(I18n.get("callback.mock.requestMethod"));
        urlField = Fields.mono("https://httpbin.org/get");
        urlField.getAccessibleContext().setAccessibleName(I18n.get("tool.netdiag.label.url"));
        urlField.addActionListener(e -> {
            if (sendBtn.isEnabled()) sendBtn.doClick();
        });

        sendBtn = Buttons.primary(I18n.get("ui.http.send"), WorkbenchIcons.play());
        sendBtn.setToolTipText(I18n.get("ui.http.sendHint"));
        sendBtn.addActionListener(e -> sendRequest());
        cancelBtn = Buttons.snug(I18n.get("devtools.cancel"), WorkbenchIcons.stop());
        cancelBtn.setToolTipText(I18n.get("tool.openapi.btn.cancel"));
        cancelBtn.setEnabled(false);
        cancelBtn.addActionListener(e -> {
            if (requestWorker != null) requestWorker.cancel(true);
        });

        JMenuItem importCurlBtn = new JMenuItem(I18n.get("ui.http.importCurl"));
        importCurlBtn.addActionListener(e -> importCurl());
        JMenuItem exportCurlBtn = new JMenuItem(I18n.get("ui.http.exportCurl"));
        exportCurlBtn.addActionListener(e -> exportCurl());

        browseBtn = Buttons.secondary(I18n.get("ui.http.browser"));
        browseBtn.addActionListener(e -> openInBrowser());
        JPopupMenu requestMenu = new JPopupMenu();
        requestMenu.add(importCurlBtn);
        requestMenu.add(exportCurlBtn);
        requestMenu.addSeparator();
        JMenuItem browserItem = new JMenuItem(browseBtn.getText());
        browserItem.addActionListener(e -> browseBtn.doClick());
        requestMenu.add(browserItem);
        JButton more = Buttons.snug(I18n.get("ui.actions.more"));
        more.addActionListener(e -> requestMenu.show(more, 0, more.getHeight()));

        JPanel urlRow = Layouts.box(Tokens.SPACE_SM, 0);
        urlRow.add(methodBox, BorderLayout.WEST);
        urlRow.add(urlField, BorderLayout.CENTER);

        useSshCheck = Fields.check(I18n.get("ui.http.ssh"), false);
        urlRow.add(useSshCheck, BorderLayout.EAST);
        List<SshConnectionConfig> sshList = SshConfigStore.getInstance().getAll();
        sshCombo = Fields.combo(sshList.toArray(new SshConnectionConfig[0]));
        sshCombo.getAccessibleContext().setAccessibleName(useSshCheck.getText());
        sshCombo.setEnabled(false);
        sshCombo.setVisible(false);
        SshConfigStore.getInstance().addChangeListener(sshConfigListener);

        JPanel requestTop = Layouts.box(0, Tokens.SPACE_SM);
        requestTop.setBorder(KitBorders.padding(
                Tokens.SPACE_SM, Tokens.CARD_PADDING, 0, Tokens.CARD_PADDING));
        requestTop.add(urlRow, BorderLayout.CENTER);
        requestTop.add(sshCombo, BorderLayout.SOUTH);

        JTabbedPane reqTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);

        reqHeadersArea = Fields.area(4, 40);
        reqHeadersArea.setText("Content-Type: application/json\nUser-Agent: JavaToolbox/1.2\nAccept: */*");
        reqTabs.addTab(I18n.get("ui.http.requestHeaders"), CodeEditor.wrap(reqHeadersArea, false));

        reqBodyArea = Fields.area(4, 40);
        reqBodyArea.setText("{\n  \"name\": \"toolbox\",\n  \"value\": \"hello\"\n}");
        reqBodyArea.setEnabled(false);
        bodyEditor = new HttpBodyEditor(reqBodyArea);
        reqTabs.addTab(I18n.get("ui.http.requestBody"), bodyEditor);

        reqTabs.addTab(I18n.get("network.kit.queryParams"), buildQueryTab());
        workspace = new HttpWorkspaceBar(workspaceSecrets, this::captureRequest, this::applyRequest);
        reqTabs.addTab(I18n.get("ui.http.collection") + " / " + I18n.get("ui.http.environment"),
                Fields.scrollVertical(workspace));

        JPanel reqBody = Layouts.box(0, Tokens.SPACE_XS);
        reqBody.add(requestTop, BorderLayout.NORTH);
        reqBody.add(reqTabs, BorderLayout.CENTER);

        String requestTitle = I18n.get("ui.http.request");
        Card requestCard = Card.flush(requestTitle).setCollapsible(true);
        workspace.onEnvironmentChange(name ->
                requestCard.setTitle(name.isEmpty() ? requestTitle : requestTitle + " · " + name));
        requestCard.setContent(reqBody);
        requestCard.addHeaderAction(more);
        requestCard.addHeaderAction(cancelBtn);
        requestCard.addHeaderAction(sendBtn);

        methodBox.addActionListener(e -> {
            String method = (String) methodBox.getSelectedItem();
            reqBodyArea.setEnabled(!"GET".equals(method) && !"HEAD".equals(method));
        });

        urlField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { syncQueryTableFromUrl(); }
            @Override public void removeUpdate(DocumentEvent e) { syncQueryTableFromUrl(); }
            @Override public void changedUpdate(DocumentEvent e) { syncQueryTableFromUrl(); }
        });
        syncQueryTableFromUrl();

        // ===== 响应卡片 =====
        httpStatusBadge = Badges.neutral(I18n.get("ui.http.ready"));

        copyRespBtn = Buttons.snug(I18n.get("kit.editor.copy"), WorkbenchIcons.copy());
        copyRespBtn.setToolTipText(I18n.get("ui.http.copyResponse"));
        copyRespBtn.setEnabled(false);

        saveRespBtn = Buttons.snug(I18n.get("tool.socketdebug.log.save"), WorkbenchIcons.download());
        saveRespBtn.setToolTipText(I18n.get("network.kit.saveResponse"));
        saveRespBtn.setEnabled(false);
        saveRespBtn.addActionListener(e -> saveResponse());

        respTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        respBodyArea = Fields.output(10, 40);
        respTabs.addTab(I18n.get("ui.http.responseBody"), CodeEditor.wrap(respBodyArea, true));

        respHeadersArea = Fields.output(10, 40);
        respTabs.addTab(I18n.get("ui.http.responseHeaders"), CodeEditor.wrap(respHeadersArea, false));

        Buttons.bindCopy(copyRespBtn, () -> selectedResponse().getText(), statusStrip);
        respTabs.addChangeListener(e -> updateResponseActions());
        Card responseCard = Card.flush(I18n.get("ui.http.response")).setCollapsible(true);
        responseCard.addHeaderStatus(httpStatusBadge);
        responseCard.addHeaderAction(saveRespBtn);
        responseCard.addHeaderAction(copyRespBtn);
        responseCard.setContent(respTabs);
        root.add(requestAndResponse(requestCard, responseCard), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        root.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke("ctrl ENTER"), "sendRequest");
        root.getActionMap().put("sendRequest", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                if (sendBtn.isEnabled()) sendBtn.doClick();
            }
        });
        workspaceSecrets.addListener(workspaceLockListener);
        return root;
    }

    private JPanel requestAndResponse(Card request, Card response) {
        // Keep both action bars accessible. Collapsing a card gives its space to the other editor
        // even in a horizontal split, where a collapsed full-height column would waste half the view.
        JPanel holder = Layouts.box(0, Tokens.SPACE_MD);
        JSplitPane split = Layouts.adaptiveSplit(request, response, 880, 0.54, 0.59);
        holder.add(split);
        Runnable sizeCards = () -> {
            int sshHeight = useSshCheck.isSelected() ? Tokens.CONTROL_HEIGHT + Tokens.SPACE_SM : 0;
            request.setMinimumSize(request.isCollapsed() ? null : new Dimension(390, 250 + sshHeight));
            response.setMinimumSize(response.isCollapsed() ? null : new Dimension(360, 154));
        };
        sizeCards.run();
        useSshCheck.addItemListener(e -> {
            boolean enabled = useSshCheck.isSelected();
            sshCombo.setEnabled(enabled);
            sshCombo.setVisible(enabled);
            sizeCards.run();
            if (!enabled) releaseSshBridge();
        });
        Runnable arrange = () -> {
            holder.removeAll();
            sizeCards.run();
            if (request.isCollapsed() || response.isCollapsed()) {
                holder.add(request, request.isCollapsed() ? BorderLayout.NORTH : BorderLayout.CENTER);
                holder.add(response, response.isCollapsed() ? BorderLayout.SOUTH : BorderLayout.CENTER);
                // Ask the adaptive split to restore its last ratio when it is mounted again.
                split.setSize(0, 0);
            } else {
                split.setLeftComponent(request);
                split.setRightComponent(response);
                holder.add(split);
            }
            holder.revalidate();
            holder.repaint();
        };
        request.addCollapseListener(collapsed -> arrange.run());
        response.addCollapseListener(collapsed -> arrange.run());
        return holder;
    }

    private JComponent buildQueryTab() {
        queryTableModel = new DefaultTableModel(new Object[]{
                I18n.get("codec.kit.url.colEnable"),
                I18n.get("codec.kit.url.colKey"),
                I18n.get("codec.kit.url.colValue")
        }, 0) {
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 0 ? Boolean.class : String.class;
            }
        };
        queryTable = new JTable(queryTableModel);
        Tables.style(queryTable);
        queryTable.putClientProperty("terminateEditOnFocusLost", true);
        queryTable.getColumnModel().getColumn(0).setMaxWidth(60);

        queryTableModel.addTableModelListener(e -> {
            if (!syncingQuery && (e.getType() == TableModelEvent.UPDATE
                    || e.getType() == TableModelEvent.INSERT
                    || e.getType() == TableModelEvent.DELETE)) {
                syncUrlFromQueryTable();
            }
        });

        JButton addParamBtn = Buttons.snug(I18n.get("codec.kit.url.addParam"));
        addParamBtn.addActionListener(e -> {
            queryTableModel.addRow(new Object[]{Boolean.TRUE, "key", "value"});
            int row = queryTable.convertRowIndexToView(queryTableModel.getRowCount() - 1);
            queryTable.changeSelection(row, 1, false, false);
            if (queryTable.editCellAt(row, 1)) {
                Component editor = queryTable.getEditorComponent();
                editor.requestFocusInWindow();
                if (editor instanceof JTextField text) text.selectAll();
            }
        });
        JButton removeParamBtn = Buttons.snug(I18n.get("codec.kit.url.removeParam"));
        removeParamBtn.setEnabled(false);
        queryTable.getSelectionModel().addListSelectionListener(
                e -> removeParamBtn.setEnabled(queryTable.getSelectedRow() >= 0));
        removeParamBtn.addActionListener(e -> {
            int row = queryTable.getSelectedRow();
            if (row >= 0) {
                if (queryTable.isEditing() && queryTable.getCellEditor() != null) {
                    queryTable.getCellEditor().stopCellEditing();
                }
                queryTableModel.removeRow(queryTable.convertRowIndexToModel(row));
            }
        });

        JPanel panel = Layouts.box(0, Tokens.SPACE_XS);
        JPanel actions = Layouts.wrapRow(Tokens.SPACE_XS, Tokens.SPACE_XS, addParamBtn, removeParamBtn);
        actions.setBorder(KitBorders.padding(
                Tokens.SPACE_XS, Tokens.CARD_PADDING, 0, Tokens.CARD_PADDING));
        panel.add(actions, BorderLayout.NORTH);
        panel.add(Fields.scroll(queryTable), BorderLayout.CENTER);
        return panel;
    }

    private void syncQueryTableFromUrl() {
        if (syncingQuery || queryTableModel == null) {
            return;
        }
        syncingQuery = true;
        try {
            queryTableModel.setRowCount(0);
            String raw = urlField.getText();
            if (raw == null || raw.isEmpty()) {
                return;
            }
            int qIdx = raw.indexOf('?');
            if (qIdx < 0 || qIdx + 1 >= raw.length()) {
                return;
            }
            String query = raw.substring(qIdx + 1);
            int hashIdx = query.indexOf('#');
            if (hashIdx >= 0) {
                query = query.substring(0, hashIdx);
            }
            for (String pair : query.split("&")) {
                if (pair.isEmpty()) continue;
                int eq = pair.indexOf('=');
                String k = eq >= 0 ? urlDecode(pair.substring(0, eq)) : urlDecode(pair);
                String v = eq >= 0 ? urlDecode(pair.substring(eq + 1)) : "";
                queryTableModel.addRow(new Object[]{Boolean.TRUE, k, v});
            }
        } finally {
            syncingQuery = false;
        }
    }

    private void syncUrlFromQueryTable() {
        if (syncingQuery || urlField == null) {
            return;
        }
        syncingQuery = true;
        try {
            String raw = urlField.getText();
            int qIdx = raw.indexOf('?');
            int hashIdx = raw.indexOf('#');
            String base = qIdx >= 0 ? raw.substring(0, qIdx)
                    : (hashIdx >= 0 ? raw.substring(0, hashIdx) : raw);
            String fragment = hashIdx >= 0 ? raw.substring(hashIdx) : "";

            StringBuilder qs = new StringBuilder();
            for (int i = 0; i < queryTableModel.getRowCount(); i++) {
                boolean enabled = !Boolean.FALSE.equals(queryTableModel.getValueAt(i, 0));
                String key = queryTableModel.getValueAt(i, 1) == null ? "" : queryTableModel.getValueAt(i, 1).toString();
                String val = queryTableModel.getValueAt(i, 2) == null ? "" : queryTableModel.getValueAt(i, 2).toString();
                if (!enabled || key.isEmpty()) continue;
                if (!qs.isEmpty()) qs.append('&');
                qs.append(urlEncode(key)).append('=').append(urlEncode(val));
            }
            urlField.setText(base + (qs.isEmpty() ? "" : "?" + qs) + fragment);
        } finally {
            syncingQuery = false;
        }
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return s;
        }
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    @Override
    public void receivePayload(String payload, String sourceToolId) {
        if (payload == null || payload.isBlank()) {
            return;
        }
        String trimmed = payload.trim();
        if (trimmed.startsWith("curl ")) {
            try {
                parseAndApplyCurl(trimmed);
                if (statusStrip != null) statusStrip.info("cURL loaded from " + sourceToolId);
            } catch (Exception ex) {
                if (statusStrip != null) statusStrip.error(Errors.describeRoot(ex));
            }
        } else {
            urlField.setText(trimmed);
            syncQueryTableFromUrl();
        }
    }

    private void sendRequest() {
        final HttpWorkspace.Request template;
        try {
            template = captureRequest();
        } catch (Exception error) {
            UIUtils.error(getView(), Errors.describeRoot(error));
            return;
        }
        final HttpWorkspace.Request resolved;
        try {
            resolved = workspace.resolve(template, false);
        } catch (Exception error) {
            UIUtils.error(getView(), Errors.describeRoot(error));
            return;
        }
        String urlStr = resolved.url().trim();
        if (urlStr.isEmpty()) {
            statusStrip.warn("URL required");
            UIUtils.error(getView(), "请输入有效的请求 URL！");
            return;
        }
        final java.util.function.UnaryOperator<String> redactError;
        try {
            redactError = workspace.errorRedactor();
        } catch (Exception error) {
            UIUtils.error(getView(), Errors.describeRoot(error));
            return;
        }
        if (resolved.bodySpec().mode() != com.aqishi.toolbox.feature.network.domain.HttpBody.Mode.RAW
                && ("GET".equals(resolved.method()) || "HEAD".equals(resolved.method()))) {
            UIUtils.error(getView(), I18n.get("upload.method"));
            return;
        }

        sendBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        methodBox.setEnabled(false);
        copyRespBtn.setEnabled(false);
        saveRespBtn.setEnabled(false);
        httpStatusBadge.setBadge("...", Badges.Tone.WARNING);
        statusStrip.info(I18n.get("devtools.working"));
        respBodyArea.setText("");
        respHeadersArea.setText("");

        String method = (String) methodBox.getSelectedItem();
        String headersText = resolved.headers();
        String bodyText = resolved.body();
        uploadedBytes.set(0);
        uploadTimer = new javax.swing.Timer(200, e -> {
            if (uploadedBytes.get() > 0) {
                String p = I18n.get("upload.progress", FormatUtils.bytes(uploadedBytes.get()));
                statusStrip.info(p);
            }
        });
        uploadTimer.start();
        workspace.remember(template);
        final boolean sshEnabled = useSshCheck != null && useSshCheck.isSelected();
        final String sshConfigId = sshEnabled && sshCombo.getSelectedItem() != null
                ? ((SshConnectionConfig) sshCombo.getSelectedItem()).getId() : null;
        releaseSshBridge();

        requestWorker = new SwingWorker<ResponseData, Void>() {
            @Override
            protected ResponseData doInBackground() {
                ResponseData resp = new ResponseData();
                long start = System.currentTimeMillis();
                SshTunnelBridge.BridgeResult requestBridge = null;
                try {
                    URL url = new URL(urlStr);
                    URL requestUrl = url;
                    if (sshEnabled) {
                        requestBridge = bridgeForUrl(url, sshConfigId);
                        requestUrl = localUrl(url, requestBridge);
                    }
                    Map<String, String> headers = new java.util.LinkedHashMap<>();
                    for (String line : headersText.split("\n")) {
                        int colon = line.indexOf(':');
                        if (colon > 0) headers.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
                        else if (!line.isBlank()) throw new IllegalArgumentException(I18n.get("http.workspace.headerLine"));
                    }
                    boolean hasBody = !"GET".equals(method) && !"HEAD".equals(method);
                    var prepared = com.aqishi.toolbox.feature.network.application.HttpBodies.prepare(
                            hasBody ? bodyText : "",
                            hasBody ? resolved.bodySpec() : com.aqishi.toolbox.feature.network.domain.HttpBody.raw(),
                            uploadedBytes::set);
                    if (prepared.contentType() != null) {
                        headers.keySet().removeIf("Content-Type"::equalsIgnoreCase);
                        headers.put("Content-Type", prepared.contentType());
                    }
                    var response = new OpenApiRequestExecutor().executeBody(
                            requestUrl.toString(), method, headers, prepared.publisher(),
                            java.time.Duration.ofSeconds(
                                    resolved.bodySpec().mode() == com.aqishi.toolbox.feature.network.domain.HttpBody.Mode.RAW ? 15 : 300));
                    resp.code = response.status();
                    resp.message = "";
                    StringBuilder responseHeaders = new StringBuilder();
                    response.headers().forEach((key, values) -> responseHeaders.append(key).append(": ")
                            .append(String.join(", ", values)).append("\n"));
                    resp.headers = responseHeaders.toString();
                    resp.body = response.body();
                    resp.sizeBytes = resp.body.getBytes(StandardCharsets.UTF_8).length;
                } catch (Exception ex) {
                    resp.error = redactError.apply(Errors.describeRoot(ex));
                } finally {
                    if (requestBridge != null) requestBridge.close();
                    resp.timeMs = System.currentTimeMillis() - start;
                }
                return resp;
            }

            @Override
            protected void done() {
                try {
                    if (isCancelled()) {
                        httpStatusBadge.setBadge(I18n.get("tool.openapi.status.cancelled"), Badges.Tone.NEUTRAL);
                        statusStrip.neutral(I18n.get("tool.openapi.status.cancelled"));
                        return;
                    }
                    ResponseData resp = get();
                    if (resp.error != null) {
                        httpStatusBadge.setBadge("ERROR", Badges.Tone.DANGER);
                        statusStrip.error(resp.error);
                        respTabs.setSelectedIndex(0);
                        respBodyArea.setText(resp.error);
                    } else {
                        Badges.Tone tone = resp.code >= 200 && resp.code < 300 ? Badges.Tone.SUCCESS
                                : resp.code >= 300 && resp.code < 400 ? Badges.Tone.ACCENT
                                : resp.code >= 400 && resp.code < 500 ? Badges.Tone.WARNING
                                : Badges.Tone.DANGER;
                        httpStatusBadge.setBadge("HTTP " + resp.code, tone);
                        String statusStr = String.format("Status: %d  |  Time: %d ms  |  Size: %s",
                                resp.code, resp.timeMs, FormatUtils.bytes(resp.sizeBytes));
                        statusStrip.setStatus(tone == Badges.Tone.DANGER ? StatusStrip.Level.ERROR
                                : tone == Badges.Tone.WARNING ? StatusStrip.Level.WARN
                                : StatusStrip.Level.SUCCESS, statusStr);
                        respHeadersArea.setText(resp.headers);
                        respHeadersArea.setCaretPosition(0);

                        String rawBody = resp.body.trim();
                        if ((resp.headers != null && resp.headers.toLowerCase().contains("application/json"))
                                || (rawBody.startsWith("{") && rawBody.endsWith("}"))
                                || (rawBody.startsWith("[") && rawBody.endsWith("]"))) {
                            try {
                                com.fasterxml.jackson.databind.ObjectMapper mapper = Json.prettyMapper();
                                Object json = mapper.readValue(rawBody, Object.class);
                                respBodyArea.setText(mapper.writeValueAsString(json));
                            } catch (Exception e) {
                                try {
                                    respBodyArea.setText(JsonFormatter.pretty(rawBody));
                                } catch (Exception ex) {
                                    respBodyArea.setText(rawBody);
                                }
                            }
                        } else {
                            respBodyArea.setText(rawBody);
                        }
                        respBodyArea.setCaretPosition(0);
                    }
                } catch (Exception ex) {
                    httpStatusBadge.setBadge("ERROR", Badges.Tone.DANGER);
                    statusStrip.error(Errors.describeRoot(ex));
                    respTabs.setSelectedIndex(0);
                    respBodyArea.setText(ex.getMessage());
                } finally {
                    updateResponseActions();
                    sendBtn.setEnabled(true);
                    cancelBtn.setEnabled(false);
                    requestWorker = null;
                    if (uploadTimer != null) uploadTimer.stop();
                    methodBox.setEnabled(true);
                }
            }
        };
        requestWorker.execute();
    }

    private JTextArea selectedResponse() {
        return respTabs.getSelectedIndex() == 1 ? respHeadersArea : respBodyArea;
    }

    private void updateResponseActions() {
        boolean hasContent = selectedResponse().getDocument().getLength() > 0;
        copyRespBtn.setEnabled(hasContent);
        saveRespBtn.setEnabled(hasContent);
    }

    private void saveResponse() {
        String content = selectedResponse().getText();
        if (content == null || content.isEmpty()) {
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File(selectedResponse() == respHeadersArea ? "headers.txt" : "response.txt"));
        if (chooser.showSaveDialog(getView()) == JFileChooser.APPROVE_OPTION) {
            try {
                Files.writeString(chooser.getSelectedFile().toPath(), content, StandardCharsets.UTF_8);
                statusStrip.success(chooser.getSelectedFile().getAbsolutePath());
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }

    private void openInBrowser() {
        final String urlStr;
        try {
            urlStr = workspace.resolve(captureRequest(), false).url().trim();
        } catch (Exception error) {
            UIUtils.error(getView(), Errors.describeRoot(error));
            return;
        }
        if (urlStr.isEmpty()) {
            UIUtils.error(getView(), "请输入有效的请求 URL！");
            return;
        }
        SshTunnelBridge.BridgeResult bridge = null;
        try {
            URL url = new URL(urlStr);
            URL browserUrl = url;
            if (useSshCheck != null && useSshCheck.isSelected()) {
                SshConnectionConfig sshConfig = (SshConnectionConfig) sshCombo.getSelectedItem();
                if (sshConfig == null) throw new IllegalArgumentException("请选择用于隧道的 SSH 服务器配置");
                releaseSshBridge();
                bridge = bridgeForUrl(url, sshConfig.getId());
                browserUrl = localUrl(url, bridge);
                activeSshBridge = bridge;
            }
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(browserUrl.toURI());
            }
            statusStrip.info(browserUrl.toString());
        } catch (Exception error) {
            if (bridge != null) bridge.close();
            UIUtils.error(getView(), "打开浏览器失败:\n" + error.getMessage());
        }
    }

    private SshTunnelBridge.BridgeResult bridgeForUrl(URL url, String sshConfigId) throws Exception {
        if (sshConfigId == null || sshConfigId.trim().isEmpty()) {
            throw new IllegalArgumentException("请选择用于隧道的 SSH 服务器配置");
        }
        String host = url.getHost();
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("URL 中缺少远程主机地址");
        }
        int port = url.getPort();
        if (port < 0) port = "https".equalsIgnoreCase(url.getProtocol()) ? 443 : 80;
        RemoteEndpoint endpoint = new RemoteEndpoint(host, port);
        return SshTunnelBridge.bridge(sshConfigId, endpoint.getHost(), endpoint.getPort());
    }

    private static URL localUrl(URL original, SshTunnelBridge.BridgeResult bridge) throws Exception {
        if (bridge == null || bridge.getLocalPort() <= 0) {
            throw new IllegalStateException("SSH 隧道未返回有效的本地端口");
        }
        URI local = new URI(original.getProtocol(), null, bridge.getLocalHost(), bridge.getLocalPort(),
                original.getPath() == null || original.getPath().isEmpty() ? "/" : original.getPath(),
                original.getQuery(), original.getRef());
        return local.toURL();
    }

    @Override
    public void closeResources() {
        workspaceSecrets.removeListener(workspaceLockListener);
        SwingWorker<ResponseData, Void> worker = requestWorker;
        if (worker != null) worker.cancel(true);
        if (uploadTimer != null) uploadTimer.stop();
        SshConfigStore.getInstance().removeChangeListener(sshConfigListener);
        if (workspace != null) {
            if (SwingUtilities.isEventDispatchThread()) workspace.close();
            else SwingUtilities.invokeLater(workspace::close);
        }
        releaseSshBridge();
    }

    private void releaseSshBridge() {
        SshTunnelBridge.BridgeResult bridge = activeSshBridge;
        activeSshBridge = null;
        if (bridge != null) bridge.close();
    }

    private void refreshSshConfigs() {
        Runnable refresh = () -> {
            if (sshCombo == null) return;
            String selectedId = null;
            SshConnectionConfig selected = (SshConnectionConfig) sshCombo.getSelectedItem();
            if (selected != null) selectedId = selected.getId();
            sshCombo.removeAllItems();
            for (SshConnectionConfig config : SshConfigStore.getInstance().getAll()) sshCombo.addItem(config);
            if (selectedId != null) {
                for (int i = 0; i < sshCombo.getItemCount(); i++) {
                    if (selectedId.equals(sshCombo.getItemAt(i).getId())) {
                        sshCombo.setSelectedIndex(i);
                        break;
                    }
                }
            }
            sshCombo.setEnabled(useSshCheck != null && useSshCheck.isSelected());
        };
        if (SwingUtilities.isEventDispatchThread()) refresh.run();
        else SwingUtilities.invokeLater(refresh);
    }

    private void exportCurl() {
        if (bodyEditor.snapshot().mode() != com.aqishi.toolbox.feature.network.domain.HttpBody.Mode.RAW) {
            statusStrip.warn(I18n.get("upload.curlUnsupported"));
            return;
        }
        String method = (String) methodBox.getSelectedItem();
        String url = urlField.getText().trim();
        String headersText = reqHeadersArea.getText();
        String bodyText = reqBodyArea.getText();

        java.util.List<String> headers = new java.util.ArrayList<>();
        for (String line : headersText.split("\n")) {
            if (!line.trim().isEmpty()) {
                headers.add(line.trim());
            }
        }
        boolean hasBody = (!"GET".equals(method) && !"HEAD".equals(method))
                && bodyText != null && !bodyText.trim().isEmpty();
        CurlCommand curl = new CurlCommand(method, url, headers, hasBody ? bodyText : "");

        UIUtils.copyToClipboard(curl.toShell());
        statusStrip.success(I18n.get("kit.editor.copied"));
    }

    private void importCurl() {
        JTextArea textArea = Fields.area(10, 50);
        textArea.setFont(Tokens.fontMono());
        int result = JOptionPane.showConfirmDialog(getView(), Fields.scroll(textArea),
                I18n.get("ui.http.importCurl"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);

        if (result == JOptionPane.OK_OPTION) {
            String curlCmd = textArea.getText();
            if (curlCmd == null || curlCmd.trim().isEmpty()) return;
            try {
                parseAndApplyCurl(curlCmd);
                statusStrip.success("cURL imported");
            } catch (Exception ex) {
                statusStrip.error(Errors.describeRoot(ex));
            }
        }
    }

    private void parseAndApplyCurl(String curlStr) {
        CurlCommand curl;
        try {
            curl = CurlCommand.parse(curlStr);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(Errors.describeRoot(invalid), invalid);
        }
        String method = curl.method();
        String url = curl.url();
        String body = curl.body();
        String headersJoined = String.join("\n", curl.headers());

        methodBox.setSelectedItem(method);
        urlField.setText(url);
        syncQueryTableFromUrl();
        reqHeadersArea.setText(headersJoined);
        reqBodyArea.setText(body);
        bodyEditor.apply(com.aqishi.toolbox.feature.network.domain.HttpBody.raw());
        requestName = "";
        requestFavorite = false;
        reqBodyArea.setEnabled(!"GET".equals(method) && !"HEAD".equals(method));
    }

    private static class ResponseData {
        int code;
        String message;
        String body;
        String headers;
        long timeMs;
        long sizeBytes;
        String error;
    }
}
