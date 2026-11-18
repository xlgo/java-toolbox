package com.aqishi.toolbox.feature.compute.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.WorkbenchIcons;
import com.aqishi.toolbox.ui.kit.Buttons;
import com.aqishi.toolbox.ui.kit.Card;
import com.aqishi.toolbox.ui.kit.CodeEditor;
import com.aqishi.toolbox.ui.kit.Fields;
import com.aqishi.toolbox.ui.kit.Layouts;
import com.aqishi.toolbox.ui.kit.StatusStrip;
import com.aqishi.toolbox.ui.kit.Timers;
import com.aqishi.toolbox.ui.kit.Tokens;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 统计计算面板：实时防抖后台计算基础统计量、分位数 (P50/P90/P95/P99)、IQR、众数、CV 并绘制自适应频率分布直方图。
 */
public class StatisticsPanel extends ToolPanel implements ManagedResourceOwner {

    private JTextArea inputArea;
    private JTextArea outputArea;
    private HistogramCanvas histogram;
    private StatusStrip statusStrip;
    private Timers.Debouncer debouncer;
    private SwingWorker<StatsReport, Void> activeWorker;
    private long calcGeneration;

    public StatisticsPanel() {
        super(ToolCatalog.STATISTICS);
    }

    @Override
    protected JComponent build() {
        JPanel root = Layouts.page();
        statusStrip = new StatusStrip();
        debouncer = new Timers.Debouncer(220, this::triggerCompute);

        inputArea = Fields.area(4, 40);
        inputArea.setText("12, 15, 18, 22, 25, 28, 30, 33, 36, 40");

        Card inputCard = Card.titled("数据", "逗号或空格分隔，支持换行");
        inputCard.setContent(CodeEditor.wrap(inputArea, false));

        JButton sortBtn = Buttons.secondary("排序");
        JButton clearBtn = Buttons.danger("清空");
        JButton calcBtn = Buttons.primary("计算统计量");
        inputCard.addHeaderAction(sortBtn);
        inputCard.addHeaderAction(clearBtn);
        inputCard.addHeaderAction(calcBtn);

        outputArea = Fields.output(12, 40);
        JButton copyBtn = Buttons.ghost(I18n.get("tool.idtoolkit.btn.copy"), WorkbenchIcons.copy());
        Buttons.bindCopy(copyBtn, outputArea::getText, statusStrip);
        Card outCard = Card.flush("统计结果");
        outCard.addHeaderAction(copyBtn);
        outCard.setContent(Fields.scroll(outputArea));

        histogram = new HistogramCanvas();
        Card histCard = Card.titled(I18n.get("compute.kit.stats.histogram"));
        histCard.setContent(histogram);

        JSplitPane centerSplit = Layouts.splitHorizontal(outCard, histCard, 0.48, 0.48);

        root.add(inputCard, BorderLayout.NORTH);
        root.add(centerSplit, BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        inputArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void removeUpdate(DocumentEvent e) { debouncer.trigger(); }
            @Override public void changedUpdate(DocumentEvent e) { debouncer.trigger(); }
        });

        calcBtn.addActionListener(e -> triggerCompute());
        sortBtn.addActionListener(e -> sortInput());
        clearBtn.addActionListener(e -> {
            cancelWorker();
            inputArea.setText("");
            outputArea.setText("");
            histogram.setData(new double[0]);
            statusStrip.clear();
        });

