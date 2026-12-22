package com.bootfather.core.infra.service;

import com.bootfather.core.framework.seam.SensitiveWordFilterSeam;
import com.bootfather.core.infra.domain.InfraSensitiveWordEntity;
import com.bootfather.core.infra.mapper.InfraSensitiveWordMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 内存 DFA 敏感词检测引擎与 {@link SensitiveWordFilterSeam} 实现单元测试。
 */
class SensitiveWordDfaTest {

    @Test
    @DisplayName("DFA engine handles REPLACE, BLOCK, longest-prefix overlap, ASCII case-insensitivity and clean text")
    void dfaEngineHandlesReplaceAndBlockAccurately() {
        List<InfraSensitiveWordEntity> store = new CopyOnWriteArrayList<>(List.of(
                word(1L, "内部机密密钥", "DATA_LEAK", "REPLACE", "[合规屏蔽词]"),
                word(2L, "内部机密", "DATA_LEAK", "REPLACE", "***"),
                word(3L, "非法刷单", "COMPLIANCE", "BLOCK", "***"),
                word(4L, "SecretToken", "DATA_LEAK", "REPLACE", "[REDACTED]")
        ));

        InfraSensitiveWordMapper mapper = mock(InfraSensitiveWordMapper.class);
        when(mapper.selectList(any())).thenAnswer(inv -> List.copyOf(store));

        InfraSensitiveWordService service = new InfraSensitiveWordService(mapper);

        // 1. Clean text returns untouched without block flag
        SensitiveWordFilterSeam.SensitiveCheckResult clean = service.inspect("BootFather 企业级 AI 开发底座运行正常");
        assertThat(clean.hasMatches()).isFalse();
        assertThat(clean.blockAction()).isFalse();
        assertThat(clean.matchedWords()).isEmpty();
        assertThat(clean.sanitized()).isEqualTo("BootFather 企业级 AI 开发底座运行正常");

        // 2. REPLACE action with greedy longest-match ("内部机密密钥" wins over shorter prefix "内部机密") + case-insensitive ASCII
        SensitiveWordFilterSeam.SensitiveCheckResult replaced = service.inspect(
                "严禁泄露内部机密密钥以及 secrettoken 凭据");
        assertThat(replaced.hasMatches()).isTrue();
        assertThat(replaced.blockAction()).isFalse();
        assertThat(replaced.matchedWords()).containsExactly("内部机密密钥", "SecretToken");
        assertThat(replaced.sanitized()).isEqualTo("严禁泄露[合规屏蔽词]以及 [REDACTED] 凭据");

        // 3. BLOCK action flags blockAction=true and redacts matched word
        SensitiveWordFilterSeam.SensitiveCheckResult blocked = service.inspect(
                "本平台严禁任何非法刷单行为，一经发现立即封号");
        assertThat(blocked.hasMatches()).isTrue();
        assertThat(blocked.blockAction()).isTrue();
        assertThat(blocked.matchedWords()).containsExactly("非法刷单");
        assertThat(blocked.sanitized()).isEqualTo("本平台严禁任何***行为，一经发现立即封号");

        // 4. Subsequent calls reuse cached per-tenant DFA trie (mapper queried only once)
        verify(mapper, times(1)).selectList(any());

        // 5. Creating a new sensitive word evicts cache and takes effect immediately
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.insert(any(InfraSensitiveWordEntity.class))).thenAnswer(inv -> {
            InfraSensitiveWordEntity added = inv.getArgument(0);
            added.setId(5L);
            store.add(added);
            return 1;
        });

        service.createWord(new InfraSensitiveWordService.SaveSensitiveWordCommand(
                "代开发票", "COMPLIANCE", "REPLACE", "[已屏蔽]", "ACTIVE", "新增风控词"));

