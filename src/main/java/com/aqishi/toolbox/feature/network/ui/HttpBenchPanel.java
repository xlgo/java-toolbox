package com.aqishi.toolbox.feature.network.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.feature.network.application.HttpBenchRunner;
import com.aqishi.toolbox.feature.network.domain.BenchPlan;
import com.aqishi.toolbox.feature.network.domain.BenchRequest;
import com.aqishi.toolbox.feature.network.domain.BenchResult;
import com.aqishi.toolbox.feature.network.domain.BenchSnapshot;
import com.aqishi.toolbox.feature.network.domain.BenchTargetHost;
import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolPanel;
import com.aqishi.toolbox.ui.kit.*;
import com.aqishi.toolbox.util.Errors;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.UIUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Objects;

/**
 * HTTP 压测面板（ab / wrk 风格）。
 *
 * <p>界面只通过 Swing {@link Timer} 每 500 ms 轮询一次 {@link HttpBenchRunner#snapshot()}，
 * 所有控件更新都在 EDT 上；执行器的工作线程从不碰界面。</p>
 *
 * <p>目标不是本机、内网或链路本地地址时，开跑前要求用户确认有权测试该目标——
 * 判定需要一次 DNS 解析，放在后台线程里做，避免界面卡住。</p>
 */
public class HttpBenchPanel extends ToolPanel implements ManagedResourceOwner {

    private static final int POLL_MILLIS = 500;

    private BenchRequestForm requestForm;
    private BenchLoadForm loadForm;
    private BenchResultView resultView;
    private JButton startBtn;
    private JButton stopBtn;
    private JButton copyBtn;
    private JButton exportBtn;
    private JProgressBar progressBar;
    private JLabel statusLabel;
    private Badges.BadgeLabel statusBadge;
    private JLabel baselineLabel;
    private JLabel noteLabel;
    private StatusStrip statusStrip;
    private Timer pollTimer;

    private HttpBenchRunner runner;
    private BenchResult lastResult;
    private BenchResult prevResult;
    private SwingWorker<BenchTargetHost, Void> preflight;

    public HttpBenchPanel() {
        this(ToolCatalog.HTTP_BENCH);
    }

    public HttpBenchPanel(ToolDescriptor descriptor) {
        super(Objects.requireNonNull(descriptor, "descriptor"));
    }

