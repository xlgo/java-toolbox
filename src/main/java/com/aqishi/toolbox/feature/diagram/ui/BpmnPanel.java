package com.aqishi.toolbox.feature.diagram.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.feature.diagram.domain.LayeredLayout;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.ActionBar;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.DropZones;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.KitBorders;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * BPMN 2.0 流程图设计器：支持节点连接点及吸附连线、框选批量移动、右键上下文菜单、无限画布自适应扩容、一键自动拓扑排版。
 */
public class BpmnPanel extends ToolPanel {

    // 核心节点类型定义
    public static final String TYPE_START = "startEvent";
    public static final String TYPE_END = "endEvent";
    public static final String TYPE_USER_TASK = "userTask";
    public static final String TYPE_SERVICE_TASK = "serviceTask";
    public static final String TYPE_RECEIVE_TASK = "receiveTask";
    public static final String TYPE_SEND_TASK = "sendTask";
    public static final String TYPE_SCRIPT_TASK = "scriptTask";
    public static final String TYPE_BUSINESS_RULE_TASK = "businessRuleTask";
    public static final String TYPE_GATEWAY = "exclusiveGateway";
    public static final String TYPE_PARALLEL_GATEWAY = "parallelGateway";
    public static final String TYPE_EVENT_GATEWAY = "eventGateway";

    // 设计器工作模式
    private enum Mode {
        SELECT, SELECT_BOX, ADD_START, ADD_END, ADD_USER, ADD_SERVICE, ADD_RECEIVE, ADD_SEND, ADD_SCRIPT, ADD_RULE, ADD_EXCLUSIVE, ADD_PARALLEL, ADD_EVENT, CONNECT
    }

    private Mode currentMode = Mode.SELECT;

    // 数据模型
    private final List<BpmnNode> nodes = new ArrayList<>();
    private final List<BpmnEdge> edges = new ArrayList<>();

    // 选中元素管理
    private final List<BpmnNode> selectedNodes = new ArrayList<>();
    private BpmnNode selectedNode = null; 
    private BpmnEdge selectedEdge = null;

    // 交互辅助状态
    private BpmnNode draggedNode = null;
    private BpmnNode connectSourceNode = null;
    private int connectSourcePortIndex = 1; 
    private boolean isConnectingViaHandle = false;

    // 磁吸状态
    private BpmnNode tempTargetNode = null;
    private int tempTargetPortIndex = -1;

    // 框选辅助状态
    private Point selectionStart = null;
    private Rectangle selectionRect = null;

    private Point lastMousePoint = new Point();
    private Point currentMousePoint = new Point();

    // UI 组件
    private CanvasPanel canvasPanel;
    private JScrollPane scrollPane; // 提取为成员变量，用于无限画布视口位移补偿
    private JTextField idField;
    private JTextField nameField;
    private JTextField condField;
    private JPanel propPanel;
    private JLabel modeLabel;
    // 属性表单的标签与空态说明：跟随各自的输入框显示 / 隐藏，
    // 原来靠扫描 propPanel 的子组件按文案前缀匹配，换成表单网格后直接持有引用
    private JLabel idLabel;
    private JLabel nameLabel;
    private JLabel condLabel;
    private JLabel propEmptyHint;
    private StatusStrip statusStrip;
    private JButton undoBtn;
    private JButton redoBtn;

    private boolean updatingProperties = false;
    private boolean orthogonalRouting = false;
    private double zoomFactor = 1.0;

    private final Deque<GraphSnapshot> undoStack = new ArrayDeque<>();
    private final Deque<GraphSnapshot> redoStack = new ArrayDeque<>();
    private static final int MAX_HISTORY = 50;

    public BpmnPanel() {
        super(ToolCatalog.BPMN_DESIGNER);
    }

    private void initDefaultProcess() {
        BpmnNode start = new BpmnNode(TYPE_START, "StartEvent_1", "开始", 60, 180);
        BpmnNode task = new BpmnNode(TYPE_USER_TASK, "Activity_1", "用户审批", 180, 170);
        BpmnNode gateway = new BpmnNode(TYPE_GATEWAY, "Gateway_1", "是否同意", 350, 175);
        BpmnNode serviceTask = new BpmnNode(TYPE_SERVICE_TASK, "Activity_2", "发送通知", 460, 80);
        BpmnNode end1 = new BpmnNode(TYPE_END, "EndEvent_1", "结束", 620, 180);
        
        nodes.add(start);
        nodes.add(task);
        nodes.add(gateway);
        nodes.add(serviceTask);
        nodes.add(end1);

        edges.add(new BpmnEdge("Flow_1", "", start, task, 1, 3));
        edges.add(new BpmnEdge("Flow_2", "", task, gateway, 1, 3));
        edges.add(new BpmnEdge("Flow_3", "同意", gateway, serviceTask, 0, 3));
        edges.add(new BpmnEdge("Flow_4", "", serviceTask, end1, 1, 0));
        
    }

    @Override
    protected JComponent build() {
        // 图形编辑器的三栏结构：左元素调色板 → 中画布 → 右属性表单。
        // 原来 13 个纯图标的模式切换按钮和「导出 / 清空」挤在同一条 JToolBar 里，
        // 既分不清哪些是元素、哪些是文件动作，属性面板又被一条 750px 的固定分隔线推成一大片空白。
        final JPanel root = Layouts.page();

        ButtonGroup btnGroup = new ButtonGroup();

        // 调色板纵向排列，图标 + 文案；BoxLayout 让每个元素按钮占满列宽
        final JPanel palette = new JPanel();
        palette.setOpaque(false);
        palette.setLayout(new BoxLayout(palette, BoxLayout.Y_AXIS));

        // 辅助方法：快速创建调色板元素按钮（tooltip 沿用原工具栏的中英对照文案）
        class ToolBarHelper {
            /** 分组小标题：13 个按钮排成一长条时，事件 / 任务 / 网关分开才找得到 */
            void section(String title) {
                JLabel caption = Fields.caption(title);
                caption.setAlignmentX(Component.LEFT_ALIGNMENT);
                caption.setBorder(KitBorders.padding(
                        palette.getComponentCount() == 0 ? 0 : Tokens.SPACE_MD, 0, Tokens.SPACE_XS, 0));
                palette.add(caption);
            }

            JToggleButton addToggle(String label, String tooltip, Mode mode, String iconType) {
                JToggleButton btn = new JToggleButton(label, new BpmnIcon(iconType));
                btn.setFont(Tokens.fontBody());
                btn.setFocusPainted(false);
                btn.setHorizontalAlignment(SwingConstants.LEFT);
                btn.setIconTextGap(Tokens.SPACE_SM);
                btn.setToolTipText(tooltip);
                btn.setAlignmentX(Component.LEFT_ALIGNMENT);
                // 高度统一到控件基准高、宽度放开让 BoxLayout 拉满列宽；
                // 最小宽度保留首选宽度，窄窗口下宁可挤到分隔条也不要把「业务规则任务」截成省略号
                Dimension preferred = btn.getPreferredSize();
                int height = Math.max(preferred.height, Tokens.CONTROL_HEIGHT);
                btn.setPreferredSize(new Dimension(preferred.width, height));
                btn.setMinimumSize(new Dimension(preferred.width, height));
                btn.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
                btn.addActionListener(e -> setMode(mode));
                btnGroup.add(btn);
                palette.add(btn);
                palette.add(Box.createVerticalStrut(Tokens.SPACE_XS));
                return btn;
            }
        }
        ToolBarHelper helper = new ToolBarHelper();

        JToggleButton selectBtn = helper.addToggle("选择/移动", "选择/移动 (支持框选)", Mode.SELECT, "SELECT");

        helper.section("事件");
        helper.addToggle("开始事件", "开始事件 (Start Event)", Mode.ADD_START, TYPE_START);
        helper.addToggle("结束事件", "结束事件 (End Event)", Mode.ADD_END, TYPE_END);

        helper.section("任务");
        helper.addToggle("用户任务", "用户任务 (User Task)", Mode.ADD_USER, TYPE_USER_TASK);
        helper.addToggle("服务任务", "服务任务 (Service Task)", Mode.ADD_SERVICE, TYPE_SERVICE_TASK);
        helper.addToggle("接收任务", "接收任务 (Receive Task)", Mode.ADD_RECEIVE, TYPE_RECEIVE_TASK);
        helper.addToggle("发送任务", "发送任务 (Send Task)", Mode.ADD_SEND, TYPE_SEND_TASK);
        helper.addToggle("脚本任务", "脚本任务 (Script Task)", Mode.ADD_SCRIPT, TYPE_SCRIPT_TASK);
        helper.addToggle("业务规则任务", "业务规则任务 (Business Rule Task)", Mode.ADD_RULE, TYPE_BUSINESS_RULE_TASK);

        helper.section("网关");
        helper.addToggle("互斥网关", "互斥网关 (Exclusive Gateway)", Mode.ADD_EXCLUSIVE, TYPE_GATEWAY);
        helper.addToggle("并行网关", "并行网关 (Parallel Gateway)", Mode.ADD_PARALLEL, TYPE_PARALLEL_GATEWAY);
        helper.addToggle("事件网关", "事件网关 (Event Gateway)", Mode.ADD_EVENT, TYPE_EVENT_GATEWAY);

        helper.section("连线");
        helper.addToggle("连线", "连线 (Sequence Flow)", Mode.CONNECT, "CONNECT");

        // 调色板挂在 NORTH 而不是直接铺满：BoxLayout 在剩余空间里会把 JLabel 分组标题拉高，
        // 元素少的时候整列会被拉散
        JPanel paletteBox = Layouts.box();
        paletteBox.setBorder(KitBorders.padding(
                Tokens.SPACE_MD, Tokens.CARD_PADDING, Tokens.SPACE_MD, Tokens.CARD_PADDING));
        paletteBox.add(palette, BorderLayout.NORTH);

        Card paletteCard = Card.flush("元素");
        paletteCard.setContent(Fields.scrollVertical(paletteBox));
        // 调色板列的宽度下限取内容首选宽度（含卡片内边距与竖向滚动条）：
        // 只纵向滚动的容器不会横向滚动，列一窄「业务规则任务」就被截成省略号
        paletteCard.setMinimumSize(new Dimension(
                palette.getPreferredSize().width + 2 * Tokens.CARD_PADDING + Tokens.SPACE_LG, 0));

        // ===== 顶部动作条：左侧编辑动作，右侧导出；销毁性操作用 danger =====
        JButton deleteBtn = Buttons.danger("删除选中");
        deleteBtn.addActionListener(e -> deleteSelected());

        JButton clearBtn = Buttons.danger("清空画布");
        clearBtn.addActionListener(e -> {
            if (UIUtils.confirm(root, "确定要清空画布吗？", "确认")) {
                nodes.clear();
                edges.clear();
                clearSelection();
                adjustCanvasSize();
                canvasPanel.repaint();
            }
        });

        // 一键排版按钮：先装好图标与文案再钉尺寸，否则 Buttons 工厂算出的首选宽度不含图标，文案会被截断
        JButton layoutBtn = new JButton("一键排版", new BpmnIcon("LAYOUT"));
        layoutBtn.setFont(Tokens.fontBody());
        layoutBtn.setFocusPainted(false);
        layoutBtn.setIconTextGap(Tokens.SPACE_XS);
        layoutBtn.setToolTipText("一键智能拓扑排版 (Auto Layout)");
        layoutBtn.setPreferredSize(new Dimension(
                layoutBtn.getPreferredSize().width + Tokens.SPACE_MD, Tokens.CONTROL_HEIGHT));
        layoutBtn.addActionListener(e -> autoLayout());

        JButton importXmlBtn = Buttons.secondary(I18n.get("diagram.kit.importFile"), WorkbenchIcons.upload());
        importXmlBtn.addActionListener(e -> importBpmXml());

        JButton exportXmlBtn = Buttons.primary("导出 XML", WorkbenchIcons.download());
        exportXmlBtn.addActionListener(e -> exportBpmXml());

        JButton exportPngBtn = Buttons.secondary("导出图片");
        exportPngBtn.addActionListener(e -> exportPng());

        undoBtn = Buttons.ghost(I18n.get("diagram.kit.undo"));
        undoBtn.setEnabled(false);
        undoBtn.addActionListener(e -> undo());

        redoBtn = Buttons.ghost(I18n.get("diagram.kit.redo"));
        redoBtn.setEnabled(false);
        redoBtn.addActionListener(e -> redo());

        JCheckBox orthoCheck = Fields.check(I18n.get("diagram.kit.orthogonal"), false);
        orthoCheck.addActionListener(e -> {
            orthogonalRouting = orthoCheck.isSelected();
            canvasPanel.repaint();
        });

        JButton fitViewBtn = Buttons.ghost(I18n.get("diagram.kit.fitView"));
        fitViewBtn.addActionListener(e -> fitToView());

        ActionBar actions = new ActionBar();
        actions.left(layoutBtn);
        actions.left(undoBtn);
        actions.left(redoBtn);
        actions.left(orthoCheck);
        actions.left(fitViewBtn);
        actions.left(deleteBtn);
        actions.left(clearBtn);
        actions.right(importXmlBtn);
        actions.right(exportPngBtn);
        actions.right(exportXmlBtn);

        // ===== 中间主画布：铺满型卡片，滚动区无边框，描边交给卡片 =====
        canvasPanel = new CanvasPanel();
        // 画布底色跟随卡片底色；exportPng() 直接取 canvasPanel.getBackground() 填背景，
        // 两边始终一致（浅色主题下仍是白底，与原来的 TextArea.background 等价）
        canvasPanel.setBackground(Tokens.cardBackground());
        scrollPane = Fields.scroll(canvasPanel);

        modeLabel = new JLabel("模式：选择/移动");
        modeLabel.setFont(Tokens.fontCaption());
        modeLabel.setForeground(Tokens.mutedForeground());

        Card canvasCard = Card.flush("流程画布");
        canvasCard.setContent(scrollPane);
        // 当前模式是画布的状态而不是元素属性，放卡片底部状态条比塞在属性栏顶上更合适
        ActionBar canvasStatus = new ActionBar();
        canvasStatus.left(modeLabel);
        canvasStatus.right(Fields.caption("右键打开菜单 · Delete 删除选中"));
        canvasCard.setFooter(canvasStatus);

        // ===== 右侧属性表单 =====
        idField = Fields.text("");
        nameField = Fields.text("");
        condField = Fields.text("");

        idLabel = Fields.label("元素 ID:");
        nameLabel = Fields.label("元素名称:");
        condLabel = Fields.label("流转条件:");
        propEmptyHint = Fields.caption("未选中任何元素");

        // 标签要跟着输入框一起隐藏，所以用 row(JLabel, ...) 这个重载而不是字符串标签
        FormGrid propForm = new FormGrid();
        propForm.fullRow(propEmptyHint);
        propForm.row(idLabel, idField, null, true);
        propForm.row(nameLabel, nameField, null, true);
        propForm.row(condLabel, condField, null, true);
        propForm.glue();
        propPanel = propForm;

        Card propCard = Card.titled("属性");
        propCard.setContent(propForm);
        // 分隔条的可拖动上限由右侧组件的最小宽度决定；表单在 GridBagLayout 最小尺寸下只要 130px，
        // 不给下限的话属性栏一上来就被压成一条缝，输入框只剩几十像素
        propCard.setMinimumSize(new Dimension(220, 0));

        DocumentListener docListener = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { updateSelectedProperties(); }
            public void removeUpdate(DocumentEvent e) { updateSelectedProperties(); }
            public void changedUpdate(DocumentEvent e) { updateSelectedProperties(); }
        };

