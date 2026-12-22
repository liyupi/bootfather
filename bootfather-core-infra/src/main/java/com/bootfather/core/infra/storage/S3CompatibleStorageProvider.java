package com.bootfather.core.infra.storage;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.infra.config.ObjectStorageProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import okhttp3.Dns;
import okhttp3.OkHttpClient;

/**
 * S3 兼容对象存储实现（基于 MinIO Java 客户端，无缝对接 MinIO / 阿里云 OSS / 腾讯云 COS）。
 *
 * <p>仅在显式配置 {@code bootfather.storage.provider=s3} 时激活，绝不产生未授权外联。</p>
 */
public class S3CompatibleStorageProvider implements ObjectStorageProvider, AutoCloseable {

    private static final long MULTIPART_CHUNK_SIZE = 10L * 1024L * 1024L;

    /** 要求使用 Virtual-Hosted-Style 域名的主流公有云对象存储主机后缀。 */
    private static final List<String> VIRTUAL_STYLE_HOST_SUFFIXES = List.of(
            ".myqcloud.com",
            ".aliyuncs.com",
            ".amazonaws.com",
            ".myhuaweicloud.com",
            ".volces.com"
    );

    private final MinioClient minioClient;
    private final OkHttpClient httpClient;
    private final String bucket;

    /**
     * 使用严格默认 SSRF 防护策略构造 S3 兼容对象存储提供者。
     *
     * @param properties S3 存储配置
     */
    public S3CompatibleStorageProvider(ObjectStorageProperties properties) {
        this(properties, OutboundUrlGuard.strictDefault());
    }

    /**
     * 使用指定 {@link OutboundUrlGuard} 构造 S3 兼容对象存储提供者，在建连前校验端点防 SSRF。
     *
     * @param properties       S3 存储配置
     * @param outboundUrlGuard 出站 URL 安全守卫
     */
    public S3CompatibleStorageProvider(ObjectStorageProperties properties, OutboundUrlGuard outboundUrlGuard) {
        if (properties.getS3Endpoint() == null || properties.getS3Endpoint().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "启用 S3 存储时必须配置 bootfather.storage.s3-endpoint");
        }
        String endpoint = normalizeEndpoint(properties.getS3Endpoint());
        OutboundUrlGuard guard = outboundUrlGuard != null ? outboundUrlGuard : OutboundUrlGuard.strictDefault();
        guard.validateAndParse(endpoint, "S3 对象存储 Endpoint");

