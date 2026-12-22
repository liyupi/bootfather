package com.bootfather.module.chatbi.model;

import java.time.LocalDateTime;

/**
 * ChatBI 数据源访问策略展示视图。
 */
public record ChatBiPolicyView(
        Long id,
        String tableName,
        String tableAlias,
        String displayName,
        String allowedRoles,
        String allowedColumns,
        String deniedColumns,
        String description,
        String remark,
        int maxRows,
        boolean enabled,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
