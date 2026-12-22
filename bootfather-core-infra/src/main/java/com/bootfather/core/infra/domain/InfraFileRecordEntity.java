package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 对象存储文件元数据记录实体（按租户隔离，对应表 {@code bf_infra_file_record}）。
 */
@TableName("bf_infra_file_record")
public class InfraFileRecordEntity extends AuditableEntity {

    /** 上传时的原始文件名（已剥离路径分隔符）。 */
    private String originalName;

    /** 存储桶或本地目录下的逻辑对象键。 */
    private String objectKey;

    /** 实际落盘的对象存储提供者编码（local / s3）。 */
    private String storageProvider;

    /** MIME 内容类型。 */
    private String contentType;

    /** 文件字节大小。 */
    private Long fileSize;

    /** 文件内容 SHA-256 摘要（十六进制小写）。 */
    private String sha256;

    public String getOriginalName() {
        return originalName;
    }

    public void setOriginalName(String originalName) {
        this.originalName = originalName;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public void setObjectKey(String objectKey) {
        this.objectKey = objectKey;
    }

    public String getStorageProvider() {
        return storageProvider;
    }

    public void setStorageProvider(String storageProvider) {
        this.storageProvider = storageProvider;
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

    public String getSha256() {
        return sha256;
    }

    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }
}
