package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.util.ConfigManager;
import com.aqishi.toolbox.util.I18n;
import com.aqishi.toolbox.util.PinyinHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 快速启动与命令面板服务，负责收藏管理、最近访问追踪以及多模态模糊打分搜索。
 */
public final class QuickOpenService {

    private static final String KEY_FAVORITES = "quickopen.favorites";
    private static final String KEY_RECENTS = "quickopen.recents";
    private static final int MAX_RECENTS = 12;

    private static final QuickOpenService INSTANCE = new QuickOpenService();

    public static QuickOpenService getInstance() {
        return INSTANCE;
    }

    public enum ItemKind {
        HEADER,
        TOOL
    }

    public static final class QuickOpenItem {
        private final ItemKind kind;
        private final String toolId;
        private final String title;
        private final String groupTitle;
        private final String groupId;
        private final String matchedKeyword;
        private final boolean favorite;
        private final int score;

        public static QuickOpenItem header(String headerTitle) {
            return new QuickOpenItem(ItemKind.HEADER, null, headerTitle, null, null, null, false, 0);
        }

        public static QuickOpenItem tool(
                String toolId,
                String title,
                String groupTitle,
                String groupId,
                String matchedKeyword,
                boolean favorite,
                int score) {
            return new QuickOpenItem(ItemKind.TOOL, toolId, title, groupTitle, groupId, matchedKeyword, favorite, score);
        }

        private QuickOpenItem(
                ItemKind kind,
                String toolId,
                String title,
                String groupTitle,
                String groupId,
                String matchedKeyword,
                boolean favorite,
                int score) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.toolId = toolId;
            this.title = title == null ? "" : title;
            this.groupTitle = groupTitle == null ? "" : groupTitle;
            this.groupId = groupId;
            this.matchedKeyword = matchedKeyword;
            this.favorite = favorite;
            this.score = score;
        }

        public ItemKind getKind() {
            return kind;
        }

        public boolean isHeader() {
            return kind == ItemKind.HEADER;
        }

        public String getToolId() {
            return toolId;
        }

        public String getTitle() {
            return title;
        }

        public String getGroupTitle() {
            return groupTitle;
        }

        public String getGroupId() {
            return groupId;
        }

        public String getMatchedKeyword() {
            return matchedKeyword;
        }

        public boolean isFavorite() {
            return favorite;
        }

