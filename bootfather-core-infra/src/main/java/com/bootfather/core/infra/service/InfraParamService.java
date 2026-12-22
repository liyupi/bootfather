package com.bootfather.core.infra.service;

import cn.idev.excel.FastExcel;
import cn.idev.excel.context.AnalysisContext;
import cn.idev.excel.read.listener.ReadListener;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.excel.ExcelCellSecurity;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.framework.seam.RuntimeParamSeam;
import com.bootfather.core.infra.domain.InfraParamEntity;
import com.bootfather.core.infra.excel.InfraParamExcelRow;
import com.bootfather.core.infra.mapper.InfraParamMapper;
import com.bootfather.core.tenant.context.TenantContext;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 系统动态参数管理、L1+L2 多级缓存读取与 FastExcel 批量导入导出服务（按当前活跃租户自动隔离）。
 */
@Service
public class InfraParamService implements RuntimeParamSeam {

    private static final Duration PARAM_CACHE_TTL = Duration.ofMinutes(15);
    private static final int MAX_IMPORT_ROWS = 5_000;

    private final InfraParamMapper paramMapper;
    private final MultiLevelCacheService cacheService;
    private final OperatorContextProvider operatorContextProvider;

    /**
     * 单元测试便捷构造器（无缓存直连模式）。
     *
     * @param paramMapper 参数 Mapper
     */
    public InfraParamService(InfraParamMapper paramMapper) {
        this(paramMapper, null, null);
    }

    /**
     * Spring 自动装配构造器，接入 {@link MultiLevelCacheService} 多级缓存。
     *
     * @param paramMapper      参数 Mapper
     * @param cacheProvider    可选多级缓存提供器
     * @param operatorProvider 可选租户上下文提供器
     */
    @Autowired
    public InfraParamService(
            InfraParamMapper paramMapper,
            ObjectProvider<MultiLevelCacheService> cacheProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider) {
        this.paramMapper = paramMapper;
        this.cacheService = cacheProvider != null ? cacheProvider.getIfAvailable() : null;
        this.operatorContextProvider = operatorProvider != null ? operatorProvider.getIfAvailable() : null;
    }

    /**
     * 按参数键读取当前租户运行时参数值（优先命中 L1 Caffeine + L2 Redisson 多级缓存，支持免重启热生效）。
     *
     * @param paramKey 参数键
     * @return 参数值（未配置时返回空）
     */
    @Override
    public Optional<String> findValue(String paramKey) {
        if (paramKey == null || paramKey.isBlank()) {
            return Optional.empty();
        }
        String trimmedKey = paramKey.trim();
        CachedParamValue resolved;
        if (cacheService != null) {
            String cacheKey = paramCacheKey(resolveTenantId(), trimmedKey);
            resolved = cacheService.getOrLoad(
                    cacheKey,
                    CachedParamValue.class,
                    PARAM_CACHE_TTL,
                    () -> loadParamFromDb(trimmedKey));
        } else {
            resolved = loadParamFromDb(trimmedKey);
        }
        return (resolved != null && resolved.found() && resolved.value() != null)
                ? Optional.of(resolved.value()) : Optional.empty();
    }

    /**
     * 高性能按参数键读取当前租户参数值（自动走 L1 Caffeine + L2 Redisson 多级缓存，不存在时返回默认值）。
     *
     * @param key          参数键
     * @param defaultValue 未配置时的兜底默认值
     * @return 参数值或默认值
     */
    public String getValue(String key, String defaultValue) {
        return findValue(key).orElse(defaultValue);
    }

