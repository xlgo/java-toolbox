package com.aqishi.toolbox.feature.compute.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 查找算法可视化面板：支持标准二分、Lower/Upper Bound 等二分变体及线性查找，带动画格子步进轨迹。
 */
public class SearchPanel extends ToolPanel implements ManagedResourceOwner {

    private Timer stepTimer;
    private boolean playing;
    private List<SearchStep> recordedSteps = List.of();
    private int stepCursor;
    private int[] currentData = new int[0];

    private SearchCanvas canvas;
    private JTextArea logArea;
    private StatusStrip statusStrip;

    public SearchPanel() {
        super(ToolCatalog.SEARCH_ALGORITHM);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();

        JTextField arrField = Fields.mono("1, 1, 2, 3, 3, 4, 5, 5, 5, 6, 9");
        JTextField targetField = Fields.mono("5");
        JComboBox<String> modeCombo = Fields.combo(new String[]{"二分查找", "线性查找"}, 130);
        JComboBox<String> variantCombo = Fields.combo(new String[]{
                I18n.get("compute.kit.search.varExact"),
                I18n.get("compute.kit.search.varFirst"),
                I18n.get("compute.kit.search.varLast"),
                I18n.get("compute.kit.search.varGe")
        }, 160);

        JButton randBtn = Buttons.secondary(I18n.get("compute.kit.search.randomSorted"), WorkbenchIcons.refresh());
        JButton runBtn = Buttons.primary("查找", WorkbenchIcons.play());

        FormGrid form = new FormGrid();
        form.row("数组(逗号分隔)", arrField);
        form.row("目标", Layouts.wrapRow(targetField, Fields.label("算法"), modeCombo,
                Fields.label(I18n.get("compute.kit.search.variant")), variantCombo));
        form.caption("二分查找会先把数组排序，再逐步输出区间收缩过程");

        Card config = Card.titled("查找参数");
        config.setContent(form);
        config.addHeaderAction(randBtn);
        config.addHeaderAction(runBtn);

        canvas = new SearchCanvas();
        logArea = Fields.output(8, 50);

        JSplitPane centerSplit = Layouts.splitVertical(
                Card.titled("查找过程").setContent(canvas),
                Card.flush("Trace").setContent(Fields.scroll(logArea)),
                0.52);

        root.add(config, BorderLayout.NORTH);
        root.add(centerSplit, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        stepTimer = new Timer(450, e -> advanceFrame());
        Timers.bindToShowing(root, stepTimer, () -> playing, null);

        modeCombo.addActionListener(e -> variantCombo.setEnabled(modeCombo.getSelectedIndex() == 0));

        randBtn.addActionListener(e -> {
            int n = 14;
            int[] rnd = new int[n];
            int val = ThreadLocalRandom.current().nextInt(1, 5);
            for (int i = 0; i < n; i++) {
                val += ThreadLocalRandom.current().nextInt(0, 5);
                rnd[i] = val;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(", ");
                sb.append(rnd[i]);
            }
            arrField.setText(sb.toString());
            targetField.setText(String.valueOf(rnd[ThreadLocalRandom.current().nextInt(n)]));
            statusStrip.info(I18n.get("compute.kit.search.randomSorted"));
        });

        runBtn.addActionListener(e -> runSearch(arrField.getText(), targetField.getText(),
                modeCombo.getSelectedIndex() == 0, variantCombo.getSelectedIndex()));

        runSearch(arrField.getText(), targetField.getText(), true, 0);
        return root;
    }

    private void runSearch(String rawArr, String rawTarget, boolean binary, int variant) {
        stopPlayback();
        try {
            String[] parts = rawArr.split("[,，\\s]+");
            List<Integer> list = new ArrayList<>();
            for (String p : parts) {
                if (!p.trim().isEmpty()) list.add(Integer.parseInt(p.trim()));
            }
            if (list.isEmpty()) {
                statusStrip.warn(I18n.get("wechat.send.invalid"));
                return;
            }
            int[] arr = list.stream().mapToInt(Integer::intValue).toArray();
            int target = Integer.parseInt(rawTarget.trim());

            StringBuilder sb = new StringBuilder();
            List<SearchStep> steps = new ArrayList<>();
            if (binary) {
                sb.append("二分查找需要有序数组，先排序：\n原始: ").append(Arrays.toString(arr)).append('\n');
                Arrays.sort(arr);
                sb.append("排序后: ").append(Arrays.toString(arr)).append('\n');
                runBinary(arr, target, variant, steps, sb);
            } else {
                sb.append("线性查找：\n");
                runLinear(arr, target, steps, sb);
            }

            this.currentData = arr;
            this.recordedSteps = steps;
            this.stepCursor = 0;
            logArea.setText(sb.toString());
            logArea.setCaretPosition(0);

            if (!steps.isEmpty()) {
                playing = true;
                advanceFrame();
                stepTimer.start();
            } else {
                canvas.setState(arr, 0, arr.length - 1, -1, -1, false);
            }
        } catch (Exception ex) {
            statusStrip.error("输入有误：" + ex.getMessage());
        }
    }

    private void runBinary(int[] arr, int t, int variant, List<SearchStep> steps, StringBuilder sb) {
        int lo = 0, hi = arr.length - 1, cmpCount = 0, answer = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            cmpCount++;
            sb.append(String.format("  比较 arr[%d]=%d 与 %d → 区间[%d,%d]\n", mid, arr[mid], t, lo, hi));
            boolean match;
            if (variant == 0) {
                match = arr[mid] == t;
                steps.add(new SearchStep(lo, hi, mid, match ? mid : -1, match));
                if (match) {
                    answer = mid;
                    break;
                } else if (arr[mid] < t) lo = mid + 1;
                else hi = mid - 1;
            } else if (variant == 1) {
                match = arr[mid] == t;
                if (match) answer = mid;
                steps.add(new SearchStep(lo, hi, mid, answer, false));
                if (arr[mid] >= t) hi = mid - 1;
                else lo = mid + 1;
            } else if (variant == 2) {
                match = arr[mid] == t;
                if (match) answer = mid;
                steps.add(new SearchStep(lo, hi, mid, answer, false));
                if (arr[mid] <= t) lo = mid + 1;
                else hi = mid - 1;
            } else {
                if (arr[mid] >= t) {
                    answer = mid;
                    steps.add(new SearchStep(lo, hi, mid, answer, false));
                    hi = mid - 1;
                } else {
                    steps.add(new SearchStep(lo, hi, mid, answer, false));
                    lo = mid + 1;
                }
            }
        }
        if (answer >= 0) {
            steps.add(new SearchStep(Math.max(0, lo), Math.min(arr.length - 1, hi), answer, answer, true));
            sb.append("命中！索引=").append(answer).append("，比较次数=").append(cmpCount).append('\n');
        } else {
            sb.append("未找到，比较次数=").append(cmpCount).append('\n');
        }
    }

