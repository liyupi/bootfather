package com.bootfather.core.ai.rag.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 权限感知 RAG 知识库实体（对应表 {@code bf_rag_knowledge_base}）。
 *
 * <p>承载知识库级默认可见性策略（PUBLIC / DEPARTMENT / ROLE_RESTRICTED / PRIVATE）、
 * 切片超参与向量维度元信息，并在入库文档时作为默认权限继承模板。</p>
 */
@TableName("bf_rag_knowledge_base")
public class RagKnowledgeBaseEntity extends AuditableEntity {

    /** 知识库唯一编码（同租户内唯一，如 eng-tech-kb）。 */
    private String kbCode;

    /** 知识库展示名称。 */
    private String kbName;

    /** 知识库用途说明。 */
    private String description;

    /** 归属部门 ID（DEPARTMENT 级别隔离核心字段）。 */
    private Long departmentId;

    /** 可见性级别（PUBLIC / DEPARTMENT / ROLE_RESTRICTED / PRIVATE）。 */
    private String visibilityScope;

    /** 允许访问的角色编码列表（逗号分隔，仅 ROLE_RESTRICTED 生效）。 */
    private String allowedRoles;

    /** 知识库所有者用户 ID（PRIVATE 级别隔离核心字段）。 */
    private Long ownerUserId;

    /** 向量化提供方编码。 */
    private String embeddingProvider;

    /** 向量维度（默认 256，与 PostgreSQL vector(256) 对齐）。 */
    private Integer embeddingDimensions;

    /** 语义切片单段最大字符数。 */
    private Integer chunkSize;

    /** 相邻切片重叠字符数。 */
    private Integer chunkOverlap;

    /** 已入库有效文档数。 */
    private Integer documentCount;

    /** 已入库有效向量切片总数。 */
    private Integer chunkCount;

    /** 知识库状态（ACTIVE / DISABLED）。 */
    private String status;

    public String getKbCode() {
        return kbCode;
    }

    public void setKbCode(String kbCode) {
        this.kbCode = kbCode;
    }

    public String getKbName() {
        return kbName;
    }

    public void setKbName(String kbName) {
        this.kbName = kbName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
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

    public String getEmbeddingProvider() {
        return embeddingProvider;
    }

    public void setEmbeddingProvider(String embeddingProvider) {
        this.embeddingProvider = embeddingProvider;
    }

    public Integer getEmbeddingDimensions() {
        return embeddingDimensions;
    }

    public void setEmbeddingDimensions(Integer embeddingDimensions) {
        this.embeddingDimensions = embeddingDimensions;
    }

    public Integer getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(Integer chunkSize) {
        this.chunkSize = chunkSize;
    }

    public Integer getChunkOverlap() {
        return chunkOverlap;
    }

    public void setChunkOverlap(Integer chunkOverlap) {
        this.chunkOverlap = chunkOverlap;
    }

    public Integer getDocumentCount() {
        return documentCount;
    }

    public void setDocumentCount(Integer documentCount) {
        this.documentCount = documentCount;
    }

    public Integer getChunkCount() {
        return chunkCount;
    }

    public void setChunkCount(Integer chunkCount) {
        this.chunkCount = chunkCount;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
