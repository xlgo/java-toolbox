package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.feature.codec.domain.XPathService;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * XPath 查询与 XSLT 转换工作台：
 * 懒初始化服务、CodeEditor 行号与文件拖放、250ms 防抖异步查询与非阻塞 StatusStrip 状态反馈。
 */
public class XPathPanel extends ToolPanel implements ManagedResourceOwner {

    private volatile XPathService service;
    private final AtomicLong queryGen = new AtomicLong();
    private SwingWorker<XPathService.QueryResult, Void> queryWorker;
    private Timers.Debouncer queryDebouncer;
    private StatusStrip statusStrip;

    private JTextField expressionField;
    private JComboBox<String> commonCombo;
    private JComboBox<String> modeCombo;
    private JCheckBox namespaceCheck;
    private JTextArea xmlArea;
    private JTextArea resultArea;
    private Badges.BadgeLabel matchBadge;

    private JTextArea xsltXmlArea;
    private JTextArea xsltArea;
    private JTextArea xsltResultArea;
    private JCheckBox indentCheck;
    private Badges.BadgeLabel xsltBadge;

    private List<String> commonKeys = new ArrayList<>();

    public XPathPanel() {
        super(ToolCatalog.XPATH_TOOL);
    }

    public XPathPanel(XPathService service) {
        this(ToolCatalog.XPATH_TOOL, service);
    }

    public XPathPanel(ToolDescriptor descriptor, XPathService service) {
        super(Objects.requireNonNull(descriptor, "descriptor"));
        this.service = Objects.requireNonNull(service, "service");
    }

