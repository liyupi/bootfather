package com.bootfather.module.chatbi.model;

import java.util.List;
import java.util.Map;

/**
 * ChatBI 安全问数响应结果（含标准化只读 SQL、二维结果集、ECharts 渲染配置与中英文数据洞察摘要）。
 *
 * @param question         用户原始问题
 * @param generatedSql     实际执行的安全标准化 SQL（含行上限保护）
 * @param referencedTables 实际访问的已授权表集合
 * @param columns          结果集列名顺序
 * @param rows             结果集行列表（最多 200 行）
 * @param rowCount         返回行数
 * @param chartType        最终选定的图表类型（{@code bar} / {@code pie} / {@code line}）
 * @param chartOption      可直接传入 ECharts {@code setOption(...)} 的标准配置对象
 * @param insightSummary   自动生成的数据洞察摘要
 * @param latencyMs        端到端查询耗时（毫秒）
 * @param queryLogId       对应的安全审计日志主键
 */
public record ChatBiAskResponse(
        String question,
        String generatedSql,
        String sql,
        List<String> referencedTables,
        List<String> columns,
        List<Map<String, Object>> rows,
        int rowCount,
        String chartType,
        Map<String, Object> chartOption,
        Map<String, Object> echartsOption,
        String insightSummary,
        String insight,
        long latencyMs,
        Long queryLogId
) {
}
