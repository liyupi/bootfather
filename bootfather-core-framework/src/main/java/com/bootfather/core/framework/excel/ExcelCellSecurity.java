package com.bootfather.core.framework.excel;

/**
 * FastExcel / CSV 导出单元格公式注入防护工具。
 *
 * <p>为何做前导公式字符中和：若单元格内容（或剥离前导空白后）以 {@code =}、{@code +}、{@code -}、{@code @}、
 * {@code \t}、{@code \r} 开头，管理员在 Excel / WPS 中打开导出文件时可能触发公式求值或 DDE 命令执行；
 * 在前缀补单引号 {@code '} 即可强制按纯文本渲染。</p>
 */
public final class ExcelCellSecurity {

    private ExcelCellSecurity() {
    }

    /**
     * 对可能包含外部/用户输入的单元格文本执行公式注入中和。
     *
     * @param raw 原始单元格文本
     * @return 安全单元格文本（{@code null} 返回空串）
     */
    public static String neutralizeFormula(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int len = raw.length();
        int idx = 0;
        while (idx < len) {
            char ch = raw.charAt(idx);
            if (ch == '\t' || ch == '\r' || ch == '\n') {
                return "'" + raw;
            }
            if (Character.isWhitespace(ch) || Character.isSpaceChar(ch) || ch <= 0x20 || ch == '\uFEFF') {
                idx++;
                continue;
            }
            if (isFormulaPrefix(ch)) {
                return "'" + raw;
            }
            break;
        }
        return raw;
    }

    private static boolean isFormulaPrefix(char ch) {
        return ch == '=' || ch == '+' || ch == '-' || ch == '@';
    }
}
