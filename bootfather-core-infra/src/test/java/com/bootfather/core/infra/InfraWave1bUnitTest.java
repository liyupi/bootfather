package com.bootfather.core.infra;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.config.TelemetryProperties;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.LocalFallbackLockService;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.framework.persistence.DatabaseVendor;
import com.bootfather.core.infra.config.ObjectStorageProperties;
import com.bootfather.core.infra.domain.InfraDictItemEntity;
import com.bootfather.core.infra.domain.InfraDictTypeEntity;
import com.bootfather.core.infra.domain.InfraFileRecordEntity;
import com.bootfather.core.infra.domain.InfraJobEntity;
import com.bootfather.core.infra.domain.InfraJobExecutionEntity;
import com.bootfather.core.infra.domain.InfraParamEntity;
import com.bootfather.core.infra.domain.InfraStorageConfigEntity;
import com.bootfather.core.infra.domain.InfraUserMessageEntity;
import com.bootfather.core.infra.job.InfraCronJobScheduler;
import com.bootfather.core.infra.job.JobHandlerSeam;
import com.bootfather.core.infra.mapper.InfraDictItemMapper;
import com.bootfather.core.infra.mapper.InfraDictTypeMapper;
import com.bootfather.core.infra.mapper.InfraFileRecordMapper;
import com.bootfather.core.infra.mapper.InfraJobExecutionMapper;
import com.bootfather.core.infra.mapper.InfraJobMapper;
import com.bootfather.core.infra.mapper.InfraParamMapper;
import com.bootfather.core.infra.mapper.InfraSensitiveWordMapper;
import com.bootfather.core.infra.mapper.InfraStorageConfigMapper;
import com.bootfather.core.infra.mapper.InfraUserMessageMapper;
import com.bootfather.core.infra.notify.NoticeSseHub;
import com.bootfather.core.infra.notify.NotificationMailProperties;
import com.bootfather.core.infra.notify.SmtpMailNotificationProvider;
import com.bootfather.core.infra.service.InfraDictService;
import com.bootfather.core.infra.service.InfraFileService;
import com.bootfather.core.infra.service.InfraJobService;
import com.bootfather.core.infra.service.InfraMonitorService;
import com.bootfather.core.infra.service.InfraParamService;
import com.bootfather.core.infra.service.InfraSensitiveWordService;
import com.bootfather.core.infra.service.InfraStorageConfigService;
import com.bootfather.core.infra.service.InfraUserMessageService;
import com.bootfather.core.infra.storage.LocalDiskStorageProvider;
import com.bootfather.core.infra.web.InfraFileController;
import com.bootfather.core.infra.web.InfraMonitorController;
import com.bootfather.core.tenant.context.TenantContext;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.redisnode.RedisMaster;
import org.redisson.api.redisnode.RedisNode;
import org.redisson.api.redisnode.RedisNodes;
import org.redisson.api.redisnode.RedisSingle;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BootFather Core v1.1.0 Wave 1B 基础设施加固综合单元测试（多租户 Cron、站内信与 SSE、安全流式文件、
 * 动态存储配置、多级缓存字典/参数、HikariCP/Redis 运维监控）。
 */
