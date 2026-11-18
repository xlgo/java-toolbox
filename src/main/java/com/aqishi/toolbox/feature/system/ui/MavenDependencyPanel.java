package com.aqishi.toolbox.feature.system.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.system.domain.MavenDependencyTree;
import com.aqishi.toolbox.feature.system.domain.MavenDependencyTree.Dependency;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import java.awt.*;
import java.util.*;
import java.util.List;

/**
 * Maven 依赖树分析面板：支持可搜索依赖树、冲突版本高亮及选中节点一键复制 {@code <exclusion>} XML 片段。
 */
public final class MavenDependencyPanel extends ToolPanel implements ManagedResourceOwner {
    private static final String SAMPLE =
            "com.example:app:jar:1.0\n"
                    + "+- com.example:client:jar:2.0:compile\n"
                    + "|  \\- com.fasterxml.jackson.core:jackson-databind:jar:2.15.2:compile\n"
                    + "\\- com.example:legacy:jar:1.0:compile\n"
                    + "   \\- (com.fasterxml.jackson.core:jackson-databind:jar:2.13.0:compile -"
                    + " omitted for conflict with 2.15.2)";

    private TextWorkbench workbench;
    private Timers.Debouncer filterDebouncer;

    public MavenDependencyPanel() {
        super(ToolCatalog.MAVEN_TREE);
    }

    @Override
    protected JComponent build() {
        JTextField filter = Fields.text("", I18n.get("network.kit.filterPlaceholder"));
        JCheckBox onlyConflict = Fields.check(I18n.get("system.kit.maven.onlyConflict"), false);
        FormGrid options = new FormGrid();
        options.row(I18n.get("maven.filter"), Layouts.wrapRow(filter, onlyConflict));
        options.fullRow(Fields.note(I18n.get("maven.hint")));

        Card optionsCard = Card.collapsible(I18n.get("tool.netdiag.label.options"));
        optionsCard.setContent(options);

        DefaultMutableTreeNode treeRoot = new DefaultMutableTreeNode("Dependencies");
        DefaultTreeModel treeModel = new DefaultTreeModel(treeRoot);
        JTree tree = new JTree(treeModel);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setCellRenderer(new DefaultTreeCellRenderer() {
            @Override
            public Component getTreeCellRendererComponent(JTree t, Object val, boolean sel,
                                                          boolean exp, boolean leaf, int row, boolean focus) {
                super.getTreeCellRendererComponent(t, val, sel, exp, leaf, row, focus);
                if (val instanceof DefaultMutableTreeNode node && node.getUserObject() instanceof Dependency d) {
                    boolean omitted = !d.note().isBlank();
                    String scope = d.scope().isBlank() ? "" : " [" + d.scope() + "]";
                    String note = d.note().isBlank() ? "" : " (" + d.note() + ")";
                    setText(d.coordinate() + scope + note);
                    if (!sel && omitted) {
                        setForeground(Tokens.danger());
                    }
                }
                return this;
            }
        });

        JButton copyExclBtn = Buttons.snug(I18n.get("system.kit.maven.copyExclusion"), WorkbenchIcons.copy());
        ActionBar treeBar = new ActionBar();
        treeBar.right(copyExclBtn);

        JPanel treePanel = Layouts.box(0, Tokens.SPACE_SM);
        treePanel.add(treeBar, BorderLayout.NORTH);
        treePanel.add(Fields.scrollBoxed(tree), BorderLayout.CENTER);

        workbench = new TextWorkbench(
                optionsCard,
                () -> {
                    String input = workbench.input.getText(), search = filter.getText();
                    return () -> {
                        var service = new MavenDependencyTree();
                        return service.report(service.parse(input), search);
                    };
                },
                SAMPLE
        ).enableLive(true);

        Buttons.bindCopy(copyExclBtn, () -> {
            Object obj = tree.getLastSelectedPathComponent();
            if (obj instanceof DefaultMutableTreeNode node && node.getUserObject() instanceof Dependency d) {
                return "<exclusion>\n  <groupId>" + d.group() + "</groupId>\n  <artifactId>" + d.artifact() + "</artifactId>\n</exclusion>";
            }
            return "";
        }, workbench.getStatusStrip());

        workbench.setStructuredResultView(I18n.get("kit.workbench.structuredTab"), treePanel);
        workbench.onResult(res -> rebuildTree(tree, treeRoot, treeModel,
                workbench.input.getText(), filter.getText(), onlyConflict.isSelected()));

        filterDebouncer = new Timers.Debouncer(260, () -> workbench.triggerRunNow());
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { filterDebouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { filterDebouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { filterDebouncer.trigger(); }
        });
        onlyConflict.addActionListener(e -> rebuildTree(tree, treeRoot, treeModel,
                workbench.input.getText(), filter.getText(), onlyConflict.isSelected()));

        JPanel root = Layouts.page();
        root.add(workbench);
        return root;
    }

    private static void rebuildTree(JTree tree, DefaultMutableTreeNode rootNode, DefaultTreeModel model,
                                    String rawInput, String query, boolean conflictsOnly) {
        rootNode.removeAllChildren();
        if (rawInput == null || rawInput.isBlank()) {
            model.reload();
            return;
        }
        try {
            List<Dependency> deps = new MavenDependencyTree().parse(rawInput);
            Set<String> conflictKeys = new HashSet<>();
            Map<String, Set<String>> versions = new HashMap<>();
            for (Dependency d : deps) {
                versions.computeIfAbsent(d.key(), k -> new HashSet<>()).add(d.version());
            }
            versions.forEach((k, vs) -> {
                if (vs.size() > 1) conflictKeys.add(k);
            });

            String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            Map<String, DefaultMutableTreeNode> byPath = new LinkedHashMap<>();
            for (Dependency d : deps) {
                if (conflictsOnly && !conflictKeys.contains(d.key()) && d.path().size() > 1) continue;
                if (!q.isEmpty() && !d.coordinate().toLowerCase(Locale.ROOT).contains(q) && d.path().size() > 1) continue;
                DefaultMutableTreeNode node = new DefaultMutableTreeNode(d);
                String fullKey = String.join(" -> ", d.path());
                DefaultMutableTreeNode parent = rootNode;
                if (d.path().size() > 1) {
                    String parentKey = String.join(" -> ", d.path().subList(0, d.path().size() - 1));
                    DefaultMutableTreeNode p = byPath.get(parentKey);
                    if (p != null) parent = p;
                }
                parent.add(node);
                byPath.put(fullKey, node);
            }
            model.reload();
            for (int i = 0; i < tree.getRowCount() && i < 200; i++) {
                tree.expandRow(i);
            }
        } catch (Exception ignored) {
            model.reload();
        }
    }

    @Override
    public void closeResources() {
        if (filterDebouncer != null) filterDebouncer.cancel();
        if (workbench != null) workbench.closeResources();
    }
}
