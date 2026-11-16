package com.aqishi.toolbox.util;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 拼音处理与汉字首字母辅助工具。
 *
 * <p>基于 GB2312 / GBK 区位码快速提取汉字拼音首字母，无需引入第三方拼音依赖。
 * 支持全字拼音首字母缩写提取及拼音模糊匹配。</p>
 */
public final class PinyinHelper {

    private static final Charset GBK = Charset.forName("GBK");

    /**
     * GB2312 一级常用字拼音分区表（从 A 到 Z 的起始区位码）。
     */
    private static final int[] SEC_POS_VALUE = {
            0xB0A1, 0xB0C5, 0xB2C1, 0xB4EE, 0xB6EA, 0xB7A2, 0xB8C1, 0xB9FE, 0xBBF7,
            0xBFA6, 0xC0AC, 0xC2E8, 0xC4C3, 0xC5B6, 0xC5BE, 0xC6DA, 0xC8BB, 0xC8F6,
            0xCBFA, 0xCDDA, 0xCEF4, 0xD1B9, 0xD4D1, 0xD7FA
    };

    /**
     * 对应首字母（汉语拼音无 i, u, v 开头的汉字）。
     */
    private static final char[] FIRST_LETTERS = {
            'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'j',
            'k', 'l', 'm', 'n', 'o', 'p', 'q', 'r', 's',
            't', 'w', 'x', 'y', 'z'
    };

    private PinyinHelper() {
    }

    /**
     * 获取单个字符的拼音首字母（ASCII 字符直接返回小写，汉字计算首字母，无法识别则返回原字符）。
     *
     * @param ch 待处理字符
     * @return 拼音首字母小写或原字符
     */
    public static char getFirstLetter(char ch) {
        if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) {
            return ch;
        }
        if (ch >= 'A' && ch <= 'Z') {
            return Character.toLowerCase(ch);
        }
        // 仅处理汉字编码区间
        if (ch >= 0x4E00 && ch <= 0x9FA5) {
            char override = getSecondLevelLetter(ch);
            if (override != 0) {
                return override;
            }
            try {
                byte[] bytes = String.valueOf(ch).getBytes(GBK);
                if (bytes.length >= 2) {
                    int code = ((bytes[0] & 0xFF) << 8) | (bytes[1] & 0xFF);
                    for (int i = 0; i < SEC_POS_VALUE.length - 1; i++) {
                        if (code >= SEC_POS_VALUE[i] && code < SEC_POS_VALUE[i + 1]) {
                            return FIRST_LETTERS[i];
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return ch;
    }

    /**
     * 特殊汉字或二级汉字的手动首字母对照表（避免 GBK 编码表边缘字符或多音字异常）。
     */
    private static char getSecondLevelLetter(char ch) {
        switch (ch) {
            case '\u957F': // chang / zhang
                return 'c';
            case '\u91CD': // chong / zhong
                return 'c';
            case '\u884C': // xing / hang
                return 'x';
            case '\u6A21': // mo / mu
                return 'm';
            case '\u9519': // cuo
                return 'c';
            case '\u6900': // kun (锟)
                return 'k';
            case '\u65A1': // wo
                return 'w';
            case '\u5E8F': // xu
                return 'x';
            case '\u7F2A': // miao
                return 'm';
            default:
                return 0;
        }
    }

    /**
     * 提取字符串的所有拼音首字母（如 "时间戳转换" -> "sjczh"，"JSON 格式化" -> "json gsh"）。
     *
     * @param text 原始文本
     * @return 拼音首字母缩写字符串
     */
    public static String toFirstLetters(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            sb.append(getFirstLetter(ch));
        }
        return sb.toString();
    }

    /**
     * 判断目标文本是否与查询词匹配（支持包含匹配以及拼音首字母匹配）。
     *
     * @param target 待匹配的文本（如工具标题、分类名等）
     * @param query  用户输入的查询词
     * @return 是否匹配
     */
    public static boolean matches(String target, String query) {
        if (query == null || query.trim().isEmpty()) {
            return true;
        }
        if (target == null || target.isEmpty()) {
            return false;
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        String t = target.toLowerCase(Locale.ROOT);

        // 1. 直接包含
        if (t.contains(q)) {
            return true;
        }

        // 2. 拼音首字母包含
        String initials = toFirstLetters(t);
        if (initials.contains(q)) {
            return true;
        }

        // 3. 去除空格后的首字母包含（针对 "JSON 格式化" 等含空格混合词汇）
        String initialsNoSpace = initials.replace(" ", "");
        String qNoSpace = q.replace(" ", "");
        return initialsNoSpace.contains(qNoSpace);
    }
}
