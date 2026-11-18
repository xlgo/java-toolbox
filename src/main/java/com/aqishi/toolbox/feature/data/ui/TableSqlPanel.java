package com.aqishi.toolbox.feature.data.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.data.application.*;
import com.aqishi.toolbox.feature.data.domain.SqlTextSupport;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.*;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.nio.file.*;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;

/**
 * 表格转 SQL 生成器：支持拖放 CSV/Excel、字段映射与可选 CREATE TABLE DDL 生成。
 */
public final class TableSqlPanel extends ToolPanel implements ManagedResourceOwner {
    private TableSqlService service;
    private TableSqlService.Table table;
    private SwingWorker<?, ?> worker;
    private JTextArea output;
    private DefaultTableModel mapping, preview;
    private final List<JButton> actions = new ArrayList<>();

    public TableSqlPanel() {
        super(ToolCatalog.TABLE_SQL);
    }

    private TableSqlService getService() {
        if (service == null) {
            service = new TableSqlService();
        }
        return service;
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        StatusStrip statusStrip = new StatusStrip();
        statusStrip.neutral(I18n.get("tablesql.noData"));

        JTextField target = Fields.text("imported_data"), nullToken = Fields.text("\\N");
        JComboBox<QueryResultExporter.Dialect> dialect =
                new JComboBox<>(QueryResultExporter.Dialect.values());
        JCheckBox empty = Fields.check(I18n.get("tablesql.emptyNull"), false);
        JCheckBox ddlCheck = Fields.check(I18n.get("data.kit.genDdl"), false);
        JComboBox<String> separator = Fields.combo(new String[] {",", ";", "TAB"}, 90);
        JButton csv = Buttons.secondary(I18n.get("tablesql.paste")),
                file = Buttons.secondary(I18n.get("devtools.open")),
                generate = Buttons.primary(I18n.get("devtools.run")),
                cancel = Buttons.secondary(I18n.get("devtools.cancel")),
                copy = Buttons.secondary(I18n.get("devtools.copy")),
                save = Buttons.secondary(I18n.get("devtools.save"));
        actions.addAll(List.of(csv, file, generate));

        FormGrid cfgForm = new FormGrid();
        cfgForm.row(I18n.get("data.export.table"),
                Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS,
                        file, csv, Fields.label(I18n.get("tablesql.separator")), separator,
                        target, Fields.label(I18n.get("data.export.dialect")), dialect));
        cfgForm.row(I18n.get("tablesql.nullToken"),
                Layouts.wrapRow(Tokens.SPACE_SM, Tokens.SPACE_XS, nullToken, empty, ddlCheck));
        cfgForm.fullRow(Fields.note(I18n.get("tablesql.hint")));

        Card configCard = Card.titled(getLabel()).setCollapsible(true);
        configCard.addHeaderAction(cancel);
        configCard.addHeaderAction(generate);
        configCard.setContent(cfgForm);
        root.add(configCard, BorderLayout.NORTH);

