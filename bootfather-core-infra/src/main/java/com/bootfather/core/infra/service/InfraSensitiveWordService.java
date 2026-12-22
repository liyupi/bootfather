package com.bootfather.core.infra.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.SensitiveWordFilterSeam;
import com.bootfather.core.infra.domain.InfraSensitiveWordEntity;
import com.bootfather.core.infra.mapper.InfraSensitiveWordMapper;
import com.bootfather.core.tenant.context.TenantContext;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 基于内存 DFA 确定有限状态自动机（Trie）的多租户敏感词词库管理与实时过滤服务。
 *
 * <p>实现框架级能力缝隙 {@link SensitiveWordFilterSeam}，按租户缓存不可变 DFA 状态树，
 * 在词库发生增删改时自动失效并按需重建，单次扫描时间复杂度近线性，满足高并发表单校验与 AI Post-Guard 合规过滤。</p>
 */
@Service
public class InfraSensitiveWordService implements SensitiveWordFilterSeam {

    /** 集群多节点敏感词 DFA 内存树失效广播通道名。 */
    public static final String CLUSTER_SENSITIVE_EVICT_TOPIC = "bf:cluster:sensitive:evict";

    private static final Logger log = LoggerFactory.getLogger(InfraSensitiveWordService.class);
    private static final Set<String> ALLOWED_ACTIONS = Set.of("REPLACE", "BLOCK");
    private static final String DEFAULT_REPLACEMENT = "***";

    private final InfraSensitiveWordMapper wordMapper;
    private final OperatorContextProvider operatorContextProvider;
    private final RedissonClient redissonClient;
    private final String nodeInstanceId = UUID.randomUUID().toString();
    private volatile Integer topicListenerId;
    private final Map<Long, DfaTrie> dfaCacheByTenant = new ConcurrentHashMap<>();
    /**
     * 每租户加载互斥锁（使用 ReentrantLock 而非 ConcurrentHashMap.computeIfAbsent）：
     * 在 JDK 21 虚拟线程下，computeIfAbsent 内部 synchronized 块执行 MyBatis-Plus DB/JSqlParser 阻塞查询
     * 会钉死载体线程（Carrier Pinning），并发冷启动或缓存失效瞬间可导致 ForkJoinPool 载体耗尽死锁。
     */
    private final ConcurrentHashMap<Long, ReentrantLock> tenantLoadLocks = new ConcurrentHashMap<>();
    private final AtomicLong cacheEpoch = new AtomicLong(0L);

    /**
     * 单元测试便捷构造器。
     *
     * @param wordMapper 敏感词 Mapper
     */
    public InfraSensitiveWordService(InfraSensitiveWordMapper wordMapper) {
        this(wordMapper, null, null);
    }

    /**
     * 向后兼容的双参数构造器（单机模式，不订阅 Redisson 广播）。
     *
     * @param wordMapper       敏感词 Mapper
     * @param operatorProvider 当前租户/操作人上下文提供器
     */
    public InfraSensitiveWordService(
            InfraSensitiveWordMapper wordMapper,
            ObjectProvider<OperatorContextProvider> operatorProvider) {
        this(wordMapper, operatorProvider, null);
    }

    /**
     * Spring 自动装配构造器（接入 Redisson 集群 DFA 失效广播，无 Redis 时优雅退化单机模式）。
     *
     * @param wordMapper             敏感词 Mapper
     * @param operatorProvider       当前租户/操作人上下文提供器
     * @param redissonClientProvider 可选 Redisson 客户端提供器
     */
    @Autowired
    public InfraSensitiveWordService(
            InfraSensitiveWordMapper wordMapper,
            ObjectProvider<OperatorContextProvider> operatorProvider,
            ObjectProvider<RedissonClient> redissonClientProvider) {
        this.wordMapper = wordMapper;
        this.operatorContextProvider = operatorProvider != null ? operatorProvider.getIfAvailable() : null;
        this.redissonClient = redissonClientProvider != null ? redissonClientProvider.getIfAvailable() : null;
        subscribeClusterEvictTopic();
    }

