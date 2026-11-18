package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.application.CallbackMockService;
import com.aqishi.toolbox.feature.network.application.MockRequestRecord;
import com.aqishi.toolbox.feature.network.domain.callbackmock.MockResponse;
import com.aqishi.toolbox.feature.network.domain.callbackmock.MockRule;
import com.aqishi.toolbox.feature.network.domain.callbackmock.MockRuleResolver;
import com.aqishi.toolbox.feature.network.domain.callbackmock.MockRuleSet;
import com.aqishi.toolbox.feature.network.domain.callbackmock.MockRuleValidator;
import com.aqishi.toolbox.feature.network.infra.CallbackMockRuleRepository;
import com.aqishi.toolbox.feature.network.infra.MockHttpRequestParser;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tables;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.Json;
import com.aqishi.toolbox.util.JsonFormatter;
import com.aqishi.toolbox.vault.ApplicationPaths;
import com.aqishi.toolbox.vault.AtomicFiles;

import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.TableModelEvent;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Window;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 本地回调 Mock 服务器面板。
 * 规则与服务采用懒初始化，历史记录同时受条数与 32MB 内存上限约束，支持过滤与一键导出 cURL。
 */
public class CallbackTestPanel extends ToolPanel implements ManagedResourceOwner {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter
            .ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final int MAX_RECORDS = 500;
    private static final long MAX_RECORD_BODY_BYTES = 32L * 1024L * 1024L;

    private CallbackMockRuleRepository repository;
    private CallbackMockService service;
    private final MockRuleValidator validator = new MockRuleValidator();
    private final List<MockRequestRecord> records = new ArrayList<>();
    private final List<MockRequestRecord> filteredRecords = new ArrayList<>();
    private long totalRecordBytes = 0L;

    private MockRuleSet ruleSet;
    private String loadWarning;
    private boolean applyingTableModel;

    private JTextField portField;
    private JButton toggleServerButton;
    private JButton copyUrlButton;
    private JLabel serverStatusLabel;
    private Badges.BadgeLabel serverStatusBadge;
    private JLabel loadWarningLabel;
    private StatusStrip statusStrip;

    private CallbackMockRuleTableModel ruleTableModel;
    private JTable ruleTable;
    private JButton editRuleButton;
    private JButton cloneRuleButton;
    private JButton deleteRuleButton;
    private JButton moveUpButton;
    private JButton moveDownButton;

    private JTextField historyFilterField;
    private DefaultListModel<String> requestListModel;
    private JList<String> requestList;
    private JButton copyCurlButton;
    private JTextArea detailsArea;
    private JTextArea headersArea;
    private JTextArea bodyArea;
    private JTextArea responseArea;

    public CallbackTestPanel() {
        this(null, null);
    }

    CallbackTestPanel(CallbackMockRuleRepository repository,
                      CallbackMockService service) {
        super(ToolCatalog.CALLBACK_MOCK);
        this.repository = repository;
        this.service = service;
    }

    private CallbackMockRuleRepository getRepository() {
        if (repository == null) {
            repository = new CallbackMockRuleRepository(
                    ApplicationPaths.systemDefault().getCallbackMockRulesFile(),
                    new AtomicFiles(), Json.mapper());
        }
        return repository;
    }

    private CallbackMockService getService() {
        if (service == null) {
            service = new CallbackMockService(
                    new MockRuleResolver(), new MockHttpRequestParser());
        }
        return service;
    }

    private void ensureLoaded() {
        if (ruleSet == null) {
            loadRuleSet();
        }
    }

