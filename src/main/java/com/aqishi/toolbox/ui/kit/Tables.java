package com.aqishi.toolbox.ui.kit;

import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.JTableHeader;
import java.awt.Dimension;
import java.util.Objects;

/**
 * 统一表格美化助手：行高、表头字体、细微水平分隔线及深浅主题自适应。
 */
public final class Tables {

    private Tables() {
    }

    /** 应用现代化表格样式，并返回原实例以支持链式调用 */
    public static JTable style(JTable table) {
        Objects.requireNonNull(table, "table");
        table.setRowHeight(Math.max(Tokens.TABLE_ROW_HEIGHT, 28));
        table.setFillsViewportHeight(true);
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setGridColor(Tokens.borderSubtle());
        JTableHeader header = table.getTableHeader();
        if (header != null) {
            header.setFont(Tokens.fontBodyStrong());
        }
        return table;
    }

    /** 样式化表格并返回带主题边框的滚动容器 */
    public static JScrollPane wrap(JTable table) {
        return Fields.scroll(style(table));
    }
}
