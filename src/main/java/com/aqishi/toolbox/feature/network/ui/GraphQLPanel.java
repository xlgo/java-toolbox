package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.application.OpenApiRequestExecutor;
import com.aqishi.toolbox.feature.network.domain.GraphQLRequest;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.FormatUtils;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GraphQL 调试客户端与 Schema 内省工作台。
 *
 * <p>采用惰性组件构建，Query 与 Variables/Headers 同屏对照编辑，支持 Bearer Token 快捷鉴权、
 * {@code Ctrl+Enter} 快捷键执行及非模态状态反馈。</p>
 */
public final class GraphQLPanel extends ToolPanel implements ManagedResourceOwner {

    private static final String SAMPLE_URL = "https://countries.trevorblades.com/";
    private static final String SAMPLE_QUERY =
            """
            query GetCountry($code: ID!) {
              country(code: $code) {
                name
                native
                capital
                currency
                emoji
                languages {
                  code
                  name
                }
              }
            }
            """;
    private static final String SAMPLE_VARIABLES = "{\n  \"code\": \"CN\"\n}";

    private JTextField urlField;
    private JComboBox<String> methodCombo;
    private JTextField tokenField;
    private JTextArea queryArea;
    private JTextArea variablesArea;
    private JTextArea headersArea;

    private JTextArea responseArea;
    private JTextArea respHeadersArea;
    private JTextArea schemaArea;

    private JButton sendBtn;
    private JButton cancelBtn;
    private JButton introspectBtn;
    private JButton copyBtn;
    private Badges.BadgeLabel statusBadge;
    private StatusStrip statusStrip;
    private JTabbedPane responseTabs;

    private SwingWorker<?, ?> currentWorker;

    public GraphQLPanel() {
        super(ToolCatalog.GRAPHQL_CLIENT);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("graphql.hint"));

        urlField = Fields.mono(SAMPLE_URL);
        methodCombo = Fields.combo(new String[]{"POST", "GET"}, 86);
        methodCombo.getAccessibleContext().setAccessibleName(I18n.get("callback.mock.requestMethod"));
        urlField.getAccessibleContext().setAccessibleName(I18n.get("tool.netdiag.label.url"));
        tokenField = Fields.mono("");
        tokenField.putClientProperty("JTextField.placeholderText", I18n.get("network.kit.authToken"));
        tokenField.setMinimumSize(new Dimension(106, Tokens.CONTROL_HEIGHT));
        tokenField.getAccessibleContext().setAccessibleName(I18n.get("network.kit.authToken"));
        tokenField.setToolTipText(I18n.get("network.kit.authToken"));

        sendBtn = Buttons.primary(I18n.get("ui.http.send"), WorkbenchIcons.play());
        sendBtn.setToolTipText(I18n.get("ui.http.sendHint"));
        cancelBtn = Buttons.snug(I18n.get("devtools.cancel"), WorkbenchIcons.stop());
        cancelBtn.setEnabled(false);
        introspectBtn = Buttons.snug(I18n.get("graphql.introspect"));

        JPanel endpointForm = new JPanel(new GridBagLayout());
        endpointForm.setOpaque(false);
        GridBagConstraints cell = new GridBagConstraints();
        cell.fill = GridBagConstraints.HORIZONTAL;
        endpointForm.add(methodCombo, cell);
        cell.insets = new Insets(0, Tokens.SPACE_SM, 0, 0);
        cell.weightx = 0.7;
        endpointForm.add(urlField, cell);
        cell.weightx = 0.3;
        endpointForm.add(tokenField, cell);

        Card endpointCard = Card.collapsible(I18n.get("ui.http.request"));
        endpointCard.addHeaderAction(introspectBtn);
        endpointCard.addHeaderAction(cancelBtn);
        endpointCard.addHeaderAction(sendBtn);
        endpointCard.setContent(endpointForm);

        queryArea = Fields.area(10, 40);
        variablesArea = Fields.area(6, 30);
        headersArea = Fields.area(6, 30);

        JTabbedPane sideRequestTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        sideRequestTabs.addTab(I18n.get("graphql.tab.variables"), CodeEditor.wrap(variablesArea, true));
        sideRequestTabs.addTab(I18n.get("ui.http.requestHeaders"), CodeEditor.wrap(headersArea, false));

