package com.bootfather.core.codegen.form.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 动态表单提交数据记录实体（映射 {@code bf_lc_form_submission}）。
 */
@TableName("bf_lc_form_submission")
public class LowCodeFormSubmissionEntity extends AuditableEntity {

    /** 关联表单定义主键。 */
    private Long formId;

    /** 冗余表单编码，便于审计与检索。 */
    private String formCode;

    /** 校验通过后的业务载荷 JSON。 */
    private String dataJson;

    /** 提交人用户 ID。 */
    private Long submitterId;

    /** 提交人展示名称或账号。 */
    private String submitterName;

    /** 自动联动发起的审批流实例流水号（未绑定审批流或审批插件未启用时为空）。 */
    private String workflowInstanceNo;

    public Long getFormId() {
        return formId;
    }

    public void setFormId(Long formId) {
        this.formId = formId;
    }

    public String getFormCode() {
        return formCode;
    }

    public void setFormCode(String formCode) {
        this.formCode = formCode;
    }

    public String getDataJson() {
        return dataJson;
    }

    public void setDataJson(String dataJson) {
        this.dataJson = dataJson;
    }

    public Long getSubmitterId() {
        return submitterId;
    }

    public void setSubmitterId(Long submitterId) {
        this.submitterId = submitterId;
    }

    public String getSubmitterName() {
        return submitterName;
    }

    public void setSubmitterName(String submitterName) {
        this.submitterName = submitterName;
    }

    public String getWorkflowInstanceNo() {
        return workflowInstanceNo;
    }

    public void setWorkflowInstanceNo(String workflowInstanceNo) {
        this.workflowInstanceNo = workflowInstanceNo;
    }
}
