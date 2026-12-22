package com.bootfather.core.infra.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S3 兼容存储端点风格识别单元测试（覆盖腾讯云 COS / 阿里云 OSS / 本地 MinIO 与显式开关）。
 */
class S3CompatibleStorageProviderTest {

    @Test
    @DisplayName("Auto-enables virtual-hosted-style for Tencent COS, Aliyun OSS and AWS S3, keeps path-style for MinIO")
    void autoDetectsVirtualStyleForMajorCloudEndpoints() {
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle(
                "https://cos.ap-shanghai.myqcloud.com", null)).isTrue();
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle(
                "https://oss-cn-hangzhou.aliyuncs.com", null)).isTrue();
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle(
                "https://s3.us-east-1.amazonaws.com", null)).isTrue();
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle(
                "http://127.0.0.1:9000", null)).isFalse();
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle(
                "http://minio.internal:9000", null)).isFalse();
    }

    @Test
    @DisplayName("Explicit s3PathStyleAccess overrides auto-detection")
    void explicitOverrideTakesPrecedence() {
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle(
                "https://cos.ap-shanghai.myqcloud.com", Boolean.TRUE)).isFalse();
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle(
                "http://minio.internal:9000", Boolean.FALSE)).isTrue();
    }

    @Test
    @DisplayName("Auto-resolves region from Tencent COS, Aliyun OSS, AWS S3, Huawei OBS and Volcengine TOS endpoints")
    void resolvesRegionFromMajorCloudEndpoints() {
        assertThat(S3CompatibleStorageProvider.resolveRegion("https://cos.ap-shanghai.myqcloud.com", null))
                .isEqualTo("ap-shanghai");
        assertThat(S3CompatibleStorageProvider.resolveRegion("https://oss-cn-hangzhou.aliyuncs.com", ""))
                .isEqualTo("cn-hangzhou");
        assertThat(S3CompatibleStorageProvider.resolveRegion("https://oss-cn-beijing-internal.aliyuncs.com", null))
                .isEqualTo("cn-beijing");
        assertThat(S3CompatibleStorageProvider.resolveRegion("https://s3.us-east-1.amazonaws.com", null))
                .isEqualTo("us-east-1");
        assertThat(S3CompatibleStorageProvider.resolveRegion("https://obs.cn-north-4.myhuaweicloud.com", null))
                .isEqualTo("cn-north-4");
        assertThat(S3CompatibleStorageProvider.resolveRegion("https://tos-s3-cn-beijing.volces.com", null))
                .isEqualTo("cn-beijing");
        assertThat(S3CompatibleStorageProvider.resolveRegion("http://127.0.0.1:9000", null)).isNull();
        assertThat(S3CompatibleStorageProvider.resolveRegion("http://127.0.0.1:9000", "custom-region"))
                .isEqualTo("custom-region");
    }

    @Test
    @DisplayName("Bare cloud endpoints without scheme auto-normalize to https and resolve region + virtual style")
    void bareEndpointWithoutSchemeAutoNormalizes() {
        assertThat(S3CompatibleStorageProvider.normalizeEndpoint("oss-cn-beijing.aliyuncs.com"))
                .isEqualTo("https://oss-cn-beijing.aliyuncs.com");
        assertThat(S3CompatibleStorageProvider.resolveRegion("oss-cn-beijing.aliyuncs.com", null))
                .isEqualTo("cn-beijing");
        assertThat(S3CompatibleStorageProvider.shouldUseVirtualStyle("oss-cn-beijing.aliyuncs.com", null))
                .isTrue();
    }
}