        Card queryCard = Card.flush(I18n.get("graphql.tab.query"));
        queryCard.setContent(CodeEditor.wrap(queryArea, true));
        queryCard.setMinimumSize(new Dimension(190, 140));
        Card sideCard = Card.plain().setFlush(true);
        sideCard.setContent(sideRequestTabs);
        sideCard.setMinimumSize(new Dimension(188, 140));
        JSplitPane requestSplit = Layouts.splitHorizontal(queryCard, sideCard, 0.56, 0.56);
        requestSplit.setMinimumSize(new Dimension(390, 152));

        responseArea = Fields.output(12, 45);
        respHeadersArea = Fields.output(12, 45);
        schemaArea = Fields.output(12, 45);
        responseTabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        responseTabs.addTab(I18n.get("ui.http.responseBody"), CodeEditor.wrap(responseArea, true));
        responseTabs.addTab(I18n.get("ui.http.responseHeaders"), CodeEditor.wrap(respHeadersArea, false));
        responseTabs.addTab("Schema", CodeEditor.wrap(schemaArea, true));
        responseTabs.setToolTipTextAt(2, I18n.get("graphql.tab.schema"));

        statusBadge = Badges.neutral(I18n.get("ui.http.ready"));
        copyBtn = Buttons.snug(I18n.get("kit.editor.copy"), WorkbenchIcons.copy());
        copyBtn.setEnabled(false);
        Buttons.bindCopy(copyBtn, () -> selectedResponse().getText(), statusStrip);
        responseTabs.addChangeListener(e -> copyBtn.setEnabled(selectedResponse().getDocument().getLength() > 0));

        Card responseCard = Card.flush(I18n.get("ui.http.response"));
        responseCard.addHeaderStatus(statusBadge);
        responseCard.addHeaderAction(copyBtn);
        responseCard.setContent(responseTabs);
        responseCard.setMinimumSize(new Dimension(320, 150));

        JSplitPane centerSplit = Layouts.adaptiveSplit(requestSplit, responseCard, 960, 0.62, 0.48);

