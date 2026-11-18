package com.aqishi.toolbox.feature.compute.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Badges;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.FormGrid;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Stack;

/**
 * 汉诺塔（Tower of Hanoi）算法与交互展示面板。
 * <p>支持手动拖拽/点击 + 步进撤销、自动递归步进轨迹联动、左慢右快速度滑块与可见性自动停表。</p>
 */
public class HanoiPanel extends ToolPanel implements ManagedResourceOwner {

    private static final int MIN_DISKS = 3;
    private static final int MAX_DISKS = 8;
    private static final int MIN_DELAY_MS = 80;
    private static final int MAX_DELAY_MS = 1800;
    private static final Color[] DISK_COLORS = {
            new Color(239, 83, 80),
            new Color(236, 64, 122),
            new Color(171, 71, 188),
            new Color(126, 87, 194),
            new Color(92, 107, 192),
            new Color(66, 165, 245),
            new Color(38, 166, 154),
            new Color(102, 187, 106)
    };

    @SuppressWarnings("unchecked")
    private final Stack<Integer>[] towers = new Stack[3];
    private final List<Move> autoMoves = new ArrayList<>();
    private final Deque<Move> undoMoves = new ArrayDeque<>();
    private int currentStepIndex = -1;
    private int manualMovesCount = 0;
    private int selectedRod = -1;
    private boolean isAutoMode = false;
    private boolean isFinished = false;
    private boolean playing = false;

    private int draggedDisk = -1;
    private int draggedFromRod = -1;
    private boolean isDragging = false;
    private int dragX = 0;
    private int dragY = 0;

    private Timer timer;

    private JComboBox<Integer> diskCountBox;
    private JComboBox<String> modeBox;
    private JButton startBtn;
    private JButton pauseBtn;
    private JButton stepBtn;
    private JButton undoBtn;
    private JButton resetBtn;
    private JSlider speedSlider;
    private HanoiCanvas canvas;
    private DefaultListModel<String> stackModel;
    private JList<String> stackList;
    private Badges.BadgeLabel ratingBadge;
    private StatusStrip statusStrip;