    private void runLinear(int[] arr, int t, List<SearchStep> steps, StringBuilder sb) {
        boolean found = false;
        for (int i = 0; i < arr.length; i++) {
            sb.append(String.format("  比较 arr[%d]=%d 与 %d\n", i, arr[i], t));
            boolean hit = arr[i] == t;
            steps.add(new SearchStep(0, arr.length - 1, i, hit ? i : -1, hit));
            if (hit) {
                sb.append("命中！索引=").append(i).append('\n');
                found = true;
                break;
            }
        }
        if (!found) sb.append("未找到\n");
    }

    private void advanceFrame() {
        if (stepCursor >= recordedSteps.size()) {
            stopPlayback();
            if (!recordedSteps.isEmpty()) {
                SearchStep last = recordedSteps.get(recordedSteps.size() - 1);
                if (last.hitIndex >= 0) {
                    statusStrip.success("Index = " + last.hitIndex);
                } else {
                    statusStrip.warn("Not found");
                }
            }
            return;
        }
        SearchStep step = recordedSteps.get(stepCursor++);
        canvas.setState(currentData, step.lo, step.hi, step.mid, step.hitIndex, true);
    }

    private void stopPlayback() {
        playing = false;
        if (stepTimer != null && stepTimer.isRunning()) {
            stepTimer.stop();
        }
    }

