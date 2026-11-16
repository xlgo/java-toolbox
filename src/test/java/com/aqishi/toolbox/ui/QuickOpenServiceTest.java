package com.aqishi.toolbox.ui;

import com.aqishi.toolbox.catalog.ToolCatalog;
import com.aqishi.toolbox.catalog.ToolRegistry;
import com.aqishi.toolbox.catalog.ToolboxContext;
import com.aqishi.toolbox.util.ConfigManager;
import com.aqishi.toolbox.vault.SecureClipboard;
import com.aqishi.toolbox.vault.VaultBootstrap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QuickOpenServiceTest {

    private QuickOpenService service;
    private ToolNavigationModel model;

    @BeforeEach
    void setUp() {
        service = QuickOpenService.getInstance();
        VaultBootstrap.Components components = VaultBootstrap.createDefault();
        ToolboxContext context = new ToolboxContext(components.getService(), components.getClipboard());
        ToolRegistry registry = ToolRegistry.createDefault();
        List<ToolPanel> tools = registry.createAll(context);
        model = new ToolNavigationModel(tools);
        ConfigManager.set("quickopen.favorites", "");
        ConfigManager.set("quickopen.recents", "");
    }

    @Test
    void managesFavoritesCorrectly() {
        assertFalse(service.isFavorite("timestamp"));
        assertTrue(service.toggleFavorite("timestamp"));
        assertTrue(service.isFavorite("timestamp"));
        assertEquals(List.of("timestamp"), service.getFavorites());

        service.setFavorite("json.format", true);
        assertEquals(List.of("timestamp", "json.format"), service.getFavorites());

        service.setFavorite("timestamp", false);
        assertEquals(List.of("json.format"), service.getFavorites());
    }

    @Test
    void recordsUsageCorrectly() {
        service.recordUsage("timestamp");
        service.recordUsage("json.format");
        service.recordUsage("jwt.codec");
        // 最新访问排最前面
        assertEquals(List.of("jwt.codec", "json.format", "timestamp"), service.getRecents());

        // 再次访问 timestamp，提至第一位
        service.recordUsage("timestamp");
        assertEquals(List.of("timestamp", "jwt.codec", "json.format"), service.getRecents());
    }

    @Test
    void searchesByPinyinInitials() {
        // sjc 搜索时间戳转换
        List<QuickOpenService.QuickOpenItem> items = service.search("sjc", model);
        assertFalse(items.isEmpty());
        // 第一项为 header，第二项为最高分结果
        QuickOpenService.QuickOpenItem firstTool = items.stream()
                .filter(it -> !it.isHeader())
                .findFirst()
                .orElse(null);
        assertNotNull(firstTool);
        assertEquals("timestamp", firstTool.getToolId());
    }

    @Test
    void searchesByMultipleKeywordsUsingAndMatching() {
        List<QuickOpenService.QuickOpenItem> items = service.search("时间 转换", model);
        assertTrue(items.stream().anyMatch(it -> "timestamp".equals(it.getToolId())));
        assertFalse(items.stream().anyMatch(it -> "pdf.merge".equals(it.getToolId())));

        assertTrue(service.search("json format", model).stream()
                .anyMatch(it -> "json.format".equals(it.getToolId())));
        assertTrue(service.search("时间 不存在的词", model).isEmpty());
    }

    @Test
    void searchesByKeywordsAndId() {
        // md5 关键词命中 hash.codec
        List<QuickOpenService.QuickOpenItem> items = service.search("md5", model);
        assertFalse(items.isEmpty());
        boolean foundHash = items.stream().anyMatch(it -> "hash.codec".equals(it.getToolId()));
        assertTrue(foundHash);

        // toolId 命中
        List<QuickOpenService.QuickOpenItem> idMatches = service.search("regex.tester", model);
        assertFalse(idMatches.isEmpty());
        assertEquals("regex.tester", idMatches.get(1).getToolId());
    }
}