        SensitiveWordFilterSeam.SensitiveCheckResult afterMutation = service.inspect("禁止发布代开发票广告");
        assertThat(afterMutation.hasMatches()).isTrue();
        assertThat(afterMutation.blockAction()).isFalse();
        assertThat(afterMutation.matchedWords()).containsExactly("代开发票");
        assertThat(afterMutation.sanitized()).isEqualTo("禁止发布[已屏蔽]广告");
        verify(mapper, times(2)).selectList(any());
    }

    @Test
    @DisplayName("DFA trie compiles 2,000 words and inspects large text in milliseconds")
    void dfaEnginePerformsFastUnderLargeDictionary() {
        List<InfraSensitiveWordEntity> largeDict = new ArrayList<>(2000);
        for (int i = 0; i < 2000; i++) {
            largeDict.add(word((long) i, "合规风险词样本" + i, "COMPLIANCE",
                    i % 10 == 0 ? "BLOCK" : "REPLACE", "***"));
        }
        InfraSensitiveWordMapper mapper = mock(InfraSensitiveWordMapper.class);
        when(mapper.selectList(any())).thenReturn(largeDict);

        InfraSensitiveWordService service = new InfraSensitiveWordService(mapper);
        String payload = "这是一段正常的企业业务审批说明文本。".repeat(200)
                + "包含合规风险词样本100以及合规风险词样本1999结束。";

        long startMs = System.currentTimeMillis();
        SensitiveWordFilterSeam.SensitiveCheckResult result = service.inspect(payload);
        long elapsedMs = System.currentTimeMillis() - startMs;

        assertThat(result.hasMatches()).isTrue();
        assertThat(result.blockAction()).isTrue();
        assertThat(result.matchedWords()).containsExactly("合规风险词样本100", "合规风险词样本1999");
        assertThat(result.sanitized()).doesNotContain("合规风险词样本100").doesNotContain("合规风险词样本1999");
        assertThat(elapsedMs).isLessThan(1000L);
    }

    @Test
    @DisplayName("Rejects invalid sensitive word status typos on create and update")
    void rejectsInvalidStatusValues() {
        InfraSensitiveWordMapper mapper = mock(InfraSensitiveWordMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);
        InfraSensitiveWordEntity existing = word(10L, "测试词", "COMPLIANCE", "REPLACE", "***");
        when(mapper.selectById(10L)).thenReturn(existing);
        InfraSensitiveWordService service = new InfraSensitiveWordService(mapper);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.createWord(
                new InfraSensitiveWordService.SaveSensitiveWordCommand(
                        "新词", "COMPLIANCE", "REPLACE", "***", "ACTVE", "")))
                .isInstanceOf(com.bootfather.core.framework.exception.BootFatherException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.updateWord(
                10L, new InfraSensitiveWordService.SaveSensitiveWordCommand(
                        null, null, null, null, "ENABLED", null)))
                .isInstanceOf(com.bootfather.core.framework.exception.BootFatherException.class);
    }

    @Test
    @DisplayName("64 concurrent virtual threads on cold DFA cache single-flight load once without carrier pinning")
    void concurrentVirtualThreadsOnColdCacheSingleFlightLoadSafely() throws Exception {
        AtomicInteger loadCount = new AtomicInteger(0);
        InfraSensitiveWordMapper mapper = mock(InfraSensitiveWordMapper.class);
        when(mapper.selectList(any())).thenAnswer(inv -> {
            loadCount.incrementAndGet();
            Thread.sleep(60L);
            return List.of(word(1L, "内部机密", "DATA_LEAK", "REPLACE", "***"));
        });

        InfraSensitiveWordService service = new InfraSensitiveWordService(mapper);
        int concurrency = 64;
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch go = new CountDownLatch(1);

        try (ExecutorService vt = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<SensitiveWordFilterSeam.SensitiveCheckResult>> futures = new ArrayList<>(concurrency);
            for (int i = 0; i < concurrency; i++) {
                futures.add(vt.submit(() -> {
                    ready.countDown();
                    go.await();
                    return service.inspect("请核对内部机密文档");
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (Future<SensitiveWordFilterSeam.SensitiveCheckResult> f : futures) {
                SensitiveWordFilterSeam.SensitiveCheckResult res = f.get(10, TimeUnit.SECONDS);
                assertThat(res.hasMatches()).isTrue();
                assertThat(res.sanitized()).isEqualTo("请核对***文档");
            }
        }
        assertThat(loadCount.get()).isEqualTo(1);
    }

    private static InfraSensitiveWordEntity word(
            Long id, String word, String category, String actionType, String replacement) {
        InfraSensitiveWordEntity entity = new InfraSensitiveWordEntity();
        entity.setId(id);
        entity.setTenantId(0L);
        entity.setWord(word);
        entity.setCategory(category);
        entity.setActionType(actionType);
        entity.setReplacement(replacement);
        entity.setStatus("ACTIVE");
        return entity;
    }
}
