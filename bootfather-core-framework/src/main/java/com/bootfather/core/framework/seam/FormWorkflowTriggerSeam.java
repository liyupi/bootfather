package com.bootfather.core.framework.seam;

import java.util.Optional;

/**
 * 动态表单联动审批流能力缝隙（解耦 {@code core-codegen} 与可选插件 {@code module-workflow}）。
 *
 * <p>保持插件 100% 可逆卸载：当 {@code module-workflow} 启用时自动发起审批单并返回流程单号；
 * 当审批插件关闭或移除时优雅返回空，不阻塞动态表单正常提交。</p>
 */
public interface FormWorkflowTriggerSeam {

    /**
     * 为绑定了审批流程编码的动态表单提交自动发起审批实例。
     *
     * @param applicantId   发起人主键
     * @param applicantName 发起人名称
     * @param processCode   审批流程编码
     * @param title         审批单标题
     * @param payloadJson   表单提交 JSON 载荷
     * @return 新建审批单流水号（若审批流未启用则返回空）
     */
    Optional<String> startFormApproval(Long applicantId,
                                       String applicantName,
                                       String processCode,
                                       String title,
                                       String payloadJson);
}
