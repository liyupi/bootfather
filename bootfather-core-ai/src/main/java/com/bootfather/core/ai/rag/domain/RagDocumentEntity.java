package com.bootfather.core.ai.rag.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 权限感知 RAG 知识库文档实体（对应表 {@code bf_rag_document}）。
 *
 * <p>支持继承所属知识库的可见性策略，或在单文档入库时按需覆盖部门/角色/私有访问边界。</p>
 */
@TableName("bf_rag_document")
public class RagDocumentEntity extends AuditableEntity {

    /** 所属知识库 ID。 */
    private Long kbId;

    /** 文档标题。 */
    private String title;

    /** 文档来源类型（TEXT / MARKDOWN / PDF / CSV / JSON）。 */
    private String sourceType;

    /** 原始上传文件名。 */
    private String originalFilename;

    /** 文档 MIME 类型。 */
    private String contentType;

    /** 原始字节大小。 */
    private Long fileSize;

    /** 清洗后文本 SHA-256 摘要（便于去重校验与溯源审计）。 */
    private String contentSha256;

    /** 文档级归属部门 ID。 */
    private Long departmentId;

    /** 文档级可见性级别（PUBLIC / DEPARTMENT / ROLE_RESTRICTED / PRIVATE）。 */
    private String visibilityScope;

    /** 文档级允许角色编码列表（逗号分隔）。 */
    private String allowedRoles;

    /** 文档所有者用户 ID。 */
    private Long ownerUserId;

    /** 生成的向量切片数量。 */
    private Integer chunkCount;

    /** 提取后的总字符数。 */
    private Integer charCount;

    /** 索引状态（INDEXED / FAILED）。 */
    private String indexStatus;

    /** 索引失败说明。 */
    private String errorMessage;

    public Long getKbId() {
        return kbId;
    }

    public void setKbId(Long kbId) {
        this.kbId = kbId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public void setOriginalFilename(String originalFilename) {
        this.originalFilename = originalFilename;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public Long getFileSize() {
        return fileSize;
    }

    public void setFileSize(Long fileSize) {
        this.fileSize = fileSize;
    }

    public String getContentSha256() {
        return contentSha256;
    }

    public void setContentSha256(String contentSha256) {
        this.contentSha256 = contentSha256;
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

    public Integer getChunkCount() {
        return chunkCount;
    }

    public void setChunkCount(Integer chunkCount) {
        this.chunkCount = chunkCount;
    }

    public Integer getCharCount() {
        return charCount;
    }

    public void setCharCount(Integer charCount) {
        this.charCount = charCount;
    }

    public String getIndexStatus() {
        return indexStatus;
    }

    public void setIndexStatus(String indexStatus) {
        this.indexStatus = indexStatus;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
