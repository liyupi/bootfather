package com.bootfather.core.infra.storage;

import com.bootfather.core.infra.config.ObjectStorageProperties;
import com.bootfather.core.infra.domain.InfraFileRecordEntity;
import com.bootfather.core.infra.domain.InfraStorageConfigEntity;
import com.bootfather.core.infra.mapper.InfraFileRecordMapper;
import com.bootfather.core.infra.mapper.InfraStorageConfigMapper;
import com.bootfather.core.infra.service.InfraFileService;
import com.bootfather.core.infra.service.InfraStorageConfigService;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.MessageListener;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Fix A4 专项单元测试：验证动态存储切换后历史文件精确回源、CDN publicUrl 拼装、
 * 连通性探测与 Redisson 集群缓存失效广播。
 */
class DynamicStorageRoutingTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Uploading under Config A, switching default to Config B, still downloads/previews/deletes Config A file cleanly")
    void switchingDefaultStorageNeverBreaksHistoricalFiles() throws Exception {
        Path defaultDir = tempDir.resolve("legacy-local");
        Path tenantSandbox = defaultDir.resolve("tenant-0");
        Path dirA = tenantSandbox.resolve("storage-a");
        Path dirB = tenantSandbox.resolve("storage-b");
        Files.createDirectories(defaultDir);
        Files.createDirectories(dirA);
        Files.createDirectories(dirB);

        ObjectStorageProperties defaultProps = new ObjectStorageProperties();
        defaultProps.setProvider("local");
        defaultProps.setLocalDir(defaultDir.toString());
        LocalDiskStorageProvider defaultBean = new LocalDiskStorageProvider(defaultProps);

        // In-memory store backing InfraStorageConfigMapper
        Map<Long, InfraStorageConfigEntity> configs = new LinkedHashMap<>();
        InfraStorageConfigEntity cfgA = new InfraStorageConfigEntity();
        cfgA.setId(751L);
        cfgA.setConfigCode("local-archive-a");
        cfgA.setConfigName("归档存储 A");
        cfgA.setProviderType("LOCAL");
        cfgA.setBasePath(dirA.toString());
        cfgA.setPublicDomain("https://cdn-a.bootfather.com/");
        cfgA.setIsDefault(1);
        cfgA.setStatus("ACTIVE");
        configs.put(cfgA.getId(), cfgA);

        InfraStorageConfigEntity cfgB = new InfraStorageConfigEntity();
        cfgB.setId(752L);
        cfgB.setConfigCode("local-archive-b");
        cfgB.setConfigName("归档存储 B");
        cfgB.setProviderType("LOCAL");
        cfgB.setBasePath(dirB.toString());
        cfgB.setPublicDomain("https://cdn-b.bootfather.com");
        cfgB.setIsDefault(0);
        cfgB.setStatus("ACTIVE");
        configs.put(cfgB.getId(), cfgB);

        InfraStorageConfigMapper configMapper = mock(InfraStorageConfigMapper.class);
        when(configMapper.selectById(751L)).thenAnswer(inv -> configs.get(751L));
        when(configMapper.selectById(752L)).thenAnswer(inv -> configs.get(752L));
        when(configMapper.update(any(InfraStorageConfigEntity.class), any())).thenAnswer(inv -> {
            configs.values().forEach(c -> c.setIsDefault(0));
            return configs.size();
        });
        when(configMapper.updateById(any(InfraStorageConfigEntity.class))).thenAnswer(inv -> {
            InfraStorageConfigEntity updated = inv.getArgument(0);
            configs.put(updated.getId(), updated);
            return 1;
        });
        // Route selectOne: if wrapper queries by configCode, return matching config; else return default active
        when(configMapper.selectOne(any())).thenAnswer(inv -> {
            Object wrapper = inv.getArgument(0);
            if (wrapper instanceof com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?> aw) {
                // Force lazy value ISqlSegments to evaluate into paramNameValuePairs without needing SqlSession
                for (var seg : aw.getExpression().getNormal()) {
                    try {
                        seg.getSqlSegment();
                    } catch (Exception ignored) {
                        // Column lambda segments require TableInfo; value segments populate paramNameValuePairs cleanly
                    }
                }
                Map<String, Object> pairs = aw.getParamNameValuePairs();
                for (Object val : pairs.values()) {
                    if ("local-archive-a".equals(val)) {
                        return cfgA;
                    }
                    if ("local-archive-b".equals(val)) {
                        return cfgB;
                    }
                }
            }
            return configs.values().stream()
                    .filter(c -> Integer.valueOf(1).equals(c.getIsDefault()) && "ACTIVE".equals(c.getStatus()))
                    .findFirst()
                    .orElse(null);
        });

        // Mock Redisson RTopic to capture cluster eviction broadcasts
        RedissonClient redisson = mock(RedissonClient.class);
        RTopic evictTopic = mock(RTopic.class);
        AtomicReference<MessageListener<String>> listenerRef = new AtomicReference<>();
        when(redisson.getTopic(eq(InfraStorageConfigService.CLUSTER_STORAGE_EVICT_TOPIC), eq(StringCodec.INSTANCE)))
                .thenReturn(evictTopic);
        when(evictTopic.addListener(eq(String.class), any())).thenAnswer(inv -> {
            listenerRef.set(inv.getArgument(1));
            return 42;
        });

        InfraStorageConfigService configService = new InfraStorageConfigService(
                configMapper,
                null,
                null,
                singleProvider(redisson),
                singleProvider((ObjectStorageProvider) defaultBean),
                singleProvider(defaultProps));

        // File record store
        Map<Long, InfraFileRecordEntity> fileRecords = new LinkedHashMap<>();
        AtomicLong fileSeq = new AtomicLong(2000L);
        InfraFileRecordMapper fileMapper = mock(InfraFileRecordMapper.class);
        when(fileMapper.insert(any(InfraFileRecordEntity.class))).thenAnswer(inv -> {
            InfraFileRecordEntity rec = inv.getArgument(0);
            rec.setId(fileSeq.incrementAndGet());
            fileRecords.put(rec.getId(), rec);
            return 1;
        });
        when(fileMapper.selectById(any())).thenAnswer(inv -> fileRecords.get(inv.getArgument(0)));
        when(fileMapper.deleteById(any(Long.class))).thenAnswer(inv -> {
            fileRecords.remove(inv.getArgument(0));
            return 1;
        });

        InfraFileService fileService = new InfraFileService(
                fileMapper, defaultBean, singleProvider(defaultProps), singleProvider(configService));

        // 1. Upload File A while Config A is default
        byte[] bytesA = "Historical file stored on Config A".getBytes(StandardCharsets.UTF_8);
        InfraFileService.FileRecordSummary fileA = fileService.upload(
                new MockMultipartFile("file", "contract-a.txt", "text/plain", bytesA));
        assertThat(fileA.storageProvider()).isEqualTo("cfg:local-archive-a");
        assertThat(fileA.publicUrl()).isEqualTo("https://cdn-a.bootfather.com/" + fileA.objectKey());
        assertThat(Files.exists(dirA.resolve(fileA.objectKey()))).isTrue();
        assertThat(Files.exists(dirB.resolve(fileA.objectKey()))).isFalse();

        // 2. Switch default storage from Config A -> Config B (also verify Redisson broadcast)
        configService.activateDefault(752L);
        verify(evictTopic, atLeastOnce()).publish(any(String.class));

        // 3. Upload File B under new default Config B
        byte[] bytesB = "New file stored on Config B".getBytes(StandardCharsets.UTF_8);
        InfraFileService.FileRecordSummary fileB = fileService.upload(
                new MockMultipartFile("file", "invoice-b.txt", "text/plain", bytesB));
        assertThat(fileB.storageProvider()).isEqualTo("cfg:local-archive-b");
        assertThat(fileB.publicUrl()).isEqualTo("https://cdn-b.bootfather.com/" + fileB.objectKey());
        assertThat(Files.exists(dirB.resolve(fileB.objectKey()))).isTrue();

        // 4. Historical File A MUST still download, openStream, preview, and delete from Config A!
        InfraFileService.DownloadedFile downloadedA = fileService.download(fileA.id());
        assertThat(downloadedA.bytes()).isEqualTo(bytesA);

        ByteArrayOutputStream previewOut = new ByteArrayOutputStream();
        fileService.preview(fileA.id()).body().writeTo(previewOut);
        assertThat(previewOut.toByteArray()).isEqualTo(bytesA);

        // 5. Legacy "local" record compatibility after default switched to Config B
        byte[] legacyBytes = "Legacy local record".getBytes(StandardCharsets.UTF_8);
        String legacyKey = "files/2026/01/01/legacy.txt";
        defaultBean.putObject(legacyKey, new java.io.ByteArrayInputStream(legacyBytes), "text/plain", legacyBytes.length);
        InfraFileRecordEntity legacyRecord = new InfraFileRecordEntity();
        legacyRecord.setId(1999L);
        legacyRecord.setOriginalName("legacy.txt");
        legacyRecord.setObjectKey(legacyKey);
        legacyRecord.setStorageProvider("local");
        legacyRecord.setContentType("text/plain");
        legacyRecord.setFileSize((long) legacyBytes.length);
        fileRecords.put(1999L, legacyRecord);
        assertThat(fileService.download(1999L).bytes()).isEqualTo(legacyBytes);

        // 6. Delete File A removes physical file from dirA (not dirB)
        fileService.deleteFile(fileA.id());
        assertThat(Files.exists(dirA.resolve(fileA.objectKey()))).isFalse();
        assertThat(Files.exists(dirB.resolve(fileB.objectKey()))).isTrue();

        // 7. Connectivity test on Config B returns reachable=true with latencyMs
        InfraStorageConfigService.StorageConnectivityResult probe = configService.testConnectivity(752L);
        assertThat(probe.reachable()).isTrue();
        assertThat(probe.providerType()).isEqualTo("LOCAL");
        assertThat(probe.latencyMs()).isGreaterThanOrEqualTo(0L);
        assertThat(probe.message()).contains("连通正常");

        // 8. Simulate remote cluster eviction message from another node
        assertThat(listenerRef.get()).isNotNull();
        listenerRef.get().onMessage(InfraStorageConfigService.CLUSTER_STORAGE_EVICT_TOPIC, "remote-node-99|0");
        configService.shutdownListener();
        verify(evictTopic).removeListener(42);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> singleProvider(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }
}