        this.bucket = properties.getS3Bucket();
        // 显式关闭 OkHttp 自动重定向并注入受控 DNS，同时封堵 302 跳转 SSRF 与 DNS Rebinding TOCTOU 绕过
        this.httpClient = buildNoRedirectHttpClient(
                guard, "S3 对象存储 Endpoint",
                Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofSeconds(60), null);
        MinioClient.Builder builder = MinioClient.builder()
                .endpoint(endpoint)
                .credentials(properties.getS3AccessKey(), properties.getS3SecretKey())
                .httpClient(this.httpClient);
        String resolvedRegion = resolveRegion(endpoint, properties.getS3Region());
        if (resolvedRegion != null && !resolvedRegion.isBlank()) {
            builder.region(resolvedRegion);
        }
        this.minioClient = builder.build();
        if (shouldUseVirtualStyle(endpoint, properties.getS3PathStyleAccess())) {
            this.minioClient.enableVirtualStyleEndpoint();
        } else {
            this.minioClient.disableVirtualStyleEndpoint();
        }
    }

    /**
     * 归一化对象存储端点地址：若仅填写裸域名（如阿里云 OSS 控制台复制的 {@code oss-cn-beijing.aliyuncs.com}），
     * 自动补全 {@code https://} 协议头，避免 {@link URI#getHost()} 返回 {@code null} 导致区域推导与虚拟主机模式失效。
     *
     * @param rawEndpoint 原始端点字符串
     * @return 带协议头的规范化端点
     */
    public static String normalizeEndpoint(String rawEndpoint) {
        String trimmed = rawEndpoint.trim();
        if (!trimmed.contains("://")) {
            return "https://" + trimmed;
        }
        return trimmed;
    }

    /**
     * 从显式配置或公有云标准端点自动推导 S3 Region。
     *
     * <p>为何必须显式传入 Region：MinIO SDK 在未指定 Region 时会强制以 Path-Style 发送
     * {@code GET /<bucket>?location} 探测区域，导致腾讯云 COS / 阿里云 OSS 直接报错拒绝。</p>
     */
    static String resolveRegion(String endpoint, String configuredRegion) {
        if (configuredRegion != null && !configuredRegion.isBlank()) {
            return configuredRegion.trim();
        }
        if (endpoint == null || endpoint.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(normalizeEndpoint(endpoint)).getHost();
            if (host == null || host.isBlank()) {
                return null;
            }
            String lowerHost = host.toLowerCase(Locale.ROOT);
            // 腾讯云 COS: cos.ap-shanghai.myqcloud.com
            if (lowerHost.startsWith("cos.") && lowerHost.endsWith(".myqcloud.com")) {
                return lowerHost.substring("cos.".length(), lowerHost.length() - ".myqcloud.com".length());
            }
            // 阿里云 OSS: oss-cn-hangzhou.aliyuncs.com 或 oss-cn-hangzhou-internal.aliyuncs.com
            if (lowerHost.startsWith("oss-") && lowerHost.endsWith(".aliyuncs.com")) {
                String regionPart = lowerHost.substring("oss-".length(), lowerHost.length() - ".aliyuncs.com".length());
                return regionPart.endsWith("-internal")
                        ? regionPart.substring(0, regionPart.length() - "-internal".length())
                        : regionPart;
            }
            // AWS S3: s3.us-east-1.amazonaws.com
            if (lowerHost.startsWith("s3.") && lowerHost.endsWith(".amazonaws.com")) {
                return lowerHost.substring("s3.".length(), lowerHost.length() - ".amazonaws.com".length());
            }
            // 华为云 OBS: obs.cn-north-4.myhuaweicloud.com
            if (lowerHost.startsWith("obs.") && lowerHost.endsWith(".myhuaweicloud.com")) {
                return lowerHost.substring("obs.".length(), lowerHost.length() - ".myhuaweicloud.com".length());
            }
            // 火山云 TOS S3 兼容端点: tos-s3-cn-beijing.volces.com
            if (lowerHost.startsWith("tos-s3-") && lowerHost.endsWith(".volces.com")) {
                return lowerHost.substring("tos-s3-".length(), lowerHost.length() - ".volces.com".length());
            }
            return null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * 判断是否应启用 Virtual-Hosted-Style（例如 {@code https://bucket.cos.ap-shanghai.myqcloud.com}）。
     *
     * <p>为何需要自动识别：MinIO 客户端默认使用路径风格，而阿里云 OSS 与腾讯云 COS 服务端强制拒绝路径风格上传请求。</p>
     */
    static boolean shouldUseVirtualStyle(String endpoint, Boolean pathStyleAccess) {
        if (pathStyleAccess != null) {
            return !pathStyleAccess;
        }
        if (endpoint == null || endpoint.isBlank()) {
            return false;
        }
        try {
            String host = URI.create(normalizeEndpoint(endpoint)).getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            String lowerHost = host.toLowerCase(Locale.ROOT);
            for (String suffix : VIRTUAL_STYLE_HOST_SUFFIXES) {
                if (lowerHost.endsWith(suffix)) {
                    return true;
                }
            }
            return false;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    @Override
    public String providerCode() {
        return "s3";
    }

    @Override
    public void putObject(String objectKey, InputStream inputStream, String contentType, long size) {
        validateObjectKey(objectKey);
        try {
            ensureBucketExists();
            String resolvedType = (contentType == null || contentType.isBlank())
                    ? "application/octet-stream" : contentType;
            minioClient.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey)
                    .stream(inputStream, size, MULTIPART_CHUNK_SIZE)
                    .contentType(resolvedType)
                    .build());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "S3 对象上传失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public InputStream getObject(String objectKey) {
        validateObjectKey(objectKey);
        try {
            return minioClient.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey)
                    .build());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "读取 S3 对象失败: " + objectKey, ex);
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        validateObjectKey(objectKey);
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey)
                    .build());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "删除 S3 对象失败: " + ex.getMessage(), ex);
        }
    }

    private void ensureBucketExists() throws Exception {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            }
        } catch (ErrorResponseException ex) {
            // 最小权限 RAM/CAM 密钥可能仅授予对象级读写权限而无 HeadBucket/CreateBucket 权限，
            // 遇 403 AccessDenied 时直接放行至 putObject 执行精确鉴权。
            int statusCode = ex.response() != null ? ex.response().code() : 0;
            if (statusCode != 403) {
                throw ex;
            }
        }
    }

    @Override
    public void close() {
        httpClient.dispatcher().executorService().shutdown();
        httpClient.connectionPool().evictAll();
    }

    private void validateObjectKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()
                || objectKey.startsWith("/")
                || objectKey.contains("..")
                || objectKey.contains("\\")
                || objectKey.indexOf('\0') >= 0) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "非法 S3 对象键: " + objectKey);
        }
    }

    /**
     * 对指定 S3 兼容存储配置执行短超时（5 秒）轻量级 Bucket 可达性探测（默认启用严格 SSRF 守卫）。
     *
     * <p>为何使用独立短超时 {@link OkHttpClient}：避免运维控制台在误填不可达内网地址时阻塞请求线程过久。</p>
     *
     * @param properties S3 连接属性
     * @return 探测结果（是否可达 + 诊断摘要）
     */
    public static BucketProbeOutcome probeBucketConnectivity(ObjectStorageProperties properties) {
        return probeBucketConnectivity(properties, OutboundUrlGuard.strictDefault());
    }

    /**
     * 在 {@link OutboundUrlGuard} 校验保护下对指定 S3 兼容存储配置执行短超时轻量级 Bucket 可达性探测。
     *
     * @param properties       S3 连接属性
     * @param outboundUrlGuard 出站 URL 安全守卫
     * @return 探测结果（是否可达 + 诊断摘要）
     */
    public static BucketProbeOutcome probeBucketConnectivity(ObjectStorageProperties properties,
                                                             OutboundUrlGuard outboundUrlGuard) {
        if (properties.getS3Endpoint() == null || properties.getS3Endpoint().isBlank()) {
            return new BucketProbeOutcome(false, "未配置 Endpoint 端点地址");
        }
        if (properties.getS3Bucket() == null || properties.getS3Bucket().isBlank()) {
            return new BucketProbeOutcome(false, "未配置 Bucket 存储桶名称");
        }
        String endpoint = normalizeEndpoint(properties.getS3Endpoint());
        OutboundUrlGuard guard = outboundUrlGuard != null ? outboundUrlGuard : OutboundUrlGuard.strictDefault();
        guard.validateAndParse(endpoint, "对象存储连通性探测 Endpoint");

        OkHttpClient probeHttpClient = buildNoRedirectHttpClient(
                guard, "对象存储连通性探测 Endpoint",
                Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(8));
        try {
            MinioClient.Builder builder = MinioClient.builder()
                    .endpoint(endpoint)
                    .credentials(properties.getS3AccessKey(), properties.getS3SecretKey())
                    .httpClient(probeHttpClient);
            String resolvedRegion = resolveRegion(endpoint, properties.getS3Region());
            if (resolvedRegion != null && !resolvedRegion.isBlank()) {
                builder.region(resolvedRegion);
            }
            MinioClient probeClient = builder.build();
            if (shouldUseVirtualStyle(endpoint, properties.getS3PathStyleAccess())) {
                probeClient.enableVirtualStyleEndpoint();
            } else {
                probeClient.disableVirtualStyleEndpoint();
            }
            boolean exists = probeClient.bucketExists(
                    BucketExistsArgs.builder().bucket(properties.getS3Bucket().trim()).build());
            if (exists) {
                return new BucketProbeOutcome(true, "存储桶连通正常: " + properties.getS3Bucket().trim());
            }
            return new BucketProbeOutcome(false, "端点可连通但目标存储桶不存在: " + properties.getS3Bucket().trim());
        } catch (BootFatherException ex) {
            throw ex;
        } catch (ErrorResponseException ex) {
            int code = ex.response() != null ? ex.response().code() : 0;
            String errCode = ex.errorResponse() != null ? ex.errorResponse().code() : ex.getMessage();
            return new BucketProbeOutcome(false, "存储服务端拒绝访问 (HTTP " + code + "): " + errCode);
        } catch (Exception ex) {
            return new BucketProbeOutcome(false, "存储端点连通性探测失败: " + ex.getMessage());
        } finally {
            probeHttpClient.dispatcher().executorService().shutdown();
            probeHttpClient.connectionPool().evictAll();
        }
    }

    private static OkHttpClient buildNoRedirectHttpClient(OutboundUrlGuard guard,
                                                          String purpose,
                                                          Duration connectTimeout,
                                                          Duration readTimeout,
                                                          Duration writeTimeout,
                                                          Duration callTimeout) {
        Dns safeDns = hostname -> guard.resolveSafeAddresses(hostname, purpose);
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .dns(safeDns)
                .connectTimeout(connectTimeout)
                .readTimeout(readTimeout)
                .writeTimeout(writeTimeout)
                .followRedirects(false)
                .followSslRedirects(false);
        if (callTimeout != null) {
            builder.callTimeout(callTimeout);
        }
        return builder.build();
    }

    /**
     * S3 Bucket 轻量连通性探测结果。
     */
    public record BucketProbeOutcome(boolean reachable, String message) {
    }
}
