package com.bootfather.module.chatbi.model;

/**
 * ChatBI 自然语言问数或自定义只读 SQL 查询请求。
 *
 * @param question  自然语言业务问题（如“按模型统计 Token 消耗”）；若提供 {@code customSql} 时可作为审计描述
 * @param customSql 可选用户手写 SQL（仍强制经过 {@code ChatBiSqlAstValidator} 全量 AST 校验）
 * @param chartType 可选期望图表类型（{@code bar} / {@code pie} / {@code line}，为空时自动推断）
 */
public record ChatBiAskRequest(
        String question,
        String customSql,
        String chartType
) {
}