    public PageResult<ParamSummary> pageParams(PageQuery query, String category) {
        LambdaQueryWrapper<InfraParamEntity> wrapper = new LambdaQueryWrapper<>();
        if (category != null && !category.isBlank()) {
            wrapper.eq(InfraParamEntity::getCategory, category.trim().toUpperCase(Locale.ROOT));
        }
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(InfraParamEntity::getParamKey, kw)
                    .or().like(InfraParamEntity::getParamName, kw)
                    .or().like(InfraParamEntity::getParamValue, kw));
        }
        wrapper.orderByAsc(InfraParamEntity::getCategory, InfraParamEntity::getParamKey);
        Page<InfraParamEntity> page = paramMapper.selectPage(
                new Page<>(query.getPage(), query.getPageSize()), wrapper);
        return PageResult.from(page, this::toSummary);
    }

    public List<ParamSummary> listAllParams() {
        return paramMapper.selectList(new LambdaQueryWrapper<InfraParamEntity>()
                        .orderByAsc(InfraParamEntity::getCategory, InfraParamEntity::getParamKey))
                .stream()
                .map(this::toSummary)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public ParamSummary createParam(SaveParamCommand command) {
        String key = command.paramKey().trim();
        Long dup = paramMapper.selectCount(new LambdaQueryWrapper<InfraParamEntity>()
                .eq(InfraParamEntity::getParamKey, key));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "参数键已存在: " + key);
        }
        InfraParamEntity entity = new InfraParamEntity();
        entity.setParamKey(key);
        entity.setParamName(command.paramName().trim());
        entity.setParamValue(command.paramValue() == null ? "" : command.paramValue());
        entity.setCategory(normalizeCategory(command.category()));
        boolean wantBuiltIn = Boolean.TRUE.equals(command.builtIn());
        if (wantBuiltIn) {
            AuthContextHelper.currentSubject().ifPresent(subject -> {
                if (!subject.isPlatformSuperAdmin()) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "仅平台级超级管理员允许创建受保护的内置参数");
                }
            });
        }
        entity.setBuiltIn(wantBuiltIn ? 1 : 0);
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        paramMapper.insert(entity);
        evictParamCache(key);
        return toSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public ParamSummary updateParam(Long id, SaveParamCommand command) {
        InfraParamEntity entity = paramMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "系统参数不存在: " + id);
        }
        entity.setParamName(command.paramName().trim());
        if (command.paramValue() != null) {
            entity.setParamValue(command.paramValue());
        }
        if (command.category() != null && !command.category().isBlank()) {
            entity.setCategory(normalizeCategory(command.category()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        paramMapper.updateById(entity);
        evictParamCache(entity.getParamKey());
        return toSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteParam(Long id) {
        InfraParamEntity entity = paramMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "系统参数不存在: " + id);
        }
        if (Integer.valueOf(1).equals(entity.getBuiltIn())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止删除平台内置参数: " + entity.getParamKey());
        }
        paramMapper.deleteById(id);
        evictParamCache(entity.getParamKey());
    }

    /**
     * 使用 FastExcel 将当前租户的全部参数导出为标准 {@code .xlsx} 字节数组。
     *
     * @return XLSX 文件二进制内容
     */
    public byte[] exportParamsToExcel() {
        List<InfraParamEntity> entities = paramMapper.selectList(
                new LambdaQueryWrapper<InfraParamEntity>()
                        .orderByAsc(InfraParamEntity::getCategory, InfraParamEntity::getParamKey));
        List<InfraParamExcelRow> rows = entities.stream()
                .map(e -> new InfraParamExcelRow(
                        ExcelCellSecurity.neutralizeFormula(e.getParamKey()),
                        ExcelCellSecurity.neutralizeFormula(e.getParamName()),
                        ExcelCellSecurity.neutralizeFormula(e.getParamValue()),
                        ExcelCellSecurity.neutralizeFormula(e.getCategory()),
                        ExcelCellSecurity.neutralizeFormula(e.getRemark())))
                .toList();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FastExcel.write(out, InfraParamExcelRow.class)
                .sheet("系统参数")
                .doWrite(rows);
        return out.toByteArray();
    }

    /**
     * 使用 FastExcel 解析上传的 {@code .xlsx} 流并按 {@code paramKey} 执行幂等新增或更新（Upsert）。
     *
     * @param inputStream XLSX 文件流
     * @return 导入统计结果
     */
    @Transactional(rollbackFor = Exception.class)
    public ImportResult importParamsFromExcel(InputStream inputStream) {
        List<InfraParamExcelRow> parsedRows = new ArrayList<>();
        try {
            FastExcel.read(inputStream, InfraParamExcelRow.class, new ReadListener<InfraParamExcelRow>() {
                @Override
                public void invoke(InfraParamExcelRow data, AnalysisContext context) {
                    if (data != null && data.getParamKey() != null && !data.getParamKey().isBlank()) {
                        if (parsedRows.size() >= MAX_IMPORT_ROWS) {
                            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                                    "单次导入系统参数不能超过 " + MAX_IMPORT_ROWS + " 条");
                        }
                        parsedRows.add(data);
                    }
                }

                @Override
                public void doAfterAllAnalysed(AnalysisContext context) {
                    // 收集完毕后统一在事务内执行幂等 Upsert
                }
            }).sheet().doRead();
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            if (ex.getCause() instanceof BootFatherException bfe) {
                throw bfe;
            }
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "解析 Excel 文件失败: " + ex.getMessage(), ex);
        }

        int created = 0;
        int updated = 0;
        java.util.Set<String> touchedKeys = new java.util.LinkedHashSet<>();
        for (InfraParamExcelRow row : parsedRows) {
            String key = row.getParamKey().trim();
            InfraParamEntity existing = paramMapper.selectOne(new LambdaQueryWrapper<InfraParamEntity>()
                    .eq(InfraParamEntity::getParamKey, key)
                    .last("LIMIT 1"));
            String resolvedName = (row.getParamName() == null || row.getParamName().isBlank())
                    ? key : row.getParamName().trim();
            String resolvedValue = row.getParamValue() == null ? "" : row.getParamValue();
            String resolvedCategory = normalizeCategory(row.getCategory());
            String resolvedRemark = row.getRemark() == null ? "" : row.getRemark().trim();

            if (existing != null) {
                existing.setParamName(resolvedName);
                existing.setParamValue(resolvedValue);
                existing.setCategory(resolvedCategory);
                existing.setRemark(resolvedRemark);
                paramMapper.updateById(existing);
                updated++;
            } else {
                InfraParamEntity fresh = new InfraParamEntity();
                fresh.setParamKey(key);
                fresh.setParamName(resolvedName);
                fresh.setParamValue(resolvedValue);
                fresh.setCategory(resolvedCategory);
                fresh.setBuiltIn(0);
                fresh.setRemark(resolvedRemark);
                paramMapper.insert(fresh);
                created++;
            }
            touchedKeys.add(key);
        }
        evictParamCachesBatch(touchedKeys);
        return new ImportResult(created, updated, created + updated);
    }

    private void evictParamCachesBatch(java.util.Collection<String> paramKeys) {
        if (cacheService == null || paramKeys == null || paramKeys.isEmpty()) {
            return;
        }
        long tenantId = resolveTenantId();
        List<String> cacheKeys = paramKeys.stream()
                .filter(k -> k != null && !k.isBlank())
                .map(k -> paramCacheKey(tenantId, k.trim()))
                .distinct()
                .toList();
        if (!cacheKeys.isEmpty()) {
            AfterCommitExecutor.runAfterCommit(() -> cacheKeys.forEach(cacheService::evict));
        }
    }

    private CachedParamValue loadParamFromDb(String key) {
        InfraParamEntity entity = paramMapper.selectOne(new LambdaQueryWrapper<InfraParamEntity>()
                .eq(InfraParamEntity::getParamKey, key)
                .last("LIMIT 1"));
        if (entity == null) {
            return new CachedParamValue(false, null);
        }
        return new CachedParamValue(true, entity.getParamValue());
    }

    private void evictParamCache(String paramKey) {
        if (cacheService != null && paramKey != null && !paramKey.isBlank()) {
            String key = paramCacheKey(resolveTenantId(), paramKey.trim());
            AfterCommitExecutor.runAfterCommit(() -> cacheService.evict(key));
        }
    }

    private long resolveTenantId() {
        if (operatorContextProvider != null && operatorContextProvider.currentTenantId() != null) {
            return operatorContextProvider.currentTenantId();
        }
        return TenantContext.getTenantId();
    }

    static String paramCacheKey(long tenantId, String paramKey) {
        return "infra:param:" + tenantId + ":" + paramKey;
    }

    private ParamSummary toSummary(InfraParamEntity e) {
        return new ParamSummary(
                e.getId(),
                e.getTenantId(),
                e.getParamKey(),
                e.getParamName(),
                e.getParamValue(),
                e.getCategory(),
                Integer.valueOf(1).equals(e.getBuiltIn()),
                e.getRemark(),
                e.getUpdatedAt()
        );
    }

    private String normalizeCategory(String category) {
        return (category == null || category.isBlank()) ? "SYSTEM" : category.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * 系统参数值多级缓存包装对象（支持区分未配置与空串，防止缓存穿透）。
     */
    public record CachedParamValue(boolean found, String value) {
    }

    public record ParamSummary(
            Long id,
            Long tenantId,
            String paramKey,
            String paramName,
            String paramValue,
            String category,
            boolean builtIn,
            String remark,
            LocalDateTime updatedAt
    ) {
    }

    public record SaveParamCommand(
            String paramKey,
            String paramName,
            String paramValue,
            String category,
            Boolean builtIn,
            String remark
    ) {
    }

    public record ImportResult(int created, int updated, int total) {
    }
}
