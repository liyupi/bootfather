package com.bootfather.core.infra.job;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.config.TelemetryProperties;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.LocalFallbackLockService;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.framework.persistence.DatabaseVendor;
import com.bootfather.core.infra.domain.InfraJobEntity;
import com.bootfather.core.infra.domain.InfraJobExecutionEntity;
import com.bootfather.core.infra.mapper.InfraJobExecutionMapper;
import com.bootfather.core.infra.mapper.InfraJobMapper;
import com.bootfather.core.infra.service.InfraJobService;
import com.bootfather.core.infra.service.InfraMonitorService;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 动态 Cron 调度引擎与系统运维监控服务单元测试。
 */
class InfraCronJobSchedulerTest {

    @Test
    @DisplayName("Dynamic Cron scheduler automatically triggers ACTIVE job on schedule and persists [CRON] execution")
    void dynamicCronSchedulerFiresActiveJobAutomatically() throws Exception {
        InfraJobMapper jobMapper = mock(InfraJobMapper.class);
        InfraJobExecutionMapper execMapper = mock(InfraJobExecutionMapper.class);
        CountDownLatch executedLatch = new CountDownLatch(1);
        List<InfraJobExecutionEntity> persisted = new CopyOnWriteArrayList<>();

        when(execMapper.insert(any(InfraJobExecutionEntity.class))).thenAnswer(inv -> {
            InfraJobExecutionEntity row = inv.getArgument(0);
            persisted.add(row);
            executedLatch.countDown();
            return 1;
        });

        JobHandlerSeam pingHandler = new JobHandlerSeam() {
            @Override
            public String handlerCode() {
                return "test.cron.ping";
            }

            @Override
            public String execute(String paramsJson) {
                return "cron-pong:" + paramsJson;
            }
        };

        InfraJobService jobService = new InfraJobService(
                jobMapper, execMapper, new LocalFallbackLockService(), List.of(pingHandler), null);

        InfraJobEntity activeJob = new InfraJobEntity();
        activeJob.setId(901L);
        activeJob.setTenantId(0L);
        activeJob.setJobCode("test.every.second");
        activeJob.setJobName("每秒测试任务");
        activeJob.setHandlerCode("test.cron.ping");
        activeJob.setCronExpression("*/1 * * * * *");
        activeJob.setJobParams("{\"ok\":true}");
        activeJob.setStatus("ACTIVE");

        InfraCronJobScheduler scheduler = new InfraCronJobScheduler(jobMapper, jobService, true);
        try {
            scheduler.onJobChanged(new InfraJobChangedEvent(901L, false, activeJob));
            assertThat(scheduler.activeScheduledCount()).isEqualTo(1);

            boolean fired = executedLatch.await(3500, TimeUnit.MILLISECONDS);
            assertThat(fired).isTrue();
            assertThat(persisted).isNotEmpty();
            assertThat(persisted.get(0).getStatus()).isEqualTo("SUCCESS");
            assertThat(persisted.get(0).getOutputMessage()).contains("[CRON]").contains("cron-pong");

            scheduler.onJobChanged(new InfraJobChangedEvent(901L, true, null));
            assertThat(scheduler.activeScheduledCount()).isEqualTo(0);
        } finally {
            scheduler.shutdown();
        }
    }

    @Test
    @DisplayName("InfraJobService validates Cron expressions and exposes registered handler codes and nextFireTime")
    void cronValidationAndNextFireTimeWork() {
        InfraJobMapper jobMapper = mock(InfraJobMapper.class);
        InfraJobExecutionMapper execMapper = mock(InfraJobExecutionMapper.class);
        when(jobMapper.selectCount(any())).thenReturn(0L);

        JobHandlerSeam handler = new JobHandlerSeam() {
            @Override
            public String handlerCode() {
                return "system.health.digest";
            }

            @Override
            public String execute(String paramsJson) {
                return "ok";
            }
        };
        InfraJobService service = new InfraJobService(
                jobMapper, execMapper, new LocalFallbackLockService(), List.of(handler), null);

        assertThat(service.listRegisteredHandlers()).containsExactly("system.health.digest");
        assertThat(InfraJobService.computeNextFireTime("0 0/30 * * * ?", "ACTIVE")).isNotNull();
        assertThat(InfraJobService.computeNextFireTime("0 0/30 * * * ?", "PAUSED")).isNull();

        assertThatThrownBy(() -> service.createJob(new InfraJobService.SaveJobCommand(
                "bad.cron", "非法任务", "system.health.digest", "invalid-cron", "", "ACTIVE")))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("InfraMonitorService collects live JVM/OS metrics and L1 cache hit stats")
    void monitorServiceReportsLiveMetricsAndCacheStats() {
        MultiLevelCacheService cacheService = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-test", 100, Duration.ofMinutes(5));
        cacheService.put("k1", "hello", Duration.ofMinutes(1));
        assertThat(cacheService.get("k1", String.class)).contains("hello");

        DatabaseDialectDetector detector = mock(DatabaseDialectDetector.class);
        when(detector.getActiveVendor()).thenReturn(DatabaseVendor.MYSQL);

        TelemetryProperties telemetry = new TelemetryProperties();
        @SuppressWarnings("unchecked")
        ObjectProvider<InfraCronJobScheduler> emptyProvider = mock(ObjectProvider.class);

        InfraMonitorService monitor = new InfraMonitorService(cacheService, detector, telemetry, emptyProvider);
        InfraMonitorService.ServerMetricsView server = monitor.getServerMetrics();
        assertThat(server.availableProcessors()).isGreaterThan(0);
        assertThat(server.heapMaxMb()).isGreaterThan(0);
        assertThat(server.virtualThreadsReady()).isTrue();
        assertThat(server.zeroTelemetryActive()).isTrue();
        assertThat(server.databaseVendor()).isEqualTo("MYSQL");

        MultiLevelCacheService.CacheRuntimeStats stats = monitor.getCacheMetrics();
        assertThat(stats.l1HitCount()).isGreaterThanOrEqualTo(1L);
        assertThat(stats.l2DistributedEnabled()).isFalse();

        monitor.clearLocalL1Cache();
        assertThat(cacheService.get("k1", String.class)).isEmpty();
    }
}