    @Override
    protected javax.swing.JComponent build() {
        ensureLoaded();
        getService().setRequestListener(this::receiveRequest);

        statusStrip = new StatusStrip();
        JPanel root = Layouts.page();
        root.add(buildServerArea(), BorderLayout.NORTH);
        root.add(buildWorkspace(), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    private javax.swing.JComponent buildServerArea() {
        portField = Fields.text("8080");
        portField.getAccessibleContext().setAccessibleName(t("callback.mock.port"));
        serverStatusLabel = Fields.caption(t("callback.mock.stopped"));
        serverStatusBadge = Badges.neutral(t("callback.mock.stopped"));

        copyUrlButton = Buttons.secondary(t("network.kit.copyUrl"));
        Buttons.bindCopy(copyUrlButton, this::currentServerUrl, statusStrip);

        toggleServerButton = Buttons.primary(t("callback.mock.start"));
        toggleServerButton.addActionListener(event -> toggleServer());

        JPanel portRow = Layouts.box(Tokens.SPACE_MD, 0);
        portRow.add(portField, BorderLayout.WEST);
        portRow.add(serverStatusLabel, BorderLayout.CENTER);

        FormGrid serverForm = new FormGrid();
        serverForm.row(t("callback.mock.port"), portRow);
        Card serverCard = Card.titled(t("callback.mock.server"),
                t("callback.mock.loopback")).setCollapsible(true);
        serverCard.setContent(serverForm);
        serverCard.addHeaderAction(serverStatusBadge);
        serverCard.addHeaderAction(copyUrlButton);
        serverCard.addHeaderAction(toggleServerButton);

        JPanel area = Layouts.box(0, Tokens.SPACE_SM);
        area.add(serverCard, BorderLayout.NORTH);
        if (loadWarning != null && !loadWarning.trim().isEmpty()) {
            loadWarningLabel = Fields.note(t("callback.mock.loadedWarning", loadWarning));
            area.add(loadWarningLabel, BorderLayout.SOUTH);
            statusStrip.warn(loadWarning);
        }
        return area;
    }

    private String currentServerUrl() {
        int port = getService().isRunning() ? getService().getPort() : parsePortOrDefault();
        return "http://127.0.0.1:" + port + "/";
    }

    private int parsePortOrDefault() {
        try {
            int p = Integer.parseInt(portField.getText().trim());
            return (p >= 1 && p <= 65535) ? p : 8080;
        } catch (RuntimeException ignored) {
            return 8080;
        }
    }

    private javax.swing.JComponent buildWorkspace() {
        ruleTableModel = new CallbackMockRuleTableModel();
        applyRuleTable(ruleSet.getRules());
        ruleTableModel.addTableModelListener(event -> {
            if (applyingTableModel || event.getType() != TableModelEvent.UPDATE
                    || event.getFirstRow() == TableModelEvent.HEADER_ROW) {
                return;
            }
            if (!persistRuleSet(ruleTableModel.getRules(), ruleSet.getFallbackResponse())) {
                applyRuleTable(ruleSet.getRules());
            }
        });

        ruleTable = new JTable(ruleTableModel);
        ruleTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        Tables.style(ruleTable);
        ruleTable.getSelectionModel().addListSelectionListener(this::updateRuleActions);
        if (ruleTable.getColumnModel().getColumnCount() > 0) {
            ruleTable.getColumnModel().getColumn(0).setMaxWidth(56);
            ruleTable.getColumnModel().getColumn(3).setMaxWidth(72);
        }

        JButton addRuleButton = Buttons.primary(t("callback.mock.add"));
        addRuleButton.addActionListener(event -> openRuleDialog(null, -1));
        JButton editFallbackButton = Buttons.secondary(t("callback.mock.fallback"));
        editFallbackButton.addActionListener(event -> openFallbackDialog());

        editRuleButton = Buttons.secondary(t("callback.mock.edit"));
        editRuleButton.addActionListener(event -> editSelectedRule());
        cloneRuleButton = Buttons.secondary(t("network.kit.clone"));
        cloneRuleButton.addActionListener(event -> cloneSelectedRule());
        deleteRuleButton = Buttons.danger(t("callback.mock.delete"));
        deleteRuleButton.addActionListener(event -> deleteSelectedRule());
        moveUpButton = Buttons.secondary(t("callback.mock.moveUp"));
        moveUpButton.addActionListener(event -> moveSelectedRule(-1));
        moveDownButton = Buttons.secondary(t("callback.mock.moveDown"));
        moveDownButton.addActionListener(event -> moveSelectedRule(1));

        Card rulesCard = Card.flush(t("callback.mock.rules"),
                t("callback.mock.ruleOrderHelp"));
        rulesCard.setContent(Fields.scroll(ruleTable));
        rulesCard.addHeaderAction(editFallbackButton);
        rulesCard.addHeaderAction(addRuleButton);
        rulesCard.setFooter(Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                editRuleButton, cloneRuleButton, deleteRuleButton, moveUpButton, moveDownButton));

        historyFilterField = Fields.text("", t("network.kit.filterPlaceholder"));
        historyFilterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { rebuildFilteredList(); }
            @Override public void removeUpdate(DocumentEvent e) { rebuildFilteredList(); }
            @Override public void changedUpdate(DocumentEvent e) { rebuildFilteredList(); }
        });

