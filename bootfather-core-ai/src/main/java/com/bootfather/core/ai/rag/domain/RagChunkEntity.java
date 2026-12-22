package com.bootfather.core.ai.rag.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 权限感知 RAG 向量切片实体（对应表 {@code bf_rag_chunk}）。
 *
 * <p>为何将 {@code department_id}、{@code visibility_scope}、{@code allowed_roles} 与
 * {@code owner_user_id} 冗余存储至切片表：支持在 PostgreSQL {@code pgvector} 与 MySQL
 * 检索单表 SQL 中直接执行 RBAC 前置 WHERE 过滤，避免召回后再丢弃导致的 TopK 空洞与跨表联查开销。</p>
 */
@TableName("bf_rag_chunk")
public class RagChunkEntity {

    /** 雪花主键。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属租户 ID。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 所属知识库 ID。 */
    private Long kbId;

    /** 所属文档 ID。 */
    private Long documentId;

    /** 冗余文档标题（用于溯源引用快速组装）。 */
    private String documentTitle;

    /** 切片在文档中的顺序索引（从 0 开始）。 */
    private Integer chunkIndex;

    /** 切片正文文本。 */
    private String content;

    /** 切片预估 Token 数。 */
    private Integer tokenCount;

    /** 冗余归属部门 ID（SQL 前置权限过滤）。 */
    private Long departmentId;

    /** 冗余可见性级别（PUBLIC / DEPARTMENT / ROLE_RESTRICTED / PRIVATE）。 */
    private String visibilityScope;

    /** 冗余允许角色编码 CSV（仅 ROLE_RESTRICTED 生效）。 */
    private String allowedRoles;

    /** 冗余所有者用户 ID（仅 PRIVATE 生效）。 */
    private Long ownerUserId;

    /** 跨数据库通用归一化向量 JSON 数组表示（MySQL/DM8/Kingbase/PG 均持久化）。 */
    private String embeddingJson;

    /**
     * 内存浮点向量载体（不直接参与 MyBatis-Plus 列映射；PostgreSQL 下由 {@code PgVectorStoreAdapter}
     * 显式写入原生 {@code vector(256)} 列）。
     */
    @TableField(exist = false)
    private float[] embeddingVector;

    /** 逻辑删除标记（0=正常，1=已删除）。 */
    @TableLogic(value = "0", delval = "1")
    private Integer deleted;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getKbId() {
        return kbId;
    }

    public void setKbId(Long kbId) {
        this.kbId = kbId;
    }

    public Long getDocumentId() {
        return documentId;
    }

    public void setDocumentId(Long documentId) {
        this.documentId = documentId;
    }

    public String getDocumentTitle() {
        return documentTitle;
    }

    public void setDocumentTitle(String documentTitle) {
        this.documentTitle = documentTitle;
    }

    public Integer getChunkIndex() {
        return chunkIndex;
    }

    public void setChunkIndex(Integer chunkIndex) {
        this.chunkIndex = chunkIndex;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Integer getTokenCount() {
        return tokenCount;
    }

    public void setTokenCount(Integer tokenCount) {
        this.tokenCount = tokenCount;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getVisibilityScope() {
        return visibilityScope;
    }

    public void setVisibilityScope(String visibilityScope) {
        this.visibilityScope = visibilityScope;
    }

    public String getAllowedRoles() {
        return allowedRoles;
    }

    public void setAllowedRoles(String allowedRoles) {
        this.allowedRoles = allowedRoles;
    }

    public Long getOwnerUserId() {
        return ownerUserId;
    }

    public void setOwnerUserId(Long ownerUserId) {
        this.ownerUserId = ownerUserId;
    }

    public String getEmbeddingJson() {
        return embeddingJson;
    }

    public void setEmbeddingJson(String embeddingJson) {
        this.embeddingJson = embeddingJson;
    }

    public float[] getEmbeddingVector() {
        return embeddingVector;
    }

    public void setEmbeddingVector(float[] embeddingVector) {
        this.embeddingVector = embeddingVector;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
