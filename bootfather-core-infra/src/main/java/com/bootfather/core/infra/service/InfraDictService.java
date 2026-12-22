package com.bootfather.core.infra.service;

import cn.idev.excel.FastExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.excel.ExcelCellSecurity;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.infra.domain.InfraDictItemEntity;
import com.bootfather.core.infra.domain.InfraDictTypeEntity;
import com.bootfather.core.infra.excel.InfraDictExcelRow;
import com.bootfather.core.infra.mapper.InfraDictItemMapper;
import com.bootfather.core.infra.mapper.InfraDictTypeMapper;
import com.bootfather.core.tenant.context.TenantContext;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 数据字典类型与字典明细项管理服务（支持 L1+L2 多级缓存按 {@code tenantId:dictCode} 加速与 FastExcel 导出）。
 */
@Service
public class InfraDictService {

    private static final Duration DICT_CACHE_TTL = Duration.ofMinutes(15);

    private final InfraDictTypeMapper dictTypeMapper;
    private final InfraDictItemMapper dictItemMapper;
    private final MultiLevelCacheService cacheService;
    private final OperatorContextProvider operatorContextProvider;

    /**
     * 单元测试便捷构造器（无缓存直连模式）。
     *
     * @param dictTypeMapper 字典类型 Mapper
     * @param dictItemMapper 字典明细 Mapper
     */
    public InfraDictService(InfraDictTypeMapper dictTypeMapper, InfraDictItemMapper dictItemMapper) {
        this(dictTypeMapper, dictItemMapper, null, null);
    }

    /**
     * Spring 自动装配构造器，接入 {@link MultiLevelCacheService} 多级缓存。
     *
     * @param dictTypeMapper   字典类型 Mapper
     * @param dictItemMapper   字典明细 Mapper
     * @param cacheProvider    可选多级缓存提供器
     * @param operatorProvider 可选租户上下文提供器
     */
    @Autowired
    public InfraDictService(
            InfraDictTypeMapper dictTypeMapper,
            InfraDictItemMapper dictItemMapper,
            ObjectProvider<MultiLevelCacheService> cacheProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider) {
        this.dictTypeMapper = dictTypeMapper;
        this.dictItemMapper = dictItemMapper;
        this.cacheService = cacheProvider != null ? cacheProvider.getIfAvailable() : null;
        this.operatorContextProvider = operatorProvider != null ? operatorProvider.getIfAvailable() : null;
    }

