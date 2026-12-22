package com.bootfather.core.codegen.generator.model;

/**
 * 实时数据库元数据自省表摘要。
 *
 * @param tableName      表名
 * @param tableComment   表注释
 * @param schemaName     所属 Schema / Catalog 名
 * @param databaseVendor 活跃数据库方言（{@code MYSQL / POSTGRESQL} 等）
 */
public record DatabaseTableSummary(
        String tableName,
        String tableComment,
        String schemaName,
        String databaseVendor
) {
}
