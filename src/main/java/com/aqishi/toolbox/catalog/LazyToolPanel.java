package com.aqishi.toolbox.catalog;

import com.aqishi.toolbox.infra.ManagedResourceOwner;
import com.aqishi.toolbox.ui.ToolLifecycle;
import com.aqishi.toolbox.ui.ToolPanel;

import javax.swing.JComponent;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 惰性工具代理：启动阶段仅持有轻量级 {@link ToolDescriptor} 与工厂 Lambda，
 * 直到用户首次打开该工具时才实例化真实 {@link ToolPanel} 并构建 UI。
 *
 * <p>可彻底避免在应用启动期一次性加载 80+ 工具面板的 Swing 组件、线程池、HTTP 客户端与本地配置。</p>
 */
public final class LazyToolPanel extends ToolPanel implements ManagedResourceOwner {

    private final Supplier<ToolPanel> factory;
    private ToolPanel delegate;

    public LazyToolPanel(ToolDescriptor descriptor, Supplier<ToolPanel> factory) {
        super(descriptor);
        this.factory = Objects.requireNonNull(factory, "factory");
    }

    private ToolPanel ensureDelegate() {
        if (delegate == null) {
            ToolPanel created = Objects.requireNonNull(factory.get(), "factory result");
            if (!getName().equals(created.getName())) {
                throw new IllegalStateException("Factory for tool id " + getName()
                        + " produced a panel declaring " + created.getName());
            }
            delegate = created;
        }
        return delegate;
    }

    public boolean isInitialized() {
        return delegate != null;
    }

    public ToolPanel getDelegateIfInitialized() {
        return delegate;
    }

    /** 确保并返回已实例化的真实工具面板实例 */
    public ToolPanel resolveDelegate() {
        return ensureDelegate();
    }

    @Override
    public JComponent getView() {
        return ensureDelegate().getView();
    }

    @Override
    public boolean isViewBuilt() {
        return delegate != null && delegate.isViewBuilt();
    }

    @Override
    protected JComponent build() {
        return ensureDelegate().getView();
    }

    @Override
    public void onActivate() {
        if (delegate != null) {
            delegate.onActivate();
        }
    }

    @Override
    public void onDeactivate() {
        if (delegate != null) {
            delegate.onDeactivate();
        }
    }

    @Override
    public void onLocaleChanged() {
        if (delegate != null) {
            delegate.onLocaleChanged();
        }
    }

    @Override
    public boolean hasActiveSession() {
        return delegate != null && delegate.hasActiveSession();
    }

    @Override
    public void receivePayload(String payload, String sourceToolId) {
        ensureDelegate().receivePayload(payload, sourceToolId);
    }

    @Override
    public boolean canEvictView() {
        return delegate != null && delegate.canEvictView();
    }

    @Override
    public boolean releaseViewIfIdle() {
        if (delegate == null) {
            return false;
        }
        if (delegate.releaseViewIfIdle()) {
            if (delegate instanceof ManagedResourceOwner owner) {
                owner.closeResources();
            }
            delegate = null;
            return true;
        }
        return false;
    }

    @Override
    public void closeResources() {
        if (delegate instanceof ManagedResourceOwner owner) {
            owner.closeResources();
        }
    }
}
