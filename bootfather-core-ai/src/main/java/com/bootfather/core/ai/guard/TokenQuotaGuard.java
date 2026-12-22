package com.bootfather.core.ai.guard;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.ai.domain.AiQuotaPolicyEntity;
import com.bootfather.core.ai.mapper.AiQuotaPolicyMapper;
import com.bootfather.core.ai.mapper.AiUsageLedgerMapper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/**
 * 部门及租户级 AI Token 配额熔断护栏（优先级 30）。
 *
 * <p>同时校验部门专属配额策略（{@code department_id = currentDeptId}）与租户全局兜底配额
 * （{@code department_id = 0}）。当当日或当月累计用量叠加本次预估输入 Token 超出限额时，
 * 直接返回 HTTP 429 {@code AI0101}，防止单部门异常循环调用打爆企业 API 预算。</p>
 */
@Component
public class TokenQuotaGuard implements AiGuardInterceptor {

    private static final long TENANT_GLOBAL_DEPT_ID = 0L;

    private final AiQuotaPolicyMapper quotaPolicyMapper;
    private final AiUsageLedgerMapper usageLedgerMapper;

    public TokenQuotaGuard(AiQuotaPolicyMapper quotaPolicyMapper, AiUsageLedgerMapper usageLedgerMapper) {
        this.quotaPolicyMapper = quotaPolicyMapper;
        this.usageLedgerMapper = usageLedgerMapper;
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public void preExecute(AiGuardContext context) {
        LocalDate today = LocalDate.now();
        LocalDate monthStart = today.withDayOfMonth(1);
        long estimated = Math.max(1L, context.getEstimatedTokens());

        Long deptId = context.getDepartmentId();
        if (deptId != null && deptId > TENANT_GLOBAL_DEPT_ID) {
            AiQuotaPolicyEntity deptPolicy = findActivePolicy(deptId);
            if (deptPolicy != null) {
                long deptToday = usageLedgerMapper.sumDepartmentTokensOnDate(deptId, today);
                enforceLimit(context, "部门[" + deptId + "]日", deptToday, estimated, deptPolicy.getDailyTokenLimit());

                long deptMonth = usageLedgerMapper.sumDepartmentTokensBetween(deptId, monthStart, today);
                enforceLimit(context, "部门[" + deptId + "]月", deptMonth, estimated, deptPolicy.getMonthlyTokenLimit());
            }
        }

        AiQuotaPolicyEntity tenantPolicy = findActivePolicy(TENANT_GLOBAL_DEPT_ID);
        if (tenantPolicy != null) {
            long tenantToday = usageLedgerMapper.sumTenantTokensOnDate(today);
            enforceLimit(context, "租户全局日", tenantToday, estimated, tenantPolicy.getDailyTokenLimit());

            long tenantMonth = usageLedgerMapper.sumTenantTokensBetween(monthStart, today);
            enforceLimit(context, "租户全局月", tenantMonth, estimated, tenantPolicy.getMonthlyTokenLimit());
        }

        context.addDecision("TOKEN_QUOTA:PASS");
    }

    private AiQuotaPolicyEntity findActivePolicy(Long departmentId) {
        Page<AiQuotaPolicyEntity> page = quotaPolicyMapper.selectPage(
                new Page<>(1, 1, false),
                new LambdaQueryWrapper<AiQuotaPolicyEntity>()
                        .eq(AiQuotaPolicyEntity::getDepartmentId, departmentId)
                        .eq(AiQuotaPolicyEntity::getEnabled, 1));
        if (page != null && page.getRecords() != null && !page.getRecords().isEmpty()) {
            return page.getRecords().get(0);
        }
        return null;
    }

    private void enforceLimit(AiGuardContext context, String scopeLabel, long used, long estimated, Long limit) {
        if (limit == null || limit <= 0L) {
            return;
        }
        if (used >= limit || used + estimated > limit) {
            context.addDecision("TOKEN_QUOTA:EXCEEDED(" + scopeLabel + ":" + used + "/" + limit + ")");
            throw new BootFatherException(
                    StandardErrorCode.AI_QUOTA_EXCEEDED,
                    scopeLabel + " Token 配额已用尽（已用 " + used + "，本次预估 " + estimated + "，限额 " + limit + "）");
        }
    }
}