        idField.getDocument().addDocumentListener(docListener);
        nameField.getDocument().addDocumentListener(docListener);
        condField.getDocument().addDocumentListener(docListener);

        updatePropertyPanelVisibility();

        if (nodes.isEmpty()) {
            initDefaultProcess();
        }
        statusStrip = new StatusStrip();
        root.add(actions, BorderLayout.NORTH);
        root.add(workspace(paletteCard, canvasCard, propCard), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        DropZones.installSingleFileDrop(canvasPanel, this::loadBpmnFile);

        canvasPanel.addMouseWheelListener(e -> {
            if (e.isControlDown()) {
                double factor = e.getWheelRotation() < 0 ? 1.1 : 0.9;
                setZoom(zoomFactor * factor);
                e.consume();
            }
        });

        int shortcutMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, shortcutMask), "bpmnUndo");
        root.getActionMap().put("bpmnUndo", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { undo(); }
        });
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_Y, shortcutMask), "bpmnRedo");
        root.getActionMap().put("bpmnRedo", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { redo(); }
        });

        // 快捷键支持
        canvasPanel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "deleteAction");
        canvasPanel.getActionMap().put("deleteAction", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                deleteSelected();
            }
        });

        // 鼠标交互监听
        MouseAdapter mouseAdapter = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (checkPopupTrigger(e)) return;

                if (e.getClickCount() == 2 && currentMode == Mode.SELECT) {
                    Point p = e.getPoint();
                    BpmnEdge clickedEdge = findEdgeAt(p);
                    if (clickedEdge != null) {
                        // 在连线中间双击插入节点
                        Point mid = new Point((clickedEdge.source.getPortPoint(clickedEdge.sourcePortIndex).x + clickedEdge.target.getPortPoint(clickedEdge.targetPortIndex).x) / 2,
                                              (clickedEdge.source.getPortPoint(clickedEdge.sourcePortIndex).y + clickedEdge.target.getPortPoint(clickedEdge.targetPortIndex).y) / 2);
                        String randId = "UserTask_" + UUID.randomUUID().toString().substring(0, 6);
                        BpmnNode newNode = new BpmnNode(TYPE_USER_TASK, randId, "新任务节点", mid.x - 50, mid.y - 30);
                        nodes.add(newNode);

                        BpmnNode source = clickedEdge.source;
                        BpmnNode target = clickedEdge.target;
                        int sPort = clickedEdge.sourcePortIndex;
                        int tPort = clickedEdge.targetPortIndex;
                        edges.remove(clickedEdge);

                        edges.add(new BpmnEdge("Flow_" + UUID.randomUUID().toString().substring(0, 6), "", source, newNode, sPort, 3));
                        edges.add(new BpmnEdge("Flow_" + UUID.randomUUID().toString().substring(0, 6), "", newNode, target, 1, tPort));

                        setSelectedNode(newNode);
                        setSelectedEdge(null);
                        adjustCanvasSize();
                        canvasPanel.repaint();
                        return;
                    }
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                canvasPanel.requestFocusInWindow();
                if (SwingUtilities.isLeftMouseButton(e)) {
                    lastMousePoint = toModelPoint(e.getPoint());
                }
                if (checkPopupTrigger(e)) return;
                // 只有左键开始拖动、框选或连线。Windows 上右键菜单在松开时才触发、松开事件会直接返回，
                // 若按下时就进入了框选或连线状态，这些状态会残留到下一次左键操作。
                if (!SwingUtilities.isLeftMouseButton(e)) return;

                Point p = toModelPoint(e.getPoint());
                lastMousePoint = p;

                if (currentMode == Mode.SELECT) {
                    if (selectedNode != null && isOverConnectionHandle(p, selectedNode)) {
                        isConnectingViaHandle = true;
                        connectSourceNode = selectedNode;
                        connectSourcePortIndex = 1; 
                        currentMousePoint = p;
                        canvasPanel.repaint();
                        return;
                    }

                    for (BpmnNode node : nodes) {
                        for (int i = 0; i < 4; i++) {
                            if (node.getPortPoint(i).distance(p) < 8.0) {
                                isConnectingViaHandle = true;
                                connectSourceNode = node;
                                connectSourcePortIndex = i;
                                currentMousePoint = p;
                                canvasPanel.repaint();
                                return;
                            }
                        }
                    }

                    BpmnNode clickedNode = findNodeAt(p);
                    if (clickedNode != null) {
                        saveHistory();
                        if (selectedNodes.contains(clickedNode)) {
                            draggedNode = clickedNode;
                        } else {
                            selectedNodes.clear();
                            selectedNodes.add(clickedNode);
                            draggedNode = clickedNode;
                            setSelectedNode(clickedNode);
                            setSelectedEdge(null);
                        }
                    } else {
                        BpmnEdge clickedEdge = findEdgeAt(p);
                        if (clickedEdge != null) {
                            setSelectedEdge(clickedEdge);
                            setSelectedNode(null);
                            selectedNodes.clear();
                        } else {
                            setSelectedNode(null);
                            setSelectedEdge(null);
                            selectedNodes.clear();
                            selectionStart = p;
                            selectionRect = new Rectangle(p.x, p.y, 0, 0);
                            currentMode = Mode.SELECT_BOX;
                        }
                    }
                    canvasPanel.repaint();
                } else if (currentMode == Mode.CONNECT) {
                    BpmnNode clickedNode = findNodeAt(p);
                    if (clickedNode != null) {
                        connectSourceNode = clickedNode;
                        connectSourcePortIndex = getClosestPortIndex(clickedNode, p);
                        currentMousePoint = p;
                    }
                } else {
                    saveHistory();
                    // 新增节点
                    String type = "";
                    String prefix = "";
                    int w = 100, h = 60;
                    switch (currentMode) {
                        case ADD_START: type = TYPE_START; prefix = "StartEvent_"; w = 40; h = 40; break;
                        case ADD_END: type = TYPE_END; prefix = "EndEvent_"; w = 40; h = 40; break;
                        case ADD_USER: type = TYPE_USER_TASK; prefix = "UserTask_"; break;
                        case ADD_SERVICE: type = TYPE_SERVICE_TASK; prefix = "ServiceTask_"; break;
                        case ADD_RECEIVE: type = TYPE_RECEIVE_TASK; prefix = "ReceiveTask_"; break;
                        case ADD_SEND: type = TYPE_SEND_TASK; prefix = "SendTask_"; break;
                        case ADD_SCRIPT: type = TYPE_SCRIPT_TASK; prefix = "ScriptTask_"; break;
                        case ADD_RULE: type = TYPE_BUSINESS_RULE_TASK; prefix = "BusinessRuleTask_"; break;
                        case ADD_EXCLUSIVE: type = TYPE_GATEWAY; prefix = "ExclusiveGateway_"; w = 50; h = 50; break;
                        case ADD_PARALLEL: type = TYPE_PARALLEL_GATEWAY; prefix = "ParallelGateway_"; w = 50; h = 50; break;
                        case ADD_EVENT: type = TYPE_EVENT_GATEWAY; prefix = "EventGateway_"; w = 50; h = 50; break;
                    }
                    if (!type.isEmpty()) {
                        String randId = prefix + UUID.randomUUID().toString().substring(0, 6);
                        BpmnNode node = new BpmnNode(type, randId, "新节点", p.x - w / 2, p.y - h / 2);
                        nodes.add(node);
                        setSelectedNode(node);
                        setSelectedEdge(null);
                        adjustCanvasSize();
                        selectBtn.setSelected(true);
                        setMode(Mode.SELECT);
                    }
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (checkPopupTrigger(e)) return;

                if (currentMode == Mode.SELECT) {
                    if (isConnectingViaHandle) {
                        if (tempTargetNode != null && tempTargetNode != connectSourceNode && tempTargetPortIndex != -1) {
                            String flowId = "Flow_" + UUID.randomUUID().toString().substring(0, 6);
                            edges.add(new BpmnEdge(flowId, "", connectSourceNode, tempTargetNode, connectSourcePortIndex, tempTargetPortIndex));
                            setSelectedEdge(edges.get(edges.size() - 1));
                            setSelectedNode(null);
                        }
                        isConnectingViaHandle = false;
                        connectSourceNode = null;
                        tempTargetNode = null;
                        tempTargetPortIndex = -1;
                        canvasPanel.repaint();
                    }
                    if (draggedNode != null) {
                        adjustCanvasSize();
                    }
                    draggedNode = null;
                } else if (currentMode == Mode.SELECT_BOX) {
                    if (selectionRect != null) {
                        for (BpmnNode node : nodes) {
                            if (selectionRect.intersects(new Rectangle(node.x, node.y, node.w, node.h))) {
                                selectedNodes.add(node);
                            }
                        }
                        if (!selectedNodes.isEmpty()) {
                            setSelectedNode(selectedNodes.get(0));
                        }
                    }
                    selectionStart = null;
                    selectionRect = null;
                    currentMode = Mode.SELECT;
                    canvasPanel.repaint();
                } else if (currentMode == Mode.CONNECT && connectSourceNode != null) {
                    if (tempTargetNode != null && tempTargetNode != connectSourceNode && tempTargetPortIndex != -1) {
                        String flowId = "Flow_" + UUID.randomUUID().toString().substring(0, 6);
                        edges.add(new BpmnEdge(flowId, "", connectSourceNode, tempTargetNode, connectSourcePortIndex, tempTargetPortIndex));
                        setSelectedEdge(edges.get(edges.size() - 1));
                        setSelectedNode(null);
                        selectBtn.setSelected(true);
                        setMode(Mode.SELECT);
                    }
                    connectSourceNode = null;
                    tempTargetNode = null;
                    tempTargetPortIndex = -1;
                    adjustCanvasSize();
                    canvasPanel.repaint();
                }
            }
        };

        canvasPanel.addMouseListener(mouseAdapter);
        canvasPanel.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseDragged(MouseEvent e) {
                Point p = toModelPoint(e.getPoint());
                if (currentMode == Mode.SELECT) {
                    if (isConnectingViaHandle) {
                        checkForMagnet(p);
                        canvasPanel.repaint();
                    } else if (draggedNode != null) {
                        int dx = p.x - lastMousePoint.x;
                        int dy = p.y - lastMousePoint.y;
                        for (BpmnNode sel : selectedNodes) {
                            sel.x = sel.x + dx; // 解除左边界硬限制以实现左上方向无限画布
                            sel.y = sel.y + dy;
                        }
                        lastMousePoint = p;
                        
                        adjustCanvasSize();
                        canvasPanel.repaint();
                    }
                } else if (currentMode == Mode.SELECT_BOX) {
                    if (selectionStart != null) {
                        int x1 = Math.min(selectionStart.x, p.x);
                        int y1 = Math.min(selectionStart.y, p.y);
                        int w1 = Math.abs(selectionStart.x - p.x);
                        int h1 = Math.abs(selectionStart.y - p.y);
                        selectionRect = new Rectangle(x1, y1, w1, h1);
                        canvasPanel.repaint();
                    }
                } else if (currentMode == Mode.CONNECT && connectSourceNode != null) {
                    checkForMagnet(p);
                    canvasPanel.repaint();
                }
            }
        });

        adjustCanvasSize();
        return root;
    }

    /**
     * 三栏工作区：左调色板 / 中画布 / 右属性。
     *
     * <p>不能直接嵌两层 {@code Layouts.splitHorizontal(..., 初始占比)}：初始占比是在组件第一次收到
     * resize 事件时按当时的宽度换算的，而 resize 事件走事件队列异步派发——外层分隔条落位后要等下一轮
     * 布局才生效，内层监听器此刻读到的仍是落位前的旧宽度（实测 952 的内层按 1096 算，属性栏被压到
     * 155px）。这里改成在外层落位之后，用外层已经确定的几何直接换算内层分隔位置。</p>
     */
    private static JSplitPane workspace(
            final Component palette, Component canvas, final Component properties) {
        final JSplitPane inner = Layouts.splitHorizontal(canvas, properties, 0.75);
        final JSplitPane outer = Layouts.splitHorizontal(palette, inner, 0.0);
        outer.addComponentListener(new ComponentAdapter() {
            private boolean placed;

            @Override
            public void componentResized(ComponentEvent event) {
                int width = outer.getWidth();
                if (placed || width <= 0) {
                    return;
                }
                placed = true;
                // 调色板占 18%，但不低于按钮文案所需宽度；再窄也不超过一半，免得画布没地方
                int left = Math.min(
                        Math.max((int) (width * 0.18), palette.getMinimumSize().width), width / 2);
                outer.setDividerLocation(left);

                // 属性栏占剩余宽度的 28%；窄窗口下按最小宽度保底，但最多吃掉剩余宽度的三分之一
                int innerWidth = width - left - outer.getDividerSize();
                int propertyFloor = Math.min(
                        properties.getMinimumSize().width, (int) (innerWidth * 0.45));
                int canvasWidth = Math.min(
                        (int) (innerWidth * 0.72), innerWidth - propertyFloor - inner.getDividerSize());
                inner.setDividerLocation(Math.max(canvasWidth, 0));
            }
        });
        return outer;
    }

    private void adjustCanvasSize() {
        if (nodes.isEmpty()) return;

        // 1. 动态扫描左侧和上侧边界，检测是否发生越界
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        for (BpmnNode node : nodes) {
            minX = Math.min(minX, node.x);
            minY = Math.min(minY, node.y);
        }

        int shiftX = 0;
        int shiftY = 0;
        if (minX < 50) {
            shiftX = 50 - minX;
        }
        if (minY < 50) {
            shiftY = 50 - minY;
        }

        // 2. 如果左/上越界，将所有节点集体向右/向下偏移，实现左上无限画布
        if (shiftX > 0 || shiftY > 0) {
            for (BpmnNode node : nodes) {
                node.x += shiftX;
                node.y += shiftY;
            }

            // 重新计算画布宽度并进行视口位置微调，避免视图跳动
            int maxX = 1500;
            int maxY = 1000;
            for (BpmnNode node : nodes) {
                maxX = Math.max(maxX, node.x + node.w + 150);
                maxY = Math.max(maxY, node.y + node.h + 150);
            }
            canvasPanel.setPreferredSize(new Dimension(maxX, maxY));
            canvasPanel.revalidate();

            if (scrollPane != null) {
                final int finalShiftX = shiftX;
                final int finalShiftY = shiftY;
                final Point oldViewPos = scrollPane.getViewport().getViewPosition();
                SwingUtilities.invokeLater(() -> {
                    scrollPane.getViewport().setViewPosition(new Point(oldViewPos.x + finalShiftX, oldViewPos.y + finalShiftY));
                });
            }
        } else {
            // 右侧和下侧扩容
            int maxX = 1500;
            int maxY = 1000;
            for (BpmnNode node : nodes) {
                maxX = Math.max(maxX, node.x + node.w + 150);
                maxY = Math.max(maxY, node.y + node.h + 150);
            }
            Dimension currentSize = canvasPanel.getPreferredSize();
            if (currentSize.width != maxX || currentSize.height != maxY) {
                canvasPanel.setPreferredSize(new Dimension(maxX, maxY));
                canvasPanel.revalidate();
            }
        }
    }

    private void autoLayout() {
        if (nodes.isEmpty()) return;

        // 1-3. 分层：回环（如"驳回 → 回到审批"）由 LayeredLayout 切开，保证一定终止。
        java.util.Map<BpmnNode, Integer> indexOf = new java.util.IdentityHashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            indexOf.put(nodes.get(i), i);
        }
        List<int[]> links = new ArrayList<>();
        for (BpmnEdge edge : edges) {
            Integer source = indexOf.get(edge.source);
            Integer target = indexOf.get(edge.target);
            if (source != null && target != null) {
                links.add(new int[]{source, target});
            }
        }
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            if (TYPE_START.equals(nodes.get(i).type)) {
                starts.add(i);
            }
        }
        int[] levels = LayeredLayout.assignLevels(nodes.size(), links, starts);
        for (int i = 0; i < nodes.size(); i++) {
            nodes.get(i).level = levels[i];
        }

        // 4. 根据 level 分组排序
        java.util.Map<Integer, List<BpmnNode>> levelMap = new java.util.TreeMap<>();
        for (BpmnNode node : nodes) {
            levelMap.computeIfAbsent(node.level, k -> new ArrayList<>()).add(node);
        }

        // 5. 分配物理坐标
        int colGap = 220;
        int rowGap = 120;
        int startX = 80;
        int startY = 220;

        for (java.util.Map.Entry<Integer, List<BpmnNode>> entry : levelMap.entrySet()) {
            int level = entry.getKey();
            List<BpmnNode> list = entry.getValue();
            int size = list.size();
            for (int i = 0; i < size; i++) {
                BpmnNode n = list.get(i);
                n.x = startX + level * colGap;
                n.y = startY + i * rowGap - (size - 1) * rowGap / 2;
                if (n.y < 40) n.y = 40;
            }
        }

        // 6. 智能连线端口自动校准指向
        for (BpmnEdge edge : edges) {
            BpmnNode s = edge.source;
            BpmnNode t = edge.target;
            int dx = t.x - s.x;
            int dy = t.y - s.y;

            if (Math.abs(dx) >= Math.abs(dy)) {
                if (dx >= 0) {
                    edge.sourcePortIndex = 1; // 右出
                    edge.targetPortIndex = 3; // 左入
                } else {
                    edge.sourcePortIndex = 3; // 左出
                    edge.targetPortIndex = 1; // 右入
                }
            } else {
                if (dy >= 0) {
                    edge.sourcePortIndex = 2; // 下出
                    edge.targetPortIndex = 0; // 上入
                } else {
                    edge.sourcePortIndex = 0; // 上出
                    edge.targetPortIndex = 2; // 下入
                }
            }
        }

        adjustCanvasSize();
        canvasPanel.repaint();
    }

    private void setMode(Mode mode) {
        this.currentMode = mode;
        switch (mode) {
            case SELECT: modeLabel.setText("模式：选择/移动"); break;
            case CONNECT: modeLabel.setText("模式：边界点连线"); break;
            default: modeLabel.setText("模式：添加节点"); break;
        }
        connectSourceNode = null;
        draggedNode = null;
        clearSelection();
        canvasPanel.repaint();
    }

    private void clearSelection() {
        selectedNode = null;
        selectedEdge = null;
        selectedNodes.clear();
        updatePropertyPanelVisibility();
    }

    private void deleteSelected() {
        if (selectedNode != null) {
            saveHistory();
            edges.removeIf(edge -> selectedNodes.contains(edge.source) || selectedNodes.contains(edge.target));
            nodes.removeAll(selectedNodes);
            clearSelection();
            adjustCanvasSize();
        } else if (selectedEdge != null) {
            saveHistory();
            edges.remove(selectedEdge);
            clearSelection();
        }
        canvasPanel.repaint();
    }

    private void setSelectedNode(BpmnNode node) {
        this.selectedNode = node;
        updatePropertyPanelVisibility();
        if (node != null) {
            updatingProperties = true;
            idField.setText(node.id);
            nameField.setText(node.name);
            condField.setText("");
            updatingProperties = false;
        }
    }

    private void setSelectedEdge(BpmnEdge edge) {
        this.selectedEdge = edge;
        updatePropertyPanelVisibility();
        if (edge != null) {
            updatingProperties = true;
            idField.setText(edge.id);
            nameField.setText(edge.name);
            condField.setText(edge.condition);
            updatingProperties = false;
        }
    }

    private void updatePropertyPanelVisibility() {
        boolean showIdAndName = (selectedNode != null || selectedEdge != null);
        boolean showCond = (selectedEdge != null);

        idField.setVisible(showIdAndName);
        nameField.setVisible(showIdAndName);
        condField.setVisible(showCond);

        // 标签跟随各自的输入框一起显示 / 隐藏
        idLabel.setVisible(showIdAndName);
        nameLabel.setVisible(showIdAndName);
        condLabel.setVisible(showCond);
        // 三行全部隐藏时属性卡片会整片空白，用一句说明顶上
        propEmptyHint.setVisible(!showIdAndName);

        propPanel.revalidate();
        propPanel.repaint();
    }

    private void updateSelectedProperties() {
        if (updatingProperties) return;
        if (selectedNode != null) {
            selectedNode.id = idField.getText().trim();
            selectedNode.name = nameField.getText().trim();
            canvasPanel.repaint();
        } else if (selectedEdge != null) {
            selectedEdge.id = idField.getText().trim();
            selectedEdge.name = nameField.getText().trim();
            selectedEdge.condition = condField.getText().trim();
            canvasPanel.repaint();
        }
    }

    private BpmnNode findNodeAt(Point p) {
        for (BpmnNode node : nodes) {
            if (node.contains(p)) return node;
        }
        return null;
    }

    private BpmnEdge findEdgeAt(Point p) {
        for (BpmnEdge edge : edges) {
            Point p1 = edge.getIntersectionPointSource();
            Point p2 = edge.getIntersectionPointTarget();
            double dist = Line2D.ptSegDist(p1.x, p1.y, p2.x, p2.y, p.x, p.y);
            if (dist < 6.0) return edge;
        }
        return null;
    }

    private boolean isOverConnectionHandle(Point p, BpmnNode node) {
        if (node == null) return false;
        int hx = node.x + node.w + 12;
        int hy = node.y + node.h / 2 - 8;
        return p.x >= hx && p.x <= hx + 16 && p.y >= hy && p.y <= hy + 16;
    }

    private int getClosestPortIndex(BpmnNode node, Point p) {
        double minDist = Double.MAX_VALUE;
        int best = 0;
        for (int i = 0; i < 4; i++) {
            double d = node.getPortPoint(i).distance(p);
            if (d < minDist) {
                minDist = d;
                best = i;
            }
        }
        return best;
    }

    private void checkForMagnet(Point p) {
        BpmnNode bestNode = null;
        int bestPort = -1;
        double bestDist = 18.0; 

        for (BpmnNode node : nodes) {
            if (node == connectSourceNode) continue;
            for (int i = 0; i < 4; i++) {
                double d = node.getPortPoint(i).distance(p);
                if (d < bestDist) {
                    bestDist = d;
                    bestNode = node;
                    bestPort = i;
                }
            }
        }

        if (bestNode != null) {
            tempTargetNode = bestNode;
            tempTargetPortIndex = bestPort;
            currentMousePoint = bestNode.getPortPoint(bestPort);
        } else {
            tempTargetNode = null;
            tempTargetPortIndex = -1;
            currentMousePoint = p;
        }
    }

    private boolean checkPopupTrigger(MouseEvent e) {
        if (e.isPopupTrigger()) {
            Point p = e.getPoint();
            BpmnNode node = findNodeAt(p);
            if (node != null) {
                showNodeContextMenu(node, e.getComponent(), e.getX(), e.getY());
            } else {
                BpmnEdge edge = findEdgeAt(p);
                if (edge != null) {
                    showEdgeContextMenu(edge, e.getComponent(), e.getX(), e.getY());
                } else {
                    showCanvasContextMenu(p, e.getComponent(), e.getX(), e.getY());
                }
            }
            return true;
        }
        return false;
    }

    private void showCanvasContextMenu(Point p, Component comp, int x, int y) {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem startItem = new JMenuItem("新增开始事件");
        startItem.addActionListener(ev -> addNodeAtPoint(TYPE_START, p, 40, 40, "开始"));
        menu.add(startItem);

        JMenuItem endItem = new JMenuItem("新增结束事件");
        endItem.addActionListener(ev -> addNodeAtPoint(TYPE_END, p, 40, 40, "结束"));
        menu.add(endItem);

        menu.addSeparator();

        JMenu taskMenu = new JMenu("新增任务");
        addTaskMenuItem(taskMenu, "用户任务 (User Task)", TYPE_USER_TASK, p, "用户审批");
        addTaskMenuItem(taskMenu, "服务任务 (Service Task)", TYPE_SERVICE_TASK, p, "服务处理");
        addTaskMenuItem(taskMenu, "接收任务 (Receive Task)", TYPE_RECEIVE_TASK, p, "接收消息");
        addTaskMenuItem(taskMenu, "发送任务 (Send Task)", TYPE_SEND_TASK, p, "发送消息");
        addTaskMenuItem(taskMenu, "脚本任务 (Script Task)", TYPE_SCRIPT_TASK, p, "运行脚本");
        addTaskMenuItem(taskMenu, "业务规则任务", TYPE_BUSINESS_RULE_TASK, p, "规则执行");
        menu.add(taskMenu);

        JMenu gwMenu = new JMenu("新增网关");
        addGwMenuItem(gwMenu, "排他网关 (Exclusive)", TYPE_GATEWAY, p, "是否决策");
        addGwMenuItem(gwMenu, "并行网关 (Parallel)", TYPE_PARALLEL_GATEWAY, p, "并行分流");
        addGwMenuItem(gwMenu, "事件网关 (Event-Based)", TYPE_EVENT_GATEWAY, p, "事件分流");
        menu.add(gwMenu);

        menu.addSeparator();

        JMenuItem selectAll = new JMenuItem("全选节点");
        selectAll.addActionListener(ev -> {
            selectedNodes.clear();
            selectedNodes.addAll(nodes);
            if (!selectedNodes.isEmpty()) setSelectedNode(selectedNodes.get(0));
            canvasPanel.repaint();
        });
        menu.add(selectAll);

        JMenuItem autoLayoutItem = new JMenuItem("一键排版流程图");
        autoLayoutItem.addActionListener(ev -> autoLayout());
        menu.add(autoLayoutItem);

        JMenuItem clearAll = new JMenuItem("清空画布");
        clearAll.addActionListener(ev -> {
            if (UIUtils.confirm(comp, "确定要清空画布吗？", "确认")) {
                nodes.clear();
                edges.clear();
                clearSelection();
                adjustCanvasSize();
                canvasPanel.repaint();
            }
        });
        menu.add(clearAll);

        menu.show(comp, x, y);
    }

    private void addTaskMenuItem(JMenu parent, String name, String type, Point p, String defName) {
        JMenuItem item = new JMenuItem(name);
        item.addActionListener(ev -> addNodeAtPoint(type, p, 100, 60, defName));
        parent.add(item);
    }

    private void addGwMenuItem(JMenu parent, String name, String type, Point p, String defName) {
        JMenuItem item = new JMenuItem(name);
        item.addActionListener(ev -> addNodeAtPoint(type, p, 50, 50, defName));
        parent.add(item);
    }

    private void addNodeAtPoint(String type, Point p, int w, int h, String defName) {
        String randId = type + "_" + UUID.randomUUID().toString().substring(0, 6);
        BpmnNode node = new BpmnNode(type, randId, defName, p.x - w / 2, p.y - h / 2);
        nodes.add(node);
        setSelectedNode(node);
        selectedNodes.clear();
        selectedNodes.add(node);
        adjustCanvasSize();
        canvasPanel.repaint();
    }

    private void showNodeContextMenu(BpmnNode node, Component comp, int x, int y) {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem rename = new JMenuItem("重命名 (Rename)");
        rename.addActionListener(ev -> {
            String input = UIUtils.input(comp, "输入节点新名称：", node.name);
            if (input != null) {
                node.name = input.trim();
                setSelectedNode(node);
                canvasPanel.repaint();
            }
        });
        menu.add(rename);

        JMenu typeMenu = new JMenu("更改节点类型");
        addChangeTypeItem(typeMenu, node, "用户任务", TYPE_USER_TASK, 100, 60);
        addChangeTypeItem(typeMenu, node, "服务任务", TYPE_SERVICE_TASK, 100, 60);
        addChangeTypeItem(typeMenu, node, "接收任务", TYPE_RECEIVE_TASK, 100, 60);
        addChangeTypeItem(typeMenu, node, "发送任务", TYPE_SEND_TASK, 100, 60);
        addChangeTypeItem(typeMenu, node, "脚本任务", TYPE_SCRIPT_TASK, 100, 60);
        addChangeTypeItem(typeMenu, node, "业务规则任务", TYPE_BUSINESS_RULE_TASK, 100, 60);
        typeMenu.addSeparator();
        addChangeTypeItem(typeMenu, node, "排他网关", TYPE_GATEWAY, 50, 50);
        addChangeTypeItem(typeMenu, node, "并行网关", TYPE_PARALLEL_GATEWAY, 50, 50);
        addChangeTypeItem(typeMenu, node, "事件网关", TYPE_EVENT_GATEWAY, 50, 50);
        menu.add(typeMenu);

        menu.addSeparator();

        JMenuItem del = new JMenuItem("删除 (Delete)");
        del.addActionListener(ev -> {
            selectedNodes.clear();
            selectedNodes.add(node);
            setSelectedNode(node);
            deleteSelected();
        });
        menu.add(del);

        menu.show(comp, x, y);
    }

    private void addChangeTypeItem(JMenu parent, BpmnNode node, String label, String targetType, int targetW, int targetH) {
        JMenuItem item = new JMenuItem(label);
        item.setEnabled(!node.type.equals(targetType));
        item.addActionListener(ev -> {
            node.type = targetType;
            node.w = targetW;
            node.h = targetH;
            setSelectedNode(node);
            canvasPanel.repaint();
        });
        parent.add(item);
    }

    private void showEdgeContextMenu(BpmnEdge edge, Component comp, int x, int y) {
        JPopupMenu menu = new JPopupMenu();

        JMenuItem rename = new JMenuItem("编辑名称");
        rename.addActionListener(ev -> {
            String input = UIUtils.input(comp, "输入连线名称：", edge.name);
            if (input != null) {
                edge.name = input.trim();
                setSelectedEdge(edge);
                canvasPanel.repaint();
            }
        });
        menu.add(rename);

        JMenuItem cond = new JMenuItem("编辑流转条件");
        cond.addActionListener(ev -> {
            String input = UIUtils.input(comp, "输入流转条件表达式：", edge.condition);
            if (input != null) {
                edge.condition = input.trim();
                setSelectedEdge(edge);
                canvasPanel.repaint();
            }
        });
        menu.add(cond);

        menu.addSeparator();

        JMenuItem del = new JMenuItem("删除 (Delete)");
        del.addActionListener(ev -> {
            setSelectedEdge(edge);
            setSelectedNode(null);
            deleteSelected();
        });
        menu.add(del);

        menu.show(comp, x, y);
    }

    // ==========================================
    // 导出逻辑：XML 与 图片
    // ==========================================

    private void exportBpmXml() {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("process.bpmn"));
        chooser.setDialogTitle("导出 BPMN 2.0 XML");
        if (chooser.showSaveDialog(canvasPanel) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            String idProblem = findIdProblem();
            if (idProblem != null) {
                UIUtils.error(canvasPanel, I18n.get("tool.bpmn.exportInvalid", idProblem));
                return;
            }
            // 文件头声明的是 UTF-8，必须按 UTF-8 写；FileWriter 用平台编码（中文 Windows 上是 GBK），
            // 中文节点名会变成乱码或让文件无法解析。
            try {
                java.nio.file.Files.writeString(file.toPath(), generateXmlString(), java.nio.charset.StandardCharsets.UTF_8);
                UIUtils.info(canvasPanel, "导出成功：" + file.getName());
            } catch (IOException ex) {
                UIUtils.error(canvasPanel, "导出失败: " + ex.getMessage());
            }
        }
    }

    private void exportPng() {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("process.png"));
        chooser.setDialogTitle("导出流程图图片");
        if (chooser.showSaveDialog(canvasPanel) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            try {
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
                int maxX = 0, maxY = 0;
                for (BpmnNode node : nodes) {
                    minX = Math.min(minX, node.x);
                    minY = Math.min(minY, node.y);
                    maxX = Math.max(maxX, node.x + node.w);
                    maxY = Math.max(maxY, node.y + node.h);
                }

                if (nodes.isEmpty()) {
                    minX = 0; minY = 0; maxX = 400; maxY = 300;
                } else {
                    minX = Math.max(0, minX - 40);
                    minY = Math.max(0, minY - 40);
                    maxX = maxX + 40;
                    maxY = maxY + 40;
                }

                int w = maxX - minX;
                int h = maxY - minY;

                BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g2 = image.createGraphics();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

                g2.setColor(Color.WHITE);
                g2.fillRect(0, 0, w, h);

                g2.translate(-minX, -minY);
                canvasPanel.drawExport(g2);
                g2.dispose();

                ImageIO.write(image, "png", file);
                if (statusStrip != null) statusStrip.success(file.getName());
            } catch (Exception ex) {
                if (statusStrip != null) statusStrip.error(ex.getMessage());
            }
        }
    }

    private String generateXmlString() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"\n");
        sb.append("                  xmlns:bpmndi=\"http://www.omg.org/spec/BPMN/20100524/DI\"\n");
        sb.append("                  xmlns:dc=\"http://www.omg.org/spec/DD/20100524/DC\"\n");
        sb.append("                  xmlns:di=\"http://www.omg.org/spec/DD/20100524/DI\"\n");
        sb.append("                  id=\"Definitions_1\" targetNamespace=\"http://bpmn.io/schema/bpmn\">\n");

        sb.append("  <bpmn:process id=\"Process_1\" isExecutable=\"true\">\n");

        for (BpmnNode node : nodes) {
            sb.append("    <bpmn:").append(xmlElementName(node.type)).append(" id=\"").append(escapeXml(node.id)).append("\" name=\"").append(escapeXml(node.name)).append("\" />\n");
        }

        for (BpmnEdge edge : edges) {
            sb.append("    <bpmn:sequenceFlow id=\"").append(escapeXml(edge.id)).append("\" name=\"").append(escapeXml(edge.name)).append("\"")
                    .append(" sourceRef=\"").append(escapeXml(edge.source.id)).append("\" targetRef=\"").append(escapeXml(edge.target.id)).append("\"");
            if (edge.condition != null && !edge.condition.trim().isEmpty()) {
                sb.append(">\n");
                sb.append("      <bpmn:conditionExpression xsi:type=\"bpmn:tFormalExpression\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">")
                        .append(escapeXml(edge.condition)).append("</bpmn:conditionExpression>\n");
                sb.append("    </bpmn:sequenceFlow>\n");
            } else {
                sb.append(" />\n");
            }
        }

        sb.append("  </bpmn:process>\n");

        sb.append("  <bpmndi:BPMNDiagram id=\"BPMNDiagram_1\">\n");
        sb.append("    <bpmndi:BPMNPlane id=\"BPMNPlane_1\" bpmnElement=\"Process_1\">\n");

        for (BpmnNode node : nodes) {
            sb.append("      <bpmndi:BPMNShape id=\"").append(escapeXml(node.id)).append("_di\" bpmnElement=\"").append(escapeXml(node.id)).append("\">\n");
            sb.append("        <dc:Bounds x=\"").append(node.x).append("\" y=\"").append(node.y)
                    .append("\" width=\"").append(node.w).append("\" height=\"").append(node.h).append("\" />\n");
            sb.append("      </bpmndi:BPMNShape>\n");
        }

        for (BpmnEdge edge : edges) {
            Point p1 = edge.getIntersectionPointSource();
            Point p2 = edge.getIntersectionPointTarget();

            sb.append("      <bpmndi:BPMNEdge id=\"").append(escapeXml(edge.id)).append("_di\" bpmnElement=\"").append(escapeXml(edge.id)).append("\">\n");
            sb.append("        <di:waypoint x=\"").append(p1.x).append("\" y=\"").append(p1.y).append("\" />\n");
            sb.append("        <di:waypoint x=\"").append(p2.x).append("\" y=\"").append(p2.y).append("\" />\n");
            sb.append("      </bpmndi:BPMNEdge>\n");
        }

        sb.append("    </bpmndi:BPMNPlane>\n");
        sb.append("  </bpmndi:BPMNDiagram>\n");
        sb.append("</bpmn:definitions>\n");

        return sb.toString();
    }

    /**
     * 内部类型名到 BPMN 2.0 元素名。事件网关在规范里叫 {@code eventBasedGateway}；
     * 内部仍用 {@code eventGateway} 以兼容已保存的图，只在导出时换名。
     */
    private static String xmlElementName(String type) {
        return TYPE_EVENT_GATEWAY.equals(type) ? "eventBasedGateway" : type;
    }

    /** 导出前检查 ID：BPMN 引用全靠 ID，重复或含非法字符都会让其他工具拒收整份文件。 */
    private String findIdProblem() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.List<String> ids = new ArrayList<>();
        for (BpmnNode node : nodes) ids.add(node.id);
        for (BpmnEdge edge : edges) ids.add(edge.id);
        for (String id : ids) {
            if (id == null || !id.matches("[A-Za-z_][A-Za-z0-9_.-]*")) {
                return I18n.get("tool.bpmn.idInvalid", id);
            }
            if (!seen.add(id)) {
                return I18n.get("tool.bpmn.idDuplicate", id);
            }
        }
        return null;
    }

    private String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    // ==========================================
    // 内部类：节点与线模型
    // ==========================================

    private static class BpmnNode {
        String type;
        String id;
        String name;
        int x, y;
        int w, h;
        int level = -1; // 自动布局层级

        BpmnNode(String type, String id, String name, int x, int y) {
            this.type = type;
            this.id = id;
            this.name = name;
            this.x = x;
            this.y = y;

            if (type.equals(TYPE_START) || type.equals(TYPE_END)) {
                this.w = 40;
                this.h = 40;
            } else if (type.equals(TYPE_GATEWAY) || type.equals(TYPE_PARALLEL_GATEWAY) || type.equals(TYPE_EVENT_GATEWAY)) {
                this.w = 50;
                this.h = 50;
            } else {
                this.w = 100;
                this.h = 60;
            }
        }

        Point getCenter() {
            return new Point(x + w / 2, y + h / 2);
        }

        Point getPortPoint(int index) {
            switch (index) {
                case 0: return new Point(x + w / 2, y); // TOP
                case 1: return new Point(x + w, y + h / 2); // RIGHT
                case 2: return new Point(x + w / 2, y + h); // BOTTOM
                case 3: return new Point(x, y + h / 2); // LEFT
                default: return getCenter();
            }
        }

        boolean contains(Point p) {
            return p.x >= x && p.x <= x + w && p.y >= y && p.y <= y + h;
        }
    }

    private static class BpmnEdge {
        String id;
        String name;
        String condition = "";
        BpmnNode source;
        BpmnNode target;
        int sourcePortIndex = 1; 
        int targetPortIndex = 3;

        BpmnEdge(String id, String name, BpmnNode source, BpmnNode target, int sPort, int tPort) {
            this.id = id;
            this.name = name;
            this.source = source;
            this.target = target;
            this.sourcePortIndex = sPort;
            this.targetPortIndex = tPort;
        }

        Point getIntersectionPointSource() {
            return source.getPortPoint(sourcePortIndex);
        }

        Point getIntersectionPointTarget() {
            return target.getPortPoint(targetPortIndex);
        }
    }

    // ==========================================
    // 自绘制 Icon 类：实现扁平矢量化按钮小图标
    // ==========================================

    private static class BpmnIcon implements Icon {
        private final String iconType;
        private final int width = 18;
        private final int height = 18;

        BpmnIcon(String iconType) {
            this.iconType = iconType;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            Color themeColor = UIManager.getColor("Label.foreground");
            if (themeColor == null) themeColor = Color.BLACK;
            g2.setColor(themeColor);

            if (iconType.equals("SELECT")) {
                g2.setStroke(new BasicStroke(1.5f));
                int[] xp = {x + 2, x + 10, x + 7, x + 12, x + 10, x + 6, x + 2};
                int[] yp = {y + 2, y + 8, y + 9, y + 14, y + 15, y + 10, y + 10};
                g2.drawPolygon(xp, yp, 7);
            } else if (iconType.equals(TYPE_START)) {
                g2.setColor(new Color(70, 136, 71));
                g2.fillOval(x + 2, y + 2, 14, 14);
            } else if (iconType.equals(TYPE_END)) {
                g2.setColor(new Color(169, 68, 66));
                g2.setStroke(new BasicStroke(2.5f));
                g2.drawOval(x + 2, y + 2, 14, 14);
            } else if (iconType.equals(TYPE_USER_TASK)) {
                g2.setColor(new Color(0, 122, 255));
                g2.drawRoundRect(x + 1, y + 3, 16, 12, 4, 4);
                g2.drawOval(x + 7, y + 5, 4, 4);
                g2.drawArc(x + 4, y + 10, 10, 5, 0, 180);
            } else if (iconType.equals(TYPE_SERVICE_TASK)) {
                g2.setColor(new Color(0, 122, 255));
                g2.drawRoundRect(x + 1, y + 3, 16, 12, 4, 4);
                g2.drawOval(x + 6, y + 6, 6, 6);
                g2.drawLine(x + 9, y + 4, x + 9, y + 14);
                g2.drawLine(x + 4, y + 9, x + 14, y + 9);
            } else if (iconType.equals(TYPE_RECEIVE_TASK)) {
                g2.setColor(new Color(0, 122, 255));
                g2.drawRoundRect(x + 1, y + 3, 16, 12, 4, 4);
                g2.drawRect(x + 4, y + 6, 10, 6);
                g2.drawLine(x + 4, y + 6, x + 9, y + 9);
                g2.drawLine(x + 14, y + 6, x + 9, y + 9);
            } else if (iconType.equals(TYPE_SEND_TASK)) {
                g2.setColor(new Color(0, 122, 255));
                g2.drawRoundRect(x + 1, y + 3, 16, 12, 4, 4);
                g2.fillRect(x + 4, y + 6, 10, 6);
                g2.setColor(Color.WHITE);
                g2.drawLine(x + 4, y + 6, x + 9, y + 9);
                g2.drawLine(x + 14, y + 6, x + 9, y + 9);
            } else if (iconType.equals(TYPE_SCRIPT_TASK)) {
                g2.setColor(new Color(0, 122, 255));
                g2.drawRoundRect(x + 1, y + 3, 16, 12, 4, 4);
                g2.drawLine(x + 4, y + 6, x + 13, y + 6);
                g2.drawLine(x + 4, y + 9, x + 11, y + 9);
                g2.drawLine(x + 4, y + 12, x + 13, y + 12);
            } else if (iconType.equals(TYPE_BUSINESS_RULE_TASK)) {
                g2.setColor(new Color(0, 122, 255));
                g2.drawRoundRect(x + 1, y + 3, 16, 12, 4, 4);
                g2.drawRect(x + 4, y + 5, 10, 8);
                g2.drawLine(x + 4, y + 9, x + 14, y + 9);
                g2.drawLine(x + 9, y + 5, x + 9, y + 13);
            } else if (iconType.equals(TYPE_GATEWAY)) {
                g2.setColor(new Color(138, 109, 59));
                int[] xp = {x + 9, x + 17, x + 9, x + 1};
                int[] yp = {y + 1, y + 9, y + 17, y + 9};
                g2.drawPolygon(xp, yp, 4);
                g2.setFont(new Font(Font.DIALOG, Font.BOLD, 10));
                g2.drawString("X", x + 6, y + 12);
            } else if (iconType.equals(TYPE_PARALLEL_GATEWAY)) {
                g2.setColor(new Color(138, 109, 59));
                int[] xp = {x + 9, x + 17, x + 9, x + 1};
                int[] yp = {y + 1, y + 9, y + 17, y + 9};
                g2.drawPolygon(xp, yp, 4);
                g2.drawLine(x + 9, y + 5, x + 9, y + 13);
                g2.drawLine(x + 5, y + 9, x + 13, y + 9);
            } else if (iconType.equals(TYPE_EVENT_GATEWAY)) {
                g2.setColor(new Color(138, 109, 59));
                int[] xp = {x + 9, x + 17, x + 9, x + 1};
                int[] yp = {y + 1, y + 9, y + 17, y + 9};
                g2.drawPolygon(xp, yp, 4);
                g2.drawOval(x + 6, y + 6, 6, 6);
            } else if (iconType.equals("CONNECT")) {
                g2.setStroke(new BasicStroke(1.8f));
                g2.drawLine(x + 2, y + 14, x + 14, y + 2);
                g2.drawLine(x + 14, y + 2, x + 8, y + 2);
                g2.drawLine(x + 14, y + 2, x + 14, y + 8);
            } else if (iconType.equals("LAYOUT")) {
                g2.setStroke(new BasicStroke(1.5f));
                g2.drawRect(x + 2, y + 7, 4, 4);
                g2.drawRect(x + 12, y + 2, 4, 4);
                g2.drawRect(x + 12, y + 12, 4, 4);
                g2.drawLine(x + 6, y + 9, x + 9, y + 9);
                g2.drawLine(x + 9, y + 4, x + 12, y + 4);
                g2.drawLine(x + 9, y + 14, x + 12, y + 14);
                g2.drawLine(x + 9, y + 4, x + 9, y + 14);
            }

            g2.dispose();
        }

        @Override
        public int getIconWidth() { return width; }
        @Override
        public int getIconHeight() { return height; }
    }

    // ==========================================
    // 渲染面板 (CanvasPanel)
    // ==========================================

    private class CanvasPanel extends JPanel {

        CanvasPanel() {
            setPreferredSize(new Dimension(1500, 1000));
            setFocusable(true);
        }

        // 绘制框选虚线范围矩形
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.scale(zoomFactor, zoomFactor);

            // 绘制网格
            drawGrid(g2);

            // 绘制所有连线
            drawAllEdges(g2, false);

            // 绘制框选虚线范围矩形
            if (currentMode == Mode.SELECT_BOX && selectionRect != null) {
                g2.setColor(new Color(0, 122, 255, 30));
                g2.fillRect(selectionRect.x, selectionRect.y, selectionRect.width, selectionRect.height);
                g2.setColor(new Color(0, 122, 255, 180));
                g2.setStroke(new BasicStroke(1.0f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10.0f, new float[]{4f}, 0.0f));
                g2.drawRect(selectionRect.x, selectionRect.y, selectionRect.width, selectionRect.height);
            }

            // 绘制连接临时虚线与吸附磁感高亮
            if (isConnectingViaHandle && connectSourceNode != null) {
                g2.setColor(Tokens.warning());
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10.0f, new float[]{5f}, 0.0f));
                Point p1 = connectSourceNode.getPortPoint(connectSourcePortIndex);
                g2.drawLine(p1.x, p1.y, currentMousePoint.x, currentMousePoint.y);

                if (tempTargetNode != null && tempTargetPortIndex != -1) {
                    Point mPt = tempTargetNode.getPortPoint(tempTargetPortIndex);
                    g2.setColor(Tokens.danger());
                    g2.setStroke(new BasicStroke(2.0f));
                    g2.drawOval(mPt.x - 5, mPt.y - 5, 10, 10);
                }
            }

            // 绘制所有节点
            drawAllNodes(g2, false);

            // 绘制选中节点右侧的快捷连线手柄
            if (currentMode == Mode.SELECT && selectedNode != null) {
                drawConnectionHandle(g2, selectedNode);
            }

            // 在连接模式或者正在连线时，绘制所有连接点锚点
            if (currentMode == Mode.CONNECT || isConnectingViaHandle) {
                drawAllPorts(g2);
            }
            g2.dispose();
        }

        void drawExport(Graphics2D g2) {
            drawAllEdges(g2, true);
            drawAllNodes(g2, true);
        }

        private void drawGrid(Graphics2D g2) {
            g2.setColor(UIManager.getColor("Separator.foreground"));
            if (g2.getColor() == null) {
                g2.setColor(new Color(230, 230, 230, 100));
            } else {
                g2.setColor(new Color(g2.getColor().getRed(), g2.getColor().getGreen(), g2.getColor().getBlue(), 30));
            }
            int step = 20;
            int w = getWidth();
            int h = getHeight();
            for (int i = 0; i < w; i += step) {
                g2.drawLine(i, 0, i, h);
            }
            for (int i = 0; i < h; i += step) {
                g2.drawLine(0, i, w, i);
            }
        }

        private void drawAllNodes(Graphics2D g2, boolean exportLight) {
            for (BpmnNode node : nodes) {
                boolean isSelected = !exportLight && selectedNodes.contains(node);
                Color borderTheme = isSelected ? Tokens.accent() : (exportLight ? Color.DARK_GRAY : Tokens.border());
                Color labelFg = exportLight ? Color.DARK_GRAY : Tokens.foreground();
                Color nodeFill = exportLight ? new Color(245, 245, 245) : Tokens.surface();

                g2.setStroke(new BasicStroke(isSelected ? 2.5f : 1.5f));

                if (node.type.equals(TYPE_START)) {
                    g2.setColor(new Color(223, 240, 216, 220));
                    g2.fillOval(node.x, node.y, node.w, node.h);
                    g2.setColor(new Color(70, 136, 71));
                    if (isSelected) g2.setColor(borderTheme);
                    g2.drawOval(node.x, node.y, node.w, node.h);

                    drawNodeName(g2, node, labelFg);
                } else if (node.type.equals(TYPE_END)) {
                    g2.setColor(new Color(242, 222, 222, 220));
                    g2.fillOval(node.x, node.y, node.w, node.h);
                    g2.setColor(new Color(169, 68, 66));
                    if (isSelected) g2.setColor(borderTheme);
                    g2.setStroke(new BasicStroke(isSelected ? 3.5f : 3.0f));
                    g2.drawOval(node.x, node.y, node.w, node.h);

                    drawNodeName(g2, node, labelFg);
                } else if (node.type.equals(TYPE_GATEWAY) || node.type.equals(TYPE_PARALLEL_GATEWAY) || node.type.equals(TYPE_EVENT_GATEWAY)) {
                    int[] xPoints = {node.x + node.w / 2, node.x + node.w, node.x + node.w / 2, node.x};
                    int[] yPoints = {node.y, node.y + node.h / 2, node.y + node.h, node.y + node.h / 2};
                    g2.setColor(new Color(252, 248, 227, 220));
                    g2.fillPolygon(xPoints, yPoints, 4);
                    g2.setColor(new Color(138, 109, 59));
                    if (isSelected) g2.setColor(borderTheme);
                    g2.drawPolygon(xPoints, yPoints, 4);

                    if (node.type.equals(TYPE_GATEWAY)) {
                        g2.setFont(new Font(Font.DIALOG, Font.BOLD, 18));
                        g2.drawString("X", node.x + node.w / 2 - 6, node.y + node.h / 2 + 7);
                    } else if (node.type.equals(TYPE_PARALLEL_GATEWAY)) {
                        g2.setStroke(new BasicStroke(3.0f));
                        g2.drawLine(node.x + node.w / 2, node.y + 12, node.x + node.w / 2, node.y + node.h - 12);
                        g2.drawLine(node.x + 12, node.y + node.h / 2, node.x + node.w - 12, node.y + node.h / 2);
                    } else {
                        g2.setStroke(new BasicStroke(1.0f));
                        g2.drawOval(node.x + 15, node.y + 15, 20, 20);
                        g2.drawOval(node.x + 18, node.y + 18, 14, 14);
                    }

                    drawNodeName(g2, node, labelFg);
                } else {
                    g2.setColor(nodeFill);
                    g2.fillRoundRect(node.x, node.y, node.w, node.h, 10, 10);

                    g2.setColor(borderTheme);
                    g2.drawRoundRect(node.x, node.y, node.w, node.h, 10, 10);

                    g2.setColor(labelFg);
                    if (node.type.equals(TYPE_USER_TASK)) {
                        g2.drawOval(node.x + 10, node.y + 10, 8, 8);
                        g2.drawArc(node.x + 6, node.y + 18, 16, 7, 0, 180);
                    } else if (node.type.equals(TYPE_SERVICE_TASK)) {
                        g2.drawOval(node.x + 10, node.y + 10, 10, 10);
                        g2.drawOval(node.x + 13, node.y + 13, 4, 4);
                        g2.drawLine(node.x + 15, node.y + 7, node.x + 15, node.y + 23);
                        g2.drawLine(node.x + 7, node.y + 15, node.x + 23, node.y + 15);
                    } else if (node.type.equals(TYPE_RECEIVE_TASK)) {
                        g2.drawRect(node.x + 8, node.y + 8, 14, 10);
                        g2.drawLine(node.x + 8, node.y + 8, node.x + 15, node.y + 13);
                        g2.drawLine(node.x + 22, node.y + 8, node.x + 15, node.y + 13);
                    } else if (node.type.equals(TYPE_SEND_TASK)) {
                        g2.fillRect(node.x + 8, node.y + 8, 14, 10);
                        g2.setColor(nodeFill);
                        g2.drawLine(node.x + 8, node.y + 8, node.x + 15, node.y + 13);
                        g2.drawLine(node.x + 22, node.y + 8, node.x + 15, node.y + 13);
                    } else if (node.type.equals(TYPE_SCRIPT_TASK)) {
                        g2.drawLine(node.x + 8, node.y + 10, node.x + 22, node.y + 10);
                        g2.drawLine(node.x + 8, node.y + 14, node.x + 18, node.y + 14);
                        g2.drawLine(node.x + 8, node.y + 18, node.x + 22, node.y + 18);
                    } else if (node.type.equals(TYPE_BUSINESS_RULE_TASK)) {
                        g2.drawRect(node.x + 8, node.y + 8, 14, 11);
                        g2.drawLine(node.x + 8, node.y + 13, node.x + 22, node.y + 13);
                        g2.drawLine(node.x + 15, node.y + 8, node.x + 15, node.y + 19);
                    }

                    g2.setFont(Tokens.fontBody());
                    g2.setColor(labelFg);
                    FontMetrics fm = g2.getFontMetrics();
                    int textY = node.y + 35;
                    String[] lines = wrapText(node.name, node.w - 15, fm);
                    for (String line : lines) {
                        int textX = node.x + (node.w - fm.stringWidth(line)) / 2;
                        g2.drawString(line, textX, textY);
                        textY += fm.getHeight();
                    }
                }
            }
        }

        private void drawNodeName(Graphics2D g2, BpmnNode node, Color fg) {
            g2.setFont(Tokens.fontBody());
            g2.setColor(fg);
            FontMetrics fm = g2.getFontMetrics();
            int textX = node.x + (node.w - fm.stringWidth(node.name)) / 2;
            int textY = node.y + node.h + 16;
            g2.drawString(node.name, textX, textY);
        }

        private void drawConnectionHandle(Graphics2D g2, BpmnNode node) {
            int hx = node.x + node.w + 12;
            int hy = node.y + node.h / 2 - 8;

            g2.setColor(UIManager.getColor("Component.focusColor"));
            if (g2.getColor() == null) g2.setColor(Color.BLUE);
            g2.setStroke(new BasicStroke(1.5f));
            g2.drawOval(hx, hy, 16, 16);
            g2.drawLine(hx + 4, hy + 8, hx + 12, hy + 8);
            g2.drawLine(hx + 9, hy + 5, hx + 12, hy + 8);
            g2.drawLine(hx + 9, hy + 11, hx + 12, hy + 8);
        }

        private void drawAllPorts(Graphics2D g2) {
            g2.setColor(new Color(0, 122, 255, 180));
            for (BpmnNode node : nodes) {
                for (int i = 0; i < 4; i++) {
                    Point pt = node.getPortPoint(i);
                    g2.fillOval(pt.x - 3, pt.y - 3, 6, 6);
                    g2.setColor(Color.WHITE);
                    g2.drawOval(pt.x - 3, pt.y - 3, 6, 6);
                    g2.setColor(new Color(0, 122, 255, 180));
                }
            }
        }

        private void drawAllEdges(Graphics2D g2, boolean exportLight) {
            for (BpmnEdge edge : edges) {
                boolean isSelected = !exportLight && (edge == selectedEdge);
                g2.setColor(isSelected ? Tokens.accent() : (exportLight ? Color.DARK_GRAY : Tokens.foreground()));

                g2.setStroke(new BasicStroke(isSelected ? 2.5f : 1.5f));

                Point p1 = edge.getIntersectionPointSource();
                Point p2 = edge.getIntersectionPointTarget();

                if (orthogonalRouting) {
                    int midX = (p1.x + p2.x) / 2;
                    g2.drawLine(p1.x, p1.y, midX, p1.y);
                    g2.drawLine(midX, p1.y, midX, p2.y);
                    g2.drawLine(midX, p2.y, p2.x, p2.y);
                    drawArrow(g2, new Point(midX, p2.y), p2);
                } else {
                    g2.drawLine(p1.x, p1.y, p2.x, p2.y);
                    drawArrow(g2, p1, p2);
                }

                String text = edge.name;
                if (edge.condition != null && !edge.condition.isEmpty()) {
                    text = (text.isEmpty() ? "" : text + " ") + "[" + edge.condition + "]";
                }
                if (!text.isEmpty()) {
                    g2.setFont(Tokens.fontCaption());
                    FontMetrics fm = g2.getFontMetrics();
                    int midX = (p1.x + p2.x) / 2;
                    int midY = (p1.y + p2.y) / 2 - 5;
                    g2.drawString(text, midX - fm.stringWidth(text) / 2, midY);
                }
            }
        }

        private void drawArrow(Graphics2D g2, Point p1, Point p2) {
            double dx = p2.x - p1.x;
            double dy = p2.y - p1.y;
            double angle = Math.atan2(dy, dx);
            int len = 8;
            double arrowAngle = Math.PI / 6;

            int x1 = (int) (p2.x - len * Math.cos(angle - arrowAngle));
            int y1 = (int) (p2.y - len * Math.sin(angle - arrowAngle));
            int x2 = (int) (p2.x - len * Math.cos(angle + arrowAngle));
            int y2 = (int) (p2.y - len * Math.sin(angle + arrowAngle));

            int[] xPoints = {p2.x, x1, x2};
            int[] yPoints = {p2.y, y1, y2};

            g2.fillPolygon(xPoints, yPoints, 3);
        }

        private String[] wrapText(String text, int maxWidth, FontMetrics fm) {
            List<String> list = new ArrayList<>();
            StringBuilder currentLine = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                currentLine.append(c);
                if (fm.stringWidth(currentLine.toString()) > maxWidth) {
                    currentLine.setLength(currentLine.length() - 1);
                    list.add(currentLine.toString());
                    currentLine.setLength(0);
                    currentLine.append(c);
                }
            }
            if (currentLine.length() > 0) {
                list.add(currentLine.toString());
            }
            return list.toArray(new String[0]);
        }
    }

    private Point toModelPoint(Point viewPt) {
        return zoomFactor == 1.0 ? viewPt
                : new Point((int) Math.round(viewPt.x / zoomFactor), (int) Math.round(viewPt.y / zoomFactor));
    }

    private void setZoom(double nextZoom) {
        zoomFactor = Math.max(0.4, Math.min(2.5, nextZoom));
        adjustCanvasSize();
        canvasPanel.repaint();
        if (statusStrip != null) {
            statusStrip.info(Math.round(zoomFactor * 100) + "%");
        }
    }

    private void fitToView() {
        if (nodes.isEmpty() || scrollPane == null) return;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = 0, maxY = 0;
        for (BpmnNode n : nodes) {
            minX = Math.min(minX, n.x);
            minY = Math.min(minY, n.y);
            maxX = Math.max(maxX, n.x + n.w);
            maxY = Math.max(maxY, n.y + n.h);
        }
        Dimension ext = scrollPane.getViewport().getExtentSize();
        if (ext.width > 40 && ext.height > 40 && maxX > minX && maxY > minY) {
            double zx = (ext.width - 60.0) / (maxX - minX);
            double zy = (ext.height - 60.0) / (maxY - minY);
            setZoom(Math.min(1.2, Math.min(zx, zy)));
            scrollPane.getViewport().setViewPosition(new Point(
                    Math.max(0, (int) (minX * zoomFactor) - 24),
                    Math.max(0, (int) (minY * zoomFactor) - 24)));
        }
    }

    private void saveHistory() {
        undoStack.push(captureSnapshot());
        while (undoStack.size() > MAX_HISTORY) {
            undoStack.removeLast();
        }
        redoStack.clear();
        updateHistoryButtons();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.push(captureSnapshot());
        restoreSnapshot(undoStack.pop());
        updateHistoryButtons();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.push(captureSnapshot());
        restoreSnapshot(redoStack.pop());
        updateHistoryButtons();
    }

    private void updateHistoryButtons() {
        if (undoBtn != null) undoBtn.setEnabled(!undoStack.isEmpty());
        if (redoBtn != null) redoBtn.setEnabled(!redoStack.isEmpty());
    }

    private GraphSnapshot captureSnapshot() {
        List<BpmnNode> nCopy = new ArrayList<>();
        Map<BpmnNode, BpmnNode> map = new java.util.IdentityHashMap<>();
        for (BpmnNode n : nodes) {
            BpmnNode c = new BpmnNode(n.type, n.id, n.name, n.x, n.y);
            nCopy.add(c);
            map.put(n, c);
        }
        List<BpmnEdge> eCopy = new ArrayList<>();
        for (BpmnEdge e : edges) {
            BpmnNode s = map.get(e.source), t = map.get(e.target);
            if (s != null && t != null) {
                BpmnEdge ec = new BpmnEdge(e.id, e.name, s, t, e.sourcePortIndex, e.targetPortIndex);
                ec.condition = e.condition;
                eCopy.add(ec);
            }
        }
        return new GraphSnapshot(nCopy, eCopy);
    }

    private void restoreSnapshot(GraphSnapshot snap) {
        nodes.clear();
        edges.clear();
        nodes.addAll(snap.nodes);
        edges.addAll(snap.edges);
        clearSelection();
        adjustCanvasSize();
        canvasPanel.repaint();
    }

    private record GraphSnapshot(List<BpmnNode> nodes, List<BpmnEdge> edges) {
    }

    private void importBpmXml() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("BPMN / XML (*.bpmn, *.xml)", "bpmn", "xml"));
        if (chooser.showOpenDialog(canvasPanel) == JFileChooser.APPROVE_OPTION) {
            loadBpmnFile(chooser.getSelectedFile().toPath());
        }
    }

    private void loadBpmnFile(Path path) {
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            dbf.setNamespaceAware(true);
            org.w3c.dom.Document doc = dbf.newDocumentBuilder().parse(path.toFile());

            Map<String, Point> bounds = new HashMap<>();
            org.w3c.dom.NodeList shapes = doc.getElementsByTagNameNS("*", "BPMNShape");
            for (int i = 0; i < shapes.getLength(); i++) {
                org.w3c.dom.Element el = (org.w3c.dom.Element) shapes.item(i);
                String ref = el.getAttribute("bpmnElement");
                org.w3c.dom.NodeList rectList = el.getElementsByTagNameNS("*", "Bounds");
                if (!ref.isEmpty() && rectList.getLength() > 0) {
                    org.w3c.dom.Element b = (org.w3c.dom.Element) rectList.item(0);
                    bounds.put(ref, new Point(
                            (int) Double.parseDouble(b.getAttribute("x")),
                            (int) Double.parseDouble(b.getAttribute("y"))));
                }
            }

            List<BpmnNode> parsedNodes = new ArrayList<>();
            Map<String, BpmnNode> byId = new HashMap<>();
            String[] tagTypes = {TYPE_START, TYPE_END, TYPE_USER_TASK, TYPE_SERVICE_TASK, TYPE_RECEIVE_TASK,
                    TYPE_SEND_TASK, TYPE_SCRIPT_TASK, TYPE_BUSINESS_RULE_TASK, TYPE_GATEWAY,
                    TYPE_PARALLEL_GATEWAY, TYPE_EVENT_GATEWAY, "eventBasedGateway"};
            int autoX = 80, autoY = 180;
            for (String tag : tagTypes) {
                org.w3c.dom.NodeList nl = doc.getElementsByTagNameNS("*", tag);
                String normType = "eventBasedGateway".equals(tag) ? TYPE_EVENT_GATEWAY : tag;
                for (int i = 0; i < nl.getLength(); i++) {
                    org.w3c.dom.Element el = (org.w3c.dom.Element) nl.item(i);
                    String id = el.getAttribute("id");
                    if (id.isEmpty()) continue;
                    String name = el.getAttribute("name");
                    if (name.isEmpty()) name = id;
                    Point pt = bounds.getOrDefault(id, new Point(autoX, autoY));
                    if (!bounds.containsKey(id)) {
                        autoX += 160;
                        if (autoX > 900) { autoX = 80; autoY += 120; }
                    }
                    BpmnNode node = new BpmnNode(normType, id, name, pt.x, pt.y);
                    parsedNodes.add(node);
                    byId.put(id, node);
                }
            }

            List<BpmnEdge> parsedEdges = new ArrayList<>();
            org.w3c.dom.NodeList flows = doc.getElementsByTagNameNS("*", "sequenceFlow");
            for (int i = 0; i < flows.getLength(); i++) {
                org.w3c.dom.Element el = (org.w3c.dom.Element) flows.item(i);
                BpmnNode s = byId.get(el.getAttribute("sourceRef"));
                BpmnNode t = byId.get(el.getAttribute("targetRef"));
                if (s != null && t != null) {
                    BpmnEdge edge = new BpmnEdge(el.getAttribute("id"), el.getAttribute("name"), s, t, 1, 3);
                    org.w3c.dom.NodeList conds = el.getElementsByTagNameNS("*", "conditionExpression");
                    if (conds.getLength() > 0) edge.condition = conds.item(0).getTextContent().trim();
                    parsedEdges.add(edge);
                }
            }

            if (parsedNodes.isEmpty()) {
                if (statusStrip != null) statusStrip.warn("BPMN");
                return;
            }
            saveHistory();
            nodes.clear();
            edges.clear();
            nodes.addAll(parsedNodes);
            edges.addAll(parsedEdges);
            clearSelection();
            adjustCanvasSize();
            canvasPanel.repaint();
            if (statusStrip != null) statusStrip.success(path.getFileName().toString());
        } catch (Exception ex) {
            Errors.ignored("BpmnPanel.loadBpmnFile", ex);
            if (statusStrip != null) statusStrip.error(String.valueOf(ex.getMessage()));
        }
    }
}
