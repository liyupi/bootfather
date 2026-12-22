package com.bootfather.module.chatbi.model;

/**
 * 新增或更新 ChatBI 数据源白名单策略命令。
 */
public record SaveChatBiPolicyCommand(
        String tableName,
        String tableAlias,
        String allowedRoles,
        String allowedColumns,
        String deniedColumns,
        String description,
        Boolean enabled,
        Integer maxRows,
        String remark
) {
    /**
     * 兼容 7 参数构造器（默认 maxRows/remark 为空）。
     */
    public SaveChatBiPolicyCommand(String tableName,
                                   String tableAlias,
                                   String allowedRoles,
                                   String allowedColumns,
                                   String deniedColumns,
                                   String description,
                                   Boolean enabled) {
        this(tableName, tableAlias, allowedRoles, allowedColumns, deniedColumns, description, enabled, null, null);
    }
}
