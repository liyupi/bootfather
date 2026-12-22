package com.bootfather.core.infra.storage;

import java.io.InputStream;

/**
 * 对象存储能力缝隙（Capability Seam）。
 *
 * <p>隔离底层本地磁盘、MinIO、阿里云 OSS 与腾讯云 COS 差异，使业务模块与商业模板仅依赖本纯净契约。</p>
 */
public interface ObjectStorageProvider {

    /**
     * 返回当前存储提供者编码（如 {@code local} / {@code s3}）。
     *
     * @return 提供者编码
     */
    String providerCode();

    /**
     * 写入对象字节流。
     *
     * @param objectKey   相对对象键（严禁包含 {@code ..} 路径穿越段）
     * @param inputStream 源字节流
     * @param contentType MIME 类型
     * @param size        字节总长度
     */
    void putObject(String objectKey, InputStream inputStream, String contentType, long size);

    /**
     * 读取指定对象的输入流（调用方负责关闭流）。
     *
     * @param objectKey 相对对象键
     * @return 对象内容输入流
     */
    InputStream getObject(String objectKey);

    /**
     * 删除指定对象（若目标不存在则幂等忽略）。
     *
     * @param objectKey 相对对象键
     */
    void deleteObject(String objectKey);
}