        triggerCompute();
        return root;
    }

    private void sortInput() {
        String raw = inputArea.getText();
        if (countSkipped(raw) > 0) {
            statusStrip.warn(I18n.get("tool.statistics.sortInvalid"));
            return;
        }
        double[] d = parse(raw);
        if (d.length == 0) {
            return;
        }
        Arrays.sort(d);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < d.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(trim(d[i]));
        }
        inputArea.setText(sb.toString());
    }

    private void triggerCompute() {
        cancelWorker();
        final String text = inputArea.getText();
        final long gen = ++calcGeneration;

        activeWorker = new SwingWorker<>() {
            @Override
            protected StatsReport doInBackground() {
                return computeReport(text);
            }

            @Override
            protected void done() {
                if (gen != calcGeneration || isCancelled()) {
                    return;
                }
                try {
                    StatsReport report = get();
                    if (report.sorted.length == 0) {
                        outputArea.setText("");
                        histogram.setData(new double[0]);
                        statusStrip.warn("请输入数据");
                        return;
                    }
                    outputArea.setText(report.summary);
                    outputArea.setCaretPosition(0);
                    histogram.setData(report.sorted);
                    if (report.skipped > 0) {
                        statusStrip.warn(I18n.get("tool.statistics.skipped", report.skipped));
                    } else {
                        statusStrip.success("N=" + report.sorted.length);
                    }
                } catch (Exception ex) {
                    Errors.ignored("StatisticsPanel.compute", ex);
                    statusStrip.error(String.valueOf(ex.getMessage()));
                }
            }
        };
        activeWorker.execute();
    }

    private void cancelWorker() {
        if (activeWorker != null && !activeWorker.isDone()) {
            activeWorker.cancel(true);
        }
    }

    private static StatsReport computeReport(String text) {
        double[] d = parse(text);
        int skipped = countSkipped(text);
        if (d.length == 0) {
            return new StatsReport(d, skipped, "");
        }
        double sum = 0;
        for (double v : d) sum += v;
        double[] sorted = d.clone();
        Arrays.sort(sorted);
        double min = sorted[0];
        double max = sorted[sorted.length - 1];
        double mean = sum / d.length;
        double sq = 0;
        for (double v : d) sq += (v - mean) * (v - mean);
        double var = sq / d.length;
        double std = Math.sqrt(var);
        double median = percentile(sorted, 50);
        double q1 = percentile(sorted, 25);
        double q3 = percentile(sorted, 75);
        double p90 = percentile(sorted, 90);
        double p95 = percentile(sorted, 95);
        double p99 = percentile(sorted, 99);
        double iqr = q3 - q1;
        String cv = mean != 0 ? String.format(Locale.ROOT, "%.2f%%", (std / Math.abs(mean)) * 100.0) : "N/A";
        String modeStr = computeMode(sorted);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("数量 N      : %d\n", d.length));
        sb.append(String.format("总和 Σ      : %.4f\n", sum));
        sb.append(String.format("均值 μ      : %.4f\n", mean));
        sb.append(String.format("中位数      : %.4f\n", median));
        sb.append(String.format("最大值      : %.4f\n", max));
        sb.append(String.format("最小值      : %.4f\n", min));
        sb.append(String.format("极差        : %.4f\n", max - min));
        sb.append(String.format("总体方差 σ²  : %.4f\n", var));
        sb.append(String.format("总体标准差 σ : %.4f\n", std));
        String sampleVar = d.length > 1 ? String.format("%.4f", sq / (d.length - 1)) : "N/A";
        String sampleStd = d.length > 1 ? String.format("%.4f", Math.sqrt(sq / (d.length - 1))) : "N/A";
        sb.append(String.format("样本方差 s²  : %s\n", sampleVar));
        sb.append(String.format("样本标准差 s : %s\n", sampleStd));
        sb.append(I18n.get("compute.kit.stats.percentiles"))
                .append(String.format(Locale.ROOT, " : P50=%.4f, P90=%.4f, P95=%.4f, P99=%.4f\n",
                        median, p90, p95, p99));
        sb.append(String.format(Locale.ROOT, "IQR         : %.4f (Q1=%.4f, Q3=%.4f)\n", iqr, q1, q3));
        sb.append(String.format(Locale.ROOT, "Mode        : %s\n", modeStr));
        sb.append(String.format(Locale.ROOT, "CV          : %s\n", cv));
        if (skipped > 0) {
            sb.append('\n').append(I18n.get("tool.statistics.skipped", skipped)).append('\n');
        }
        return new StatsReport(sorted, skipped, sb.toString());
    }

    private static double percentile(double[] sorted, double p) {
        if (sorted.length == 1) return sorted[0];
        double idx = (p / 100.0) * (sorted.length - 1);
        int lo = (int) Math.floor(idx);
        int hi = (int) Math.ceil(idx);
        if (lo == hi) return sorted[lo];
        double frac = idx - lo;
        return sorted[lo] * (1.0 - frac) + sorted[hi] * frac;
    }

    private static String computeMode(double[] sorted) {
        Map<Double, Integer> freq = new LinkedHashMap<>();
        int maxCount = 0;
        for (double v : sorted) {
            int c = freq.merge(v, 1, Integer::sum);
            if (c > maxCount) maxCount = c;
        }
        if (maxCount <= 1) return "N/A";
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (Map.Entry<Double, Integer> e : freq.entrySet()) {
            if (e.getValue() == maxCount) {
                if (shown > 0) sb.append(", ");
                sb.append(trim(e.getKey()));
                if (++shown >= 4) break;
            }
        }
        return sb + " (x" + maxCount + ")";
    }

    /** 统计被 {@link #parse} 当作非数字而跳过的片段数 */
    static int countSkipped(String text) {
        int skipped = 0;
        for (String p : text.split("[,，\\s;；\n]+")) {
            p = p.trim();
            if (p.isEmpty()) continue;
            try {
                if (!Double.isFinite(Double.parseDouble(p))) skipped++;
            } catch (NumberFormatException notNumber) {
                skipped++;
            }
        }
        return skipped;
    }

    static double[] parse(String text) {
        String[] parts = text.split("[,，\\s;；\n]+");
        java.util.List<Double> list = new java.util.ArrayList<>();
        for (String p : parts) {
            p = p.trim();
            if (p.isEmpty()) continue;
            try {
                double value = Double.parseDouble(p);
                if (Double.isFinite(value)) list.add(value);
            } catch (NumberFormatException ignore) {
                // 非数字片段直接跳过
            }
        }
        double[] r = new double[list.size()];
        for (int i = 0; i < list.size(); i++) r[i] = list.get(i);
        return r;
    }

    private static String trim(double v) {
        if (v == (long) v) return String.valueOf((long) v);
        return String.valueOf(v);
    }

    @Override
    public void closeResources() {
        if (debouncer != null) {
            debouncer.cancel();
        }
        cancelWorker();
    }

    private record StatsReport(double[] sorted, int skipped, String summary) {
    }

    /** 自适应深浅主题的频率分布直方图 */
    private static final class HistogramCanvas extends JPanel {

        private int[] bins = new int[0];
        private double minVal;
        private double maxVal;

        HistogramCanvas() {
            setOpaque(false);
            setPreferredSize(new Dimension(260, 220));
        }

        void setData(double[] sorted) {
            if (sorted == null || sorted.length == 0) {
                bins = new int[0];
                repaint();
                return;
            }
            minVal = sorted[0];
            maxVal = sorted[sorted.length - 1];
            int binCount = Math.max(4, Math.min(12, (int) Math.ceil(Math.sqrt(sorted.length))));
            bins = new int[binCount];
            double range = maxVal - minVal;
            if (range <= 0) {
                bins[binCount / 2] = sorted.length;
            } else {
                for (double v : sorted) {
                    int b = (int) ((v - minVal) / range * binCount);
                    if (b >= binCount) b = binCount - 1;
                    if (b < 0) b = 0;
                    bins[b]++;
                }
            }
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (bins.length == 0) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            int padL = 28, padR = 16, padT = 18, padB = 28;
            int chartW = Math.max(20, w - padL - padR);
            int chartH = Math.max(20, h - padT - padB);

            int maxBin = 1;
            for (int c : bins) maxBin = Math.max(maxBin, c);

            g2.setColor(Tokens.border());
            g2.drawLine(padL, padT + chartH, padL + chartW, padT + chartH);

            double step = (double) chartW / bins.length;
            Color barColor = Tokens.accent();
            Color labelColor = Tokens.foreground();
            Color mutedColor = Tokens.mutedForeground();
            g2.setFont(Tokens.fontCaption());
            FontMetrics fm = g2.getFontMetrics();

            for (int i = 0; i < bins.length; i++) {
                double barH = ((double) bins[i] / maxBin) * (chartH - 16);
                double bx = padL + i * step + 2;
                double bw = Math.max(4, step - 4);
                double by = padT + chartH - barH;
                g2.setColor(barColor);
                g2.fill(new Rectangle2D.Double(bx, by, bw, barH));

                if (bins[i] > 0) {
                    String countTxt = String.valueOf(bins[i]);
                    g2.setColor(labelColor);
                    int tw = fm.stringWidth(countTxt);
                    g2.drawString(countTxt, (float) (bx + (bw - tw) / 2.0), (float) (by - 4));
                }
            }
            g2.setColor(mutedColor);
            String minStr = trim(minVal);
            String maxStr = trim(maxVal);
            g2.drawString(minStr, padL, padT + chartH + 16);
            g2.drawString(maxStr, Math.max(padL + 40, padL + chartW - fm.stringWidth(maxStr)), padT + chartH + 16);
            g2.dispose();
        }
    }
}
