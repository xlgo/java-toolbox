package com.aqishi.toolbox.ui;

/**
 * 工具面板生命周期契约。
 *
 * <p>配合 {@link ToolContentHost} 与 {@link com.aqishi.toolbox.catalog.LazyToolPanel} 使用：
 * 面板切走时立即休眠后台定时任务，切回时恢复刷新；语言切换时原地刷新界面文案而不重建视图实例。</p>
 */
public interface ToolLifecycle {

    /** 面板切换到前台可见时调用 */
    default void onActivate() {
    }

    /** 面板切离前台不可见时调用，用于暂停非必要的定时刷新或动画 */
    default void onDeactivate() {
    }

    /** 应用语言切换时调用，在不破坏编辑态的前提下更新局部文案 */
    default void onLocaleChanged() {
    }

    /**
     * 当前是否持有不能被缓存驱逐的活跃连接或后台任务（如 SSH 会话、Mock 服务、压测任务等）。
     * 返回 {@code true} 时，宿主不会自动回收该面板的视图缓存。
     */
    default boolean hasActiveSession() {
        return false;
    }

    /**
     * 面板久未使用且位于后台时，是否允许宿主回收其 Swing 视图以释放内存。
     * 默认仅在无活跃会话时由 {@link ToolPanel#releaseViewIfIdle()} 决定。
     */
    default boolean canEvictView() {
        return !hasActiveSession();
    }
}
