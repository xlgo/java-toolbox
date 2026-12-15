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
import com.aqishi.toolbox.ui.kit.KitBorders;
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
    private StatusStrip transformStatus;

    private JTextField expressionField;
    private JComboBox<String> commonCombo;
    private JComboBox<String> modeCombo;
    private JCheckBox namespaceCheck;
    private JTextArea xmlArea;
    private JTextArea resultArea;
    private Badges.BadgeLabel matchBadge;
    private JButton queryCopy;

    private JTextArea xsltXmlArea;
    private JTextArea xsltArea;
    private JTextArea xsltResultArea;
    private JCheckBox indentCheck;
    private Badges.BadgeLabel xsltBadge;
    private JButton transformCopy;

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
        transformStatus = new StatusStrip();
        JTabbedPane tabs = new JTabbedPane();
        tabs.setBorder(null);
        tabs.addTab(I18n.get("tool.xpath.tab.query"), tab(buildQueryTab(), statusStrip));
        tabs.addTab(I18n.get("tool.xpath.tab.transform"), tab(buildTransformTab(), transformStatus));
        tabs.addChangeListener(e -> root.revalidate());
        root.add(tabs, BorderLayout.CENTER);
        return root;
    }

    private static JPanel tab(JComponent body, StatusStrip status) {
        // A hidden three-editor XSLT tab must not force extra scrolling on a short XPath query.
        JPanel panel = new JPanel(new BorderLayout(0, Tokens.SPACE_MD)) {
            @Override public Dimension getMinimumSize() {
                if (!isVisible()) return new Dimension();
                Dimension size = Layouts.pageMinimum(body);
                return new Dimension(size.width,
                        size.height + getInsets().top + Tokens.SPACE_MD + status.getPreferredSize().height);
            }
        };
        panel.setOpaque(false);
        panel.setBorder(KitBorders.padding(Tokens.SPACE_SM, 0, 0, 0));
        panel.add(body, BorderLayout.CENTER);
        panel.add(status, BorderLayout.SOUTH);
        return panel;
    }

    private JComponent buildQueryTab() {
        JPanel panel = Layouts.box(0, Tokens.SPACE_MD);

        expressionField = Fields.mono("//item[@price>100]/@sku");
        expressionField.setMinimumSize(expressionField.getPreferredSize());
        expressionField.putClientProperty("JTextField.placeholderText",
                I18n.get("tool.xpath.placeholder.expression"));

        Map<String, String> expressions = XPathService.commonExpressions();
        String[] items = new String[expressions.size() + 1];
        items[0] = I18n.get("tool.xpath.common.placeholder");
        commonKeys = new ArrayList<>();
        commonKeys.add("");
        int index = 1;
        for (Map.Entry<String, String> entry : expressions.entrySet()) {
            items[index++] = I18n.get(entry.getValue()) + "  —  " + entry.getKey();
            commonKeys.add(entry.getKey());
        }
        commonCombo = Fields.combo(items, 146);
        commonCombo.getAccessibleContext().setAccessibleName(items[0]);

        modeCombo = Fields.combo(new String[]{
                I18n.get("tool.xpath.mode.auto"),
                I18n.get("tool.xpath.mode.nodeset"),
                I18n.get("tool.xpath.mode.string"),
                I18n.get("tool.xpath.mode.number"),
                I18n.get("tool.xpath.mode.boolean")}, 110);
        modeCombo.setToolTipText(I18n.get("tool.xpath.label.mode"));
        modeCombo.getAccessibleContext().setAccessibleName(modeCombo.getToolTipText());

        namespaceCheck = Fields.check(I18n.get("tool.xpath.opt.namespaceAware"), true);
        namespaceCheck.setToolTipText(I18n.get("tool.xpath.opt.namespaceAware.tip"));
        JButton namespacesBtn = Buttons.snug(I18n.get("tool.xpath.btn.namespaces"));
        JButton executeBtn = Buttons.primary(I18n.get("tool.xpath.btn.execute"), WorkbenchIcons.play());

        FormGrid form = new FormGrid();
        form.row(I18n.get("tool.xpath.label.expression"), expressionField, commonCombo);
        Card configCard = Card.collapsible(I18n.get("tool.xpath.card.config"));
        configCard.addHeaderAction(modeCombo).addHeaderAction(namespaceCheck).addHeaderAction(executeBtn);
        configCard.setContent(form);

        xmlArea = Fields.area(12, 30);
        xmlArea.setText(XPathService.SAMPLE_XML);
        xmlArea.setCaretPosition(0);
        Card xmlCard = Card.flush(I18n.get("tool.xpath.card.input"));
        xmlCard.setContent(CodeEditor.wrap(xmlArea, true).withWrapControl()
                .enableFileDrop(2_000_000, statusStrip::error));
        JButton sampleBtn = Buttons.snug(I18n.get("tool.xpath.btn.sample"));
        JButton clearBtn = Buttons.danger(I18n.get("tool.xpath.btn.clear"), WorkbenchIcons.clear());
        xmlCard.addHeaderAction(namespacesBtn).addHeaderAction(sampleBtn).addHeaderAction(clearBtn);
        xmlCard.setMinimumSize(new Dimension(374, 156));

        resultArea = Fields.output(12, 30);
        Card resultCard = Card.flush(I18n.get("tool.xpath.card.output"));
        resultCard.setContent(CodeEditor.wrap(resultArea, true).withWrapControl());
        resultCard.setMinimumSize(new Dimension(294, 148));
        matchBadge = Badges.neutral("0");
        queryCopy = Buttons.snug(I18n.get("tool.xpath.btn.copy"), WorkbenchIcons.copy());
        queryCopy.setEnabled(false);
        Buttons.bindCopy(queryCopy, resultArea::getText, statusStrip);
        resultCard.addHeaderStatus(matchBadge);
        resultCard.addHeaderAction(queryCopy);

        panel.add(configCard, BorderLayout.NORTH);
        panel.add(Layouts.adaptiveSplit(xmlCard, resultCard, 760, 0.54, 0.52), BorderLayout.CENTER);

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
                commonCombo.setSelectedIndex(0);
                expressionField.requestFocusInWindow();
                evaluate();
            }
        });
        namespacesBtn.addActionListener(e -> showNamespaces());
        sampleBtn.addActionListener(e -> {
            xmlArea.setText(XPathService.SAMPLE_XML);
            xmlArea.setCaretPosition(0);
            expressionField.setText("//item[@price>100]/@sku");
            evaluate();
        });
        clearBtn.addActionListener(e -> {
            queryGen.incrementAndGet();
            if (queryWorker != null) queryWorker.cancel(true);
            xmlArea.setText("");
            queryDebouncer.cancel();
            resultArea.setText("");
            queryCopy.setEnabled(false);
            matchBadge.setBadge("0", Badges.Tone.NEUTRAL);
            statusStrip.info(I18n.get("tool.xpath.status.cleared"));
        });

        evaluate();
        return panel;
    }

    private void evaluate() {
        queryDebouncer.cancel();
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
                    queryCopy.setEnabled(resultArea.getDocument().getLength() > 0);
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
        JPanel panel = Layouts.box();

        xsltXmlArea = Fields.area(8, 30);
        xsltXmlArea.setText(XPathService.SAMPLE_XML);
        xsltXmlArea.setCaretPosition(0);
        Card xmlCard = Card.flush(I18n.get("tool.xpath.card.input"));
        xmlCard.setContent(CodeEditor.wrap(xsltXmlArea, true).withWrapControl()
                .enableFileDrop(2_000_000, transformStatus::error));
        xmlCard.setMinimumSize(new Dimension(325, 148));

        xsltArea = Fields.area(8, 30);
        xsltArea.setText(XPathService.SAMPLE_XSLT);
        xsltArea.setCaretPosition(0);
        Card stylesheetCard = Card.flush(I18n.get("tool.xpath.card.stylesheet"));
        stylesheetCard.setContent(CodeEditor.wrap(xsltArea, true).withWrapControl()
                .enableFileDrop(1_000_000, transformStatus::error));
        stylesheetCard.setMinimumSize(new Dimension(370, 156));

        JButton transformBtn = Buttons.primary(I18n.get("tool.xpath.btn.transform"), WorkbenchIcons.play());
        JButton sampleBtn = Buttons.snug(I18n.get("tool.xpath.btn.sample"));
        indentCheck = Fields.check(I18n.get("tool.xpath.opt.indent"), true);
        xmlCard.addHeaderAction(sampleBtn);
        stylesheetCard.addHeaderAction(indentCheck).addHeaderAction(transformBtn);

        xsltResultArea = Fields.output(10, 30);
        Card resultCard = Card.flush(I18n.get("tool.xpath.card.transformOutput"));
        resultCard.setContent(CodeEditor.wrap(xsltResultArea, true).withWrapControl());
        resultCard.setMinimumSize(new Dimension(315, 148));
        xsltBadge = Badges.neutral(I18n.get("tool.xpath.status.ready"));
        transformCopy = Buttons.snug(I18n.get("tool.xpath.btn.copy"), WorkbenchIcons.copy());
        transformCopy.setEnabled(false);
        Buttons.bindCopy(transformCopy, xsltResultArea::getText, transformStatus);
        resultCard.addHeaderStatus(xsltBadge);
        resultCard.addHeaderAction(transformCopy);

        JSplitPane sources = Layouts.adaptiveSplit(xmlCard, stylesheetCard, 840, 0.48, 0.5);
        panel.add(Layouts.adaptiveSplit(sources, resultCard, 790, 0.54, 0.66), BorderLayout.CENTER);

        transformBtn.addActionListener(event -> transform());
        indentCheck.addActionListener(event -> transform());
        sampleBtn.addActionListener(event -> {
            xsltXmlArea.setText(XPathService.SAMPLE_XML);
            xsltXmlArea.setCaretPosition(0);
            xsltArea.setText(XPathService.SAMPLE_XSLT);
            xsltArea.setCaretPosition(0);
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
            transformStatus.success(I18n.get("tool.xpath.status.transformed", result.getElapsedMs()));
        } else {
            xsltResultArea.setText(localizeError(result.getErrorMessage()));
            xsltBadge.setBadge("!", Badges.Tone.DANGER);
            transformStatus.error(I18n.get("tool.xpath.status.error"));
        }
        transformCopy.setEnabled(xsltResultArea.getDocument().getLength() > 0);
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
