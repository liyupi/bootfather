package com.bootfather.core.ai.rag.model;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.util.Locale;

/**
 * 权限感知 RAG 知识库与文档的可见性隔离级别枚举。
 *
 * <p>配合 {@link RagAccessEvaluator} 与 SQL 层前置 WHERE 过滤，在向量召回前即阻断跨部门、跨角色与跨租户越权。</p>
 */
public enum RagVisibilityScope {

    /** 租户内全员公开可见（如公司通用制度手册、全员公告）。 */
    PUBLIC,

    /** 仅限所属部门及行级数据权限覆盖该部门的上级成员可见。 */
    DEPARTMENT,

    /** 仅限持有 {@code allowed_roles} 白名单中任一角色编码的成员可见。 */
    ROLE_RESTRICTED,

    /** 仅限文档/知识库归属人本人（及同租户超级管理员）可见。 */
    PRIVATE;

    /**
     * 将外部字符串安全解析为可见性枚举，未指定时回退默认值，非法值立即抛出 HTTP 400 校验异常。
     *
     * @param raw          原始可见性编码
     * @param defaultScope 为空时的回退默认值（允许为 {@code null}）
     * @return 解析后的可见性枚举
     */
    public static RagVisibilityScope parseOrDefault(String raw, RagVisibilityScope defaultScope) {
        if (raw == null || raw.isBlank()) {
            return defaultScope;
        }
        try {
            return RagVisibilityScope.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BootFatherException(
                    StandardErrorCode.BAD_REQUEST,
                    "不支持的知识库可见性级别: " + raw + "（允许值: PUBLIC / DEPARTMENT / ROLE_RESTRICTED / PRIVATE）");
        }
    }

    /**
     * 从持久化字段安全还原枚举（对未知历史脏值严格采用最小权限 Fail-Closed 回退 {@link #PRIVATE}）。
     *
     * @param stored 数据库持久化值
     * @return 可见性枚举
     */
    public static RagVisibilityScope fromStored(String stored) {
        if (stored == null || stored.isBlank()) {
            return PRIVATE;
        }
        try {
            return RagVisibilityScope.valueOf(stored.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // Fail-Closed: 未知历史枚举值一律收紧为 PRIVATE，防止默认放行造成信息泄露
            return PRIVATE;
        }
    }
}
