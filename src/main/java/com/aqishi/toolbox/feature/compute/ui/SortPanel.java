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

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 排序算法可视化面板：支持冒泡、选择、插入、快速、归并、堆排、希尔七种算法，
 * 采用增量操作帧录制避免大数组全量克隆开销，支持暂停/继续/单步与可见性自动停表。
 */
public class SortPanel extends ToolPanel implements ManagedResourceOwner {

    private Timer sortTimer;
    private boolean playing;

    private int[] baseArray = new int[0];
    private int[] displayArray = new int[0];
    private Snapshot activeSnapshot;
    private int stepCursor;

    private JSlider sizeSlider;
    private JComboBox<String> algoCombo;
    private JComboBox<String> distCombo;
    private JSlider speedSlider;
    private JLabel speedLabel;
    private JProgressBar progressBar;
    private Badges.BadgeLabel countersBadge;
    private StatusStrip statusStrip;
    private Canvas canvas;

    private JButton startBtn;
    private JButton pauseBtn;
    private JButton stepBtn;
    private JButton stopBtn;

    public SortPanel() {
        super(ToolCatalog.SORT_VISUALIZER);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        sizeSlider = new JSlider(8, 120, 32);
        sizeSlider.setMajorTickSpacing(24);
        sizeSlider.setPaintTicks(true);
        sizeSlider.setOpaque(false);

        algoCombo = Fields.combo(
                new String[]{"冒泡排序", "选择排序", "插入排序", "快速排序", "归并排序", "Heap Sort", "Shell Sort"}, 150);
        distCombo = Fields.combo(new String[]{
                I18n.get("compute.kit.sort.distRandom"),
                I18n.get("compute.kit.sort.distNearly"),
                I18n.get("compute.kit.sort.distReversed"),
                I18n.get("compute.kit.sort.distFewUnique")
        }, 140);

        JButton genBtn = Buttons.secondary("生成随机", WorkbenchIcons.refresh());
        startBtn = Buttons.primary("开始排序", WorkbenchIcons.play());
        pauseBtn = Buttons.secondary(I18n.get("compute.kit.sort.pause"));
        stepBtn = Buttons.secondary(I18n.get("compute.kit.sort.step"));
        stopBtn = Buttons.danger("停止", WorkbenchIcons.stop());

        speedLabel = new JLabel("速度 (次/秒): 20");
        speedLabel.setFont(Tokens.fontCaption());
        speedLabel.setForeground(Tokens.mutedForeground());
        speedSlider = new JSlider(1, 60, 20);
        speedSlider.setMajorTickSpacing(10);
        speedSlider.setPaintTicks(true);
        speedSlider.setOpaque(false);

        FormGrid form = new FormGrid();
        form.row("数量", sizeSlider);
        form.row("算法", Layouts.wrapRow(algoCombo, Fields.label(I18n.get("compute.kit.sort.dist")), distCombo));
        form.row("速度", speedSlider, speedLabel);

        Card config = Card.titled("排序参数");
        config.setContent(form);
        config.addHeaderAction(genBtn);
        config.addHeaderAction(startBtn);
        config.addHeaderAction(pauseBtn);
        config.addHeaderAction(stepBtn);
        config.addHeaderAction(stopBtn);

        canvas = new Canvas();
        countersBadge = Badges.neutral(I18n.get("compute.kit.sort.counters", 0, 0));
        progressBar = new JProgressBar(0, 100);
        progressBar.setOpaque(false);
        progressBar.setPreferredSize(new Dimension(160, 8));

        Card visual = Card.flush("排序过程");
        visual.addHeaderStatus(countersBadge);
        visual.setContent(canvas);
        visual.setFooter(progressBar);

        root.add(config, BorderLayout.NORTH);
        root.add(visual, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        sortTimer = new Timer(Math.max(1, 1000 / speedSlider.getValue()), e -> advanceOneStep());
        Timers.bindToShowing(root, sortTimer, () -> playing, null);

        speedSlider.addChangeListener(e -> {
            int val = speedSlider.getValue();
            speedLabel.setText("速度 (次/秒): " + val);
            if (sortTimer != null) {
                sortTimer.setDelay(Math.max(1, 1000 / val));
            }
        });

        genBtn.addActionListener(e -> regenerateData());
        distCombo.addActionListener(e -> regenerateData());
        startBtn.addActionListener(e -> startOrResume());
        pauseBtn.addActionListener(e -> togglePause());
        stepBtn.addActionListener(e -> stepOnce());
        stopBtn.addActionListener(e -> stopAndReset());

        regenerateData();
        return root;
    }

    private void regenerateData() {
        stopTimerOnly();
        activeSnapshot = null;
        stepCursor = 0;
        int n = sizeSlider.getValue();
        int[] arr = new int[n];
        int dist = distCombo.getSelectedIndex();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        if (dist == 1) {
            for (int i = 0; i < n; i++) arr[i] = 10 + (int) Math.round((89.0 * i) / Math.max(1, n - 1));
            for (int k = 0; k < Math.max(1, n / 8); k++) {
                int a = rnd.nextInt(n), b = rnd.nextInt(n);
                int t = arr[a]; arr[a] = arr[b]; arr[b] = t;
            }
        } else if (dist == 2) {
            for (int i = 0; i < n; i++) arr[i] = 99 - (int) Math.round((89.0 * i) / Math.max(1, n - 1));
        } else if (dist == 3) {
            int[] palette = {20, 40, 60, 80, 95};
            for (int i = 0; i < n; i++) arr[i] = palette[rnd.nextInt(palette.length)];
        } else {
            for (int i = 0; i < n; i++) arr[i] = rnd.nextInt(10, 100);
        }
        baseArray = arr;
        displayArray = arr.clone();
        canvas.updateView(displayArray, -1, -1, false);
        countersBadge.setBadge(I18n.get("compute.kit.sort.counters", 0, 0), Badges.Tone.NEUTRAL);
        progressBar.setValue(0);
        updateButtonStates();
        statusStrip.info("已生成 " + n + " 个随机数");
    }

    private void ensureSnapshotPrepared() {
        if (activeSnapshot != null) {
            return;
        }
        String name = (String) algoCombo.getSelectedItem();
        activeSnapshot = recordAlgorithm(baseArray.clone(), name);
        displayArray = baseArray.clone();
        stepCursor = 0;
    }

    private void startOrResume() {
        ensureSnapshotPrepared();
        if (stepCursor >= activeSnapshot.ops.size()) {
            displayArray = baseArray.clone();
            stepCursor = 0;
        }
        playing = true;
        sortTimer.setDelay(Math.max(1, 1000 / speedSlider.getValue()));
        sortTimer.start();
        updateButtonStates();
        statusStrip.info("排序中…");
    }

    private void togglePause() {
        if (activeSnapshot == null) {
            return;
        }
        if (playing) {
            playing = false;
            sortTimer.stop();
            statusStrip.warn(I18n.get("compute.kit.sort.pause"));
        } else if (stepCursor < activeSnapshot.ops.size()) {
            playing = true;
            sortTimer.start();
            statusStrip.info("排序中…");
        }
        updateButtonStates();
    }

    private void stepOnce() {
        stopTimerOnly();
        ensureSnapshotPrepared();
        advanceOneStep();
        updateButtonStates();
    }

    private void stopAndReset() {
        stopTimerOnly();
        activeSnapshot = null;
        stepCursor = 0;
        displayArray = baseArray.clone();
        canvas.updateView(displayArray, -1, -1, false);
        countersBadge.setBadge(I18n.get("compute.kit.sort.counters", 0, 0), Badges.Tone.NEUTRAL);
        progressBar.setValue(0);
        updateButtonStates();
        statusStrip.warn("已停止");
    }

    private void stopTimerOnly() {
        playing = false;
        if (sortTimer != null && sortTimer.isRunning()) {
            sortTimer.stop();
        }
    }

    private void advanceOneStep() {
        if (activeSnapshot == null) {
            return;
        }
        List<StepOp> ops = activeSnapshot.ops;
        if (stepCursor < ops.size()) {
            StepOp op = ops.get(stepCursor++);
            if (op.type == OpType.SWAP) {
                int t = displayArray[op.i];
                displayArray[op.i] = displayArray[op.j];
                displayArray[op.j] = t;
            } else if (op.type == OpType.WRITE) {
                displayArray[op.i] = op.value;
            }
            boolean isMutation = op.type != OpType.COMPARE;
            canvas.updateView(displayArray, op.i, op.j, isMutation);
            countersBadge.setBadge(I18n.get("compute.kit.sort.counters", op.cmpTotal, op.swapTotal),
                    Badges.Tone.ACCENT);
            progressBar.setValue(ops.isEmpty() ? 100 : (int) ((stepCursor * 100L) / ops.size()));
            return;
        }
        stopTimerOnly();
        canvas.updateView(displayArray, -1, -1, false);
        countersBadge.setBadge(
                I18n.get("compute.kit.sort.counters", activeSnapshot.compares, activeSnapshot.swaps),
                Badges.Tone.SUCCESS);
        progressBar.setValue(100);
        updateButtonStates();
        statusStrip.success(String.format("完成 | 算法:%s | 比较:%d | 交换:%d | 耗时:%d ms",
                algoCombo.getSelectedItem(), activeSnapshot.compares, activeSnapshot.swaps, activeSnapshot.elapsedMs));
    }

    private void updateButtonStates() {
        boolean hasPlan = activeSnapshot != null && stepCursor < activeSnapshot.ops.size();
        startBtn.setEnabled(!playing);
        pauseBtn.setEnabled(playing || hasPlan);
        pauseBtn.setText(playing ? I18n.get("compute.kit.sort.pause") : I18n.get("compute.kit.sort.resume"));
        stepBtn.setEnabled(!playing);
        stopBtn.setEnabled(playing || activeSnapshot != null);
    }

    private static Snapshot recordAlgorithm(int[] a, String name) {
        return switch (String.valueOf(name)) {
            case "选择排序" -> select(a);
            case "插入排序" -> insert(a);
            case "快速排序" -> quick(a);
            case "归并排序" -> merge(a);
            case "Heap Sort" -> heap(a);
            case "Shell Sort" -> shell(a);
            default -> bubble(a);
        };
    }

    private enum OpType { COMPARE, SWAP, WRITE }

    private record StepOp(OpType type, int i, int j, int value, long cmpTotal, long swapTotal) {
    }

    static final class Snapshot {
        final List<StepOp> ops = new ArrayList<>();
        long compares;
        long swaps;
        long elapsedMs;

        void recordCompare(int i, int j) {
            compares++;
            ops.add(new StepOp(OpType.COMPARE, i, j, 0, compares, swaps));
        }

        void recordSwap(int[] a, int i, int j) {
            int tmp = a[i];
            a[i] = a[j];
            a[j] = tmp;
            swaps++;
            ops.add(new StepOp(OpType.SWAP, i, j, 0, compares, swaps));
        }

        void recordWrite(int[] a, int idx, int val) {
            a[idx] = val;
            swaps++;
            ops.add(new StepOp(OpType.WRITE, idx, -1, val, compares, swaps));
        }
    }

    private static Snapshot bubble(int[] a) {
        Snapshot s = new Snapshot();
        long t = System.nanoTime();
        for (int i = 0; i < a.length - 1; i++) {
            for (int j = 0; j < a.length - 1 - i; j++) {
                s.recordCompare(j, j + 1);
                if (a[j] > a[j + 1]) s.recordSwap(a, j, j + 1);
            }
        }
        s.elapsedMs = (System.nanoTime() - t) / 1_000_000;
        return s;
    }

    private static Snapshot select(int[] a) {
        Snapshot s = new Snapshot();
        long t = System.nanoTime();
        for (int i = 0; i < a.length - 1; i++) {
            int min = i;
            for (int j = i + 1; j < a.length; j++) {
                s.recordCompare(j, min);
                if (a[j] < a[min]) min = j;
            }
            if (min != i) s.recordSwap(a, i, min);
        }
        s.elapsedMs = (System.nanoTime() - t) / 1_000_000;
        return s;
    }

    private static Snapshot insert(int[] a) {
        Snapshot s = new Snapshot();
        long t = System.nanoTime();
        for (int i = 1; i < a.length; i++) {
            int key = a[i], j = i - 1;
            while (j >= 0) {
                s.recordCompare(j, j + 1);
                if (a[j] > key) {
                    s.recordWrite(a, j + 1, a[j]);
                    j--;
                } else break;
            }
            s.recordWrite(a, j + 1, key);
        }
        s.elapsedMs = (System.nanoTime() - t) / 1_000_000;
        return s;
    }

    private static Snapshot shell(int[] a) {
        Snapshot s = new Snapshot();
        long t = System.nanoTime();
        for (int gap = a.length / 2; gap > 0; gap /= 2) {
            for (int i = gap; i < a.length; i++) {
                int key = a[i], j = i;
                while (j >= gap) {
                    s.recordCompare(j - gap, j);
                    if (a[j - gap] > key) {
                        s.recordWrite(a, j, a[j - gap]);
                        j -= gap;
                    } else break;
                }
                s.recordWrite(a, j, key);
            }
        }
        s.elapsedMs = (System.nanoTime() - t) / 1_000_000;
        return s;
    }

    private static Snapshot heap(int[] a) {
        Snapshot s = new Snapshot();
        long t = System.nanoTime();
        int n = a.length;
        for (int i = n / 2 - 1; i >= 0; i--) siftDown(a, n, i, s);
        for (int i = n - 1; i > 0; i--) {
            s.recordSwap(a, 0, i);
            siftDown(a, i, 0, s);
        }
        s.elapsedMs = (System.nanoTime() - t) / 1_000_000;
        return s;
    }

    private static void siftDown(int[] a, int n, int root, Snapshot s) {
        int largest = root, l = 2 * root + 1, r = 2 * root + 2;
        if (l < n) {
            s.recordCompare(l, largest);
            if (a[l] > a[largest]) largest = l;
        }
        if (r < n) {
            s.recordCompare(r, largest);
            if (a[r] > a[largest]) largest = r;
        }
        if (largest != root) {
            s.recordSwap(a, root, largest);
            siftDown(a, n, largest, s);
        }
    }

    private static Snapshot quick(int[] a) {
        Snapshot s = new Snapshot();
        long t = System.nanoTime();
        quick0(a, 0, a.length - 1, s);
        s.elapsedMs = (System.nanoTime() - t) / 1_000_000;
        return s;
    }

    private static void quick0(int[] a, int lo, int hi, Snapshot s) {
        if (lo >= hi) return;
        int pivot = a[hi], i = lo - 1;
        for (int j = lo; j < hi; j++) {
            s.recordCompare(j, hi);
            if (a[j] <= pivot) {
                i++;
                if (i != j) s.recordSwap(a, i, j);
            }
        }
        s.recordSwap(a, i + 1, hi);
        quick0(a, lo, i, s);
        quick0(a, i + 2, hi, s);
    }

    private static Snapshot merge(int[] a) {
        Snapshot s = new Snapshot();
        long t = System.nanoTime();
        merge0(a, 0, a.length - 1, s);
        s.elapsedMs = (System.nanoTime() - t) / 1_000_000;
        return s;
    }

    private static void merge0(int[] a, int lo, int hi, Snapshot s) {
        if (lo >= hi) return;
        int mid = (lo + hi) >>> 1;
        merge0(a, lo, mid, s);
        merge0(a, mid + 1, hi, s);
        int[] tmp = java.util.Arrays.copyOfRange(a, lo, hi + 1);
        int i = 0, j = mid - lo + 1, k = lo;
        while (i <= mid - lo && j <= hi - lo) {
            s.recordCompare(lo + i, lo + j);
            if (tmp[i] <= tmp[j]) s.recordWrite(a, k++, tmp[i++]);
            else s.recordWrite(a, k++, tmp[j++]);
        }
        while (i <= mid - lo) s.recordWrite(a, k++, tmp[i++]);
        while (j <= hi - lo) s.recordWrite(a, k++, tmp[j++]);
    }

    private static final class Canvas extends JPanel {
        int[] array = new int[0];
        int index1 = -1;
        int index2 = -1;
        boolean isSwap;

        Canvas() {
            setOpaque(false);
            setPreferredSize(new Dimension(480, 260));
        }

        void updateView(int[] a, int i1, int i2, boolean swap) {
            this.array = a;
            this.index1 = i1;
            this.index2 = i2;
            this.isSwap = swap;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (array.length == 0) return;
            Graphics2D g2 = (Graphics2D) g.create();
            int w = getWidth(), h = getHeight();
            int padX = Tokens.CARD_PADDING;
            int availW = Math.max(10, w - 2 * padX);
            int gap = array.length > 70 ? 1 : 2;
            int bw = Math.max(2, (availW - gap * (array.length - 1)) / array.length);
            int max = 1;
            for (int v : array) max = Math.max(max, v);

            Color regularColor = Tokens.accent();
            Color compareColor = Tokens.warning();
            Color swapColor = Tokens.danger();

            for (int i = 0; i < array.length; i++) {
                int bh = Math.max(4, (int) ((double) array[i] / max * (h - 52)));
                g2.setColor((i == index1 || i == index2) ? (isSwap ? swapColor : compareColor) : regularColor);
                g2.fillRect(padX + i * (bw + gap), h - bh - 10, bw, bh);
            }

            g2.setFont(Tokens.fontCaption());
            int legendY = 14;
            g2.setColor(regularColor); g2.fillRect(padX, legendY, 12, 12);
            g2.setColor(Tokens.foreground()); g2.drawString("常规元素", padX + 18, legendY + 11);

            g2.setColor(compareColor); g2.fillRect(padX + 95, legendY, 12, 12);
            g2.setColor(Tokens.foreground()); g2.drawString("对比中", padX + 113, legendY + 11);

            g2.setColor(swapColor); g2.fillRect(padX + 178, legendY, 12, 12);
            g2.setColor(Tokens.foreground()); g2.drawString("交换/移动", padX + 196, legendY + 11);
            g2.dispose();
        }
    }

    @Override
    public void closeResources() {
        stopTimerOnly();
    }
}
