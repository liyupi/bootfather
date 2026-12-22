package com.bootfather.core.infra.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 对象存储能力缝隙配置项（{@code bootfather.storage.*}）。
 *
 * <p>支持本地磁盘（{@code local}，开发与单机零依赖开箱即用）与 S3 兼容协议（{@code s3}，对接 MinIO / 阿里云 OSS / 腾讯云 COS）。</p>
 */
@ConfigurationProperties(prefix = "bootfather.storage")
public class ObjectStorageProperties {

    /** 激活的对象存储实现标识（{@code local} 或 {@code s3}）。 */
    private String provider = "local";

    /** 本地磁盘存储根目录（仅 {@code provider=local} 生效）。 */
    private String localDir = "./data/uploads";

    /** S3 兼容服务端点地址（例如 {@code http://127.0.0.1:9000}）。 */
    private String s3Endpoint = "";

    /** S3 访问密钥 AccessKey。 */
    private String s3AccessKey = "";

    /** S3 访问私钥 SecretKey。 */
    private String s3SecretKey = "";

    /** S3 默认存储桶名称。 */
    private String s3Bucket = "bootfather";

    /**
     * S3 区域标识（如 {@code ap-shanghai} / {@code cn-hangzhou} / {@code us-east-1}）。
     * 留空时将从主流云厂商端点（腾讯云 COS / 阿里云 OSS / AWS S3 / 华为云 OBS / 火山云 TOS）自动推导，
     * 避免 MinIO 客户端发起路径风格的 {@code ?location} 探测请求被公有云拒绝。
     */
    private String s3Region = "";

    /**
     * S3 是否强制使用路径风格（Path-Style）寻址。
     * 留空（{@code null}）时自动识别：腾讯云 COS / 阿里云 OSS / AWS S3 / 华为云 OBS / 火山云 TOS
     * 自动开启虚拟主机风格（Virtual-Hosted-Style），本地或自建 MinIO 保持路径风格。
     */
    private Boolean s3PathStyleAccess;

    /**
     * 额外显式放行的上传文件扩展名列表（小写含点，如 {@code .svg}）。
     * 默认空列表时仅允许内置安全业务白名单，严格阻断 {@code .jsp/.php/.sh/.exe/.bat/.html/.svg} 等高危 XSS/RCE 扩展名。
     */
    private List<String> extraAllowedExtensions = new ArrayList<>();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getLocalDir() {
        return localDir;
    }

    public void setLocalDir(String localDir) {
        this.localDir = localDir;
    }

    public String getS3Endpoint() {
        return s3Endpoint;
    }

    public void setS3Endpoint(String s3Endpoint) {
        this.s3Endpoint = s3Endpoint;
    }

    public String getS3AccessKey() {
        return s3AccessKey;
    }

    public void setS3AccessKey(String s3AccessKey) {
        this.s3AccessKey = s3AccessKey;
    }

    public String getS3SecretKey() {
        return s3SecretKey;
    }

    public void setS3SecretKey(String s3SecretKey) {
        this.s3SecretKey = s3SecretKey;
    }

    public String getS3Bucket() {
        return s3Bucket;
    }

    public void setS3Bucket(String s3Bucket) {
        this.s3Bucket = s3Bucket;
    }

    public String getS3Region() {
        return s3Region;
    }

    public void setS3Region(String s3Region) {
        this.s3Region = s3Region;
    }

    public Boolean getS3PathStyleAccess() {
        return s3PathStyleAccess;
    }

    public void setS3PathStyleAccess(Boolean s3PathStyleAccess) {
        this.s3PathStyleAccess = s3PathStyleAccess;
    }

    public List<String> getExtraAllowedExtensions() {
        return extraAllowedExtensions;
    }

    public void setExtraAllowedExtensions(List<String> extraAllowedExtensions) {
        this.extraAllowedExtensions = extraAllowedExtensions != null ? extraAllowedExtensions : new ArrayList<>();
    }
}
