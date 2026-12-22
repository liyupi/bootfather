package com.bootfather.module.chatbi.model;

import java.util.List;

/**
 * ChatBI SQL AST 安全校验结果。
 *
 * @param safe             是否通过全部 AST 只读与权限白名单校验
 * @param normalizedSql    追加或截断 {@code LIMIT 200} 后的标准化只读 SQL（未通过时为空串）
 * @param referencedTables 本次查询涉及的物理表清单
 * @param reason           通过说明或阻断原因
 */
public record SqlValidationResult(
        boolean safe,
        String normalizedSql,
        List<String> referencedTables,
        String reason
) {
}
