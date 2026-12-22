package com.bootfather.core.codegen.generator.model;

/**
 * FreeMarker 渲染生成的单个源码制品描述。
 *
 * @param path     相对工程根路径的完整文件路径（如 {@code src/main/java/.../AssetRequisitionEntity.java}）
 * @param fileName 文件名（如 {@code AssetRequisitionEntity.java}）
 * @param language 语法高亮语言标识（{@code java / sql / vue / typescript}）
 * @param content  完整源码内容
 */
public record GeneratedCodeFile(
        String path,
        String fileName,
        String language,
        String content
) {
}
