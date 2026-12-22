package com.bootfather.core.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.ai.domain.AiEventLogEntity;
import com.bootfather.core.ai.domain.AiProviderEntity;
import com.bootfather.core.ai.domain.AiQuotaPolicyEntity;
import com.bootfather.core.ai.mapper.AiEventLogMapper;
import com.bootfather.core.ai.mapper.AiProviderMapper;
import com.bootfather.core.ai.mapper.AiQuotaPolicyMapper;
import com.bootfather.core.ai.mapper.AiUsageLedgerMapper;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * AI 审计事件流、部门配额策略与 Token 用量统计治理服务。
 */
@Service
public class AiGovernanceService {

    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000L);

    private final AiEventLogMapper eventLogMapper;
    private final AiQuotaPolicyMapper quotaPolicyMapper;
    private final AiUsageLedgerMapper usageLedgerMapper;
    private final ObjectProvider<AiProviderMapper> providerMapperProvider;

    public AiGovernanceService(AiEventLogMapper eventLogMapper,
                               AiQuotaPolicyMapper quotaPolicyMapper,
                               AiUsageLedgerMapper usageLedgerMapper) {
        this(eventLogMapper, quotaPolicyMapper, usageLedgerMapper, null);
    }

    @Autowired
    public AiGovernanceService(AiEventLogMapper eventLogMapper,
                               AiQuotaPolicyMapper quotaPolicyMapper,
                               AiUsageLedgerMapper usageLedgerMapper,
                               ObjectProvider<AiProviderMapper> providerMapperProvider) {
        this.eventLogMapper = eventLogMapper;
        this.quotaPolicyMapper = quotaPolicyMapper;
        this.usageLedgerMapper = usageLedgerMapper;
        this.providerMapperProvider = providerMapperProvider;
    }

    public PageResult<AiEventLogView> pageEvents(PageQuery query, String status, String providerCode) {
        LambdaQueryWrapper<AiEventLogEntity> wrapper = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            wrapper.eq(AiEventLogEntity::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (providerCode != null && !providerCode.isBlank()) {
            wrapper.eq(AiEventLogEntity::getProviderCode, providerCode.trim());
        }
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(AiEventLogEntity::getUsername, kw)
                    .or().like(AiEventLogEntity::getTraceId, kw)
                    .or().like(AiEventLogEntity::getProviderCode, kw)
                    .or().like(AiEventLogEntity::getModelName, kw)
                    .or().like(AiEventLogEntity::getSanitizedInput, kw));
        }
        wrapper.orderByDesc(AiEventLogEntity::getCreatedAt, AiEventLogEntity::getId);
        return PageResult.from(
                eventLogMapper.selectPage(new Page<>(query.getPage(), query.getPageSize()), wrapper),
                this::toEventView);
    }

    public List<AiQuotaPolicyView> listQuotas() {
        return quotaPolicyMapper.selectList(new LambdaQueryWrapper<AiQuotaPolicyEntity>()
                        .orderByAsc(AiQuotaPolicyEntity::getDepartmentId, AiQuotaPolicyEntity::getId))
                .stream()
                .map(this::toQuotaView)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public AiQuotaPolicyView createQuota(SaveQuotaCommand command) {
        long departmentId = command.departmentId() == null ? 0L : command.departmentId();
        if (departmentId < 0L) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "departmentId 不能为负数");
        }
        Long dup = quotaPolicyMapper.selectCount(new LambdaQueryWrapper<AiQuotaPolicyEntity>()
                .eq(AiQuotaPolicyEntity::getDepartmentId, departmentId));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "该部门已存在配额策略，请直接编辑: departmentId=" + departmentId);
        }

        AiQuotaPolicyEntity entity = new AiQuotaPolicyEntity();
        entity.setDepartmentId(departmentId);
        entity.setDailyTokenLimit(normalizeLimit(command.dailyTokenLimit(), 500_000L));
        entity.setMonthlyTokenLimit(normalizeLimit(command.monthlyTokenLimit(), 10_000_000L));
        entity.setEnabled(Boolean.FALSE.equals(command.enabled()) ? 0 : 1);
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        quotaPolicyMapper.insert(entity);
        return toQuotaView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public AiQuotaPolicyView updateQuota(Long id, SaveQuotaCommand command) {
        AiQuotaPolicyEntity entity = quotaPolicyMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "AI 配额策略不存在: " + id);
        }
        if (command.dailyTokenLimit() != null) {
            entity.setDailyTokenLimit(Math.max(0L, command.dailyTokenLimit()));
        }
        if (command.monthlyTokenLimit() != null) {
            entity.setMonthlyTokenLimit(Math.max(0L, command.monthlyTokenLimit()));
        }
        if (command.enabled() != null) {
            entity.setEnabled(command.enabled() ? 1 : 0);
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        quotaPolicyMapper.updateById(entity);
        return toQuotaView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteQuota(Long id) {
        AiQuotaPolicyEntity entity = quotaPolicyMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "AI 配额策略不存在: " + id);
        }
        quotaPolicyMapper.deleteById(id);
    }

    /**
     * 通过数据库侧 {@code SUM / COUNT / GROUP BY} SQL 聚合汇总当前租户 AI 用量总览与估算人民币成本（杜绝全表 OOM）。
     *
     * @return 用量总览视图
     */
    public AiUsageSummaryView getUsageSummary() {
        LocalDate today = LocalDate.now();
        LocalDate monthStart = today.withDayOfMonth(1);

        AiUsageLedgerMapper.UsageTotalsRow totals = usageLedgerMapper.aggregateTotals();
        long totalRequests = totals == null ? 0L : safeLong(totals.getRequestCount());
        long totalPrompt = totals == null ? 0L : safeLong(totals.getPromptTokens());
        long totalCompletion = totals == null ? 0L : safeLong(totals.getCompletionTokens());
        long totalTokens = totals == null ? 0L : safeLong(totals.getTotalTokens());
        long todayTokens = usageLedgerMapper.sumTenantTokensOnDate(today);
        long monthTokens = usageLedgerMapper.sumTenantTokensBetween(monthStart, today);

        List<AiUsageLedgerMapper.DepartmentUsageRow> deptRows = usageLedgerMapper.aggregateByDepartment();
        List<DepartmentUsageItem> byDepartment = (deptRows == null ? List.<DepartmentUsageItem>of()
                : deptRows.stream()
                .map(row -> new DepartmentUsageItem(
                        row.getDepartmentId() == null ? 0L : row.getDepartmentId(),
                        safeLong(row.getPromptTokens()),
                        safeLong(row.getCompletionTokens()),
                        safeLong(row.getTotalTokens()),
                        safeLong(row.getRequestCount()),
                        safeLong(row.getRequestCount())))
                .sorted(Comparator.comparingLong(DepartmentUsageItem::totalTokens).reversed())
                .toList());

        Map<String, ProviderPricePair> priceMap = loadProviderPriceMap();
        List<AiUsageLedgerMapper.ModelUsageRow> modelRows = usageLedgerMapper.aggregateByModel();
        BigDecimal totalEstimatedCostRmb = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        List<ModelUsageItem> byModel = new ArrayList<>();
        if (modelRows != null) {
            for (AiUsageLedgerMapper.ModelUsageRow row : modelRows) {
                String pCode = row.getProviderCode() == null ? "unknown" : row.getProviderCode();
                String mName = row.getModelName() == null ? "unknown" : row.getModelName();
                long prompt = safeLong(row.getPromptTokens());
                long completion = safeLong(row.getCompletionTokens());
                long tokens = safeLong(row.getTotalTokens());
                long reqs = safeLong(row.getRequestCount());
                BigDecimal costRmb = calculateCostRmb(priceMap, pCode, prompt, completion);
                totalEstimatedCostRmb = totalEstimatedCostRmb.add(costRmb);
                byModel.add(new ModelUsageItem(pCode, mName, prompt, completion, tokens, reqs, reqs, costRmb));
            }
        }
        byModel.sort(Comparator.comparingLong(ModelUsageItem::totalTokens).reversed());

        Long blockedCount = eventLogMapper.selectCount(new LambdaQueryWrapper<AiEventLogEntity>()
                .eq(AiEventLogEntity::getStatus, "BLOCKED"));
        long totalPiiRedactions = eventLogMapper.sumPiiRedactedCount();

        return new AiUsageSummaryView(
                totalRequests,
                totalPrompt,
                totalCompletion,
                totalTokens,
                todayTokens,
                monthTokens,
                blockedCount == null ? 0L : blockedCount,
                totalPiiRedactions,
                totalEstimatedCostRmb.setScale(4, RoundingMode.HALF_UP),
                byDepartment,
                byModel
        );
    }

    /**
     * 查询近 N 天（默认 7 天，范围 1..90）按日聚合的 Token 消耗与估算人民币成本趋势（连续补齐零消耗日期）。
     *
     * @param days 统计天数
     * @return 按日期升序排列的每日用量与成本趋势列表
     */
    public List<DailyUsageTrendItem> getUsageTrend(Integer days) {
        int safeDays = (days == null || days <= 0) ? 7 : Math.min(90, days);
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(safeDays - 1L);

        Map<String, ProviderPricePair> priceMap = loadProviderPriceMap();
        List<AiUsageLedgerMapper.DailyProviderUsageRow> rows =
                usageLedgerMapper.aggregateDailyByProvider(startDate, endDate);

        Map<LocalDate, MutableDailyTrend> buckets = new LinkedHashMap<>();
        for (int i = 0; i < safeDays; i++) {
            LocalDate day = startDate.plusDays(i);
            buckets.put(day, new MutableDailyTrend(day));
        }
        if (rows != null) {
            for (AiUsageLedgerMapper.DailyProviderUsageRow row : rows) {
                if (row == null || row.getUsageDate() == null) {
                    continue;
                }
                MutableDailyTrend bucket = buckets.get(row.getUsageDate());
                if (bucket == null) {
                    continue;
                }
                long prompt = safeLong(row.getPromptTokens());
                long completion = safeLong(row.getCompletionTokens());
                long total = safeLong(row.getTotalTokens());
                long reqs = safeLong(row.getRequestCount());
                BigDecimal cost = calculateCostRmb(priceMap, row.getProviderCode(), prompt, completion);
                bucket.add(reqs, prompt, completion, total, cost);
            }
        }
        return buckets.values().stream()
                .map(b -> new DailyUsageTrendItem(
                        b.date.toString(),
                        b.requestCount,
                        b.promptTokens,
                        b.completionTokens,
                        b.totalTokens,
                        b.estimatedCostRmb.setScale(4, RoundingMode.HALF_UP)))
                .toList();
    }

    private Map<String, ProviderPricePair> loadProviderPriceMap() {
        Map<String, ProviderPricePair> map = new HashMap<>();
        AiProviderMapper providerMapper = providerMapperProvider == null
                ? null : providerMapperProvider.getIfAvailable();
        if (providerMapper == null) {
            return map;
        }
        List<AiProviderEntity> providers = providerMapper.selectList(new LambdaQueryWrapper<>());
        if (providers == null) {
            return map;
        }
        for (AiProviderEntity entity : providers) {
            if (entity.getProviderCode() == null) {
                continue;
            }
            BigDecimal inPrice = entity.getInputPricePer1m() == null ? BigDecimal.ZERO : entity.getInputPricePer1m();
            BigDecimal outPrice = entity.getOutputPricePer1m() == null ? BigDecimal.ZERO : entity.getOutputPricePer1m();
            ProviderPricePair pair = new ProviderPricePair(inPrice, outPrice);
            map.put(entity.getProviderCode().trim().toLowerCase(Locale.ROOT), pair);
            if (entity.getProviderType() != null && !entity.getProviderType().isBlank()) {
                map.putIfAbsent(entity.getProviderType().trim().toLowerCase(Locale.ROOT), pair);
            }
        }
        return map;
    }

    private BigDecimal calculateCostRmb(Map<String, ProviderPricePair> priceMap,
                                        String providerCode,
                                        long promptTokens,
                                        long completionTokens) {
        if (providerCode == null || providerCode.isBlank() || priceMap.isEmpty()) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        String key = providerCode.trim().toLowerCase(Locale.ROOT);
        ProviderPricePair pair = priceMap.get(key);
        if (pair == null) {
            int dash = key.indexOf('-');
            if (dash > 0) {
                pair = priceMap.get(key.substring(0, dash));
            }
        }
        if (pair == null) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        BigDecimal inputCost = BigDecimal.valueOf(promptTokens).multiply(pair.inputPricePer1m())
                .divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
        BigDecimal outputCost = BigDecimal.valueOf(completionTokens).multiply(pair.outputPricePer1m())
                .divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
        return inputCost.add(outputCost).setScale(4, RoundingMode.HALF_UP);
    }

    private long safeLong(Long value) {
        return value == null ? 0L : value;
    }

    private long normalizeLimit(Long value, long defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        return Math.max(0L, value);
    }

    private AiEventLogView toEventView(AiEventLogEntity e) {
        return new AiEventLogView(
                e.getId(),
                e.getTraceId(),
                e.getConversationId(),
                e.getUserId(),
                e.getUsername(),
                e.getDepartmentId(),
                e.getProviderCode(),
                e.getModelName(),
                e.getSanitizedInput(),
                e.getModelOutput(),
                e.getGuardSummary(),
                e.getPiiRedactedCount() == null ? 0 : e.getPiiRedactedCount(),
                e.getPromptTokens() == null ? 0 : e.getPromptTokens(),
                e.getCompletionTokens() == null ? 0 : e.getCompletionTokens(),
                e.getTotalTokens() == null ? 0 : e.getTotalTokens(),
                e.getLatencyMs() == null ? 0L : e.getLatencyMs(),
                e.getStatus(),
                e.getErrorMessage(),
                e.getFallbackUsed() != null && e.getFallbackUsed() == 1,
                e.getCreatedAt()
        );
    }

    private AiQuotaPolicyView toQuotaView(AiQuotaPolicyEntity e) {
        return new AiQuotaPolicyView(
                e.getId(),
                e.getDepartmentId(),
                e.getDailyTokenLimit(),
                e.getMonthlyTokenLimit(),
                e.getEnabled() != null && e.getEnabled() == 1,
                e.getRemark(),
                e.getCreatedAt(),
                e.getUpdatedAt()
        );
    }

    private record ProviderPricePair(BigDecimal inputPricePer1m, BigDecimal outputPricePer1m) {
    }

    private static final class MutableDailyTrend {
        private final LocalDate date;
        private long requestCount;
        private long promptTokens;
        private long completionTokens;
        private long totalTokens;
        private BigDecimal estimatedCostRmb = BigDecimal.ZERO;

        MutableDailyTrend(LocalDate date) {
            this.date = date;
        }

        void add(long reqs, long prompt, long completion, long total, BigDecimal cost) {
            this.requestCount += reqs;
            this.promptTokens += prompt;
            this.completionTokens += completion;
            this.totalTokens += total;
            this.estimatedCostRmb = this.estimatedCostRmb.add(cost);
        }
    }

    public record SaveQuotaCommand(
            Long departmentId,
            Long dailyTokenLimit,
            Long monthlyTokenLimit,
            Boolean enabled,
            String remark
    ) {
    }

    public record AiQuotaPolicyView(
            Long id,
            Long departmentId,
            Long dailyTokenLimit,
            Long monthlyTokenLimit,
            boolean enabled,
            String remark,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record AiEventLogView(
            Long id,
            String traceId,
            Long conversationId,
            Long userId,
            String username,
            Long departmentId,
            String providerCode,
            String modelName,
            String sanitizedInput,
            String modelOutput,
            String guardSummary,
            int piiRedactedCount,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            long latencyMs,
            String status,
            String errorMessage,
            boolean fallbackUsed,
            LocalDateTime createdAt
    ) {
    }

    public record DepartmentUsageItem(
            Long departmentId,
            long promptTokens,
            long completionTokens,
            long totalTokens,
            long requests,
            long requestCount
    ) {
    }

    public record ModelUsageItem(
            String providerCode,
            String modelName,
            long promptTokens,
            long completionTokens,
            long totalTokens,
            long requests,
            long requestCount,
            BigDecimal estimatedCostRmb
    ) {
    }

    public record AiUsageSummaryView(
            long totalRequests,
            long totalPromptTokens,
            long totalCompletionTokens,
            long totalTokens,
            long todayTokens,
            long monthTokens,
            long totalBlockedEvents,
            long totalPiiRedactions,
            BigDecimal totalEstimatedCostRmb,
            List<DepartmentUsageItem> byDepartment,
            List<ModelUsageItem> byModel
    ) {
    }

    public record DailyUsageTrendItem(
            String date,
            long requestCount,
            long promptTokens,
            long completionTokens,
            long totalTokens,
            BigDecimal estimatedCostRmb
    ) {
    }
}
