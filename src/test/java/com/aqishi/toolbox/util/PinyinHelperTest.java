package com.aqishi.toolbox.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PinyinHelperTest {

    @Test
    void convertsChineseCharactersToPinyinFirstLetters() {
        // 时间戳转换 -> sjczh
        assertEquals("sjczh", PinyinHelper.toFirstLetters("\u65F6\u95F4\u6233\u8F6C\u6362"));
        // 字符串工具 -> zfcgj
        assertEquals("zfcgj", PinyinHelper.toFirstLetters("\u5B57\u7B26\u4E32\u5DE5\u5177"));
        // 正则表达式 -> zzbds
        assertEquals("zzbds", PinyinHelper.toFirstLetters("\u6B63\u5219\u8868\u8FBE\u5F0F"));
        // 见缝插针 -> jfcz
        assertEquals("jfcz", PinyinHelper.toFirstLetters("\u89C1\u7F1D\u63D2\u9488"));
        // 端口与进程 -> dkyjc
        assertEquals("dkyjc", PinyinHelper.toFirstLetters("\u7AEF\u53E3\u4E0E\u8FDB\u7A0B"));
    }

    @Test
    void preservesAsciiAndNumbers() {
        assertEquals("json gsh", PinyinHelper.toFirstLetters("JSON \u683C\u5F0F\u5316"));
        assertEquals("jwt bm", PinyinHelper.toFirstLetters("JWT \u7F16\u7801"));
        assertEquals("k8s 123", PinyinHelper.toFirstLetters("K8S 123"));
    }

    @Test
    void matchesTextAndPinyin() {
        String tool = "\u65F6\u95F4\u6233\u8F6C\u6362"; // 时间戳转换
        assertTrue(PinyinHelper.matches(tool, "sjc"));
        assertTrue(PinyinHelper.matches(tool, "sjczh"));
        assertTrue(PinyinHelper.matches(tool, "zh"));
        assertTrue(PinyinHelper.matches(tool, "\u65F6\u95F4")); // 时间
        assertTrue(PinyinHelper.matches(tool, "\u6233")); // 戳
        assertFalse(PinyinHelper.matches(tool, "xyz"));

        String mixed = "JSON \u683C\u5F0F\u5316"; // JSON 格式化
        assertTrue(PinyinHelper.matches(mixed, "json"));
        assertTrue(PinyinHelper.matches(mixed, "jsongsh"));
        assertTrue(PinyinHelper.matches(mixed, "gsh"));
    }
}