        mapping =
                new DefaultTableModel(
                        new Object[] {
                            I18n.get("tablesql.include"),
                            I18n.get("tablesql.source"),
                            I18n.get("tablesql.target"),
                            I18n.get("tablesql.type")
                        },
                        0) {
                    @Override
                    public boolean isCellEditable(int r, int c) {
                        return c != 1;
                    }

                    @Override
                    public Class<?> getColumnClass(int c) {
                        return c == 0 ? Boolean.class : String.class;
                    }
                };
        JTable mapTable = new JTable(mapping);
        Tables.style(mapTable);
        mapTable.putClientProperty("terminateEditOnFocusLost", true);
        mapTable.getColumnModel()
                .getColumn(3)
                .setCellEditor(
                        new DefaultCellEditor(new JComboBox<>(TableSqlService.Type.values())));
        preview =
                new DefaultTableModel() {
                    @Override
                    public boolean isCellEditable(int r, int c) {
                        return false;
                    }
                };
        JTable previewTable = new JTable(preview);
        Tables.style(previewTable);
        previewTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);

        output = Fields.output(12, 60);
        JTabbedPane tabs = new JTabbedPane();
        tabs.setBorder(null);
        tabs.addTab(I18n.get("tablesql.mappingTitle"), Fields.scroll(mapTable));
        tabs.addTab(I18n.get("tablesql.preview"), Fields.scroll(previewTable));
        tabs.addTab("SQL", CodeEditor.wrap(output));

        Card workspaceCard = Card.flush("SQL");
        workspaceCard.addHeaderAction(copy);
        workspaceCard.addHeaderAction(save);
        workspaceCard.setContent(tabs);
        root.add(workspaceCard, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        Buttons.bindCopy(copy, output::getText, statusStrip);
        cancel.addActionListener(e -> {
            if (worker != null) worker.cancel(true);
        });

        csv.addActionListener(e -> {
            JTextArea area = Fields.area(14, 60);
            area.setText("id,name\n00123,Alice\n00456,Bob");
            if (JOptionPane.showConfirmDialog(
                            root,
                            Fields.scroll(area),
                            I18n.get("tablesql.paste"),
                            JOptionPane.OK_CANCEL_OPTION)
                    != JOptionPane.OK_OPTION) return;
            String text = area.getText();
            char sep = resolveSeparator(separator);
            job(
                    () -> getService().csv(text, sep),
                    value -> {
                        install((TableSqlService.Table) value);
                        statusStrip.success(I18n.get("tablesql.loaded", table.rows().size()));
                    },
                    statusStrip);
        });

        file.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileFilter(
                    new javax.swing.filechooser.FileNameExtensionFilter(
                            "CSV / Excel", "csv", "xlsx", "xls"));
            if (chooser.showOpenDialog(root) != JFileChooser.APPROVE_OPTION) return;
            loadFromPath(chooser.getSelectedFile().toPath(), separator, root, statusStrip);
        });
        DropZones.installSingleFileDrop(root,
                path -> loadFromPath(path, separator, root, statusStrip));

        generate.addActionListener(e -> {
            if (table == null) {
                statusStrip.warn(I18n.get("tablesql.noData"));
                return;
            }
            if (mapTable.isEditing() && !mapTable.getCellEditor().stopCellEditing()) return;
            try {
                List<TableSqlService.Mapping> list = new ArrayList<>();
                for (int i = 0; i < mapping.getRowCount(); i++) {
                    list.add(
                            new TableSqlService.Mapping(
                                    i,
                                    String.valueOf(mapping.getValueAt(i, 2)),
                                    TableSqlService.Type.valueOf(mapping.getValueAt(i, 3).toString()),
                                    Boolean.TRUE.equals(mapping.getValueAt(i, 0))));
                }
                var snapshot = table;
                String marker = nullToken.getText(), name = target.getText();
                boolean emptyNull = empty.isSelected();
                boolean includeDdl = ddlCheck.isSelected();
                var selected = (QueryResultExporter.Dialect) dialect.getSelectedItem();
                job(
                        () -> {
                            String inserts = getService().generate(
                                    snapshot, list, marker, emptyNull, name, selected);
                            if (!includeDdl) {
                                return inserts;
                            }
                            return buildCreateTableSql(name, list, selected) + "\n\n" + inserts;
                        },
                        value -> {
                            output.setText(value.toString());
                            output.setCaretPosition(0);
                            tabs.setSelectedIndex(2);
                            statusStrip.success(I18n.get("devtools.done"));
                        },
                        statusStrip);
            } catch (Exception error) {
                statusStrip.error(Errors.describeRoot(error));
            }
        });

        save.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setSelectedFile(new java.io.File("import.sql"));
            if (chooser.showSaveDialog(root) != JFileChooser.APPROVE_OPTION) return;
            Path path = chooser.getSelectedFile().toPath();
            if (Files.exists(path)
                    && !UIUtils.confirm(
                            root,
                            I18n.get("devtools.overwrite"),
                            I18n.get("devtools.save"))) return;
            String text = output.getText();
            job(
                    () -> {
                        new com.aqishi.toolbox.vault.AtomicFiles()
                                .write(path, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        return "";
                    },
                    v -> statusStrip.success(I18n.get("devtools.done")),
                    statusStrip);
        });

        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        root.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(ctrlEnter, "tablesql.run");
        root.getActionMap().put("tablesql.run", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                generate.doClick();
            }
        });
        return root;
    }

    private static char resolveSeparator(JComboBox<String> separator) {
        return separator.getSelectedIndex() == 2
                ? '\t'
                : separator.getSelectedItem().toString().charAt(0);
    }

    private void loadFromPath(Path path, JComboBox<String> separator, JComponent owner, StatusStrip statusStrip) {
        String lower = path.toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".csv") || lower.endsWith(".txt") || lower.endsWith(".tsv")) {
            char sep = lower.endsWith(".tsv") ? '\t' : resolveSeparator(separator);
            job(
                    () -> {
                        if (Files.size(path) > 8_000_000) {
                            throw new IllegalArgumentException(I18n.get("tablesql.limit"));
                        }
                        return getService().csv(Files.readString(path), sep);
                    },
                    value -> {
                        install((TableSqlService.Table) value);
                        statusStrip.success(I18n.get("tablesql.loaded", table.rows().size()));
                    },
                    statusStrip);
        } else {
            job(
                    () -> getService().sheets(path),
                    value -> {
                        @SuppressWarnings("unchecked")
                        List<String> sheets = (List<String>) value;
                        String sheet =
                                (String)
                                        JOptionPane.showInputDialog(
                                                owner,
                                                I18n.get("tablesql.sheet"),
                                                I18n.get("tablesql.sheet"),
                                                JOptionPane.PLAIN_MESSAGE,
                                                null,
                                                sheets.toArray(),
                                                sheets.isEmpty() ? null : sheets.get(0));
                        if (sheet != null) {
                            job(
                                    () -> getService().excel(path, sheet),
                                    v -> {
                                        install((TableSqlService.Table) v);
                                        statusStrip.success(I18n.get("tablesql.loaded", table.rows().size()));
                                    },
                                    statusStrip);
                        }
                    },
                    statusStrip);
        }
    }

    private static String buildCreateTableSql(
            String tableName,
            List<TableSqlService.Mapping> mappings,
            QueryResultExporter.Dialect dialect) {
        List<TableSqlService.Mapping> selected = mappings.stream()
                .filter(TableSqlService.Mapping::include)
                .toList();
        String safeTable = SqlTextSupport.safeIdentifier(
                tableName == null || tableName.isBlank() ? "imported_data" : tableName.trim());
        StringBuilder sb = new StringBuilder();
        sb.append("CREATE TABLE ").append(quoteIdent(safeTable, dialect)).append(" (\n");
        for (int i = 0; i < selected.size(); i++) {
            TableSqlService.Mapping m = selected.get(i);
            String col = SqlTextSupport.safeIdentifier(m.target().trim());
            sb.append("    ").append(quoteIdent(col, dialect))
                    .append(' ').append(columnType(m.type(), dialect));
            if (i + 1 < selected.size()) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append(");");
        return sb.toString();
    }

    private static String quoteIdent(String ident, QueryResultExporter.Dialect dialect) {
        if (dialect == QueryResultExporter.Dialect.MYSQL) {
            return "`" + ident.replace("`", "``") + "`";
        }
        return "\"" + ident.replace("\"", "\"\"") + "\"";
    }

    private static String columnType(TableSqlService.Type type, QueryResultExporter.Dialect dialect) {
        return switch (type) {
            case INTEGER -> dialect == QueryResultExporter.Dialect.ORACLE ? "NUMBER(19)" : "BIGINT";
            case DECIMAL -> "DECIMAL(18, 4)";
            case BOOLEAN -> dialect == QueryResultExporter.Dialect.ORACLE ? "NUMBER(1)" : "BOOLEAN";
            default -> dialect == QueryResultExporter.Dialect.ORACLE ? "VARCHAR2(500)" : "VARCHAR(500)";
        };
    }

    private void install(TableSqlService.Table value) {
        table = value;
        mapping.setRowCount(0);
        output.setText("");
        for (String name : value.columns()) mapping.addRow(new Object[] {true, name, name, "TEXT"});
        preview.setDataVector(
                value.rows().stream().limit(100).map(List::toArray).toArray(Object[][]::new),
                value.columns().toArray());
    }

    private void job(
            java.util.concurrent.Callable<?> task,
            java.util.function.Consumer<Object> done,
            StatusStrip statusStrip) {
        if (worker != null) return;
        actions.forEach(b -> b.setEnabled(false));
        statusStrip.info(I18n.get("devtools.working"));
        worker =
                new SwingWorker<Object, Void>() {
                    @Override
                    protected Object doInBackground() throws Exception {
                        return task.call();
                    }

                    @Override
                    protected void done() {
                        worker = null;
                        actions.forEach(b -> b.setEnabled(true));
                        try {
                            if (isCancelled()) {
                                statusStrip.warn(I18n.get("devtools.cancelled"));
                                return;
                            }
                            done.accept(get());
                        } catch (Exception error) {
                            statusStrip.error(Errors.describeRoot(error));
                        }
                    }
                };
        worker.execute();
    }

    @Override
    public void closeResources() {
        if (worker != null) worker.cancel(true);
    }
}
