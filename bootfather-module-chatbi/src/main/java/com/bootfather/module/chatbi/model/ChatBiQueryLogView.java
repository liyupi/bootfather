package com.bootfather.module.chatbi.model;

import java.time.LocalDateTime;

/**
 * ChatBI 查询审计日志展示视图。
 */
public record ChatBiQueryLogView(
        Long id,
        Long userId,
        String username,
        String question,
        String generatedSql,
        String sql,
        String status,
        boolean safe,
        int rowCount,
        long latencyMs,
        String errorMessage,
        LocalDateTime createdAt
) {
}