    @Override
    protected JComponent build() {
        requestForm = new BenchRequestForm();
        loadForm = new BenchLoadForm();
        resultView = new BenchResultView();

        JPanel leftContent = Layouts.stack(Tokens.SPACE_LG, requestForm.card(), loadForm.card());
        JScrollPane leftScroll = Fields.scrollVertical(leftContent);
        leftScroll.setMinimumSize(new Dimension(280, 0));

        startBtn = Buttons.primary(I18n.get("tool.httpbench.btn.start"));
        stopBtn = Buttons.danger(I18n.get("tool.httpbench.btn.stop"));
        copyBtn = Buttons.secondary(I18n.get("tool.httpbench.btn.copyReport"));
        exportBtn = Buttons.secondary(I18n.get("network.kit.bench.export"));
        startBtn.addActionListener(event -> requestStart());
        stopBtn.addActionListener(event -> stop());
        exportBtn.addActionListener(event -> exportReport());
        stopBtn.setEnabled(false);
        copyBtn.setEnabled(false);
        exportBtn.setEnabled(false);

        statusStrip = new StatusStrip();
        Buttons.bindCopy(copyBtn, () -> lastResult == null ? "" : BenchFormat.report(lastResult), statusStrip);
        copyBtn.addActionListener(event -> {
            if (lastResult != null) {
                setStatus(I18n.get("tool.httpbench.status.copied"), Tokens.success());
            }
        });

        progressBar = new JProgressBar(0, 1000);
        progressBar.setStringPainted(false);
        statusLabel = Fields.caption(I18n.get("tool.httpbench.status.ready"));
        statusBadge = Badges.neutral(I18n.get("tool.httpbench.status.ready"));
        baselineLabel = Fields.caption(" ");
        noteLabel = Fields.caption(" ");

        JPanel statusRow = Layouts.box(Tokens.SPACE_MD, 0);
        statusRow.add(progressBar, BorderLayout.CENTER);
        statusRow.add(statusLabel, BorderLayout.EAST);
        JPanel top = Layouts.stack(Tokens.SPACE_XS, statusRow, baselineLabel, noteLabel);

        JPanel liveContent = Layouts.box(0, Tokens.SPACE_MD);
        liveContent.add(top, BorderLayout.NORTH);
        liveContent.add(resultView.component(), BorderLayout.CENTER);

        Card liveCard = Card.titled(I18n.get("tool.httpbench.card.results"));
        liveCard.setContent(liveContent);
        liveCard.addHeaderAction(statusBadge);
        liveCard.addHeaderAction(exportBtn);
        liveCard.addHeaderAction(copyBtn);
        liveCard.addHeaderAction(stopBtn);
        liveCard.addHeaderAction(startBtn);

        pollTimer = new Timer(POLL_MILLIS, event -> poll());
        pollTimer.setRepeats(true);
        Timers.bindToShowing(liveCard, pollTimer, () -> runner != null && !runner.isFinished(), this::poll);

        JPanel root = Layouts.page();
        root.add(Layouts.splitHorizontal(leftScroll, liveCard, 0.4, 0.42), BorderLayout.CENTER);
        root.add(statusStrip, BorderLayout.SOUTH);

        KeyStroke ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
        root.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(ctrlEnter, "bench.start");
        root.getActionMap().put("bench.start", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                requestStart();
            }
        });
        return root;
    }

    // ------------------------------------------------------------------ 开始

    private void requestStart() {
        if (runner != null && !runner.isFinished()) {
            return;
        }
        BenchPlan plan;
        try {
            BenchRequest request = requestForm.toRequest();
            plan = loadForm.toPlan(request);
        } catch (IllegalArgumentException invalid) {
            setStatus(I18n.get("tool.httpbench.status.invalid", invalid.getMessage()), Tokens.danger());
            statusStrip.error(invalid.getMessage());
            return;
        }
        startBtn.setEnabled(false);
        setStatus(I18n.get("tool.httpbench.status.checkingTarget"), Tokens.mutedForeground());
        String host = plan.request().host();
        SwingWorker<BenchTargetHost, Void> worker = new SwingWorker<>() {
            @Override
            protected BenchTargetHost doInBackground() {
                return BenchTargetHost.of(host);
            }

            @Override
            protected void done() {
                if (isCancelled() || preflight != this) {
                    return;
                }
                preflight = null;
                BenchTargetHost target;
                try {
                    target = get();
                } catch (Exception error) {
                    Errors.ignored("target classification failed, treating as public", error);
                    target = BenchTargetHost.of("");
                }
                if (target.requiresAuthorizationWarning() && !UIUtils.confirm(getView(),
                        I18n.get("tool.httpbench.confirm.public", host),
                        I18n.get("tool.httpbench.confirm.title"))) {
                    startBtn.setEnabled(true);
                    setStatus(I18n.get("tool.httpbench.status.ready"), Tokens.mutedForeground());
                    return;
                }
                launch(plan);
            }
        };
        preflight = worker;
        worker.execute();
    }

    /** 真正开跑：包可见，测试可跳过目标确认直接调用。 */
    void launch(BenchPlan plan) {
        if (lastResult != null && lastResult.snapshot().completed() > 0) {
            prevResult = lastResult;
        }
        HttpBenchRunner next = new HttpBenchRunner(plan);
        try {
            next.start();
        } catch (RuntimeException error) {
            startBtn.setEnabled(true);
            String msg = Errors.describeRoot(error);
            setStatus(I18n.get("tool.httpbench.status.invalid", msg), Tokens.danger());
            statusStrip.error(msg);
            return;
        }
        runner = next;
        lastResult = null;
        copyBtn.setEnabled(false);
        exportBtn.setEnabled(false);
        resultView.reset();
        progressBar.setValue(0);
        updateBaseline(null);
        noteLabel.setText(plan.request().droppedHeaders().isEmpty() ? " "
                : I18n.get("tool.httpbench.status.droppedHeaders",
                String.join(", ", plan.request().droppedHeaders())));
        setEditing(false);
        setStatus(I18n.get("tool.httpbench.status.starting"), Tokens.mutedForeground());
        statusStrip.info(I18n.get("tool.httpbench.status.starting"));
        pollTimer.start();
    }

    // ------------------------------------------------------------------ 轮询与结束

    private void poll() {
        HttpBenchRunner current = runner;
        if (current == null) {
            pollTimer.stop();
            return;
        }
        if (current.isFinished()) {
            BenchResult result = current.completion().getNow(null);
            if (result != null) {
                pollTimer.stop();
                applyResult(result);
                return;
            }
        }
        applySnapshot(current.snapshot());
    }

    /** 把一份进行中的快照画到界面上，只能在 EDT 调用。 */
    void applySnapshot(BenchSnapshot snapshot) {
        resultView.showSnapshot(snapshot);
        progressBar.setValue((int) Math.round(snapshot.progress() * 1000));
        if (runner != null && runner.isCancelled()) {
            setStatus(I18n.get("tool.httpbench.status.stopping"), Tokens.warning());
        } else if (snapshot.phase() == BenchSnapshot.Phase.WARMUP) {
            setStatus(I18n.get("tool.httpbench.status.warmup", String.valueOf(snapshot.warmupCompleted())),
                    Tokens.mutedForeground());
        } else if (snapshot.phase() == BenchSnapshot.Phase.RUNNING) {
            setStatus(I18n.get("tool.httpbench.status.running", String.valueOf(snapshot.inFlight())),
                    Tokens.accent());
        }
    }

    /** 展示最终结果并恢复可编辑状态，只能在 EDT 调用。 */
    void applyResult(BenchResult result) {
        lastResult = result;
        resultView.showResult(result);
        progressBar.setValue(result.outcome() == BenchResult.Outcome.COMPLETED ? 1000
                : (int) Math.round(result.snapshot().progress() * 1000));
        switch (result.outcome()) {
            case CANCELLED:
                setStatus(I18n.get("tool.httpbench.status.cancelled"), Tokens.warning());
                statusStrip.warn(I18n.get("tool.httpbench.status.cancelled"));
                break;
            case FAILED:
                setStatus(I18n.get("tool.httpbench.status.failed", result.failure()), Tokens.danger());
                statusStrip.error(result.failure());
                break;
            default:
                String msg = I18n.get("tool.httpbench.status.completed",
                        String.valueOf(result.snapshot().completed()),
                        BenchFormat.rate(result.snapshot().requestsPerSecond()));
                setStatus(msg, Tokens.success());
                statusStrip.success(msg);
                break;
        }
        updateBaseline(result);
        setEditing(true);
        copyBtn.setEnabled(true);
        exportBtn.setEnabled(true);
    }

    private void updateBaseline(BenchResult current) {
        if (baselineLabel == null) {
            return;
        }
        if (prevResult == null || prevResult.snapshot().completed() == 0) {
            baselineLabel.setText(" ");
            return;
        }
        BenchSnapshot prev = prevResult.snapshot();
        double prevQps = prev.requestsPerSecond();
        long prevP99 = prev.latency().valueAtPercentile(99);
        if (current == null || current.snapshot().completed() == 0) {
            baselineLabel.setText(I18n.get("network.kit.bench.baseline")
                    + ": QPS " + BenchFormat.rate(prevQps)
                    + " · P99 " + BenchFormat.latency(prevP99));
            return;
        }
        BenchSnapshot cur = current.snapshot();
        double curQps = cur.requestsPerSecond();
        long curP99 = cur.latency().valueAtPercentile(99);
        baselineLabel.setText(I18n.get("network.kit.bench.baseline")
                + ": QPS " + BenchFormat.rate(prevQps) + " → " + BenchFormat.rate(curQps)
                + " · P99 " + BenchFormat.latency(prevP99) + " → " + BenchFormat.latency(curP99));
    }

    private void exportReport() {
        if (lastResult == null) {
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("http-bench-report.txt"));
        if (chooser.showSaveDialog(getView()) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        try {
            Files.writeString(chooser.getSelectedFile().toPath(),
                    BenchFormat.report(lastResult), StandardCharsets.UTF_8);
            statusStrip.success(chooser.getSelectedFile().getAbsolutePath());
        } catch (Exception error) {
            statusStrip.error(Errors.describeRoot(error));
        }
    }

    private void stop() {
        HttpBenchRunner current = runner;
        if (current != null && !current.isFinished()) {
            current.cancel();
            setStatus(I18n.get("tool.httpbench.status.stopping"), Tokens.warning());
        }
    }

    private void setEditing(boolean editable) {
        requestForm.setEditable(editable);
        loadForm.setEditable(editable);
        startBtn.setEnabled(editable);
        stopBtn.setEnabled(!editable);
    }

    private void setStatus(String text, Color color) {
        statusLabel.setText(text);
        statusLabel.setForeground(color);
        if (statusBadge != null) {
            Badges.Tone tone = Badges.Tone.NEUTRAL;
            if (color.equals(Tokens.danger())) {
                tone = Badges.Tone.DANGER;
            } else if (color.equals(Tokens.warning())) {
                tone = Badges.Tone.WARNING;
            } else if (color.equals(Tokens.success())) {
                tone = Badges.Tone.SUCCESS;
            } else if (color.equals(Tokens.accent())) {
                tone = Badges.Tone.ACCENT;
            }
            statusBadge.setBadge(text, tone);
        }
    }

    // ------------------------------------------------------------------ 测试可见

    BenchRequestForm requestForm() {
        return requestForm;
    }

    BenchLoadForm loadForm() {
        return loadForm;
    }

    BenchResultView resultView() {
        return resultView;
    }

    String statusText() {
        return statusLabel.getText();
    }

    HttpBenchRunner runner() {
        return runner;
    }

    BenchResult lastResult() {
        return lastResult;
    }

    boolean isPolling() {
        return pollTimer != null && pollTimer.isRunning();
    }

    @Override
    public void closeResources() {
        if (pollTimer != null) {
            pollTimer.stop();
        }
        SwingWorker<BenchTargetHost, Void> pending = preflight;
        preflight = null;
        if (pending != null) {
            pending.cancel(true);
        }
        HttpBenchRunner current = runner;
        if (current != null) {
            current.cancel();
        }
    }
}
