package com.bootfather.core.codegen.form.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 动态表单 JSON Schema 定义实体（映射 {@code bf_lc_form_schema}）。
 */
@TableName("bf_lc_form_schema")
public class LowCodeFormSchemaEntity extends AuditableEntity {

    /** 表单租户内唯一编码。 */
    private String formCode;

    /** 表单中文或英文展示名称。 */
    private String formName;

    /** 表单业务用途说明。 */
    private String description;

    /** 序列化后的 {@code FormSchemaDsl} JSON 文本。 */
    private String schemaJson;

    /** 表单发布状态（ACTIVE / DRAFT / DISABLED）。 */
    private String status;

    /** 累计有效提交记录数。 */
    private Integer submissionCount;

    /** 可选绑定的审批流程编码（非空时表单提交自动通过 {@code FormWorkflowTriggerSeam} 发起审批单）。 */
    private String workflowProcessCode;

    public String getFormCode() {
        return formCode;
    }

    public void setFormCode(String formCode) {
        this.formCode = formCode;
    }

    public String getFormName() {
        return formName;
    }

    public void setFormName(String formName) {
        this.formName = formName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getSchemaJson() {
        return schemaJson;
    }

    public void setSchemaJson(String schemaJson) {
        this.schemaJson = schemaJson;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getSubmissionCount() {
        return submissionCount;
    }

    public void setSubmissionCount(Integer submissionCount) {
        this.submissionCount = submissionCount;
    }

    public String getWorkflowProcessCode() {
        return workflowProcessCode;
    }

    public void setWorkflowProcessCode(String workflowProcessCode) {
        this.workflowProcessCode = workflowProcessCode;
    }
}