        public int getScore() {
            return score;
        }
    }

    private QuickOpenService() {
    }

    // ---------------------------------------------------------------- 收藏管理

    public synchronized List<String> getFavorites() {
        String raw = ConfigManager.get(KEY_FAVORITES, "");
        if (raw == null || raw.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = raw.split(",");
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty() && !list.contains(trimmed)) {
                list.add(trimmed);
            }
        }
        return Collections.unmodifiableList(list);
    }

    public synchronized boolean isFavorite(String toolId) {
        if (toolId == null || toolId.isEmpty()) {
            return false;
        }
        return getFavorites().contains(toolId);
    }

    public synchronized boolean toggleFavorite(String toolId) {
        if (toolId == null || toolId.trim().isEmpty()) {
            return false;
        }
        List<String> current = new ArrayList<>(getFavorites());
        boolean nowFav;
        if (current.contains(toolId)) {
            current.remove(toolId);
            nowFav = false;
        } else {
            current.add(toolId);
            nowFav = true;
        }
        ConfigManager.set(KEY_FAVORITES, String.join(",", current));
        ConfigManager.save();
        return nowFav;
    }

    public synchronized void setFavorite(String toolId, boolean fav) {
        if (toolId == null || toolId.trim().isEmpty()) {
            return;
        }
        List<String> current = new ArrayList<>(getFavorites());
        if (fav) {
            if (!current.contains(toolId)) {
                current.add(toolId);
            }
        } else {
            current.remove(toolId);
        }
        ConfigManager.set(KEY_FAVORITES, String.join(",", current));
        ConfigManager.save();
    }

    // ---------------------------------------------------------------- 最近使用管理

    public synchronized List<String> getRecents() {
        String raw = ConfigManager.get(KEY_RECENTS, "");
        if (raw == null || raw.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = raw.split(",");
        List<String> list = new ArrayList<>();
        for (String p : parts) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty() && !list.contains(trimmed)) {
                list.add(trimmed);
            }
        }
        return Collections.unmodifiableList(list);
    }

    public synchronized boolean isRecent(String toolId) {
        if (toolId == null || toolId.isEmpty()) {
            return false;
        }
        return getRecents().contains(toolId);
    }

    public synchronized void recordUsage(String toolId) {
        if (toolId == null || toolId.trim().isEmpty()) {
            return;
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        set.add(toolId); // 插入最前
        for (String old : getRecents()) {
            set.add(old);
            if (set.size() >= MAX_RECENTS) {
                break;
            }
        }
        String recents = String.join(",", set);
        if (!recents.equals(ConfigManager.get(KEY_RECENTS, ""))) {
            ConfigManager.set(KEY_RECENTS, recents);
            ConfigManager.saveSoon();
        }
    }

    // ---------------------------------------------------------------- 检索打分

    public List<QuickOpenItem> search(String query, ToolNavigationModel model) {
        if (model == null) {
            return Collections.emptyList();
        }

        List<String> favIds = getFavorites();
        List<String> recIds = getRecents();

        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            return buildDefaultList(model, favIds, recIds);
        }

        return buildSearchResults(trimmed, model, favIds, recIds);
    }

    private List<QuickOpenItem> buildDefaultList(
            ToolNavigationModel model,
            List<String> favIds,
            List<String> recIds) {
        List<QuickOpenItem> items = new ArrayList<>();
        Set<String> added = new HashSet<>();

        // 1. 收藏项
        List<QuickOpenItem> favItems = new ArrayList<>();
        for (String id : favIds) {
            ToolPanel tool = model.findTool(id);
            if (tool != null && added.add(id)) {
                favItems.add(QuickOpenItem.tool(
                        tool.getName(),
                        tool.getLabel(),
                        tool.getGroupLabel(),
                        tool.getGroup(),
                        null,
                        true,
                        100));
            }
        }
        if (!favItems.isEmpty()) {
            items.add(QuickOpenItem.header(I18n.get("quickopen.section.favorites")));
            items.addAll(favItems);
        }

        // 2. 最近使用
        List<QuickOpenItem> recItems = new ArrayList<>();
        for (String id : recIds) {
            if (added.contains(id)) {
                continue;
            }
            ToolPanel tool = model.findTool(id);
            if (tool != null && added.add(id)) {
                recItems.add(QuickOpenItem.tool(
                        tool.getName(),
                        tool.getLabel(),
                        tool.getGroupLabel(),
                        tool.getGroup(),
                        null,
                        false,
                        50));
            }
        }
        if (!recItems.isEmpty()) {
            items.add(QuickOpenItem.header(I18n.get("quickopen.section.recents")));
            items.addAll(recItems);
        }

        // 3. 全部工具
        List<QuickOpenItem> allItems = new ArrayList<>();
        for (ToolNavigationModel.Group group : model.getGroups()) {
            for (ToolPanel tool : group.getTools()) {
                if (added.add(tool.getName())) {
                    allItems.add(QuickOpenItem.tool(
                            tool.getName(),
                            tool.getLabel(),
                            tool.getGroupLabel(),
                            tool.getGroup(),
                            null,
                            false,
                            10));
                }
            }
        }
        if (!allItems.isEmpty()) {
            items.add(QuickOpenItem.header(I18n.get("quickopen.section.all")));
            items.addAll(allItems);
        }

        return items;
    }

    private List<QuickOpenItem> buildSearchResults(
            String query,
            ToolNavigationModel model,
            List<String> favIds,
            List<String> recIds) {
        String q = query.toLowerCase(Locale.ROOT);
        String qNoSpace = q.replace(" ", "");
        String[] tokens = q.trim().split("\\s+");
        if (tokens.length > 1) {
            return buildMultiTokenResults(tokens, model, favIds, recIds);
        }

        List<QuickOpenItem> matched = new ArrayList<>();

        for (ToolNavigationModel.Group group : model.getGroups()) {
            for (ToolPanel tool : group.getTools()) {
                String toolId = tool.getName();
                String title = tool.getLabel();
                String groupId = tool.getGroup();
                String groupLabel = tool.getGroupLabel();
                String[] keywords = tool.getSearchKeywords();

                boolean isFav = favIds.contains(toolId);
                boolean isRec = recIds.contains(toolId);

                String t = title.toLowerCase(Locale.ROOT);
                String tNoSpace = t.replace(" ", "");
                String pinyin = PinyinHelper.toFirstLetters(title);
                String pinyinNoSpace = pinyin.replace(" ", "");

                int score = 0;
                String matchedKw = null;

                // 标题匹配
                if (t.equals(q)) {
                    score += 1000;
                } else if (t.startsWith(q)) {
                    score += 800;
                } else if (pinyin.equals(q) || pinyinNoSpace.equals(qNoSpace)) {
                    score += 750;
                } else if (pinyin.startsWith(q) || pinyinNoSpace.startsWith(qNoSpace)) {
                    score += 700;
                } else if (t.contains(q) || tNoSpace.contains(qNoSpace)) {
                    score += 600;
                } else if (pinyin.contains(q) || pinyinNoSpace.contains(qNoSpace)) {
                    score += 500;
                }

                // 关键词匹配
                if (keywords != null) {
                    for (String kw : keywords) {
                        if (kw == null || kw.isEmpty()) continue;
                        String kwLower = kw.toLowerCase(Locale.ROOT);
                        if (kwLower.equals(q)) {
                            score = Math.max(score, 450);
                            if (matchedKw == null) matchedKw = kw;
                        } else if (kwLower.startsWith(q)) {
                            score = Math.max(score, 380);
                            if (matchedKw == null) matchedKw = kw;
                        } else if (kwLower.contains(q)) {
                            score = Math.max(score, 300);
                            if (matchedKw == null) matchedKw = kw;
                        }
                    }
                }

                // Tool ID 匹配
                if (toolId.toLowerCase(Locale.ROOT).contains(q)) {
                    score = Math.max(score, 250);
                }

                // 分类匹配
                if (groupId.toLowerCase(Locale.ROOT).contains(q)
                        || (groupLabel != null && groupLabel.toLowerCase(Locale.ROOT).contains(q))) {
                    score = Math.max(score, 150);
                }

                if (score > 0) {
                    if (isFav) score += 80;
                    if (isRec) score += 40;
                    matched.add(QuickOpenItem.tool(
                            toolId,
                            title,
                            groupLabel,
                            groupId,
                            matchedKw,
                            isFav,
                            score));
                }
            }
        }

        if (matched.isEmpty()) {
            return Collections.emptyList();
        }

        // 按得分降序排序，得分相同按标题排序
        matched.sort((a, b) -> {
            int cmp = Integer.compare(b.getScore(), a.getScore());
            return cmp != 0 ? cmp : a.getTitle().compareTo(b.getTitle());
        });

        List<QuickOpenItem> result = new ArrayList<>(matched.size() + 1);
        result.add(QuickOpenItem.header(I18n.get("quickopen.section.results")));
        result.addAll(matched);
        return result;
    }

    /**
     * 多个关键词按 AND 匹配：每个词都必须能命中同一个工具，分数累加后统一排序。
     * 单关键词的原有打分逻辑保持不变，因此 "sjc" 等拼音缩写行为不会退化。
     */
    private List<QuickOpenItem> buildMultiTokenResults(
            String[] tokens,
            ToolNavigationModel model,
            List<String> favIds,
            List<String> recIds) {
        Map<String, Integer> scores = new LinkedHashMap<>();
        Map<String, String> keywords = new LinkedHashMap<>();
        boolean firstToken = true;
        for (String token : tokens) {
            Map<String, Integer> tokenScores = new LinkedHashMap<>();
            Map<String, String> tokenKeywords = new LinkedHashMap<>();
            for (QuickOpenItem item : buildSearchResults(token, model, favIds, recIds)) {
                if (item.isHeader()) continue;
                tokenScores.put(item.getToolId(), item.getScore());
                if (item.getMatchedKeyword() != null) {
                    tokenKeywords.put(item.getToolId(), item.getMatchedKeyword());
                }
            }
            if (firstToken) {
                scores.putAll(tokenScores);
                keywords.putAll(tokenKeywords);
                firstToken = false;
            } else {
                scores.keySet().retainAll(tokenScores.keySet());
                scores.replaceAll((id, score) -> score + tokenScores.get(id));
                for (Map.Entry<String, String> entry : tokenKeywords.entrySet()) {
                    keywords.putIfAbsent(entry.getKey(), entry.getValue());
                }
            }
            if (scores.isEmpty()) return Collections.emptyList();
        }

        List<QuickOpenItem> matched = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : scores.entrySet()) {
            ToolPanel tool = model.findTool(entry.getKey());
            if (tool == null) continue;
            matched.add(QuickOpenItem.tool(
                    tool.getName(),
                    tool.getLabel(),
                    tool.getGroupLabel(),
                    tool.getGroup(),
                    keywords.get(entry.getKey()),
                    favIds.contains(entry.getKey()),
                    entry.getValue()));
        }
        if (matched.isEmpty()) return Collections.emptyList();
        matched.sort((a, b) -> {
            int cmp = Integer.compare(b.getScore(), a.getScore());
            return cmp != 0 ? cmp : a.getTitle().compareTo(b.getTitle());
        });
        List<QuickOpenItem> result = new ArrayList<>(matched.size() + 1);
        result.add(QuickOpenItem.header(I18n.get("quickopen.section.results")));
        result.addAll(matched);
        return result;
    }
}
