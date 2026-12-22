package com.bootfather.core.infra.storage;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.infra.config.ObjectStorageProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 本地磁盘对象存储实现（默认开箱提供者，内置严格路径穿越防护）。
 */
public class LocalDiskStorageProvider implements ObjectStorageProvider {

    private final Path rootDir;

    public LocalDiskStorageProvider(ObjectStorageProperties properties) {
        this.rootDir = Path.of(properties.getLocalDir()).toAbsolutePath().normalize();
    }

    @Override
    public String providerCode() {
        return "local";
    }

    @Override
    public void putObject(String objectKey, InputStream inputStream, String contentType, long size) {
        Path target = resolveSafePath(objectKey);
        try {
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "写入本地文件失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public InputStream getObject(String objectKey) {
        Path target = resolveSafePath(objectKey);
        if (!Files.exists(target) || Files.isDirectory(target)) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "存储对象不存在: " + objectKey);
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "读取本地文件失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        Path target = resolveSafePath(objectKey);
        try {
            Files.deleteIfExists(target);
        } catch (IOException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "删除本地文件失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 校验并规范化对象键，彻底阻断 {@code ..}、反斜杠、绝对路径或空字节引发的任意文件读写漏洞。
     */
    Path resolveSafePath(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "对象键不能为空");
        }
        String trimmed = objectKey.trim();
        if (trimmed.startsWith("/")
                || trimmed.startsWith("\\")
                || trimmed.contains("\\")
                || trimmed.contains("..")
                || trimmed.indexOf('\0') >= 0) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "检测到非法路径穿越对象键: " + objectKey);
        }
        Path resolved = rootDir.resolve(trimmed).normalize();
        if (!resolved.startsWith(rootDir) || resolved.equals(rootDir)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "目标对象路径超出授权存储根目录");
        }
        return resolved;
    }
}