class InfraWave1bUnitTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Cron scheduler scans all tenants on startup and binds target tenantId on each tick")
    void cronSchedulerLoadsAllTenantsAndExecutesInJobTenantContext() throws Exception {
        InfraJobMapper jobMapper = mock(InfraJobMapper.class);
        InfraJobExecutionMapper execMapper = mock(InfraJobExecutionMapper.class);
        AtomicBoolean ignoredDuringBootstrap = new AtomicBoolean(false);
        AtomicLong capturedTickTenantId = new AtomicLong(-1L);
        CountDownLatch tickLatch = new CountDownLatch(1);

        InfraJobEntity tenantJob = new InfraJobEntity();
        tenantJob.setId(501L);
        tenantJob.setTenantId(1001L);
        tenantJob.setJobCode("tenant.sync");
        tenantJob.setJobName("租户1001巡检");
        tenantJob.setHandlerCode("tenant.probe");
        tenantJob.setCronExpression("*/1 * * * * *");
        tenantJob.setJobParams("{}");
        tenantJob.setStatus("ACTIVE");

        when(jobMapper.selectList(any())).thenAnswer(inv -> {
            ignoredDuringBootstrap.set(TenantContext.isIgnored());
            return List.of(tenantJob);
        });
        when(execMapper.insert(any(InfraJobExecutionEntity.class))).thenReturn(1);

        JobHandlerSeam probeHandler = new JobHandlerSeam() {
            @Override
            public String handlerCode() {
                return "tenant.probe";
            }

            @Override
            public String execute(String paramsJson) {
                capturedTickTenantId.set(TenantContext.getTenantId());
                tickLatch.countDown();
                return "tenant=" + TenantContext.getTenantId();
            }
        };

        InfraJobService jobService = new InfraJobService(
                jobMapper, execMapper, new LocalFallbackLockService(), List.of(probeHandler), null);
        InfraCronJobScheduler scheduler = new InfraCronJobScheduler(jobMapper, jobService, true);
        try {
            scheduler.refreshAllEnabledJobs();
            assertThat(ignoredDuringBootstrap.get()).isTrue();
            assertThat(scheduler.activeScheduledCount()).isEqualTo(1);
            assertThat(tickLatch.await(3500, TimeUnit.MILLISECONDS)).isTrue();
            assertThat(capturedTickTenantId.get()).isEqualTo(1001L);
        } finally {
            scheduler.shutdown();
        }
    }

    @Test
    @DisplayName("InfraJobService supports pause, resume, cron preview, and execution log cleanup")
    void jobPauseResumePreviewAndClearWork() {
        InfraJobMapper jobMapper = mock(InfraJobMapper.class);
        InfraJobExecutionMapper execMapper = mock(InfraJobExecutionMapper.class);
        InfraJobEntity job = new InfraJobEntity();
        job.setId(10L);
        job.setTenantId(0L);
        job.setJobCode("demo.job");
        job.setJobName("演示任务");
        job.setHandlerCode("demo.handler");
        job.setCronExpression("0 0/15 * * * ?");
        job.setStatus("ACTIVE");

        when(jobMapper.selectById(10L)).thenReturn(job);
        when(execMapper.delete(any())).thenReturn(7);

        InfraJobService service = new InfraJobService(
                jobMapper, execMapper, new LocalFallbackLockService(), List.of(), null);

        InfraJobService.JobSummary paused = service.pauseJob(10L);
        assertThat(paused.status()).isEqualTo("PAUSED");
        assertThat(paused.nextFireTime()).isNull();

        InfraJobService.JobSummary resumed = service.resumeJob(10L);
        assertThat(resumed.status()).isEqualTo("ACTIVE");
        assertThat(resumed.nextFireTime()).isNotNull();

        List<LocalDateTime> preview = service.previewCron("0 0/15 * * * ?", 5);
        assertThat(preview).hasSize(5);
        assertThat(preview.get(1)).isAfter(preview.get(0));

        assertThat(service.clearExecutions(10L)).isEqualTo(7);
    }

    @Test
    @DisplayName("User inbox enforces ownership on markRead, sends messages, and triggers SSE push + heartbeat")
    void userInboxAndHardenedSseHubWork() {
        InfraUserMessageMapper mapper = mock(InfraUserMessageMapper.class);
        NoticeSseHub sseHub = new NoticeSseHub();
        try {
            OperatorContextProvider operator = new OperatorContextProvider() {
                @Override
                public Optional<Long> currentUserId() {
                    return Optional.of(400L);
                }

                @Override
                public Optional<String> currentUsername() {
                    return Optional.of("admin");
                }

                @Override
                public Long currentTenantId() {
                    return 0L;
                }
            };

            InfraUserMessageService service = new InfraUserMessageService(
                    mapper, singleProvider(sseHub), singleProvider(operator));

            sseHub.subscribe(0L, 400L);
            assertThat(sseHub.activeSubscribers()).isEqualTo(1);
            sseHub.sendHeartbeats();

            // 模拟同一账号连续快速刷新/多标签页建立 12 条 SSE 连接，验证滑动窗口驱逐保证有界且零 429 误杀
            for (int i = 0; i < 11; i++) {
                sseHub.subscribe(0L, 400L);
            }
            assertThat(sseHub.activeSubscribers()).isEqualTo(10);

            InfraUserMessageEntity otherUserMsg = new InfraUserMessageEntity();
            otherUserMsg.setId(88L);
            otherUserMsg.setUserId(401L);
            otherUserMsg.setReadFlag(0);
            when(mapper.selectById(88L)).thenReturn(otherUserMsg);

            assertThatThrownBy(() -> service.markRead(88L))
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));

            InfraUserMessageEntity ownMsg = new InfraUserMessageEntity();
            ownMsg.setId(89L);
            ownMsg.setUserId(400L);
            ownMsg.setTitle("审批提醒");
            ownMsg.setContent("请处理待办");
            ownMsg.setReadFlag(0);
            when(mapper.selectById(89L)).thenReturn(ownMsg);

            InfraUserMessageService.UserMessageSummary read = service.markRead(89L);
            assertThat(read.read()).isTrue();
            assertThat(read.readAt()).isNotNull();

            when(mapper.update(any(InfraUserMessageEntity.class), any())).thenReturn(3);
            assertThat(service.markAllRead()).isEqualTo(3);

            when(mapper.insert(any(InfraUserMessageEntity.class))).thenAnswer(inv -> {
                InfraUserMessageEntity e = inv.getArgument(0);
                e.setId(90L);
                return 1;
            });
            List<InfraUserMessageService.UserMessageSummary> sent = service.sendMessages(
                    new InfraUserMessageService.SendMessageCommand(
                            List.of(400L, 400L), "安全通知", "新版本上线", "SYSTEM", null, "RELEASE", "1.1.0"));
            assertThat(sent).hasSize(1);
            assertThat(sent.get(0).senderName()).isEqualTo("admin");
        } finally {
            sseHub.shutdown();
        }
    }

    @Test
    @DisplayName("InfraFileService blocks dangerous XSS/RCE extensions and streams downloads without byte[] buffering")
    void fileServiceWhitelistAndStreamingDownloadWork() throws Exception {
        ObjectStorageProperties props = new ObjectStorageProperties();
        props.setLocalDir(tempDir.toString());
        LocalDiskStorageProvider storage = new LocalDiskStorageProvider(props);
        InfraFileRecordMapper fileMapper = mock(InfraFileRecordMapper.class);

        InfraFileService fileService = new InfraFileService(
                fileMapper, storage, singleProvider(props), null);

        for (String dangerous : List.of("shell.jsp", "backdoor.php", "run.sh", "trojan.exe",
                "script.bat", "xss.html", "vector.svg")) {
            MockMultipartFile badFile = new MockMultipartFile(
                    "file", dangerous, "application/octet-stream", "bad".getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> fileService.upload(badFile))
                    .as("Expected dangerous extension %s to be rejected", dangerous)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.BAD_REQUEST));
        }

        byte[] pdfBytes = "%PDF-1.7 BootFather Streaming Test".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile safePdf = new MockMultipartFile("file", "report.pdf", "application/octet-stream", pdfBytes);
        AtomicLong seq = new AtomicLong(1000L);
        InfraFileRecordEntity[] savedHolder = new InfraFileRecordEntity[1];
        when(fileMapper.insert(any(InfraFileRecordEntity.class))).thenAnswer(inv -> {
            InfraFileRecordEntity rec = inv.getArgument(0);
            rec.setId(seq.incrementAndGet());
            savedHolder[0] = rec;
            return 1;
        });

        InfraFileService.FileRecordSummary uploaded = fileService.upload(safePdf);
        assertThat(uploaded.contentType()).isEqualTo("application/pdf");
        assertThat(uploaded.sha256()).hasSize(64);

        when(fileMapper.selectById(uploaded.id())).thenReturn(savedHolder[0]);
        InfraFileService.StreamingFile stream = fileService.openStream(uploaded.id());
        assertThat(stream.contentType()).isEqualTo("application/pdf");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        stream.body().writeTo(out);
        assertThat(out.toByteArray()).isEqualTo(pdfBytes);
    }

    @Test
    @DisplayName("Dynamic storage config encrypts SecretKey with SM4 and prevents deleting active default config")
    void storageConfigMasksSecretAndGuardsDefaultDeletion() {
        InfraStorageConfigMapper mapper = mock(InfraStorageConfigMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);
        InfraStorageConfigEntity[] stored = new InfraStorageConfigEntity[1];
        when(mapper.insert(any(InfraStorageConfigEntity.class))).thenAnswer(inv -> {
            InfraStorageConfigEntity e = inv.getArgument(0);
            e.setId(755L);
            stored[0] = e;
            return 1;
        });

        InfraStorageConfigService service = new InfraStorageConfigService(mapper, null, null);
        InfraStorageConfigService.StorageConfigSummary created = service.createConfig(
                new InfraStorageConfigService.SaveStorageConfigCommand(
                        "cos-prod", "腾讯云生产桶", "TENCENT_COS",
                        "https://cos.ap-shanghai.myqcloud.com", "ap-shanghai", "bf-prod",
                        "AKID1234567890", "SuperSecretKey123", null, "", true, "ACTIVE", "prod"));

        assertThat(created.secretKeyConfigured()).isTrue();
        assertThat(created.accessKeyMasked()).isEqualTo("AKI****890");
        assertThat(stored[0].getSecretKeyEnc()).isNotBlank().isNotEqualTo("SuperSecretKey123");

        when(mapper.selectById(755L)).thenReturn(stored[0]);
        assertThatThrownBy(() -> service.deleteConfig(755L))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("Dict & Param services leverage MultiLevelCacheService with eviction and FastExcel dict export")
    void dictAndParamCachingAndExportWork() {
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-test", 200, Duration.ofMinutes(5));

        InfraDictTypeMapper typeMapper = mock(InfraDictTypeMapper.class);
        InfraDictItemMapper itemMapper = mock(InfraDictItemMapper.class);
        InfraDictTypeEntity type = new InfraDictTypeEntity();
        type.setId(1L);
        type.setDictCode("common_status");
        type.setDictName("通用状态");
        type.setStatus("ACTIVE");
        InfraDictItemEntity item = new InfraDictItemEntity();
        item.setId(11L);
        item.setDictCode("common_status");
        item.setItemLabel("启用");
        item.setItemValue("ACTIVE");
        item.setCssTag("success");
        item.setSortOrder(1);
        item.setStatus("ACTIVE");

        when(typeMapper.selectList(any())).thenReturn(List.of(type));
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(itemMapper.selectById(11L)).thenReturn(item);

        InfraDictService dictService = new InfraDictService(typeMapper, itemMapper, singleProvider(cache), null);
        List<InfraDictService.DictItemSummary> firstRead = dictService.listDictItems("common_status");
        List<InfraDictService.DictItemSummary> cachedRead = dictService.listDictItems("common_status");
        assertThat(firstRead).hasSize(1);
        assertThat(cachedRead.get(0).itemLabel()).isEqualTo("启用");
        verify(itemMapper, times(1)).selectList(any());

        dictService.deleteDictItem(11L);
        dictService.listDictItems("common_status");
        verify(itemMapper, times(2)).selectList(any());

        byte[] xlsx = dictService.exportDictsToExcel();
        assertThat(xlsx.length).isGreaterThan(100);
        assertThat(xlsx[0]).isEqualTo((byte) 'P');
        assertThat(xlsx[1]).isEqualTo((byte) 'K');

        InfraParamMapper paramMapper = mock(InfraParamMapper.class);
        InfraParamEntity param = new InfraParamEntity();
        param.setId(21L);
        param.setParamKey("site.title");
        param.setParamValue("BootFather");
        when(paramMapper.selectOne(any())).thenReturn(param);
        when(paramMapper.selectById(21L)).thenReturn(param);

        InfraParamService paramService = new InfraParamService(paramMapper, singleProvider(cache), null);
        assertThat(paramService.getValue("site.title", "fallback")).isEqualTo("BootFather");
        assertThat(paramService.getValue("site.title", "fallback")).isEqualTo("BootFather");
        verify(paramMapper, times(1)).selectOne(any());

        paramService.updateParam(21L, new InfraParamService.SaveParamCommand(
                "site.title", "站点标题", "BootFather v1.1", "SYSTEM", false, ""));
        paramService.getValue("site.title", "fallback");
        verify(paramMapper, times(2)).selectOne(any());
    }

    @Test
    @DisplayName("InfraMonitorService collects real HikariCP metrics, Redis INFO, and keyword-filtered sessions")
    void monitorServiceCollectsHikariRedisAndFilteredSessions() {
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-test", 100, Duration.ofMinutes(5));
        DatabaseDialectDetector detector = mock(DatabaseDialectDetector.class);
        when(detector.getActiveVendor()).thenReturn(DatabaseVendor.POSTGRESQL);

        HikariDataSource hikari = mock(HikariDataSource.class);
        HikariPoolMXBean poolBean = mock(HikariPoolMXBean.class);
        when(hikari.getPoolName()).thenReturn("BootFatherPool");
        when(hikari.getMaximumPoolSize()).thenReturn(20);
        when(hikari.getHikariPoolMXBean()).thenReturn(poolBean);
        when(poolBean.getActiveConnections()).thenReturn(3);
        when(poolBean.getIdleConnections()).thenReturn(7);
        when(poolBean.getTotalConnections()).thenReturn(10);
        when(poolBean.getThreadsAwaitingConnection()).thenReturn(0);

        RedissonClient redisson = mock(RedissonClient.class);
        RedisSingle singleNode = mock(RedisSingle.class);
        RedisMaster master = mock(RedisMaster.class);
        when(redisson.isShutdown()).thenReturn(false);
        when(redisson.getRedisNodes(RedisNodes.SINGLE)).thenReturn(singleNode);
        when(singleNode.getInstance()).thenReturn(master);
        when(master.info(RedisNode.InfoSection.ALL)).thenReturn(Map.of(
                "redis_version", "7.4.2",
                "redis_mode", "standalone",
                "used_memory_human", "12.50M",
                "used_memory", "13107200",
                "connected_clients", "6",
                "uptime_in_seconds", "86400",
                "keyspace_hits", "900",
                "keyspace_misses", "100"
        ));

        AuthService authService = mock(AuthService.class);
        when(authService.listOnlineSessions()).thenReturn(List.of(
                new AuthService.OnlineSessionSummary(400L, "admin", "系统管理员", 0L, "WEB", 1000L),
                new AuthService.OnlineSessionSummary(401L, "alice", "研发主管", 0L, "APP", 2000L)
        ));

        InfraMonitorService monitor = new InfraMonitorService(
                cache, detector, new TelemetryProperties(), null,
                singleProvider(redisson), singleProvider((DataSource) hikari), singleProvider(authService));

        InfraMonitorService.DatasourcePoolMetrics dsMetrics = monitor.getDatasourceMetrics();
        assertThat(dsMetrics.available()).isTrue();
        assertThat(dsMetrics.poolName()).isEqualTo("BootFatherPool");
        assertThat(dsMetrics.activeConnections()).isEqualTo(3);
        assertThat(dsMetrics.idleConnections()).isEqualTo(7);
        assertThat(dsMetrics.totalConnections()).isEqualTo(10);
        assertThat(dsMetrics.maxPoolSize()).isEqualTo(20);

        InfraMonitorService.RedisServerInfo redisInfo = monitor.getRedisInfo();
        assertThat(redisInfo.connected()).isTrue();
        assertThat(redisInfo.version()).isEqualTo("7.4.2");
        assertThat(redisInfo.connectedClients()).isEqualTo(6);
        assertThat(redisInfo.hitRatePercent()).isEqualTo(90.0);

        assertThat(monitor.listOnlineSessions(null)).hasSize(2);
        assertThat(monitor.listOnlineSessions("alice")).hasSize(1);
        assertThat(monitor.listOnlineSessions("管理员")).hasSize(1);
        assertThat(monitor.listOnlineSessions("nonexistent")).isEmpty();
    }

    @Test
    @DisplayName("InfraFileService ignores spoofed text/html Content-Type, rejects missing ext, and preview forces sandbox + attachment for XML")
    void fileServiceIgnoresSpoofedContentTypeAndPreviewHardensXss() throws Exception {
        ObjectStorageProperties props = new ObjectStorageProperties();
        props.setLocalDir(tempDir.toString());
        LocalDiskStorageProvider storage = new LocalDiskStorageProvider(props);
        InfraFileRecordMapper fileMapper = mock(InfraFileRecordMapper.class);
        InfraFileService fileService = new InfraFileService(fileMapper, storage, singleProvider(props), null);

        // 1. Missing extension MUST be rejected
        MockMultipartFile noExt = new MockMultipartFile(
                "file", "payload", "text/html", "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> fileService.upload(noExt))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.BAD_REQUEST));

        // 2. Spoofed text/html on .txt MUST be ignored and normalized to text/plain
        InfraFileRecordEntity[] savedTxt = new InfraFileRecordEntity[1];
        when(fileMapper.insert(any(InfraFileRecordEntity.class))).thenAnswer(inv -> {
            InfraFileRecordEntity rec = inv.getArgument(0);
            rec.setId(2001L);
            savedTxt[0] = rec;
            return 1;
        });
        MockMultipartFile spoofedTxt = new MockMultipartFile(
                "file", "notes.txt", "text/html", "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        InfraFileService.FileRecordSummary txtRes = fileService.upload(spoofedTxt);
        assertThat(txtRes.contentType()).isEqualTo("text/plain");

        // 3. Fake .png containing HTML bytes fails magic-byte verification -> downgraded to application/octet-stream
        MockMultipartFile fakePng = new MockMultipartFile(
                "file", "avatar.png", "image/png", "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8));
        InfraFileService.FileRecordSummary fakePngRes = fileService.upload(fakePng);
        assertThat(fakePngRes.contentType()).isEqualTo("application/octet-stream");

        // 4. Preview of .xml MUST force Content-Disposition: attachment + nosniff + CSP: sandbox
        InfraFileRecordEntity[] savedXml = new InfraFileRecordEntity[1];
        when(fileMapper.insert(any(InfraFileRecordEntity.class))).thenAnswer(inv -> {
            InfraFileRecordEntity rec = inv.getArgument(0);
            rec.setId(2002L);
            savedXml[0] = rec;
            return 1;
        });
        MockMultipartFile xmlFile = new MockMultipartFile(
                "file", "feed.xml", "text/html", "<root/>".getBytes(StandardCharsets.UTF_8));
        InfraFileService.FileRecordSummary xmlRes = fileService.upload(xmlFile);
        assertThat(xmlRes.contentType()).isEqualTo("application/xml");

        when(fileMapper.selectById(2002L)).thenReturn(savedXml[0]);
        InfraFileController controller = new InfraFileController(fileService);
        MockHttpServletResponse previewRes = new MockHttpServletResponse();
        controller.preview(2002L, previewRes);
        assertThat(previewRes.getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(previewRes.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(previewRes.getHeader("Content-Security-Policy")).isEqualTo("sandbox");
    }

    @Test
    @DisplayName("InfraStorageConfigService blocks /etc & .. local FS traversal and blocks S3 SSRF endpoints")
    void storageConfigBlocksLocalTraversalAndS3Ssrf() {
        InfraStorageConfigMapper mapper = mock(InfraStorageConfigMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);
        ObjectStorageProperties storageProps = new ObjectStorageProperties();
        storageProps.setLocalDir(tempDir.resolve("sandbox-root").toString());

        InfraStorageConfigService service = new InfraStorageConfigService(
                mapper, null, null, null, null, singleProvider(storageProps), null);

        for (String badPath : List.of("/etc", "/tmp", "../escape", "sub/../../etc")) {
            assertThatThrownBy(() -> service.createConfig(new InfraStorageConfigService.SaveStorageConfigCommand(
                    "bad-local", "越界本地", "LOCAL", "", "", "", "", "", badPath, "", false, "ACTIVE", "")))
                    .as("Expected local path traversal to be blocked: %s", badPath)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.BAD_REQUEST));
        }

        for (String ssrfEndpoint : List.of("http://169.254.169.254", "http://127.0.0.1:9000", "http://10.0.0.5:9000")) {
            assertThatThrownBy(() -> service.createConfig(new InfraStorageConfigService.SaveStorageConfigCommand(
                    "bad-s3", "SSRF桶", "S3", ssrfEndpoint, "us-east-1", "bucket",
                    "ak", "sk", "", "", false, "ACTIVE", "")))
                    .as("Expected S3 SSRF endpoint to be blocked: %s", ssrfEndpoint)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        }
    }

    @Test
    @DisplayName("InfraMonitorController blocks sub-tenant on /performance & /cache/l1; DFA evicts across cluster; SMTP & Dict hardened")
    void monitorIsolationDfaClusterEvictSmtpNullSafeAndDictConflict() {
        // 1. InfraMonitorController requires platform SUPER_ADMIN for /performance & DELETE /cache/l1
        InfraMonitorService monitorService = mock(InfraMonitorService.class);
        InfraMonitorController monitorController = new InfraMonitorController(monitorService);
        AuthSubject subTenantAdmin = new AuthSubject(
                801L, "acme_admin", "星火管理员", 1001L, 10L, Set.of(10L),
                List.of("SUPER_ADMIN"), List.of("infra:monitor:read", "infra:monitor:write"),
                DataScopeLevel.ALL, "WEB");
        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(subTenantAdmin);
            assertThatThrownBy(monitorController::performanceMetrics)
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
            assertThatThrownBy(monitorController::clearL1Cache)
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
        }

        // 2. InfraSensitiveWordService publishes cluster eviction on Redisson RTopic
        InfraSensitiveWordMapper wordMapper = mock(InfraSensitiveWordMapper.class);
        RedissonClient redisson = mock(RedissonClient.class);
        RTopic topic = mock(RTopic.class);
        when(redisson.getTopic(eq(InfraSensitiveWordService.CLUSTER_SENSITIVE_EVICT_TOPIC), eq(StringCodec.INSTANCE)))
                .thenReturn(topic);
        when(wordMapper.selectCount(any())).thenReturn(0L);
        InfraSensitiveWordService wordService = new InfraSensitiveWordService(
                wordMapper, null, singleProvider(redisson));
        wordService.createWord(new InfraSensitiveWordService.SaveSensitiveWordCommand(
                "违规词", "COMPLIANCE", "REPLACE", "***", "ACTIVE", ""));
        verify(topic).publish(any(String.class));

        // 3. InfraDictService.updateDictItem throws 409 CONFLICT on duplicate itemValue
        InfraDictTypeMapper dictTypeMapper = mock(InfraDictTypeMapper.class);
        InfraDictItemMapper dictItemMapper = mock(InfraDictItemMapper.class);
        InfraDictItemEntity existingItem = new InfraDictItemEntity();
        existingItem.setId(15L);
        existingItem.setDictCode("status");
        existingItem.setItemValue("OLD");
        when(dictItemMapper.selectById(15L)).thenReturn(existingItem);
        when(dictItemMapper.selectCount(any())).thenReturn(1L);
        InfraDictService dictService = new InfraDictService(dictTypeMapper, dictItemMapper);
        assertThatThrownBy(() -> dictService.updateDictItem(15L, new InfraDictService.SaveDictItemCommand(
                "status", "新标签", "DUP_VAL", "info", 1, "ACTIVE", "")))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT);

        // 4. SmtpMailNotificationProvider null-safe when both from and username are null (no NPE)
        NotificationMailProperties mailProps = new NotificationMailProperties();
        mailProps.setHost("smtp.internal.local");
        mailProps.setFrom(null);
        mailProps.setUsername(null);
        SmtpMailNotificationProvider smtp = new SmtpMailNotificationProvider(mailProps);
        assertThatThrownBy(() -> smtp.sendEmail("ops@bootfather.com", "Test", "<p>Hi</p>"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.BAD_REQUEST);

        // 5. InfraUserMessageService resolves targetTenantId from TenantContext when platform SUPER_ADMIN switches tenant
        InfraUserMessageMapper msgMapper = mock(InfraUserMessageMapper.class);
        InfraUserMessageService msgService = new InfraUserMessageService(msgMapper, null, null);
        AuthSubject platformSuperAdmin = new AuthSubject(
                400L, "admin", "平台超管", 0L, 100L, Set.of(100L),
                List.of("SUPER_ADMIN"), List.of(), DataScopeLevel.ALL, "WEB");
        List<Long> insertedTenants = new java.util.ArrayList<>();
        when(msgMapper.insert(any(InfraUserMessageEntity.class))).thenAnswer(inv -> {
            InfraUserMessageEntity e = inv.getArgument(0);
            insertedTenants.add(e.getTenantId());
            return 1;
        });
        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(platformSuperAdmin));
            TenantContext.executeAsTenant(1001L, () -> msgService.sendMessages(
                    new InfraUserMessageService.SendMessageCommand(
                            List.of(700L), "切换租户通知", "内容", "SYSTEM", null, "", "")));
        }
        assertThat(insertedTenants).containsExactly(1001L);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> singleProvider(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }
}
