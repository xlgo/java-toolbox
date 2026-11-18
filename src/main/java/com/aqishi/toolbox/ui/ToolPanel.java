package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.catalog.ToolDescriptor;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.PinyinHelper;

import javax.swing.*;
import java.util.Objects;

/**
 * 工具面板基类。每个具体工具继承此类并实现 {@link #build()}。
 *
 * <p>身份元数据（稳定 ID、分类、标签键、搜索关键词）只在 {@code ToolCatalog} 里维护一份，
 * 面板通过构造器传入对应的 {@link ToolDescriptor}，自己不再声明任何一项。</p>
 *
 * <p>{@code build()} 返回的组件会放进右侧内容区，按需惰性构建。</p>
 */
public abstract class ToolPanel implements ToolLifecycle {

    private final ToolDescriptor descriptor;
    private JComponent view;

    protected ToolPanel(ToolDescriptor descriptor) {
        this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
    }

    public ToolDescriptor getDescriptor() {
        return descriptor;
    }

    public String getGroup() {
        return descriptor.getCategoryId();
    }

    public String getName() {
        return descriptor.getId();
    }

    public String[] getSearchKeywords() {
        return descriptor.getKeywords().toArray(new String[0]);
    }

    public String getGroupLabel() {
        return I18n.get("group." + descriptor.getCategoryId());
    }

    public String getLabel() {
        return I18n.get(descriptor.getLabelKey());
    }

    /**
     * 判断当前工具是否与搜索查询匹配。多个空白分隔的关键词按 AND 匹配；
     * 名称、分组和关键词均支持拼音首字母，与全局命令面板保持一致。
     */
    public boolean matchesSearch(String query) {
        if (query == null) return false;
        String normalized = query.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalized.isEmpty()) return true;
        for (String token : normalized.split("\\s+")) {
            if (!matchesToken(token)) return false;
        }
        return true;
    }

    private boolean matchesToken(String token) {
        if (PinyinHelper.matches(descriptor.getId(), token)
                || PinyinHelper.matches(getLabel(), token)
                || PinyinHelper.matches(descriptor.getCategoryId(), token)
                || PinyinHelper.matches(getGroupLabel(), token)) {
            return true;
        }
        for (String keyword : descriptor.getKeywords()) {
            if (PinyinHelper.matches(keyword, token)) return true;
        }
        return false;
    }

    /** 返回面板视图，惰性构建且只构建一次（被宿主驱逐后除外） */
    public JComponent getView() {
        if (view == null) {
            view = build();
        }
        return view;
    }

    /** 当前是否已构建 Swing 视图 */
    public boolean isViewBuilt() {
        return view != null;
    }

    /**
     * 视图在久未访问时是否可安全驱逐回收；
     * 默认仅在无活跃会话且当前未修改核心输入时允许回收，避免丢失用户草稿。
     */
    @Override
    public boolean canEvictView() {
        return !hasActiveSession() && view != null && !hasModifiedDraft();
    }

    /** 子类可覆写以声明当前是否存在用户手动编辑中的未保存草稿 */
    protected boolean hasModifiedDraft() {
        return true;
    }

    /** 在宿主驱逐后台长期未用视图时释放 Swing 组件树引用 */
    public boolean releaseViewIfIdle() {
        if (!canEvictView()) {
            return false;
        }
        onDeactivate();
        view = null;
        return true;
    }

    /** 工具间跳转携带载荷时的通用接收钩子，默认空实现 */
    public void receivePayload(String payload, String sourceToolId) {
    }

    /** 子类实现：构建该工具的 UI */
    protected abstract JComponent build();
}
