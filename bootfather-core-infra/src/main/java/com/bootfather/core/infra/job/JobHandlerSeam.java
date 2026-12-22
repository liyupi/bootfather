package com.bootfather.core.infra.job;

/**
 * 定时任务处理器能力缝隙（Capability Seam）。
 *
 * <p>各业务模块或商业模板只需向 Spring 容器注册本接口实现即可自动被任务调度中心识别，
 * 并在集群分布式锁保护下安全触发执行。</p>
 */
public interface JobHandlerSeam {

    /**
     * 处理器全局唯一编码（对应 {@code bf_infra_job_definition.handler_code}）。
     *
     * @return 处理器编码
     */
    String handlerCode();

    /**
     * 执行单次任务逻辑并返回可读执行摘要（落库至 {@code bf_infra_job_execution}）。
     *
     * @param params 任务配置参数字符串
     * @return 执行结果摘要
     */
    String execute(String params);
}