    /**
     * 查询当前租户下的敏感词列表（支持关键词、分类与处置策略筛选）。
     *
     * @param keyword    敏感词或备注模糊搜索
     * @param category   可选分类
     * @param actionType 可选处置策略（REPLACE / BLOCK）
     * @return 敏感词摘要列表
     */
    public List<SensitiveWordSummary> listWords(String keyword, String category, String actionType) {
        LambdaQueryWrapper<InfraSensitiveWordEntity> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(InfraSensitiveWordEntity::getWord, kw)
                    .or().like(InfraSensitiveWordEntity::getRemark, kw));
        }
        if (category != null && !category.isBlank()) {
            wrapper.eq(InfraSensitiveWordEntity::getCategory, category.trim().toUpperCase(Locale.ROOT));
        }
        if (actionType != null && !actionType.isBlank()) {
            wrapper.eq(InfraSensitiveWordEntity::getActionType, actionType.trim().toUpperCase(Locale.ROOT));
        }
        wrapper.orderByAsc(InfraSensitiveWordEntity::getId);
        return wordMapper.selectList(wrapper).stream()
                .map(this::toSummary)
                .toList();
    }

    /**
     * 新增一条敏感词并立即失效当前租户的 DFA 缓存。
     *
     * @param command 保存命令
     * @return 新建敏感词摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public SensitiveWordSummary createWord(SaveSensitiveWordCommand command) {
        String word = command.word().trim();
        // 按小写归一化查重，确保 PostgreSQL 等区分大小写库与 DfaTrie 大小写无关匹配保持一致，防止同词不同大小写覆盖降级
        Long dup = wordMapper.selectCount(new LambdaQueryWrapper<InfraSensitiveWordEntity>()
                .apply("LOWER(word) = {0}", word.toLowerCase(Locale.ROOT)));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "敏感词已存在: " + word);
        }
        InfraSensitiveWordEntity entity = new InfraSensitiveWordEntity();
        entity.setWord(word);
        entity.setCategory(normalizeUpper(command.category(), "COMPLIANCE"));
        entity.setActionType(normalizeActionType(command.actionType()));
        entity.setReplacement(resolveReplacement(command.replacement()));
        entity.setStatus(normalizeStatus(command.status(), "ACTIVE"));
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        wordMapper.insert(entity);
        evictCurrentTenantDfa();
        return toSummary(entity);
    }

    /**
     * 更新指定敏感词配置并立即失效当前租户的 DFA 缓存。
     *
     * @param id      敏感词主键
     * @param command 更新命令
     * @return 更新后的敏感词摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public SensitiveWordSummary updateWord(Long id, SaveSensitiveWordCommand command) {
        InfraSensitiveWordEntity entity = wordMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "敏感词不存在: " + id);
        }
        if (command.word() != null && !command.word().isBlank()) {
            String trimmed = command.word().trim();
            if (!trimmed.equals(entity.getWord())) {
                Long dup = wordMapper.selectCount(new LambdaQueryWrapper<InfraSensitiveWordEntity>()
                        .apply("LOWER(word) = {0}", trimmed.toLowerCase(Locale.ROOT))
                        .ne(InfraSensitiveWordEntity::getId, id));
                if (dup != null && dup > 0) {
                    throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "敏感词已存在: " + trimmed);
                }
                entity.setWord(trimmed);
            }
        }
        if (command.category() != null && !command.category().isBlank()) {
            entity.setCategory(normalizeUpper(command.category(), entity.getCategory()));
        }
        if (command.actionType() != null && !command.actionType().isBlank()) {
            entity.setActionType(normalizeActionType(command.actionType()));
        }
        if (command.replacement() != null) {
            entity.setReplacement(resolveReplacement(command.replacement()));
        }
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status(), entity.getStatus()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        wordMapper.updateById(entity);
        evictCurrentTenantDfa();
        return toSummary(entity);
    }

    /**
     * 逻辑删除敏感词并立即失效当前租户的 DFA 缓存。
     *
     * @param id 敏感词主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteWord(Long id) {
        InfraSensitiveWordEntity entity = wordMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "敏感词不存在: " + id);
        }
        wordMapper.deleteById(id);
        evictCurrentTenantDfa();
    }

    /**
     * 使用当前租户的内存 DFA 状态机执行敏感词检测与替换脱敏（实现 {@link SensitiveWordFilterSeam}）。
     *
     * @param text 原始文本
     * @return 检测结果（含命中词列表、是否触发 BLOCK 拦截、以及脱敏替换后文本）
     */
    @Override
    public SensitiveCheckResult inspect(String text) {
        if (text == null || text.isEmpty()) {
            return SensitiveCheckResult.clean(text);
        }
        long tenantId = resolveTenantId();
        DfaTrie trie = getOrLoadTrie(tenantId);
        return trie.inspect(text);
    }

    @Override
    public int maxWordLength() {
        long tenantId = resolveTenantId();
        DfaTrie trie = getOrLoadTrie(tenantId);
        return trie.maxWordLength();
    }

    /**
     * 清除指定租户的 DFA 内存缓存（供词库变更或测试重置使用）。
     *
     * @param tenantId 租户主键
     */
    public void evictTenantDfa(Long tenantId) {
        cacheEpoch.incrementAndGet();
        dfaCacheByTenant.remove(tenantId == null ? 0L : tenantId);
    }

    /**
     * 应用关闭时注销 Redisson 集群敏感词 DFA 失效监听。
     */
    @PreDestroy
    public void shutdownListener() {
        Integer id = this.topicListenerId;
        if (redissonClient != null && id != null && !redissonClient.isShutdown()) {
            try {
                redissonClient.getTopic(CLUSTER_SENSITIVE_EVICT_TOPIC, StringCodec.INSTANCE).removeListener(id);
            } catch (Exception ex) {
                log.debug("Failed to detach cluster sensitive-word evict listener: {}", ex.getMessage());
            } finally {
                this.topicListenerId = null;
            }
        }
    }

    private void evictCurrentTenantDfa() {
        long tenantId = resolveTenantId();
        cacheEpoch.incrementAndGet();
        dfaCacheByTenant.remove(tenantId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cacheEpoch.incrementAndGet();
                    dfaCacheByTenant.remove(tenantId);
                    publishClusterEvict(tenantId);
                }
            });
        } else {
            publishClusterEvict(tenantId);
        }
    }

    private void subscribeClusterEvictTopic() {
        if (redissonClient == null || redissonClient.isShutdown()) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_SENSITIVE_EVICT_TOPIC, StringCodec.INSTANCE);
            this.topicListenerId = topic.addListener(String.class, (channel, msg) -> handleClusterEvictMessage(msg));
        } catch (Exception ex) {
            log.warn("Cluster sensitive-word DFA eviction subscription skipped: {}", ex.getMessage());
        }
    }

    private void publishClusterEvict(long tenantId) {
        if (redissonClient == null || redissonClient.isShutdown()) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_SENSITIVE_EVICT_TOPIC, StringCodec.INSTANCE);
            topic.publish(nodeInstanceId + "|" + tenantId);
        } catch (Exception ex) {
            log.debug("Cluster sensitive-word DFA evict broadcast skipped: {}", ex.getMessage());
        }
    }

    void handleClusterEvictMessage(String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        int sep = message.indexOf('|');
        if (sep <= 0 || sep >= message.length() - 1) {
            return;
        }
        String senderId = message.substring(0, sep);
        if (nodeInstanceId.equals(senderId)) {
            return;
        }
        String tenantPart = message.substring(sep + 1).trim();
        try {
            long tenantId = Long.parseLong(tenantPart);
            cacheEpoch.incrementAndGet();
            dfaCacheByTenant.remove(tenantId);
        } catch (NumberFormatException ignored) {
            cacheEpoch.incrementAndGet();
            dfaCacheByTenant.clear();
        }
    }

    private DfaTrie getOrLoadTrie(long tenantId) {
        DfaTrie cached = dfaCacheByTenant.get(tenantId);
        if (cached != null) {
            return cached;
        }
        ReentrantLock lock = tenantLoadLocks.computeIfAbsent(tenantId, k -> new ReentrantLock());
        lock.lock();
        try {
            cached = dfaCacheByTenant.get(tenantId);
            if (cached != null) {
                return cached;
            }
            long epochBefore = cacheEpoch.get();
            DfaTrie loaded = buildTrieForTenant(tenantId);
            if (cacheEpoch.get() == epochBefore) {
                dfaCacheByTenant.put(tenantId, loaded);
            }
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    private DfaTrie buildTrieForTenant(Long tenantId) {
        List<InfraSensitiveWordEntity> activeWords = TenantContext.executeAsTenant(tenantId, () ->
                wordMapper.selectList(new LambdaQueryWrapper<InfraSensitiveWordEntity>()
                        .eq(InfraSensitiveWordEntity::getStatus, "ACTIVE")));
        return DfaTrie.compile(activeWords);
    }

    private long resolveTenantId() {
        if (operatorContextProvider != null && operatorContextProvider.currentTenantId() != null) {
            return operatorContextProvider.currentTenantId();
        }
        return TenantContext.getTenantId();
    }

    private String normalizeActionType(String raw) {
        String normalized = normalizeUpper(raw, "REPLACE");
        if (!ALLOWED_ACTIONS.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的敏感词策略: " + raw + "（允许: REPLACE / BLOCK）");
        }
        return normalized;
    }

    private String normalizeStatus(String raw, String fallback) {
        String normalized = normalizeUpper(raw, fallback);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的敏感词状态: " + raw + "（允许: ACTIVE / DISABLED）");
        }
        return normalized;
    }

    private String resolveReplacement(String raw) {
        return (raw == null || raw.isBlank()) ? DEFAULT_REPLACEMENT : raw.trim();
    }

    private String normalizeUpper(String raw, String fallback) {
        return (raw == null || raw.isBlank()) ? fallback : raw.trim().toUpperCase(Locale.ROOT);
    }

    private SensitiveWordSummary toSummary(InfraSensitiveWordEntity e) {
        return new SensitiveWordSummary(
                e.getId(),
                e.getWord(),
                e.getCategory(),
                e.getActionType(),
                e.getReplacement(),
                e.getStatus(),
                e.getRemark(),
                e.getUpdatedAt()
        );
    }

    /**
     * 敏感词词条摘要视图。
     */
    public record SensitiveWordSummary(
            Long id,
            String word,
            String category,
            String actionType,
            String replacement,
            String status,
            String remark,
            LocalDateTime updatedAt
    ) {
    }

    /**
     * 保存敏感词命令对象。
     */
    public record SaveSensitiveWordCommand(
            String word,
            String category,
            String actionType,
            String replacement,
            String status,
            String remark
    ) {
    }

    /**
     * 不可变 DFA 字典树（支持最长前缀贪婪匹配与 ASCII 大小写无关匹配，线程安全零锁读取）。
     */
    static final class DfaTrie {

        private static final DfaTrie EMPTY = new DfaTrie(new Node(), 0);

        private final Node root;
        private final int maxWordLength;

        private DfaTrie(Node root, int maxWordLength) {
            this.root = root;
            this.maxWordLength = maxWordLength;
        }

        int maxWordLength() {
            return maxWordLength;
        }

        static DfaTrie compile(List<InfraSensitiveWordEntity> entities) {
            if (entities == null || entities.isEmpty()) {
                return EMPTY;
            }
            Node root = new Node();
            boolean hasAny = false;
            int longest = 0;
            for (InfraSensitiveWordEntity entity : entities) {
                if (entity == null || entity.getWord() == null || entity.getWord().isBlank()) {
                    continue;
                }
                String word = entity.getWord().trim();
                String action = entity.getActionType() == null ? "REPLACE" : entity.getActionType().trim();
                String replacement = (entity.getReplacement() == null || entity.getReplacement().isBlank())
                        ? DEFAULT_REPLACEMENT : entity.getReplacement();
                Node current = root;
                for (int i = 0; i < word.length(); i++) {
                    char ch = normalizeChar(word.charAt(i));
                    current = current.children.computeIfAbsent(ch, k -> new Node());
                }
                WordRule candidate = new WordRule(word, "BLOCK".equalsIgnoreCase(action), replacement);
                // 若历史数据存在同词不同大小写记录，BLOCK 严格优于 REPLACE，绝不因加载顺序降级阻断策略
                if (current.rule == null || !current.rule.block() || candidate.block()) {
                    current.rule = candidate;
                }
                if (word.length() > longest) {
                    longest = word.length();
                }
                hasAny = true;
            }
            return hasAny ? new DfaTrie(root, longest) : EMPTY;
        }

        SensitiveCheckResult inspect(String text) {
            if (root.children.isEmpty()) {
                return SensitiveCheckResult.clean(text);
            }
            int length = text.length();
            Set<String> matchedWords = null;
            boolean blocked = false;
            StringBuilder sanitized = null;

            int i = 0;
            while (i < length) {
                Node current = root;
                WordRule longestRule = null;
                int longestEnd = -1;
                WordRule prefixBlockRule = null;

                for (int j = i; j < length; j++) {
                    Node next = current.children.get(normalizeChar(text.charAt(j)));
                    if (next == null) {
                        break;
                    }
                    current = next;
                    if (current.rule != null) {
                        longestRule = current.rule;
                        longestEnd = j;
                        if (current.rule.block() && prefixBlockRule == null) {
                            prefixBlockRule = current.rule;
                        }
                    }
                }

                if (longestRule != null) {
                    if (matchedWords == null) {
                        matchedWords = new LinkedHashSet<>();
                        sanitized = new StringBuilder(length);
                        sanitized.append(text, 0, i);
                    }
                    // 即使更长前缀命中 REPLACE 规则，也不得静默覆盖内部已触发的 BLOCK 阻断词；
                    // 若最长匹配本身已是 BLOCK 规则，则直接采用最长阻断词，避免把同一词前缀重复计入命中列表
                    if (!longestRule.block() && prefixBlockRule != null) {
                        matchedWords.add(prefixBlockRule.word());
                        blocked = true;
                    }
                    matchedWords.add(longestRule.word());
                    if (longestRule.block()) {
                        blocked = true;
                    }
                    // 检查被 REPLACE 跨过的内部起始位置是否交错命中 BLOCK 敏感词，防止通过拼接替换词绕过阻断
                    if (!blocked) {
                        for (int k = i + 1; k <= longestEnd; k++) {
                            WordRule innerBlock = findBlockRuleAt(text, k);
                            if (innerBlock != null) {
                                matchedWords.add(innerBlock.word());
                                blocked = true;
                                break;
                            }
                        }
                    }
                    sanitized.append(longestRule.replacement());
                    i = longestEnd + 1;
                } else {
                    if (sanitized != null) {
                        sanitized.append(text.charAt(i));
                    }
                    i++;
                }
            }

            if (matchedWords == null) {
                return SensitiveCheckResult.clean(text);
            }
            return new SensitiveCheckResult(new ArrayList<>(matchedWords), blocked, sanitized.toString());
        }

        private WordRule findBlockRuleAt(String text, int start) {
            Node current = root;
            for (int j = start; j < text.length(); j++) {
                Node next = current.children.get(normalizeChar(text.charAt(j)));
                if (next == null) {
                    break;
                }
                current = next;
                if (current.rule != null && current.rule.block()) {
                    return current.rule;
                }
            }
            return null;
        }

        private static char normalizeChar(char ch) {
            if (ch >= 'A' && ch <= 'Z') {
                return (char) (ch + ('a' - 'A'));
            }
            return ch;
        }

        private static final class Node {
            private final Map<Character, Node> children = new HashMap<>(4);
            private WordRule rule;
        }

        private record WordRule(String word, boolean block, String replacement) {
        }
    }
}