        root.add(endpointCard, BorderLayout.NORTH);
        root.add(centerSplit, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        sendBtn.addActionListener(e -> executeRequest(false));
        urlField.addActionListener(e -> executeRequest(false));
        introspectBtn.addActionListener(e -> executeRequest(true));
        cancelBtn.addActionListener(e -> cancelCurrent());

        int mask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, mask);
        Action runAction = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                executeRequest(false);
            }
        };
        for (JComponent comp : new JComponent[]{queryArea, variablesArea, headersArea, root}) {
            comp.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlEnter, "graphql.run");
            comp.getActionMap().put("graphql.run", runAction);
        }
        root.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(ctrlEnter, "graphql.run");
        root.getActionMap().put("graphql.run", runAction);

        queryArea.setText(SAMPLE_QUERY);
        queryArea.setCaretPosition(0);
        variablesArea.setText(SAMPLE_VARIABLES);
        variablesArea.setCaretPosition(0);
        headersArea.setText("Content-Type: application/json\n");
        headersArea.setCaretPosition(0);

        return root;
    }

    private JTextArea selectedResponse() {
        return switch (responseTabs.getSelectedIndex()) {
            case 1 -> respHeadersArea;
            case 2 -> schemaArea;
            default -> responseArea;
        };
    }

    private void executeRequest(boolean isIntrospection) {
        if (currentWorker != null) return;

        String url = urlField.getText().trim();
        if (url.isEmpty()) {
            statusStrip.warn(I18n.get("graphql.urlRequired"));
            return;
        }

        String query = isIntrospection ? GraphQLRequest.INTROSPECTION_QUERY : queryArea.getText();
        String variables = isIntrospection ? "" : variablesArea.getText();
        String method = (String) methodCombo.getSelectedItem();
        if (method == null) method = "POST";

        Map<String, String> headers = parseHeaders(headersArea.getText());
        String token = tokenField == null ? "" : tokenField.getText().trim();
        if (!token.isEmpty()) {
            headers.putIfAbsent("Authorization", token.startsWith("Bearer ") ? token : "Bearer " + token);
        }
        headers.putIfAbsent("Content-Type", "application/json");
        headers.putIfAbsent("Accept", "application/json");

        final String reqMethod = method;
        sendBtn.setEnabled(false);
        introspectBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        statusBadge.setBadge("...", Badges.Tone.WARNING);
        statusStrip.info(I18n.get("devtools.working"));

        currentWorker = new SwingWorker<OpenApiRequestExecutor.Response, Void>() {
            private long elapsedMs;

            @Override
            protected OpenApiRequestExecutor.Response doInBackground() throws Exception {
                long start = System.currentTimeMillis();
                try {
                    String reqUrl = url;
                    String body = null;

                    if ("GET".equalsIgnoreCase(reqMethod)) {
                        String encodedQuery = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8);
                        String sep = reqUrl.contains("?") ? "&" : "?";
                        reqUrl += sep + "query=" + encodedQuery;
                        if (variables != null && !variables.isBlank()) {
                            reqUrl += "&variables=" + URLEncoder.encode(variables.trim(), StandardCharsets.UTF_8);
                        }
                    } else {
                        body = GraphQLRequest.buildJsonPayload(query, variables, null);
                    }

                    return new OpenApiRequestExecutor().execute(reqUrl, reqMethod, headers, body, Duration.ofSeconds(20));
                } finally {
                    elapsedMs = System.currentTimeMillis() - start;
                }
            }

            @Override
            protected void done() {
                try {
                    if (isCancelled()) {
                        statusBadge.setBadge("CANCELLED", Badges.Tone.NEUTRAL);
                        statusStrip.neutral(I18n.get("devtools.cancelled"));
                        return;
                    }

                    OpenApiRequestExecutor.Response resp = get();
                    String rawBody = resp.body() != null ? resp.body().trim() : "";
                    String prettyBody = prettyJson(rawBody);

                    responseArea.setText(prettyBody);
                    responseArea.setCaretPosition(0);

                    StringBuilder hb = new StringBuilder();
                    resp.headers().forEach((k, v) -> hb.append(k).append(": ").append(String.join(", ", v)).append("\n"));
                    respHeadersArea.setText(hb.toString());
                    respHeadersArea.setCaretPosition(0);

                    int byteLen = rawBody.getBytes(StandardCharsets.UTF_8).length;
                    String statusText = String.format("Status: %d | Time: %d ms | Size: %s",
                            resp.status(), elapsedMs, FormatUtils.bytes(byteLen));
                    statusBadge.setBadge(String.valueOf(resp.status()),
                            resp.status() >= 200 && resp.status() < 400 ? Badges.Tone.SUCCESS
                                    : resp.status() >= 500 ? Badges.Tone.DANGER : Badges.Tone.WARNING);
                    if (resp.status() >= 200 && resp.status() < 400) {
                        statusStrip.success(statusText);
                    } else {
                        statusStrip.warn(statusText);
                    }

                    if (isIntrospection) {
                        String summary = GraphQLRequest.summarizeIntrospection(rawBody);
                        schemaArea.setText(summary);
                        schemaArea.setCaretPosition(0);
                        responseTabs.setSelectedIndex(2);
                    } else {
                        responseTabs.setSelectedIndex(0);
                    }
                } catch (Exception err) {
                    String errMsg = Errors.describeRoot(err);
                    statusBadge.setBadge("ERR", Badges.Tone.DANGER);
                    statusStrip.error(errMsg);
                    responseArea.setText(errMsg);
                    responseTabs.setSelectedIndex(0);
                } finally {
                    currentWorker = null;
                    copyBtn.setEnabled(selectedResponse().getDocument().getLength() > 0);
                    sendBtn.setEnabled(true);
                    introspectBtn.setEnabled(true);
                    cancelBtn.setEnabled(false);
                }
            }
        };
        currentWorker.execute();
    }

    private void cancelCurrent() {
        if (currentWorker != null) {
            currentWorker.cancel(true);
        }
    }

    private static Map<String, String> parseHeaders(String text) {
        Map<String, String> map = new LinkedHashMap<>();
        if (text == null) return map;
        for (String line : text.split("\\R")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                map.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
            }
        }
        return map;
    }

    private static String prettyJson(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        try {
            JsonNode node = Json.mapper().readTree(raw);
            return node.toPrettyString();
        } catch (Exception e) {
            return raw;
        }
    }

    @Override
    public void closeResources() {
        cancelCurrent();
    }
}
