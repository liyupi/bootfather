package com.bootfather.core.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.domain.AiUsageLedgerEntity;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * AI Token 用量账本 Mapper（{@code bf_ai_usage_ledger}）。
 *
 * <p>说明：所有 {@code @Select} 聚合语句均受 MyBatis-Plus {@code TenantLineInnerInterceptor} 自动追加
 * {@code tenant_id} 隔离条件，天然保证多租户间用量核算互不串扰。</p>
 */
@Mapper
public interface AiUsageLedgerMapper extends BaseMapper<AiUsageLedgerEntity> {

    @Select("SELECT COALESCE(SUM(total_tokens), 0) FROM bf_ai_usage_ledger WHERE usage_date = #{usageDate}")
    long sumTenantTokensOnDate(@Param("usageDate") LocalDate usageDate);

    @Select("SELECT COALESCE(SUM(total_tokens), 0) FROM bf_ai_usage_ledger "
            + "WHERE usage_date >= #{startDate} AND usage_date <= #{endDate}")
    long sumTenantTokensBetween(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    @Select("SELECT COALESCE(SUM(total_tokens), 0) FROM bf_ai_usage_ledger "
            + "WHERE department_id = #{departmentId} AND usage_date = #{usageDate}")
    long sumDepartmentTokensOnDate(@Param("departmentId") Long departmentId, @Param("usageDate") LocalDate usageDate);

    @Select("SELECT COALESCE(SUM(total_tokens), 0) FROM bf_ai_usage_ledger "
            + "WHERE department_id = #{departmentId} AND usage_date >= #{startDate} AND usage_date <= #{endDate}")
    long sumDepartmentTokensBetween(@Param("departmentId") Long departmentId,
                                    @Param("startDate") LocalDate startDate,
                                    @Param("endDate") LocalDate endDate);

    @Select("""
            SELECT COUNT(*) AS requestCount,
                   COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens,
                   COALESCE(SUM(total_tokens), 0) AS totalTokens
            FROM bf_ai_usage_ledger
            """)
    UsageTotalsRow aggregateTotals();

    @Select("""
            SELECT department_id AS departmentId,
                   COUNT(*) AS requestCount,
                   COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens,
                   COALESCE(SUM(total_tokens), 0) AS totalTokens
            FROM bf_ai_usage_ledger
            GROUP BY department_id
            ORDER BY totalTokens DESC
            """)
    List<DepartmentUsageRow> aggregateByDepartment();

    @Select("""
            SELECT provider_code AS providerCode,
                   model_name AS modelName,
                   COUNT(*) AS requestCount,
                   COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens,
                   COALESCE(SUM(total_tokens), 0) AS totalTokens
            FROM bf_ai_usage_ledger
            GROUP BY provider_code, model_name
            ORDER BY totalTokens DESC
            """)
    List<ModelUsageRow> aggregateByModel();

    @Select("""
            SELECT usage_date AS usageDate,
                   provider_code AS providerCode,
                   COUNT(*) AS requestCount,
                   COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
                   COALESCE(SUM(completion_tokens), 0) AS completionTokens,
                   COALESCE(SUM(total_tokens), 0) AS totalTokens
            FROM bf_ai_usage_ledger
            WHERE usage_date >= #{startDate} AND usage_date <= #{endDate}
            GROUP BY usage_date, provider_code
            ORDER BY usage_date ASC
            """)
    List<DailyProviderUsageRow> aggregateDailyByProvider(@Param("startDate") LocalDate startDate,
                                                         @Param("endDate") LocalDate endDate);

    /** 总量聚合投影。 */
    class UsageTotalsRow {
        private Long requestCount;
        private Long promptTokens;
        private Long completionTokens;
        private Long totalTokens;

        public Long getRequestCount() {
            return requestCount;
        }

        public void setRequestCount(Long requestCount) {
            this.requestCount = requestCount;
        }

        public Long getPromptTokens() {
            return promptTokens;
        }

        public void setPromptTokens(Long promptTokens) {
            this.promptTokens = promptTokens;
        }

        public Long getCompletionTokens() {
            return completionTokens;
        }

        public void setCompletionTokens(Long completionTokens) {
            this.completionTokens = completionTokens;
        }

        public Long getTotalTokens() {
            return totalTokens;
        }

        public void setTotalTokens(Long totalTokens) {
            this.totalTokens = totalTokens;
        }
    }

    /** 部门维度聚合投影。 */
    class DepartmentUsageRow extends UsageTotalsRow {
        private Long departmentId;

        public Long getDepartmentId() {
            return departmentId;
        }

        public void setDepartmentId(Long departmentId) {
            this.departmentId = departmentId;
        }
    }

    /** 模型维度聚合投影。 */
    class ModelUsageRow extends UsageTotalsRow {
        private String providerCode;
        private String modelName;

        public String getProviderCode() {
            return providerCode;
        }

        public void setProviderCode(String providerCode) {
            this.providerCode = providerCode;
        }

        public String getModelName() {
            return modelName;
        }

        public void setModelName(String modelName) {
            this.modelName = modelName;
        }
    }

    /** 按日与提供方维度趋势聚合投影。 */
    class DailyProviderUsageRow extends UsageTotalsRow {
        private LocalDate usageDate;
        private String providerCode;

        public LocalDate getUsageDate() {
            return usageDate;
        }

        public void setUsageDate(LocalDate usageDate) {
            this.usageDate = usageDate;
        }

        public String getProviderCode() {
            return providerCode;
        }

        public void setProviderCode(String providerCode) {
            this.providerCode = providerCode;
        }
    }
}
