package com.bootfather.core.infra.job;

import org.springframework.stereotype.Component;

/**
 * 内置平台运行时健康巡检摘要任务处理器（{@code system.health.digest}）。
 */
@Component
public class SystemHealthDigestJobHandler implements JobHandlerSeam {

    public static final String HANDLER_CODE = "system.health.digest";

    @Override
    public String handlerCode() {
        return HANDLER_CODE;
    }

    @Override
    public String execute(String params) {
        Runtime runtime = Runtime.getRuntime();
        long usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L);
        long maxMb = runtime.maxMemory() / (1024L * 1024L);
        int cpus = runtime.availableProcessors();
        String note = (params == null || params.isBlank()) ? "default" : params.trim();
        return "HealthDigest OK | jvmUsedMb=" + usedMb
                + " | jvmMaxMb=" + maxMb
                + " | cpus=" + cpus
                + " | params=" + note;
    }
}
