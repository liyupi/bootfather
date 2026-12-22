package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 运行时动态对象存储配置实体（支持 Local / MinIO / 阿里云 OSS / 腾讯云 COS 热切换，对应表 {@code bf_infra_storage_config}）。
 */
@TableName("bf_infra_storage_config")
public class InfraStorageConfigEntity extends AuditableEntity {

    /** 存储配置编码（同租户内唯一，如 {@code local-default} / {@code cos-prod}）。 */
    private String configCode;

    /** 存储配置可读名称。 */
    private String configName;

    /** 存储提供方类型（LOCAL / S3 / MINIO / ALIYUN_OSS / TENCENT_COS）。 */
    private String providerType;

    /** S3 兼容服务端点地址。 */
    private String endpoint;

    /** 对象存储区域标识（如 {@code ap-shanghai} / {@code cn-hangzhou}）。 */
    private String region;

    /** 存储桶名称。 */
    private String bucketName;

    /** 访问密钥 AccessKey。 */
    private String accessKey;

    /** SM4-CBC 加密落库的 SecretKey 密文。 */
    private String secretKeyEnc;

    /** 本地磁盘根目录路径（仅 LOCAL 类型生效）。 */
    private String basePath;

    /** 对外访问自定义域名或 CDN 加速域名。 */
    private String publicDomain;

    /** 是否为当前租户默认激活存储（1=默认，0=非默认）。 */
    private Integer isDefault;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

    /** 业务备注。 */
    private String remark;

    public String getConfigCode() {
        return configCode;
    }

    public void setConfigCode(String configCode) {
        this.configCode = configCode;
    }

    public String getConfigName() {
        return configName;
    }

    public void setConfigName(String configName) {
        this.configName = configName;
    }

    public String getProviderType() {
        return providerType;
    }

    public void setProviderType(String providerType) {
        this.providerType = providerType;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getBucketName() {
        return bucketName;
    }

    public void setBucketName(String bucketName) {
        this.bucketName = bucketName;
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    public String getSecretKeyEnc() {
        return secretKeyEnc;
    }

    public void setSecretKeyEnc(String secretKeyEnc) {
        this.secretKeyEnc = secretKeyEnc;
    }

    public String getBasePath() {
        return basePath;
    }

    public void setBasePath(String basePath) {
        this.basePath = basePath;
    }

    public String getPublicDomain() {
        return publicDomain;
    }

    public void setPublicDomain(String publicDomain) {
        this.publicDomain = publicDomain;
    }

    public Integer getIsDefault() {
        return isDefault;
    }

    public void setIsDefault(Integer isDefault) {
        this.isDefault = isDefault;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
