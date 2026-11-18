package com.aqishi.toolbox.ui.kit;

import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.event.HierarchyEvent;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * 定时器生命周期与防抖助手。
 *
 * <p>核心原则：任何面板隐藏（切往其他工具或窗口最小化/关闭）后，定时刷新任务必须立刻停表，
 * 避免数十个后台 Timer 无意义唤醒 EDT、重绘隐藏组件或空转耗电。</p>
 */
public final class Timers {

    private Timers() {
    }

    /**
     * 将 {@link Timer} 绑定到目标组件的实际显示状态（{@code isShowing()}）。
     *
     * <p>组件切走不可见时自动 {@code stop()}；再次切回可见且 {@code shouldRun.getAsBoolean()} 为 true 时，
     * 立即执行一次 {@code onShowRefresh}（可为 null）并恢复启动定时器。</p>
     */
    public static void bindToShowing(
            JComponent host,
            Timer timer,
            BooleanSupplier shouldRun,
            Runnable onShowRefresh) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(timer, "timer");
        BooleanSupplier guard = shouldRun == null ? () -> true : shouldRun;

        host.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) {
                return;
            }
            if (host.isShowing() && guard.getAsBoolean()) {
                if (onShowRefresh != null) {
                    onShowRefresh.run();
                }
                if (!timer.isRunning()) {
                    timer.start();
                }
            } else if (timer.isRunning()) {
                timer.stop();
            }
        });
    }

    /** 仅当组件当前处于显示状态时才重启定时器 */
    public static void startIfShowing(JComponent host, Timer timer) {
        if (host != null && timer != null && host.isShowing() && !timer.isRunning()) {
            timer.start();
        }
    }

    /** 轻量单线程 EDT 防抖器，内部仅维护一个可合并的 Swing Timer */
    public static final class Debouncer {
        private final Timer timer;
        private Runnable pending;

        public Debouncer(int delayMs, Runnable action) {
            this.pending = action;
            this.timer = new Timer(Math.max(10, delayMs), e -> {
                if (pending != null) {
                    pending.run();
                }
            });
            this.timer.setRepeats(false);
        }

        public void trigger() {
            timer.restart();
        }

        public void trigger(Runnable nextAction) {
            this.pending = nextAction;
            timer.restart();
        }

        public void cancel() {
            timer.stop();
        }
    }
}