    @Override
    public void closeResources() {
        stopPlayback();
    }

    private record SearchStep(int lo, int hi, int mid, int hitIndex, boolean settled) {
    }

    /** Java2D 查找格子可视化画布：渲染区间、mid/lo/hi 指针及淘汰区阴影 */
    private static final class SearchCanvas extends JPanel {
        private int[] arr = new int[0];
        private int lo;
        private int hi = -1;
        private int mid = -1;
        private int hit = -1;
        private boolean binaryRange;

        SearchCanvas() {
            setOpaque(false);
            setPreferredSize(new Dimension(480, 140));
        }

        void setState(int[] data, int lo, int hi, int mid, int hit, boolean binaryRange) {
            this.arr = data;
            this.lo = lo;
            this.hi = hi;
            this.mid = mid;
            this.hit = hit;
            this.binaryRange = binaryRange;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (arr.length == 0) return;
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth(), h = getHeight();
            int pad = Tokens.CARD_PADDING;
            int n = arr.length;
            int gap = 6;
            int boxW = Math.max(24, Math.min(54, (w - pad * 2 - gap * (n - 1)) / n));
            int totalW = n * boxW + (n - 1) * gap;
            int startX = Math.max(pad, (w - totalW) / 2);
            int boxH = 42;
            int boxY = (h - boxH) / 2;

            g2.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 13f));
            FontMetrics fm = g2.getFontMetrics();
            Font captionFont = Tokens.fontCaption();

            for (int i = 0; i < n; i++) {
                int x = startX + i * (boxW + gap);
                boolean inRange = !binaryRange || (i >= lo && i <= hi);
                Color fill = i == hit ? Tokens.success()
                        : (i == mid ? Tokens.warning()
                        : (inRange ? Tokens.cardBackground() : Tokens.surface()));
                Color fg = (i == hit || i == mid) ? Color.WHITE
                        : (inRange ? Tokens.foreground() : Tokens.mutedForeground());

                g2.setColor(fill);
                g2.fillRoundRect(x, boxY, boxW, boxH, 8, 8);
                g2.setColor(i == mid || i == hit ? fill.darker() : Tokens.border());
                g2.drawRoundRect(x, boxY, boxW, boxH, 8, 8);

                String txt = String.valueOf(arr[i]);
                g2.setFont(Tokens.fontMono().deriveFont(Font.BOLD, 13f));
                g2.setColor(fg);
                g2.drawString(txt, x + (boxW - fm.stringWidth(txt)) / 2, boxY + (boxH + fm.getAscent() - fm.getDescent()) / 2);

                g2.setFont(captionFont);
                g2.setColor(Tokens.mutedForeground());
                String idxTxt = String.valueOf(i);
                FontMetrics cfm = g2.getFontMetrics();
                g2.drawString(idxTxt, x + (boxW - cfm.stringWidth(idxTxt)) / 2, boxY - 6);

                String ptr = pointerLabel(i);
                if (!ptr.isEmpty()) {
                    g2.setColor(i == hit ? Tokens.success() : Tokens.accent());
                    g2.drawString(ptr, x + (boxW - cfm.stringWidth(ptr)) / 2, boxY + boxH + 16);
                }
            }
            g2.dispose();
        }

        private String pointerLabel(int i) {
            StringBuilder sb = new StringBuilder();
            if (i == lo) sb.append("lo");
            if (i == mid) sb.append(sb.isEmpty() ? "mid" : "/m");
            if (i == hi) sb.append(sb.isEmpty() ? "hi" : "/h");
            return sb.toString();
        }
    }
}
