package com.bootfather.core.codegen.form.model;

/**
 * 自然语言一键生成动态表单 DSL 请求契约。
 *
 * @param requirement  自然语言业务需求描述（支持中英文）
 * @param formCode     可选覆盖表单编码
 * @param formName     可选覆盖表单名称
 * @param providerCode 可选指定 AI 网关模型提供方编码
 * @param modelName    可选指定覆盖模型名
 */
public record AiFormGenerateRequest(
        String requirement,
        String formCode,
        String formName,
        String providerCode,
        String modelName
) {

    public AiFormGenerateRequest(String requirement) {
        this(requirement, null, null, null, null);
    }
}
