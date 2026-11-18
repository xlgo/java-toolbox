package com.aqishi.toolbox.ui;

import javax.swing.*;
import java.awt.*;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 以稳定工具 ID 管理惰性挂载的内容视图。
 *
 * <p>构造时只建立 ID 到 {@link ToolPanel} 的索引；首次显示工具时才创建并挂载
 * Swing 组件。切换视图时触发 {@link ToolLifecycle} 的激活与休眠钩子；当后台挂载视图
 * 超过上限时，对无活跃会话且无用户未保存草稿的最久未用视图执行温和回收以控制内存占用。</p>
 */
public final class ToolContentHost extends JPanel {

    private static final int MAX_MOUNTED_VIEWS = 12;

    private final CardLayout cards = new CardLayout();
    private final Map<String, ToolPanel> toolsById = new LinkedHashMap<>();
    private final Map<String, JComponent> mountedViewsLru = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<String> mountedToolIds = new LinkedHashSet<>();
    private String activeToolId;

    public ToolContentHost(List<ToolPanel> tools) {
        super();
        setLayout(cards);
        for (ToolPanel tool : tools) {
            toolsById.put(tool.getName(), tool);
        }
    }

    public boolean showTool(String toolId) {
        ToolPanel tool = toolsById.get(toolId);
        if (tool == null) {
            return false;
        }
        if (toolId.equals(activeToolId) && mountedToolIds.contains(toolId)) {
            cards.show(this, toolId);
            return true;
        }

        if (activeToolId != null) {
            ToolPanel previous = toolsById.get(activeToolId);
            if (previous != null) {
                previous.onDeactivate();
            }
        }

        if (mountedToolIds.add(toolId)) {
            JComponent view = tool.getView();
            add(view, toolId);
            mountedViewsLru.put(toolId, view);
        } else {
            mountedViewsLru.get(toolId);
        }

        cards.show(this, toolId);
        activeToolId = toolId;
        tool.onActivate();
        evictIdleViewsIfNeeded(toolId);
        return true;
    }

    private void evictIdleViewsIfNeeded(String currentId) {
        if (mountedViewsLru.size() <= MAX_MOUNTED_VIEWS) {
            return;
        }
        Iterator<Map.Entry<String, JComponent>> it = mountedViewsLru.entrySet().iterator();
        while (mountedViewsLru.size() > MAX_MOUNTED_VIEWS && it.hasNext()) {
            Map.Entry<String, JComponent> entry = it.next();
            String candidateId = entry.getKey();
            if (candidateId.equals(currentId)) {
                continue;
            }
            ToolPanel candidate = toolsById.get(candidateId);
            if (candidate != null && candidate.releaseViewIfIdle()) {
                remove(entry.getValue());
                mountedToolIds.remove(candidateId);
                it.remove();
            }
        }
    }

    public boolean isMounted(String toolId) {
        return mountedToolIds.contains(toolId);
    }

    public String getActiveToolId() {
        return activeToolId;
    }
}