    private XPathService getService() {
        XPathService current = service;
        if (current == null) {
            synchronized (this) {
                current = service;
                if (current == null) {
                    current = new XPathService();
                    service = current;
                }
            }
        }
        return current;
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();
        JTabbedPane tabs = new JTabbedPane();
        tabs.setBorder(null);
        tabs.addTab(I18n.get("tool.xpath.tab.query"), buildQueryTab());
        tabs.addTab(I18n.get("tool.xpath.tab.transform"), buildTransformTab());
        root.add(tabs, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildQueryTab() {
        JPanel panel = new JPanel(new BorderLayout(0, Tokens.SPACE_MD));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(
                Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM));

        expressionField = Fields.mono("//item[@price>100]/@sku");
        expressionField.putClientProperty("JTextField.placeholderText",
                I18n.get("tool.xpath.placeholder.expression"));

        Map<String, String> expressions = XPathService.commonExpressions();
        String[] items = new String[expressions.size() + 1];
        items[0] = I18n.get("tool.xpath.common.placeholder");
        commonKeys = new ArrayList<>();
        commonKeys.add("");
        int index = 1;
        for (Map.Entry<String, String> entry : expressions.entrySet()) {
            items[index++] = entry.getKey() + "  —  " + I18n.get(entry.getValue());
            commonKeys.add(entry.getKey());
        }
        commonCombo = Fields.combo(items);

        modeCombo = Fields.combo(new String[]{
                I18n.get("tool.xpath.mode.auto"),
                I18n.get("tool.xpath.mode.nodeset"),
                I18n.get("tool.xpath.mode.string"),
                I18n.get("tool.xpath.mode.number"),
                I18n.get("tool.xpath.mode.boolean")});

        namespaceCheck = Fields.check(I18n.get("tool.xpath.opt.namespace"), true);
        JButton namespacesBtn = Buttons.snug(I18n.get("tool.xpath.btn.namespaces"));
        JButton executeBtn = Buttons.primary(I18n.get("tool.xpath.btn.execute"), WorkbenchIcons.play());

        FormGrid form = new FormGrid();
        form.row(I18n.get("tool.xpath.label.expression"), expressionField, commonCombo);
        form.row(I18n.get("tool.xpath.label.options"),
                Layouts.wrapRow(Tokens.SPACE_SM, 0, modeCombo, namespaceCheck, namespacesBtn, executeBtn));
        Card configCard = Card.collapsible(I18n.get("tool.xpath.card.config"));
        configCard.setContent(form);

        xmlArea = Fields.area(12, 30);
        xmlArea.setText(XPathService.SAMPLE_XML);
        Card xmlCard = Card.flush(I18n.get("tool.xpath.card.input"));
        xmlCard.setContent(CodeEditor.wrap(xmlArea, true).enableFileDrop(2_000_000, statusStrip::error));
        JButton sampleBtn = Buttons.snug(I18n.get("tool.xpath.btn.sample"));
        JButton clearBtn = Buttons.danger(I18n.get("tool.xpath.btn.clear"), WorkbenchIcons.clear());
        xmlCard.addHeaderAction(sampleBtn);
        xmlCard.addHeaderAction(clearBtn);

        resultArea = Fields.output(12, 30);
        Card resultCard = Card.flush(I18n.get("tool.xpath.card.output"));
        resultCard.setContent(CodeEditor.wrap(resultArea, true));
        matchBadge = Badges.neutral("0");
        JButton copyBtn = Buttons.snug(I18n.get("tool.xpath.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, resultArea::getText, statusStrip);
        resultCard.addHeaderStatus(matchBadge);
        resultCard.addHeaderAction(copyBtn);

        panel.add(configCard, BorderLayout.NORTH);
        panel.add(Layouts.splitHorizontal(xmlCard, resultCard, 0.5, 0.5), BorderLayout.CENTER);

        queryDebouncer = new Timers.Debouncer(250, this::evaluate);
        DocumentListener autoTrigger = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { queryDebouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { queryDebouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { queryDebouncer.trigger(); }
        };
        xmlArea.getDocument().addDocumentListener(autoTrigger);
        expressionField.getDocument().addDocumentListener(autoTrigger);

        executeBtn.addActionListener(e -> evaluate());
        expressionField.addActionListener(e -> evaluate());
        modeCombo.addActionListener(e -> evaluate());
        namespaceCheck.addActionListener(e -> evaluate());
        commonCombo.addActionListener(e -> {
            int selected = commonCombo.getSelectedIndex();
            if (selected > 0 && selected < commonKeys.size()) {
                expressionField.setText(commonKeys.get(selected));
                evaluate();
            }
        });
        namespacesBtn.addActionListener(e -> showNamespaces());
        sampleBtn.addActionListener(e -> {
            xmlArea.setText(XPathService.SAMPLE_XML);
            expressionField.setText("//item[@price>100]/@sku");
            evaluate();
        });
        clearBtn.addActionListener(e -> {
            queryGen.incrementAndGet();
            if (queryWorker != null) queryWorker.cancel(true);
            xmlArea.setText("");
            resultArea.setText("");
            matchBadge.setBadge("0", Badges.Tone.NEUTRAL);
            statusStrip.info(I18n.get("tool.xpath.status.cleared"));
        });

        evaluate();
        return panel;
    }

    private void evaluate() {
        long ticket = queryGen.incrementAndGet();
        if (queryWorker != null && !queryWorker.isDone()) {
            queryWorker.cancel(true);
        }
        String xml = xmlArea.getText();
        String expr = expressionField.getText();
        boolean ns = namespaceCheck.isSelected();
        XPathService.ResultMode mode = switch (modeCombo.getSelectedIndex()) {
            case 1 -> XPathService.ResultMode.NODESET;
            case 2 -> XPathService.ResultMode.STRING;
            case 3 -> XPathService.ResultMode.NUMBER;
            case 4 -> XPathService.ResultMode.BOOLEAN;
            default -> XPathService.ResultMode.AUTO;
        };

        queryWorker = new SwingWorker<>() {
            @Override
            protected XPathService.QueryResult doInBackground() {
                return getService().query(xml, expr, mode, ns);
            }

            @Override
            protected void done() {
                if (isCancelled() || ticket != queryGen.get()) return;
                try {
                    XPathService.QueryResult result = get();
                    if (result.isSuccess()) {
                        resultArea.setText(result.getOutput());
                        resultArea.setCaretPosition(0);
                        matchBadge.setBadge(String.valueOf(result.getMatchCount()),
                                result.getMatchCount() == 0 ? Badges.Tone.WARNING : Badges.Tone.SUCCESS);
                        statusStrip.success(I18n.get("tool.xpath.status.matched",
                                result.getMatchCount(), result.getElapsedMs()));
                    } else {
                        resultArea.setText(localizeError(result.getErrorMessage()));
                        matchBadge.setBadge("!", Badges.Tone.DANGER);
                        statusStrip.error(I18n.get("tool.xpath.status.error"));
                    }
                } catch (Exception ex) {
                    statusStrip.error(Errors.describeRoot(ex));
                }
            }
        };
        queryWorker.execute();
    }

    private void showNamespaces() {
        Map<String, String> namespaces = getService().discoverNamespaces(xmlArea.getText());
        if (namespaces.isEmpty()) {
            statusStrip.info(I18n.get("tool.xpath.ns.none"));
            return;
        }
        StringBuilder text = new StringBuilder(I18n.get("tool.xpath.ns.header")).append('\n');
        for (Map.Entry<String, String> entry : namespaces.entrySet()) {
            text.append('\n').append(entry.getKey()).append(" = ").append(entry.getValue());
        }
        UIUtils.info(getView(), text.toString());
    }

    private JComponent buildTransformTab() {
        JPanel panel = new JPanel(new BorderLayout(0, Tokens.SPACE_MD));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(
                Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM, Tokens.SPACE_SM));

        xsltXmlArea = Fields.area(8, 30);
        xsltXmlArea.setText(XPathService.SAMPLE_XML);
        Card xmlCard = Card.flush(I18n.get("tool.xpath.card.input"));
        xmlCard.setContent(CodeEditor.wrap(xsltXmlArea, true).enableFileDrop(2_000_000, statusStrip::error));

        xsltArea = Fields.area(8, 30);
        xsltArea.setText(XPathService.SAMPLE_XSLT);
        Card stylesheetCard = Card.flush(I18n.get("tool.xpath.card.stylesheet"));
        stylesheetCard.setContent(CodeEditor.wrap(xsltArea, true).enableFileDrop(1_000_000, statusStrip::error));

        JButton transformBtn = Buttons.primary(I18n.get("tool.xpath.btn.transform"), WorkbenchIcons.play());
        JButton sampleBtn = Buttons.snug(I18n.get("tool.xpath.btn.sample"));
        indentCheck = Fields.check(I18n.get("tool.xpath.opt.indent"), true);
        stylesheetCard.addHeaderAction(indentCheck);
        stylesheetCard.addHeaderAction(sampleBtn);
        stylesheetCard.addHeaderAction(transformBtn);

        xsltResultArea = Fields.output(10, 30);
        Card resultCard = Card.flush(I18n.get("tool.xpath.card.transformOutput"));
        resultCard.setContent(CodeEditor.wrap(xsltResultArea, true));
        xsltBadge = Badges.neutral(I18n.get("tool.xpath.status.ready"));
        JButton copyBtn = Buttons.snug(I18n.get("tool.xpath.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, xsltResultArea::getText, statusStrip);
        resultCard.addHeaderStatus(xsltBadge);
        resultCard.addHeaderAction(copyBtn);

        JSplitPane sources = Layouts.splitVertical(xmlCard, stylesheetCard, 0.5, 0.5);
        panel.add(Layouts.splitHorizontal(sources, resultCard, 0.5, 0.5), BorderLayout.CENTER);

        transformBtn.addActionListener(event -> transform());
        indentCheck.addActionListener(event -> transform());
        sampleBtn.addActionListener(event -> {
            xsltXmlArea.setText(XPathService.SAMPLE_XML);
            xsltArea.setText(XPathService.SAMPLE_XSLT);
            transform();
        });
        return panel;
    }

    private void transform() {
        XPathService.TransformResult result = getService().transform(
                xsltXmlArea.getText(), xsltArea.getText(), indentCheck.isSelected());
        if (result.isSuccess()) {
            xsltResultArea.setText(result.getOutput());
            xsltResultArea.setCaretPosition(0);
            xsltBadge.setBadge(result.getElapsedMs() + " ms", Badges.Tone.SUCCESS);
            statusStrip.success(I18n.get("tool.xpath.status.transformed", result.getElapsedMs()));
        } else {
            xsltResultArea.setText(localizeError(result.getErrorMessage()));
            xsltBadge.setBadge("!", Badges.Tone.DANGER);
            statusStrip.error(I18n.get("tool.xpath.status.error"));
        }
    }

    private String localizeError(String raw) {
        if (raw == null) return "";
        return switch (raw) {
            case "empty.xml" -> I18n.get("tool.xpath.error.emptyXml");
            case "empty.expression" -> I18n.get("tool.xpath.error.emptyExpression");
            case "empty.stylesheet" -> I18n.get("tool.xpath.error.emptyStylesheet");
            default -> raw;
        };
    }

    @Override
    public void closeResources() {
        queryGen.incrementAndGet();
        if (queryDebouncer != null) queryDebouncer.cancel();
        if (queryWorker != null && !queryWorker.isDone()) queryWorker.cancel(true);
    }
}