    public List<DictTypeSummary> listDictTypes(String keyword) {
        LambdaQueryWrapper<InfraDictTypeEntity> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(InfraDictTypeEntity::getDictCode, kw)
                    .or().like(InfraDictTypeEntity::getDictName, kw));
        }
        wrapper.orderByAsc(InfraDictTypeEntity::getId);
        return dictTypeMapper.selectList(wrapper).stream()
                .map(this::toTypeSummary)
                .toList();
    }

    public PageResult<DictTypeSummary> pageDictTypes(PageQuery query) {
        LambdaQueryWrapper<InfraDictTypeEntity> wrapper = new LambdaQueryWrapper<>();
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(InfraDictTypeEntity::getDictCode, kw)
                    .or().like(InfraDictTypeEntity::getDictName, kw));
        }
        wrapper.orderByAsc(InfraDictTypeEntity::getId);
        Page<InfraDictTypeEntity> page = dictTypeMapper.selectPage(
                new Page<>(query.getPage(), query.getPageSize()), wrapper);
        return PageResult.from(page, this::toTypeSummary);
    }

    @Transactional(rollbackFor = Exception.class)
    public DictTypeSummary createDictType(SaveDictTypeCommand command) {
        String code = command.dictCode().trim();
        Long existing = dictTypeMapper.selectCount(new LambdaQueryWrapper<InfraDictTypeEntity>()
                .eq(InfraDictTypeEntity::getDictCode, code));
        if (existing != null && existing > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "字典编码已存在: " + code);
        }
        InfraDictTypeEntity entity = new InfraDictTypeEntity();
        entity.setDictCode(code);
        entity.setDictName(command.dictName().trim());
        entity.setStatus(normalizeStatus(command.status()));
        entity.setRemark(defaultEmpty(command.remark()));
        dictTypeMapper.insert(entity);
        evictDictItemsCache(code);
        return toTypeSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public DictTypeSummary updateDictType(Long id, SaveDictTypeCommand command) {
        InfraDictTypeEntity entity = dictTypeMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "字典类型不存在: " + id);
        }
        entity.setDictName(command.dictName().trim());
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        dictTypeMapper.updateById(entity);
        evictDictItemsCache(entity.getDictCode());
        return toTypeSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteDictType(Long id) {
        InfraDictTypeEntity entity = dictTypeMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "字典类型不存在: " + id);
        }
        dictItemMapper.delete(new LambdaQueryWrapper<InfraDictItemEntity>()
                .eq(InfraDictItemEntity::getDictCode, entity.getDictCode()));
        dictTypeMapper.deleteById(id);
        evictDictItemsCache(entity.getDictCode());
    }

    /**
     * 按字典编码查询字典明细列表；指定 {@code dictCode} 时自动命中 L1+L2 多级缓存（按 {@code tenantId:dictCode} 隔离）。
     *
     * @param dictCode 字典编码（为空时返回当前租户全部字典明细）
     * @return 字典明细列表
     */
    public List<DictItemSummary> listDictItems(String dictCode) {
        if (dictCode != null && !dictCode.isBlank() && cacheService != null) {
            String trimmedCode = dictCode.trim();
            String cacheKey = dictItemsCacheKey(resolveTenantId(), trimmedCode);
            CachedDictItems cached = cacheService.getOrLoad(
                    cacheKey,
                    CachedDictItems.class,
                    DICT_CACHE_TTL,
                    () -> new CachedDictItems(queryDictItems(trimmedCode)));
            return cached != null && cached.items() != null ? cached.items() : List.of();
        }
        return queryDictItems(dictCode);
    }

    @Transactional(rollbackFor = Exception.class)
    public DictItemSummary createDictItem(SaveDictItemCommand command) {
        String code = command.dictCode().trim();
        Long typeCount = dictTypeMapper.selectCount(new LambdaQueryWrapper<InfraDictTypeEntity>()
                .eq(InfraDictTypeEntity::getDictCode, code));
        if (typeCount == null || typeCount == 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "所属字典类型不存在: " + code);
        }
        String value = command.itemValue().trim();
        Long dup = dictItemMapper.selectCount(new LambdaQueryWrapper<InfraDictItemEntity>()
                .eq(InfraDictItemEntity::getDictCode, code)
                .eq(InfraDictItemEntity::getItemValue, value));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "字典项键值已存在: " + value);
        }

        InfraDictItemEntity entity = new InfraDictItemEntity();
        entity.setDictCode(code);
        entity.setItemLabel(command.itemLabel().trim());
        entity.setItemValue(value);
        entity.setCssTag(command.cssTag() == null || command.cssTag().isBlank() ? "info" : command.cssTag().trim());
        entity.setSortOrder(command.sortOrder() == null ? 0 : command.sortOrder());
        entity.setStatus(normalizeStatus(command.status()));
        entity.setRemark(defaultEmpty(command.remark()));
        dictItemMapper.insert(entity);
        evictDictItemsCache(code);
        return toItemSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public DictItemSummary updateDictItem(Long id, SaveDictItemCommand command) {
        InfraDictItemEntity entity = dictItemMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "字典明细项不存在: " + id);
        }
        entity.setItemLabel(command.itemLabel().trim());
        if (command.itemValue() != null && !command.itemValue().isBlank()) {
            String newValue = command.itemValue().trim();
            if (!newValue.equals(entity.getItemValue())) {
                Long dup = dictItemMapper.selectCount(new LambdaQueryWrapper<InfraDictItemEntity>()
                        .eq(InfraDictItemEntity::getDictCode, entity.getDictCode())
                        .eq(InfraDictItemEntity::getItemValue, newValue)
                        .ne(InfraDictItemEntity::getId, id));
                if (dup != null && dup > 0) {
                    throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                            "字典项键值已存在: " + newValue);
                }
                entity.setItemValue(newValue);
            }
        }
        if (command.cssTag() != null && !command.cssTag().isBlank()) {
            entity.setCssTag(command.cssTag().trim());
        }
        if (command.sortOrder() != null) {
            entity.setSortOrder(command.sortOrder());
        }
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        dictItemMapper.updateById(entity);
        evictDictItemsCache(entity.getDictCode());
        return toItemSummary(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteDictItem(Long id) {
        InfraDictItemEntity entity = dictItemMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "字典明细项不存在: " + id);
        }
        dictItemMapper.deleteById(id);
        evictDictItemsCache(entity.getDictCode());
    }

    /**
     * 使用 FastExcel 将当前租户的数据字典类型与明细项合并导出为 {@code .xlsx} 字节数组。
     *
     * @return XLSX 文件二进制内容
     */
    public byte[] exportDictsToExcel() {
        List<InfraDictTypeEntity> types = dictTypeMapper.selectList(
                new LambdaQueryWrapper<InfraDictTypeEntity>().orderByAsc(InfraDictTypeEntity::getId));
        List<InfraDictItemEntity> items = dictItemMapper.selectList(
                new LambdaQueryWrapper<InfraDictItemEntity>()
                        .orderByAsc(InfraDictItemEntity::getDictCode,
                                InfraDictItemEntity::getSortOrder, InfraDictItemEntity::getId));
        Map<String, List<InfraDictItemEntity>> itemsByCode = items.stream()
                .collect(Collectors.groupingBy(InfraDictItemEntity::getDictCode));

        List<InfraDictExcelRow> rows = new ArrayList<>();
        for (InfraDictTypeEntity type : types) {
            List<InfraDictItemEntity> children = itemsByCode.get(type.getDictCode());
            if (children == null || children.isEmpty()) {
                rows.add(new InfraDictExcelRow(
                        ExcelCellSecurity.neutralizeFormula(type.getDictCode()),
                        ExcelCellSecurity.neutralizeFormula(type.getDictName()),
                        "", "", "", 0,
                        ExcelCellSecurity.neutralizeFormula(type.getStatus()),
                        ExcelCellSecurity.neutralizeFormula(type.getRemark())));
            } else {
                for (InfraDictItemEntity item : children) {
                    rows.add(new InfraDictExcelRow(
                            ExcelCellSecurity.neutralizeFormula(type.getDictCode()),
                            ExcelCellSecurity.neutralizeFormula(type.getDictName()),
                            ExcelCellSecurity.neutralizeFormula(item.getItemLabel()),
                            ExcelCellSecurity.neutralizeFormula(item.getItemValue()),
                            ExcelCellSecurity.neutralizeFormula(item.getCssTag()),
                            item.getSortOrder(),
                            ExcelCellSecurity.neutralizeFormula(item.getStatus()),
                            ExcelCellSecurity.neutralizeFormula(item.getRemark())));
                }
            }
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FastExcel.write(out, InfraDictExcelRow.class)
                .sheet("数据字典")
                .doWrite(rows);
        return out.toByteArray();
    }

    private List<DictItemSummary> queryDictItems(String dictCode) {
        LambdaQueryWrapper<InfraDictItemEntity> wrapper = new LambdaQueryWrapper<>();
        if (dictCode != null && !dictCode.isBlank()) {
            wrapper.eq(InfraDictItemEntity::getDictCode, dictCode.trim());
        }
        wrapper.orderByAsc(InfraDictItemEntity::getDictCode,
                InfraDictItemEntity::getSortOrder, InfraDictItemEntity::getId);
        return dictItemMapper.selectList(wrapper).stream()
                .map(this::toItemSummary)
                .toList();
    }

    private void evictDictItemsCache(String dictCode) {
        if (cacheService != null && dictCode != null && !dictCode.isBlank()) {
            String key = dictItemsCacheKey(resolveTenantId(), dictCode.trim());
            AfterCommitExecutor.runAfterCommit(() -> cacheService.evict(key));
        }
    }

    private long resolveTenantId() {
        if (operatorContextProvider != null && operatorContextProvider.currentTenantId() != null) {
            return operatorContextProvider.currentTenantId();
        }
        return TenantContext.getTenantId();
    }

    static String dictItemsCacheKey(long tenantId, String dictCode) {
        return "infra:dict:items:" + tenantId + ":" + dictCode;
    }

    private DictTypeSummary toTypeSummary(InfraDictTypeEntity e) {
        return new DictTypeSummary(
                e.getId(), e.getDictCode(), e.getDictName(), e.getStatus(), e.getRemark(), e.getCreatedAt());
    }

    private DictItemSummary toItemSummary(InfraDictItemEntity e) {
        return new DictItemSummary(
                e.getId(), e.getDictCode(), e.getItemLabel(), e.getItemValue(),
                e.getCssTag(), e.getCssTag(), e.getSortOrder(), e.getStatus(), e.getRemark());
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法字典状态: " + status + "（仅支持 ACTIVE / DISABLED）");
        }
        return normalized;
    }

    private String defaultEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * 强类型字典明细列表缓存包装对象（避免泛型擦除引发 Jackson 反序列化退化为 Map）。
     */
    public record CachedDictItems(List<DictItemSummary> items) {
    }

    public record DictTypeSummary(
            Long id,
            String dictCode,
            String dictName,
            String status,
            String remark,
            LocalDateTime createdAt
    ) {
    }

    public record DictItemSummary(
            Long id,
            String dictCode,
            String itemLabel,
            String itemValue,
            String tagType,
            String cssTag,
            Integer sortOrder,
            String status,
            String remark
    ) {
    }

    public record SaveDictTypeCommand(String dictCode, String dictName, String status, String remark) {
    }

    public record SaveDictItemCommand(
            String dictCode,
            String itemLabel,
            String itemValue,
            String cssTag,
            Integer sortOrder,
            String status,
            String remark
    ) {
    }
}
