package com.aqishi.toolbox.feature.codec.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.util.I18n;
import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;

/**
 * XML 格式化 / 压缩面板：自适应深浅色主题折叠树，完整保留 CDATA 与 Comment 节点，支持缩进宽度配置。
 */
public class XmlPanel extends AbstractTreeFormatPanel {

    private JComboBox<Integer> indentCombo;

    public XmlPanel() {
        super(ToolCatalog.XML_FORMAT);
    }

    @Override
    protected String configTitle() {
        return "XML 格式化";
    }

    @Override
    protected String caption() {
        return "美化输出为可折叠的标签树，压缩输出为单行文本";
    }

    @Override
    protected String inputCardTitle() {
        return "输入 XML";
    }

    @Override
    protected String treeRootLabel() {
        return "XML";
    }

    @Override
    protected String parseErrorPrefix() {
        return "XML 解析出错：";
    }

    @Override
    protected String defaultInput() {
        return "<application name=\"JavaToolbox\" version=\"1.2.0\">\n  <server port=\"8080\" enableTls=\"false\">\n    <host>localhost</host>\n    <timeout connection=\"5000\" socket=\"30000\" />\n  </server>\n  <modules>\n    <module id=\"bpmn\" active=\"true\">\n      <name>BPMN 2.0 Designer</name>\n      <tags>\n        <tag>workflow</tag>\n        <tag>editor</tag>\n        <tag>xml</tag>\n      </tags>\n    </module>\n    <module id=\"k8s\" active=\"true\">\n      <name>Kubernetes Generator</name>\n      <tags>\n        <tag>yaml</tag>\n        <tag>k8s</tag>\n        <tag>deploy</tag>\n      </tags>\n    </module>\n  </modules>\n  <properties>\n    <property key=\"theme\" value=\"dark\" />\n    <property key=\"maxHistory\" value=\"50\" />\n  </properties>\n</application>";
    }

    @Override
    protected void addExtraActions(ActionBar bar) {
        indentCombo = Fields.combo(new Integer[]{2, 4}, 64);
        indentCombo.addActionListener(e -> runFormatAsync(false));
        bar.right(Layouts.wrapRow(4, 0, Fields.label(I18n.get("codec.kit.indent")), indentCombo));
    }

    @Override
    protected DefaultMutableTreeNode buildTreeRoot(String xml) throws Exception {
        InputSource src = new InputSource(new StringReader(xml.trim()));
        Document doc = newSecureDocumentBuilder().parse(src);
        return convertDomNodeToTreeNode(doc.getDocumentElement());
    }

    @Override
    protected void buildTree(String xml) throws Exception {
        prettyTree.setModel(new DefaultTreeModel(buildTreeRoot(xml)));
        for (int i = 0; i < prettyTree.getRowCount(); i++) {
            prettyTree.expandRow(i);
        }
    }

    @Override
    protected String prettyText(String xml) throws Exception {
        int spaces = indentCombo != null && indentCombo.getSelectedItem() instanceof Integer val ? val : 2;
        return format(xml, true, spaces);
    }

    @Override
    protected String compactText(String xml) throws Exception {
        return format(xml, false, 2);
    }

    private String format(String xml, boolean pretty, int indentSpaces) throws Exception {
        if (xml == null || xml.trim().isEmpty()) return "";
        InputSource src = new InputSource(new StringReader(xml.trim()));
        Document document = newSecureDocumentBuilder().parse(src);

        Transformer transformer = newSecureTransformer();
        if (pretty) {
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", String.valueOf(indentSpaces));
        } else {
            transformer.setOutputProperty(OutputKeys.INDENT, "no");
        }

        StringWriter writer = new StringWriter();
        transformer.transform(new DOMSource(document), new StreamResult(writer));
        String result = writer.toString();
        if (!pretty) {
            result = result.replaceAll(">\\s+<", "><").trim();
        }
        return result;
    }

    private static DocumentBuilder newSecureDocumentBuilder() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder();
    }

    private static Transformer newSecureTransformer() throws Exception {
        TransformerFactory tf = TransformerFactory.newInstance();
        tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        return tf.newTransformer();
    }

    private DefaultMutableTreeNode convertDomNodeToTreeNode(Node node) {
        if (node.getNodeType() == Node.COMMENT_NODE) {
            String comment = "<html><span style='color:" + CodeTreeCellRenderer.C_MUTED
                    + "'><i>&lt;!-- " + escapeHtml(node.getNodeValue()) + " --&gt;</i></span></html>";
            return new DefaultMutableTreeNode(new CodeFolderNode(comment, comment));
        }
        if (node.getNodeType() == Node.CDATA_SECTION_NODE) {
            String cdata = "<html><span style='color:" + CodeTreeCellRenderer.C_STR
                    + "'>&lt;![CDATA[" + escapeHtml(node.getNodeValue()) + "]]&gt;</span></html>";
            return new DefaultMutableTreeNode(new CodeFolderNode(cdata, cdata));
        }

        String nodeName = escapeHtml(node.getNodeName());
        StringBuilder attrsHtml = new StringBuilder();
        if (node.hasAttributes()) {
            NamedNodeMap attrs = node.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                attrsHtml.append(" <span style='color:").append(CodeTreeCellRenderer.C_NUM).append("'>")
                        .append(escapeHtml(attr.getNodeName()))
                        .append("</span>=<span style='color:").append(CodeTreeCellRenderer.C_STR).append("'>\"")
                        .append(escapeHtml(attr.getNodeValue()))
                        .append("\"</span>");
            }
        }

        String tagColor = CodeTreeCellRenderer.C_KEY;
        String open = "<html><span style='color:" + tagColor + "'><b>&lt;" + nodeName + "</b></span>" + attrsHtml + "<span style='color:" + tagColor + "'><b>&gt;</b></span></html>";
        String close = "<html><span style='color:" + tagColor + "'><b>&lt;" + nodeName + "</b></span>" + attrsHtml + "<span style='color:" + tagColor + "'><b>&gt;...&lt;/" + nodeName + "&gt;</b></span></html>";

        NodeList children = node.getChildNodes();
        if (children.getLength() == 1 && children.item(0).getNodeType() == Node.TEXT_NODE) {
            String textContent = escapeHtml(children.item(0).getTextContent().trim());
            String leafText = "<html><span style='color:" + tagColor + "'><b>&lt;" + nodeName + "</b></span>" + attrsHtml
                    + "<span style='color:" + tagColor + "'><b>&gt;</b></span>"
                    + textContent + "<span style='color:" + tagColor + "'><b>&lt;/" + nodeName + "&gt;</b></span></html>";
            return new DefaultMutableTreeNode(new CodeFolderNode(leafText, leafText));
        }

        DefaultMutableTreeNode container = new DefaultMutableTreeNode(new CodeFolderNode(open, close));
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            short type = child.getNodeType();
            if (type == Node.ELEMENT_NODE || type == Node.COMMENT_NODE || type == Node.CDATA_SECTION_NODE) {
                container.add(convertDomNodeToTreeNode(child));
            } else if (type == Node.TEXT_NODE) {
                String trimmed = child.getTextContent().trim();
                if (!trimmed.isEmpty()) {
                    String textLine = "<html><span>" + escapeHtml(trimmed) + "</span></html>";
                    container.add(new DefaultMutableTreeNode(new CodeFolderNode(textLine, textLine)));
                }
            }
        }

        String endText = "<html><span style='color:" + tagColor + "'><b>&lt;/" + nodeName + "&gt;</b></span></html>";
        container.add(new DefaultMutableTreeNode(new CodeFolderNode(endText, endText)));
        return container;
    }
}
