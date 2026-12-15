package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.network.application.SseSession;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.*;

import java.awt.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.regex.Pattern;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;

/**
 * Server-Sent Events (SSE) 流式调试客户端：
 * 将启停操作与状态徽章置于可折叠配置卡顶栏，避免运行态折叠导致无法停止；
 * 150ms 批处理刷新定时器仅在流运行且面板可见时工作。
 */
public final class SsePanel extends ToolPanel implements ManagedResourceOwner {
    private SseSession session;
    private javax.swing.Timer timer;
    private volatile int generation;
    private volatile boolean activeStream;
    private final ArrayBlockingQueue<SseSession.Received> queue = new ArrayBlockingQueue<>(128);
    private final ArrayBlockingQueue<String> messages = new ArrayBlockingQueue<>(100);
    private final java.util.concurrent.atomic.AtomicLong dropped =
            new java.util.concurrent.atomic.AtomicLong();

    public SsePanel() {
        super(ToolCatalog.SSE_CLIENT);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        StatusStrip statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("sse.hint"));

        JTextField url = Fields.mono("http://127.0.0.1:8080/events");
        url.getAccessibleContext().setAccessibleName(I18n.get("tool.netdiag.label.url"));
        JComboBox<String> method = Fields.combo(new String[] {"GET", "POST"}, 88);
        method.getAccessibleContext().setAccessibleName(I18n.get("callback.mock.requestMethod"));
        JCheckBox reconnect = Fields.check(I18n.get("sse.reconnect"), false);
        JTextArea headers = Fields.area(2, 45), body = Fields.area(2, 45);
        JTabbedPane request = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        request.addTab(I18n.get("ui.http.requestHeaders"), CodeEditor.wrap(headers, false));
        request.addTab(I18n.get("ui.http.requestBody"), CodeEditor.wrap(body, false));

        Badges.BadgeLabel statusBadge = Badges.neutral(I18n.get("sse.stopped"));
        JButton start = Buttons.primary(I18n.get("sse.start"), WorkbenchIcons.play()),
                stop = Buttons.danger(I18n.get("sse.stop"), WorkbenchIcons.stop()),
                clear = Buttons.ghost(I18n.get("devtools.clear"), WorkbenchIcons.clear());
        stop.setEnabled(false);

        JPanel address = Layouts.box(Tokens.SPACE_SM, 0);
        address.setBorder(KitBorders.padding(Tokens.SPACE_SM, Tokens.CARD_PADDING, 0, Tokens.CARD_PADDING));
        address.add(method, BorderLayout.WEST);
        address.add(url, BorderLayout.CENTER);
        address.add(reconnect, BorderLayout.EAST);

        Card configCard = Card.flush(I18n.get("sse.config")).setCollapsible(true);
        configCard.addHeaderStatus(statusBadge);
        configCard.addHeaderAction(stop);
        configCard.addHeaderAction(start);
        request.setToolTipText(I18n.get("sse.hint"));
        configCard.setContent(Layouts.stack(Tokens.SPACE_XS, address, request));
        root.add(configCard, BorderLayout.NORTH);

        var model = new DefaultTableModel(
                new Object[] {
                        I18n.get("sse.time"), I18n.get("sse.elapsed"), "ID", "Event", "Data"
                },
                0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        Tables.style(table);
        table.getColumnModel().getColumn(0).setPreferredWidth(95);
        table.getColumnModel().getColumn(1).setPreferredWidth(75);
        table.getColumnModel().getColumn(2).setPreferredWidth(90);
        table.getColumnModel().getColumn(3).setPreferredWidth(110);
        table.getColumnModel().getColumn(4).setPreferredWidth(420);
        for (int i = 0; i < 4; i++) {
            var column = table.getColumnModel().getColumn(i);
            int titleWidth = table.getTableHeader().getFontMetrics(table.getTableHeader().getFont())
                    .stringWidth(column.getHeaderValue().toString());
            column.setMinWidth(titleWidth + Tokens.SPACE_MD);
        }
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);