        requestListModel = new DefaultListModel<>();
        requestList = new JList<>(requestListModel);
        requestList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        requestList.setFont(Tokens.fontBody());
        requestList.addListSelectionListener(this::showSelectedRequest);
        JButton clearHistoryButton = Buttons.danger(t("callback.mock.clearHistory"));
        clearHistoryButton.addActionListener(event -> clearRecords());

        JPanel historyBody = Layouts.box(0, Tokens.SPACE_XS);
        historyBody.add(historyFilterField, BorderLayout.NORTH);
        historyBody.add(Fields.scroll(requestList), BorderLayout.CENTER);

        Card historyCard = Card.flush(t("callback.mock.history"));
        historyCard.setContent(historyBody);
        historyCard.addHeaderAction(clearHistoryButton);

        javax.swing.JSplitPane left = Layouts.splitVertical(
                rulesCard, historyCard, 0.58, 0.55);
        javax.swing.JComponent requestDetail = buildRequestDetail();
        updateRuleActions(null);
        return Layouts.splitHorizontal(left, requestDetail, 0.50, 0.46);
    }

    private javax.swing.JComponent buildRequestDetail() {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setBorder(null);
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        detailsArea = Fields.output(12, 42);
        tabs.addTab(t("callback.mock.requestSummary"), CodeEditor.wrap(detailsArea));
        headersArea = Fields.output(12, 42);
        tabs.addTab(t("callback.mock.requestHeaders"), CodeEditor.wrap(headersArea));
        bodyArea = Fields.output(12, 42);
        tabs.addTab(t("callback.mock.requestBody"), CodeEditor.wrap(bodyArea));
        responseArea = Fields.output(12, 42);
        tabs.addTab(t("callback.mock.response"), CodeEditor.wrap(responseArea));

        copyCurlButton = Buttons.secondary(t("network.kit.copyCurl"));
        copyCurlButton.setEnabled(false);
        Buttons.bindCopy(copyCurlButton, this::buildSelectedCurl, statusStrip);

        Card detailCard = Card.flush(t("callback.mock.requestDetail"));
        detailCard.addHeaderAction(copyCurlButton);
        detailCard.setContent(tabs);
        return detailCard;
    }

    private void loadRuleSet() {
        CallbackMockRuleRepository.LoadResult result = getRepository().load();
        ruleSet = result.getRuleSet();
        loadWarning = result.getWarning();
        getService().replaceRuleSet(ruleSet);
    }

    private void toggleServer() {
        CallbackMockService svc = getService();
        if (svc.isRunning()) {
            svc.stop();
            updateServerStatus();
            if (statusStrip != null) {
                statusStrip.info(t("callback.mock.stopped"));
            }
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException invalid) {
            if (statusStrip != null) {
                statusStrip.error(t("callback.mock.invalidPort"));
            }
            return;
        }
        try {
            svc.start(port);
            updateServerStatus();
            if (statusStrip != null) {
                statusStrip.success(t("callback.mock.running", svc.getPort()));
            }
        } catch (IOException error) {
            if (statusStrip != null) {
                statusStrip.error(t("callback.mock.startFailed", error.getMessage()));
            }
        }
    }

    private void updateServerStatus() {
        if (serverStatusLabel == null || toggleServerButton == null || portField == null) {
            return;
        }
        if (getService().isRunning()) {
            int port = getService().getPort();
            String msg = t("callback.mock.running", port);
            serverStatusLabel.setText(msg);
            if (serverStatusBadge != null) {
                serverStatusBadge.setBadge(msg, Badges.Tone.SUCCESS);
            }
            toggleServerButton.setText(t("callback.mock.stop"));
            portField.setEnabled(false);
        } else {
            String msg = t("callback.mock.stopped");
            serverStatusLabel.setText(msg);
            if (serverStatusBadge != null) {
                serverStatusBadge.setBadge(msg, Badges.Tone.NEUTRAL);
            }
            toggleServerButton.setText(t("callback.mock.start"));
            portField.setEnabled(true);
        }
    }

    private void openRuleDialog(MockRule initialRule, int replacementIndex) {
        Window owner = SwingUtilities.getWindowAncestor(getView());
        CallbackMockRuleDialog dialog = CallbackMockRuleDialog.withSaveHandler(
                owner, initialRule,
                saved -> {
                    ensureLoaded();
                    List<MockRule> rules = new ArrayList<>(ruleSet.getRules());
                    if (replacementIndex >= 0 && replacementIndex < rules.size()) {
                        rules.set(replacementIndex, saved);
                    } else {
                        rules.add(saved);
                    }
                    boolean persisted = persistRuleSet(rules, ruleSet.getFallbackResponse());
                    if (persisted && ruleTable != null) {
                        int selected = replacementIndex >= 0 ? replacementIndex : rules.size() - 1;
                        ruleTable.setRowSelectionInterval(selected, selected);
                    }
                    return persisted;
                });
        dialog.setLocationRelativeTo(owner == null ? getView() : owner);
        dialog.setVisible(true);
    }

    private void editSelectedRule() {
        int row = ruleTable == null ? -1 : ruleTable.getSelectedRow();
        MockRule selected = ruleTableModel == null ? null : ruleTableModel.getRuleAt(row);
        if (selected != null) {
            openRuleDialog(selected, row);
        }
    }

    private void cloneSelectedRule() {
        int row = ruleTable == null ? -1 : ruleTable.getSelectedRow();
        MockRule selected = ruleTableModel == null ? null : ruleTableModel.getRuleAt(row);
        if (selected == null) {
            return;
        }
        MockRule cloned = MockRule.builder(selected.getName() + " (Copy)")
                .id(UUID.randomUUID().toString())
                .enabled(selected.isEnabled())
                .method(selected.getMethod())
                .path(selected.getPathMode(), selected.getPath())
                .conditions(selected.getConditions())
                .response(selected.getResponse())
                .build();
        ensureLoaded();
        List<MockRule> rules = new ArrayList<>(ruleSet.getRules());
        int targetIndex = Math.min(row + 1, rules.size());
        rules.add(targetIndex, cloned);
        if (persistRuleSet(rules, ruleSet.getFallbackResponse()) && ruleTable != null) {
            ruleTable.setRowSelectionInterval(targetIndex, targetIndex);
            if (statusStrip != null) {
                statusStrip.success(cloned.getName());
            }
        }
    }

    private void deleteSelectedRule() {
        int row = ruleTable == null ? -1 : ruleTable.getSelectedRow();
        if (deleteRuleAt(row)) {
            int next = Math.min(row, ruleTableModel.getRowCount() - 1);
            if (next >= 0) {
                ruleTable.setRowSelectionInterval(next, next);
            }
        }
    }

    private void moveSelectedRule(int delta) {
        int row = ruleTable == null ? -1 : ruleTable.getSelectedRow();
        int target = row + delta;
        if (moveRule(row, target)) {
            ruleTable.setRowSelectionInterval(target, target);
        }
    }

    private void openFallbackDialog() {
        ensureLoaded();
        MockResponse current = ruleSet.getFallbackResponse();
        Window owner = SwingUtilities.getWindowAncestor(getView());
        JDialog dialog = new JDialog(owner, t("callback.mock.fallback"),
                JDialog.ModalityType.APPLICATION_MODAL);
        JSpinner status = Fields.spinner(current.getStatusCode(), 100, 599, 1);
        JTextField contentType = Fields.text(current.getContentType());
        JTextArea body = Fields.area(10, 48);
        body.setText(current.getBody());
        JLabel error = new JLabel(" ");
        error.setFont(Tokens.fontCaption());
        error.setForeground(Tokens.danger());

        FormGrid form = new FormGrid();
        form.rowCompact(t("callback.mock.statusCode"), status);
        form.row(t("callback.mock.contentType"), contentType);
        JPanel responseBody = Layouts.box(0, Tokens.SPACE_XS);
        responseBody.add(Fields.caption(t("callback.mock.responseBody")), BorderLayout.NORTH);
        responseBody.add(CodeEditor.wrap(body), BorderLayout.CENTER);
        form.fullRow(responseBody);
        Card card = Card.titled(t("callback.mock.fallback"),
                t("callback.mock.defaultResponseHelp"));
        card.setContent(form);

        JButton cancel = Buttons.secondary(t("callback.mock.cancel"));
        cancel.addActionListener(event -> dialog.dispose());
        JButton save = Buttons.primary(t("callback.mock.saveFallback"));
        save.addActionListener(event -> {
            MockResponse replacement = new MockResponse(
                    ((Number) status.getValue()).intValue(), contentType.getText(), body.getText());
            List<String> errors = validator.validate(replacement);
            if (!errors.isEmpty()) {
                error.setText(String.join("；", errors));
                error.setToolTipText(error.getText());
                dialog.revalidate();
                return;
            }
            if (persistRuleSet(ruleSet.getRules(), replacement)) {
                dialog.dispose();
            }
        });

        JPanel actions = Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                error, cancel, save);
        JPanel content = Layouts.box(0, Tokens.SPACE_SM);
        content.setBorder(javax.swing.BorderFactory.createEmptyBorder(
                Tokens.SPACE_MD, Tokens.SPACE_MD, Tokens.SPACE_MD, Tokens.SPACE_MD));
        content.add(card, BorderLayout.CENTER);
        content.add(actions, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.setMinimumSize(new Dimension(560, 420));
        dialog.setPreferredSize(new Dimension(680, 560));
        dialog.pack();
        dialog.setLocationRelativeTo(owner == null ? getView() : owner);
        dialog.setVisible(true);
    }

    private boolean persistRuleSet(List<MockRule> rules, MockResponse fallback) {
        MockRuleSet candidate = MockRuleSet.of(rules, fallback);
        List<String> errors = validator.validate(candidate);
        if (!errors.isEmpty()) {
            if (statusStrip != null) {
                statusStrip.error(t("callback.mock.validationFailed", String.join("；", errors)));
            }
            return false;
        }
        try {
            getRepository().save(candidate);
            ruleSet = candidate;
            getService().replaceRuleSet(candidate);
            applyRuleTable(candidate.getRules());
            return true;
        } catch (IOException error) {
            if (statusStrip != null) {
                statusStrip.error(t("callback.mock.saveFailed", error.getMessage()));
            }
            return false;
        }
    }

    private void applyRuleTable(List<MockRule> rules) {
        if (ruleTableModel == null) {
            return;
        }
        applyingTableModel = true;
        try {
            ruleTableModel.setRules(rules);
        } finally {
            applyingTableModel = false;
        }
        updateRuleActions(null);
    }

    private boolean addRule(MockRule rule) {
        if (rule == null) {
            return false;
        }
        ensureLoaded();
        List<MockRule> rules = new ArrayList<>(ruleSet.getRules());
        rules.add(rule);
        return persistRuleSet(rules, ruleSet.getFallbackResponse());
    }

    private boolean deleteRuleAt(int row) {
        ensureLoaded();
        if (row < 0 || row >= ruleSet.getRules().size()) {
            return false;
        }
        List<MockRule> rules = new ArrayList<>(ruleSet.getRules());
        rules.remove(row);
        return persistRuleSet(rules, ruleSet.getFallbackResponse());
    }

    private boolean moveRule(int from, int to) {
        ensureLoaded();
        List<MockRule> current = ruleSet.getRules();
        if (from < 0 || to < 0 || from >= current.size() || to >= current.size()
                || from == to) {
            return false;
        }
        List<MockRule> rules = new ArrayList<>(current);
        Collections.swap(rules, from, to);
        return persistRuleSet(rules, ruleSet.getFallbackResponse());
    }

    private void updateRuleActions(ListSelectionEvent ignored) {
        int row = ruleTable == null ? -1 : ruleTable.getSelectedRow();
        int size = ruleTableModel == null ? 0 : ruleTableModel.getRowCount();
        boolean selected = row >= 0 && row < size;
        if (editRuleButton != null) {
            editRuleButton.setEnabled(selected);
        }
        if (cloneRuleButton != null) {
            cloneRuleButton.setEnabled(selected);
        }
        if (deleteRuleButton != null) {
            deleteRuleButton.setEnabled(selected);
        }
        if (moveUpButton != null) {
            moveUpButton.setEnabled(selected && row > 0);
        }
        if (moveDownButton != null) {
            moveDownButton.setEnabled(selected && row < size - 1);
        }
    }

    private void receiveRequest(MockRequestRecord record) {
        SwingUtilities.invokeLater(() -> appendRequest(record));
    }

    private void appendRequest(MockRequestRecord record) {
        if (record == null || requestListModel == null) {
            return;
        }
        long bytes = estimateRecordBytes(record);
        while (!records.isEmpty()
                && (records.size() >= MAX_RECORDS || totalRecordBytes + bytes > MAX_RECORD_BODY_BYTES)) {
            MockRequestRecord removed = records.remove(0);
            totalRecordBytes = Math.max(0L, totalRecordBytes - estimateRecordBytes(removed));
        }
        records.add(record);
        totalRecordBytes += bytes;
        rebuildFilteredList();
        if (!filteredRecords.isEmpty()) {
            requestList.setSelectedIndex(filteredRecords.size() - 1);
        }
    }

    private static long estimateRecordBytes(MockRequestRecord record) {
        long len = 0L;
        if (record.getBody() != null) {
            len += record.getBody().length() * 2L;
        }
        if (record.getResponseBody() != null) {
            len += record.getResponseBody().length() * 2L;
        }
        return len;
    }

    private void rebuildFilteredList() {
        if (requestListModel == null) {
            return;
        }
        MockRequestRecord selected = getSelectedRecord();
        String kw = historyFilterField == null ? ""
                : historyFilterField.getText().trim().toLowerCase(Locale.ROOT);
        filteredRecords.clear();
        requestListModel.clear();
        int restoreIdx = -1;
        for (MockRequestRecord r : records) {
            if (matchesFilter(r, kw)) {
                if (r == selected) {
                    restoreIdx = filteredRecords.size();
                }
                filteredRecords.add(r);
                requestListModel.addElement(formatListEntry(r));
            }
        }
        if (restoreIdx >= 0) {
            requestList.setSelectedIndex(restoreIdx);
        } else {
            showSelectedRequest(null);
        }
    }

    private static boolean matchesFilter(MockRequestRecord record, String kw) {
        if (kw.isEmpty()) {
            return true;
        }
        String text = (record.getMethod() + " " + record.getPath()
                + " " + (record.getQuery() == null ? "" : record.getQuery())
                + " " + (record.getRuleName() == null ? "" : record.getRuleName())
                + " " + record.getResponseStatus()).toLowerCase(Locale.ROOT);
        return text.contains(kw);
    }

    private String formatListEntry(MockRequestRecord record) {
        String matched = record.isFallback() ? t("callback.mock.fallbackHit")
                : record.getRuleName();
        return "[" + TIME_FORMAT.format(record.getReceivedAt()) + "] "
                + record.getMethod() + " " + record.getPath() + " · " + matched;
    }

    private MockRequestRecord getSelectedRecord() {
        int index = requestList == null ? -1 : requestList.getSelectedIndex();
        if (index < 0 || index >= filteredRecords.size()) {
            return null;
        }
        return filteredRecords.get(index);
    }

    private void showSelectedRequest(ListSelectionEvent event) {
        if (event != null && event.getValueIsAdjusting()) {
            return;
        }
        MockRequestRecord record = getSelectedRecord();
        if (copyCurlButton != null) {
            copyCurlButton.setEnabled(record != null);
        }
        if (record == null) {
            detailsArea.setText("");
            headersArea.setText("");
            bodyArea.setText("");
            responseArea.setText("");
            return;
        }
        String matched = record.isFallback() ? t("callback.mock.fallbackHit")
                : record.getRuleName();
        StringBuilder summary = new StringBuilder();
        summary.append(t("callback.mock.receivedAt")).append("：")
                .append(TIME_FORMAT.format(record.getReceivedAt())).append('\n');
        summary.append(t("callback.mock.requestMethod")).append("：")
                .append(record.getMethod()).append('\n');
        summary.append(t("callback.mock.requestPath")).append("：")
                .append(record.getPath()).append('\n');
        if (record.getQuery() != null && !record.getQuery().isEmpty()) {
            summary.append(t("callback.mock.query")).append("：")
                    .append(record.getQuery()).append('\n');
        }
        summary.append(t("callback.mock.client")).append("：")
                .append(record.getClientAddress()).append('\n');
        summary.append(t("callback.mock.matchedRule")).append("：")
                .append(matched).append('\n');
        summary.append(t("callback.mock.responseStatus")).append("：")
                .append(record.getResponseStatus()).append('\n');
        detailsArea.setText(summary.toString());
        headersArea.setText(formatHeaders(record));
        bodyArea.setText(prettyBody(record.getBody()));
        responseArea.setText(formatResponse(record));
    }

    private String buildSelectedCurl() {
        MockRequestRecord record = getSelectedRecord();
        if (record == null) {
            return "";
        }
        StringBuilder curl = new StringBuilder();
        int port = getService().isRunning() ? getService().getPort() : parsePortOrDefault();
        String url = "http://127.0.0.1:" + port + record.getPath()
                + (record.getQuery() != null && !record.getQuery().isEmpty() ? "?" + record.getQuery() : "");
        curl.append("curl -X ").append(record.getMethod())
                .append(" '").append(shellEscape(url)).append('\'');
        for (Map.Entry<String, List<String>> entry : record.getHeaders().entrySet()) {
            if ("host".equalsIgnoreCase(entry.getKey())
                    || "content-length".equalsIgnoreCase(entry.getKey())) {
                continue;
            }
            for (String value : entry.getValue()) {
                curl.append(" -H '").append(shellEscape(entry.getKey() + ": " + value)).append('\'');
            }
        }
        if (record.getBody() != null && !record.getBody().isEmpty()) {
            curl.append(" --data-raw '").append(shellEscape(record.getBody())).append('\'');
        }
        return curl.toString();
    }

    private static String shellEscape(String text) {
        return text == null ? "" : text.replace("'", "'\"'\"'");
    }

    private static String formatHeaders(MockRequestRecord record) {
        StringBuilder headers = new StringBuilder();
        for (Map.Entry<String, List<String>> entry : record.getHeaders().entrySet()) {
            headers.append(entry.getKey()).append(": ");
            headers.append(String.join(", ", entry.getValue())).append('\n');
        }
        return headers.toString();
    }

    private static String prettyBody(String body) {
        String raw = body == null ? "" : body.trim();
        if ((raw.startsWith("{") && raw.endsWith("}"))
                || (raw.startsWith("[") && raw.endsWith("]"))) {
            try {
                return JsonFormatter.pretty(raw);
            } catch (RuntimeException ignored) {
                return raw;
            }
        }
        return raw;
    }

    private static String formatResponse(MockRequestRecord record) {
        StringBuilder response = new StringBuilder();
        response.append(t("callback.mock.responseStatus")).append("：")
                .append(record.getResponseStatus()).append('\n');
        response.append(t("callback.mock.contentType")).append("：")
                .append(record.getResponseContentType() == null
                        ? "" : record.getResponseContentType()).append('\n');
        String body = prettyBody(record.getResponseBody());
        if (!body.isEmpty()) {
            response.append('\n').append(body);
        }
        return response.toString();
    }

    private void clearRecords() {
        records.clear();
        filteredRecords.clear();
        totalRecordBytes = 0L;
        requestListModel.clear();
        detailsArea.setText("");
        headersArea.setText("");
        bodyArea.setText("");
        responseArea.setText("");
        if (copyCurlButton != null) {
            copyCurlButton.setEnabled(false);
        }
    }

    @Override
    public void closeResources() {
        if (service != null) {
            service.closeResources();
        }
    }

    CallbackMockRuleTableModel getRuleTableModelForTest() {
        return ruleTableModel;
    }

    JButton getDeleteRuleButtonForTest() {
        return deleteRuleButton;
    }

    MockResponse getFallbackResponseForTest() {
        ensureLoaded();
        return ruleSet.getFallbackResponse();
    }

    String getLoadWarningForTest() {
        ensureLoaded();
        return loadWarning;
    }

    boolean addRuleForTest(MockRule rule) {
        return addRule(rule);
    }

    boolean deleteRuleForTest(int row) {
        return deleteRuleAt(row);
    }

    boolean moveRuleForTest(int from, int to) {
        return moveRule(from, to);
    }

    private static String t(String key) {
        return I18n.get(key);
    }

    private static String t(String key, Object... args) {
        return I18n.get(key, args);
    }
}