    public HanoiPanel() {
        super(ToolCatalog.HANOI);
        for (int i = 0; i < 3; i++) {
            towers[i] = new Stack<>();
        }
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        Integer[] diskOptions = new Integer[MAX_DISKS - MIN_DISKS + 1];
        for (int i = 0; i <= MAX_DISKS - MIN_DISKS; i++) {
            diskOptions[i] = MIN_DISKS + i;
        }
        diskCountBox = Fields.combo(diskOptions, 90);
        diskCountBox.setSelectedItem(4);
        diskCountBox.addActionListener(e -> resetGame((Integer) diskCountBox.getSelectedItem()));

        modeBox = Fields.combo(new String[]{"手动操作", "自动演示"}, 130);
        modeBox.addActionListener(e -> {
            isAutoMode = modeBox.getSelectedIndex() == 1;
            resetGame((Integer) diskCountBox.getSelectedItem());
        });

        undoBtn = Buttons.secondary(I18n.get("compute.kit.hanoi.undo"));
        undoBtn.addActionListener(e -> undoManualMove());

        resetBtn = Buttons.secondary("重置", WorkbenchIcons.refresh());
        resetBtn.addActionListener(e -> resetGame((Integer) diskCountBox.getSelectedItem()));

        startBtn = Buttons.primary("开始演示", WorkbenchIcons.play());
        startBtn.addActionListener(e -> startAnimation());

        pauseBtn = Buttons.secondary("暂停", WorkbenchIcons.stop());
        pauseBtn.addActionListener(e -> pauseAnimation());

        stepBtn = Buttons.secondary("单步");
        stepBtn.addActionListener(e -> stepAnimation());

        // 左慢右快：滑块值越大延迟越短
        speedSlider = new JSlider(1, 100, 48);
        speedSlider.setOpaque(false);
        speedSlider.addChangeListener(e -> {
            if (timer != null) {
                timer.setDelay(sliderToDelayMs(speedSlider.getValue()));
            }
        });
        JPanel speedRow = Layouts.box(Tokens.SPACE_SM, 0);
        speedRow.add(Fields.caption(I18n.get("compute.kit.hanoi.speedSlow")), BorderLayout.WEST);
        speedRow.add(speedSlider, BorderLayout.CENTER);
        speedRow.add(Fields.caption(I18n.get("compute.kit.hanoi.speedFast")), BorderLayout.EAST);

        FormGrid basics = new FormGrid();
        basics.row("盘子数量", leading(diskCountBox));
        basics.row("模式", leading(modeBox));
        basics.caption(I18n.get("compute.kit.hanoi.rulesTip"));

        FormGrid playback = new FormGrid();
        playback.row("速度", speedRow);
        playback.row("自动演示", leading(startBtn, pauseBtn, stepBtn));

        Card config = Card.titled("汉诺塔设置");
        config.setContent(Layouts.columns(Tokens.SPACE_XL, basics, playback));
        config.addHeaderAction(undoBtn);
        config.addHeaderAction(resetBtn);

        canvas = new HanoiCanvas();
        MouseAdapter mouseHandler = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (isAutoMode || isFinished) return;
                int rodWidth = canvas.getWidth() / 3;
                if (rodWidth <= 0) return;
                int clickedRod = Math.max(0, Math.min(2, e.getX() / rodWidth));
                if (!towers[clickedRod].isEmpty()) {
                    draggedDisk = towers[clickedRod].peek();
                    draggedFromRod = clickedRod;
                    isDragging = false;
                    dragX = e.getX();
                    dragY = e.getY();
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (draggedDisk != -1) {
                    isDragging = true;
                    dragX = e.getX();
                    dragY = e.getY();
                    canvas.repaint();
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (isAutoMode || isFinished) return;
                int rodWidth = canvas.getWidth() / 3;
                if (rodWidth > 0) {
                    int rod = Math.max(0, Math.min(2, e.getX() / rodWidth));
                    if (draggedDisk != -1 && isDragging) {
                        if (rod != draggedFromRod) moveDisk(draggedFromRod, rod);
                    } else if (selectedRod == -1) {
                        if (!towers[rod].isEmpty()) selectedRod = rod;
                    } else {
                        if (selectedRod != rod) moveDisk(selectedRod, rod);
                        selectedRod = -1;
                    }
                }
                draggedDisk = -1;
                draggedFromRod = -1;
                isDragging = false;
                canvas.repaint();
                updateStatus();
                updateControlsState();
            }

            private void moveDisk(int from, int to) {
                if (isValidMove(from, to)) {
                    int disk = towers[from].pop();
                    towers[to].push(disk);
                    undoMoves.push(new Move(from, to, disk));
                    manualMovesCount++;
                    stackModel.addElement(String.format("#%d  D%d : %c -> %c",
                            manualMovesCount, disk, (char) ('A' + from), (char) ('A' + to)));
                    stackList.ensureIndexIsVisible(stackModel.size() - 1);
                    checkFinished();
                } else {
                    Toolkit.getDefaultToolkit().beep();
                    statusStrip.warn("非法移动：大盘子不能压在小盘子上面！");
                }
            }
        };
        canvas.addMouseListener(mouseHandler);
        canvas.addMouseMotionListener(mouseHandler);

        ratingBadge = Badges.neutral("0");
        Card board = Card.flush("演示区");
        board.addHeaderStatus(ratingBadge);
        board.setContent(canvas);

        stackModel = new DefaultListModel<>();
        stackList = new JList<>(stackModel);
        stackList.setFont(Tokens.fontMono());
        Card stackCard = Card.flush(I18n.get("compute.kit.hanoi.stackTitle"));
        stackCard.setContent(Fields.scroll(stackList));

        JSplitPane centerSplit = Layouts.splitHorizontal(board, stackCard, 0.72, 0.25);

        root.add(config, BorderLayout.NORTH);
        root.add(centerSplit, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        timer = new Timer(sliderToDelayMs(speedSlider.getValue()), e -> executeNextAutoMove());
        Timers.bindToShowing(root, timer, () -> playing, null);

        resetGame(4);
        return root;
    }

    private static int sliderToDelayMs(int val) {
        double ratio = (val - 1) / 99.0;
        return Math.max(MIN_DELAY_MS, (int) Math.round(MAX_DELAY_MS - ratio * (MAX_DELAY_MS - MIN_DELAY_MS)));
    }

    private static JPanel leading(Component... items) {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        panel.setOpaque(false);
        for (int i = 0; i < items.length; i++) {
            if (i > 0) panel.add(Box.createHorizontalStrut(Tokens.SPACE_SM));
            panel.add(items[i]);
        }
        return panel;
    }

    private void undoManualMove() {
        if (isAutoMode || undoMoves.isEmpty()) return;
        Move last = undoMoves.pop();
        if (!towers[last.to].isEmpty()) {
            towers[last.from].push(towers[last.to].pop());
        }
        if (manualMovesCount > 0) manualMovesCount--;
        if (!stackModel.isEmpty()) stackModel.removeElementAt(stackModel.size() - 1);
        isFinished = false;
        selectedRod = -1;
        canvas.repaint();
        updateStatus();
        updateControlsState();
    }

    private void updateControlsState() {
        if (startBtn == null) return;
        boolean autoEnabled = isAutoMode && !isFinished;
        startBtn.setEnabled(autoEnabled && !playing);
        pauseBtn.setEnabled(autoEnabled && playing);
        stepBtn.setEnabled(autoEnabled && !playing);
        undoBtn.setEnabled(!isAutoMode && !undoMoves.isEmpty());
        speedSlider.setEnabled(isAutoMode);
    }

    private void resetGame(int diskCount) {
        playing = false;
        if (timer != null) timer.stop();
        for (int i = 0; i < 3; i++) towers[i].clear();
        for (int i = diskCount; i >= 1; i--) towers[0].push(i);

        autoMoves.clear();
        undoMoves.clear();
        if (stackModel != null) stackModel.clear();
        if (isAutoMode) {
            generateHanoiMoves(diskCount, 0, 2, 1);
            for (int i = 0; i < autoMoves.size(); i++) {
                Move m = autoMoves.get(i);
                stackModel.addElement(String.format("#%d  D%d : %c -> %c",
                        i + 1, m.disk, (char) ('A' + m.from), (char) ('A' + m.to)));
            }
        }

        currentStepIndex = -1;
        manualMovesCount = 0;
        selectedRod = -1;
        isFinished = false;

        updateControlsState();
        updateStatus();
        if (canvas != null) canvas.repaint();
    }

    private void generateHanoiMoves(int n, int from, int to, int aux) {
        if (n == 1) {
            autoMoves.add(new Move(from, to, 1));
            return;
        }
        generateHanoiMoves(n - 1, from, aux, to);
        autoMoves.add(new Move(from, to, n));
        generateHanoiMoves(n - 1, aux, to, from);
    }

    private void updateStatus() {
        if (statusStrip == null) return;
        int diskCount = (Integer) diskCountBox.getSelectedItem();
        int minMoves = (1 << diskCount) - 1;
        if (isFinished) {
            if (isAutoMode) {
                ratingBadge.setBadge(autoMoves.size() + " / " + autoMoves.size(), Badges.Tone.SUCCESS);
                statusStrip.success("自动演示完成！共 " + autoMoves.size() + " 步。");
            } else {
                String stars = manualMovesCount == minMoves ? "5/5"
                        : (manualMovesCount <= minMoves + 3 ? "4/5"
                        : (manualMovesCount <= minMoves * 1.5 ? "3/5" : "2/5"));
                ratingBadge.setBadge(manualMovesCount + " (" + stars + ")", Badges.Tone.SUCCESS);
                statusStrip.success("恭喜！成功完成汉诺塔。最少需 " + minMoves + " 步，您用了 " + manualMovesCount + " 步。");
            }
            return;
        }
        if (isAutoMode) {
            int step = currentStepIndex + 1;
            ratingBadge.setBadge(step + " / " + autoMoves.size(), Badges.Tone.ACCENT);
            statusStrip.info("自动模式 | 进度: " + step + " / " + autoMoves.size() + " 步");
        } else {
            String selectionText = selectedRod == -1 ? "无" : (char) ('A' + selectedRod) + " 柱";
            ratingBadge.setBadge(manualMovesCount + " / min " + minMoves, Badges.Tone.NEUTRAL);
            statusStrip.info("手动模式 | 已移动: " + manualMovesCount + " 步 | 当前选中: " + selectionText);
        }
    }

    private boolean isValidMove(int from, int to) {
        if (towers[from].isEmpty()) return false;
        if (towers[to].isEmpty()) return true;
        return towers[from].peek() < towers[to].peek();
    }

    private void checkFinished() {
        int totalDisks = (Integer) diskCountBox.getSelectedItem();
        if (towers[2].size() == totalDisks) {
            isFinished = true;
            updateControlsState();
        }
    }

    private void startAnimation() {
        if (isFinished) return;
        playing = true;
        timer.setDelay(sliderToDelayMs(speedSlider.getValue()));
        timer.start();
        updateControlsState();
    }

    private void pauseAnimation() {
        playing = false;
        if (timer != null) timer.stop();
        updateControlsState();
    }

    private void stepAnimation() {
        executeNextAutoMove();
    }

    private void executeNextAutoMove() {
        if (currentStepIndex + 1 < autoMoves.size()) {
            currentStepIndex++;
            Move move = autoMoves.get(currentStepIndex);
            towers[move.to].push(towers[move.from].pop());
            if (stackList != null && currentStepIndex < stackModel.size()) {
                stackList.setSelectedIndex(currentStepIndex);
                stackList.ensureIndexIsVisible(currentStepIndex);
            }
            if (currentStepIndex + 1 == autoMoves.size()) {
                isFinished = true;
                playing = false;
                if (timer != null) timer.stop();
            }
            updateStatus();
            updateControlsState();
            canvas.repaint();
        }
    }

    private record Move(int from, int to, int disk) {
    }

    private class HanoiCanvas extends JPanel {
        HanoiCanvas() {
            setBackground(Tokens.cardBackground());
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth(), h = getHeight();
            int baseHeight = 22, baseY = h - 45;
            g2.setColor(new Color(0, 0, 0, 30));
            g2.fillRoundRect(23, baseY + 5, w - 46, baseHeight, 10, 10);

            Color c1 = Tokens.border();
            Color c2 = new Color(Math.max(0, c1.getRed() - 35), Math.max(0, c1.getGreen() - 35), Math.max(0, c1.getBlue() - 35));
            g2.setPaint(new GradientPaint(0, baseY, c1, 0, baseY + baseHeight, c2));
            g2.fillRoundRect(20, baseY, w - 40, baseHeight, 8, 8);

            int rodSpacing = Math.max(60, w / 3);
            int[] rodX = {rodSpacing / 2, rodSpacing / 2 + rodSpacing, rodSpacing / 2 + 2 * rodSpacing};
            int rodHeight = Math.max(40, h - 125);
            int rodTopY = baseY - rodHeight;

            g2.setFont(UIUtils.titleFont());
            for (int i = 0; i < 3; i++) {
                g2.setColor(i == selectedRod ? Tokens.accent() : Tokens.border());
                g2.fillRect(rodX[i] - 4, rodTopY, 8, rodHeight);
                g2.setColor(Tokens.foreground());
                String label = String.valueOf((char) ('A' + i));
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(label, rodX[i] - fm.stringWidth(label) / 2, baseY + baseHeight + 18);
            }

            int maxDiskCount = (Integer) diskCountBox.getSelectedItem();
            int maxDiskWidth = Math.max(44, rodSpacing - 30);
            int minDiskWidth = 38;
            int diskHeight = Math.max(10, Math.min(24, rodHeight / (maxDiskCount + 2)));

            for (int r = 0; r < 3; r++) {
                Object[] arr = towers[r].toArray();
                for (int level = 0; level < arr.length; level++) {
                    int diskSize = (Integer) arr[level];
                    if (isDragging && r == draggedFromRod && level == arr.length - 1) continue;
                    double ratio = (double) (diskSize - 1) / Math.max(1, maxDiskCount - 1);
                    int diskWidth = minDiskWidth + (int) (ratio * (maxDiskWidth - minDiskWidth));
                    drawDisk(g2, rodX[r] - diskWidth / 2, baseY - (level + 1) * diskHeight, diskWidth, diskHeight, diskSize);
                }
            }

            if (isDragging && draggedDisk != -1) {
                double ratio = (double) (draggedDisk - 1) / Math.max(1, maxDiskCount - 1);
                int diskWidth = minDiskWidth + (int) (ratio * (maxDiskWidth - minDiskWidth));
                drawDisk(g2, dragX - diskWidth / 2, dragY - diskHeight / 2, diskWidth, diskHeight, draggedDisk);
            }
        }

        private void drawDisk(Graphics2D g2, int x, int y, int width, int height, int size) {
            g2.setColor(DISK_COLORS[(size - 1) % DISK_COLORS.length]);
            g2.fillRoundRect(x, y, width, height - 2, 8, 8);
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(1.0f));
            g2.drawRoundRect(x, y, width, height - 2, 8, 8);
            g2.setFont(UIUtils.plainFont().deriveFont(Font.BOLD, Math.max(10f, height * 0.6f)));
            String numStr = String.valueOf(size);
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(numStr, x + (width - fm.stringWidth(numStr)) / 2,
                    y + (height - 2 + fm.getAscent() - fm.getDescent()) / 2);
        }
    }

    @Override
    public void closeResources() {
        playing = false;
        Timer running = timer;
        timer = null;
        if (running != null && running.isRunning()) {
            running.stop();
        }
    }
}