        JTextField filterField = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        filterField.getAccessibleContext().setAccessibleName(I18n.get("network.kit.filterPlaceholder"));
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyFilter(sorter, filterField.getText()); }
            @Override public void removeUpdate(DocumentEvent e) { applyFilter(sorter, filterField.getText()); }
            @Override public void changedUpdate(DocumentEvent e) { applyFilter(sorter, filterField.getText()); }
        });

        Card tableCard = Card.flush(I18n.get("sse.time"));
        tableCard.addHeaderAction(filterField);
        tableCard.addHeaderAction(clear);
        tableCard.setContent(Fields.scroll(table));
        tableCard.setMinimumSize(new Dimension(395, 145));

        JTextArea detail = Fields.output(5, 60);
        JButton beautifyBtn = Buttons.snug(I18n.get("network.kit.beautify"));
        JButton copy = Buttons.snug(I18n.get("devtools.copy"), WorkbenchIcons.copy());
        copy.setEnabled(false);
        beautifyBtn.setEnabled(false);
        Buttons.bindCopy(copy, detail::getText, statusStrip);
        beautifyBtn.addActionListener(e -> {
            String raw = detail.getText();
            if (raw != null && !raw.isBlank()) {
                try {
                    Object parsed = Json.prettyMapper().readValue(raw, Object.class);
                    detail.setText(Json.prettyMapper().writeValueAsString(parsed));
                    detail.setCaretPosition(0);
                } catch (Exception ex) {
                    statusStrip.warn(Errors.describeRoot(ex));
                }
            }
        });

        Card detailCard = Card.flush("Data");
        detailCard.addHeaderAction(beautifyBtn);
        detailCard.addHeaderAction(copy);
        detailCard.setContent(CodeEditor.wrap(detail, true));
        detailCard.setMinimumSize(new Dimension(350, 127));

        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) {
                return;
            }
            int row = table.getSelectedRow();
            String data = row < 0 ? "" : Objects.toString(model.getValueAt(table.convertRowIndexToModel(row), 4), "");
            detail.setText(data);
            detail.setCaretPosition(0);
            copy.setEnabled(!data.isEmpty());
            beautifyBtn.setEnabled(!data.isBlank());
        });

        root.add(Layouts.adaptiveSplit(tableCard, detailCard, 870, 0.57, 0.58), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        method.addActionListener(e -> {
            if ("POST".equals(method.getSelectedItem())) {
                reconnect.setSelected(false);
                reconnect.setEnabled(false);
            } else {
                reconnect.setEnabled(true);
            }
        });

        Runnable resetRunningUi = () -> {
            activeStream = false;
            if (timer != null && timer.isRunning()) {
                timer.stop();
            }
            start.setEnabled(true);
            stop.setEnabled(false);
            url.setEnabled(true);
            method.setEnabled(true);
            statusBadge.setBadge(I18n.get("sse.stopped"), Badges.Tone.NEUTRAL);
        };

        timer = new javax.swing.Timer(150, e -> {
            for (int i = 0; i < 100; i++) {
                var event = queue.poll();
                if (event == null) break;
                if (model.getRowCount() >= 500) model.removeRow(0);
                model.addRow(new Object[] {
                        event.time().toString(),
                        event.elapsedMillis(),
                        event.event().id(),
                        event.event().type(),
                        event.event().data()
                });
            }
            String message;
            while ((message = messages.poll()) != null) {
                statusStrip.info(message);
            }
            if (dropped.get() > 0) {
                statusStrip.warn(I18n.get("sse.dropped", dropped.get()));
            }
            if (session != null && session.isClosed()) {
                resetRunningUi.run();
            }
        });
        Timers.bindToShowing(root, timer, () -> activeStream, null);

        start.addActionListener(e -> {
            try {
                Map<String, String> hs = new LinkedHashMap<>();
                for (String line : headers.getText().split("\\R")) {
                    if (line.isBlank()) continue;
                    int colon = line.indexOf(':');
                    if (colon <= 0) {
                        throw new IllegalArgumentException(I18n.get("http.workspace.headerLine"));
                    }
                    hs.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
                }
                queue.clear();
                messages.clear();
                dropped.set(0);
                int gen = ++generation;
                session = new SseSession(
                        url.getText().trim(),
                        (String) method.getSelectedItem(),
                        hs,
                        body.getText(),
                        reconnect.isSelected(),
                        event -> {
                            if (gen == generation && !queue.offer(event)) {
                                dropped.incrementAndGet();
                            }
                        },
                        text -> {
                            if (gen == generation) {
                                messages.offer(text);
                            }
                        });
                session.start();
                configCard.setCollapsed(true);
                activeStream = true;
                start.setEnabled(false);
                stop.setEnabled(true);
                url.setEnabled(false);
                method.setEnabled(false);
                statusBadge.setBadge(I18n.get("network.kit.status.running"), Badges.Tone.SUCCESS);
                statusStrip.info(I18n.get("network.kit.status.running"));
                timer.start();
            } catch (Exception error) {
                activeStream = false;
                statusBadge.setBadge(I18n.get("sse.stopped"), Badges.Tone.NEUTRAL);
                statusStrip.error(Errors.describeRoot(error));
            }
        });
        stop.addActionListener(e -> {
            if (session != null) session.close();
            resetRunningUi.run();
            statusStrip.neutral(I18n.get("sse.stopped"));
        });
        clear.addActionListener(e -> {
            queue.clear();
            model.setRowCount(0);
            detail.setText("");
            dropped.set(0);
        });
        return root;
    }

    private static void applyFilter(TableRowSorter<DefaultTableModel> sorter, String query) {
        String text = query == null ? "" : query.trim();
        sorter.setRowFilter(text.isEmpty() ? null : RowFilter.regexFilter("(?i)" + Pattern.quote(text)));
    }

    @Override
    public void closeResources() {
        generation++;
        activeStream = false;
        if (session != null) session.close();
        if (timer != null) timer.stop();
        queue.clear();
        messages.clear();
    }
}
