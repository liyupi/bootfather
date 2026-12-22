package com.bootfather.core.framework.persistence;

import com.baomidou.mybatisplus.annotation.DbType;

/**
 * BootFather 支持的数据库方言枚举（双原生主力 MySQL/PostgreSQL + 信创达梦/人大金仓/OceanBase）。
 */
public enum DatabaseVendor {

    /** MySQL 8.x（默认零门槛主力）。 */
    MYSQL(DbType.MYSQL, false, "`"),

    /** PostgreSQL（内置 pgvector 向量检索一等公民）。 */
    POSTGRESQL(DbType.POSTGRE_SQL, true, "\""),

    /** 达梦 DM8（信创国产数据库，需注意默认标识符大写与分页语法差异）。 */
    DM8(DbType.DM, false, "\""),

    /** 人大金仓 KingbaseES（PostgreSQL 兼容系信创数据库）。 */
    KINGBASE(DbType.KINGBASE_ES, false, "\""),

    /** OceanBase（MySQL 租户模式）。 */
    OCEANBASE(DbType.OCEAN_BASE, false, "`"),

    /** 嵌入式内存测试库 H2。 */
    H2(DbType.H2, false, "\"");

    private final DbType mybatisDbType;
    private final boolean nativePgVector;
    private final String identifierQuote;

    DatabaseVendor(DbType mybatisDbType, boolean nativePgVector, String identifierQuote) {
        this.mybatisDbType = mybatisDbType;
        this.nativePgVector = nativePgVector;
        this.identifierQuote = identifierQuote;
    }

    public DbType mybatisDbType() {
        return mybatisDbType;
    }

    /**
     * 当前数据库方言是否原生支持 PostgreSQL {@code pgvector} 向量类型与运算符。
     *
     * @return 原生支持返回 {@code true}
     */
    public boolean supportsNativePgVector() {
        return nativePgVector;
    }

    /**
     * 返回当前数据库方言对应的标识符引用符，防止表名/列名与关键字冲突。
     *
     * @return 标识符引用符
     */
    public String identifierQuote() {
        return identifierQuote;
    }

    /**
     * 对标识符施加当前方言安全转义，避免达梦/金仓/PG 大小写折叠或关键字冲突。
     *
     * @param identifier 合法表名或列名
     * @return 带引号的标识符
     */
    public String quoteIdentifier(String identifier) {
        return identifierQuote + identifier + identifierQuote;
    }
}
