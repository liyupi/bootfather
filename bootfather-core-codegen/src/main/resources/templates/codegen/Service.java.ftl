package ${packageName}.service;

import cn.idev.excel.FastExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
<#if hasStringColumn>
import com.bootfather.core.framework.excel.ExcelCellSecurity;
</#if>
import com.bootfather.core.framework.exception.BootFatherException;
import ${packageName}.domain.${entityName}Entity;
import ${packageName}.mapper.${entityName}Mapper;
import java.io.ByteArrayOutputStream;
<#if hasBigDecimal>
import java.math.BigDecimal;
</#if>
<#if hasLocalDate>
import java.time.LocalDate;
</#if>
import java.time.LocalDateTime;
import java.util.ArrayList;
<#if isTreeTemplate && hasParentIdColumn>
import java.util.HashSet;
import java.util.LinkedHashMap;
</#if>
import java.util.List;
<#if isTreeTemplate && hasParentIdColumn || isMasterDetailTemplate>
import java.util.Map;
</#if>
<#if isTreeTemplate && hasParentIdColumn>
import java.util.Set;
</#if>
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ${businessTitle}核心业务服务（模板类型：{@code ${templateType}}，严格分层：仅由 Service 层访问 Mapper）。
 *
 * @author ${author}
 */
@Service
public class ${entityName}Service {

    private static final int MAX_EXPORT_ROWS = 5000;

    private final ${entityName}Mapper mapper;

    public ${entityName}Service(${entityName}Mapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 分页检索${businessTitle}记录。
     *
     * @param query 统一分页查询参数
     * @return 标准分页结果
     */
    public PageResult<${entityName}View> page(PageQuery query) {
        PageQuery safeQuery = query == null ? new PageQuery() : query;
        LambdaQueryWrapper<${entityName}Entity> wrapper = buildKeywordWrapper(safeQuery.getKeyword());
        wrapper.orderByDesc(${entityName}Entity::getId);
        Page<${entityName}Entity> resultPage = mapper.selectPage(
                new Page<>(safeQuery.getPage(), safeQuery.getPageSize()), wrapper);
        return PageResult.from(resultPage, this::toView);
    }

    /**
     * 按主键查询单个${businessTitle}详情。
     *
     * @param id 主键 ID
     * @return 领域视图
     */
    public ${entityName}View getById(Long id) {
        return toView(requireEntity(id));
    }

    /**
     * 新增${businessTitle}记录。
     *
     * @param command 新增指令
     * @return 创建后的领域视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ${entityName}View create(SaveCommand command) {
        ${entityName}Entity entity = new ${entityName}Entity();
        applyCommand(entity, command);
        mapper.insert(entity);
        return toView(entity);
    }

    /**
     * 更新指定${businessTitle}记录。
     *
     * @param id      主键 ID
     * @param command 更新指令
     * @return 更新后的领域视图
     */
    @Transactional(rollbackFor = Exception.class)
    public ${entityName}View update(Long id, SaveCommand command) {
        ${entityName}Entity entity = requireEntity(id);
        applyCommand(entity, command);
        mapper.updateById(entity);
        return toView(entity);
    }

    /**
     * 逻辑删除指定${businessTitle}记录。
     *
     * @param id 主键 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        ${entityName}Entity entity = requireEntity(id);
        mapper.deleteById(entity.getId());
    }

    /**
     * 批量逻辑删除${businessTitle}记录。
     *
     * @param ids 主键 ID 列表
     * @return 实际删除条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int deleteBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        int deletedCount = 0;
        for (Long id : ids) {
            if (id != null && mapper.selectById(id) != null) {
                mapper.deleteById(id);
                deletedCount++;
            }
        }
        return deletedCount;
    }

    /**
     * 使用 FastExcel 导出符合检索条件的${businessTitle}数据（{@code .xlsx} 字节流）。
     *
     * @param query 查询过滤条件
     * @return Excel 字节数组
     */
    public byte[] exportExcel(PageQuery query) {
        PageQuery safeQuery = query == null ? new PageQuery() : query;
        LambdaQueryWrapper<${entityName}Entity> wrapper = buildKeywordWrapper(safeQuery.getKeyword());
        wrapper.orderByDesc(${entityName}Entity::getId);
        Page<${entityName}Entity> requestPage = new Page<>(1, MAX_EXPORT_ROWS, false);
        requestPage.setMaxLimit((long) MAX_EXPORT_ROWS);
        Page<${entityName}Entity> page = mapper.selectPage(requestPage, wrapper);

        List<List<String>> head = new ArrayList<>();
        head.add(List.of("ID"));
<#list columns as col>
        head.add(List.of("${col.label}"));
</#list>
        head.add(List.of("创建时间"));

        List<List<Object>> rows = new ArrayList<>();
        for (${entityName}Entity item : page.getRecords()) {
            List<Object> row = new ArrayList<>();
            row.add(item.getId() == null ? "" : String.valueOf(item.getId()));
<#list columns as col>
<#if col.javaType == "Long">
            Long val${col.pascalFieldName} = item.get${col.pascalFieldName}();
            row.add(val${col.pascalFieldName} == null ? "" : String.valueOf(val${col.pascalFieldName}));
<#elseif col.javaType == "String">
            row.add(ExcelCellSecurity.neutralizeFormula(item.get${col.pascalFieldName}()));
<#else>
            row.add(item.get${col.pascalFieldName}());
</#if>
</#list>
            row.add(item.getCreatedAt() == null ? "" : item.getCreatedAt().toString());
            rows.add(row);
        }

        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            FastExcel.write(out)
                    .head(head)
                    .sheet("${excelSheetName}")
                    .doWrite(rows);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new BootFatherException(
                    StandardErrorCode.INTERNAL_ERROR, "导出${businessTitle} Excel 失败: " + ex.getMessage(), ex);
        }
    }
<#if isTreeTemplate>

    /**
     * 查询${businessTitle}树形层级列表（按 {@code parentId} 组装父子层级）。
     *
     * @param keyword 可选关键字过滤
     * @return 树形根节点列表
     */
    public List<${entityName}TreeNode> listTree(String keyword) {
        LambdaQueryWrapper<${entityName}Entity> wrapper = buildKeywordWrapper(keyword);
        wrapper.orderByAsc(${entityName}Entity::getId);
        List<${entityName}Entity> all = mapper.selectList(wrapper);
        if (all == null || all.isEmpty()) {
            return List.of();
        }
<#if hasParentIdColumn>
        Map<Long, List<${entityName}Entity>> childrenByParent = new LinkedHashMap<>();
        Map<Long, ${entityName}Entity> byId = new LinkedHashMap<>();
        for (${entityName}Entity item : all) {
            byId.put(item.getId(), item);
            long parentKey = item.getParentId() == null ? 0L : item.getParentId().longValue();
            childrenByParent.computeIfAbsent(parentKey, ignored -> new ArrayList<>()).add(item);
        }
        List<${entityName}TreeNode> roots = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        for (${entityName}Entity item : all) {
            long parentKey = item.getParentId() == null ? 0L : item.getParentId().longValue();
            if (parentKey == 0L || !byId.containsKey(parentKey)) {
                roots.add(buildTreeNode(item, childrenByParent, visited));
            }
        }
        return roots;
<#else>
        List<${entityName}TreeNode> roots = new ArrayList<>(all.size());
        for (${entityName}Entity item : all) {
            roots.add(toTreeNode(item, List.of()));
        }
        return roots;
</#if>
    }
<#if hasParentIdColumn>

    private ${entityName}TreeNode buildTreeNode(${entityName}Entity entity,
                                                Map<Long, List<${entityName}Entity>> childrenByParent,
                                                Set<Long> visited) {
        if (entity.getId() != null && !visited.add(entity.getId())) {
            return toTreeNode(entity, List.of());
        }
        List<${entityName}Entity> rawChildren = childrenByParent.getOrDefault(entity.getId(), List.of());
        List<${entityName}TreeNode> children = new ArrayList<>(rawChildren.size());
        for (${entityName}Entity child : rawChildren) {
            if (child.getId() != null && !visited.contains(child.getId())) {
                children.add(buildTreeNode(child, childrenByParent, visited));
            }
        }
        return toTreeNode(entity, List.copyOf(children));
    }
</#if>

    private ${entityName}TreeNode toTreeNode(${entityName}Entity entity, List<${entityName}TreeNode> children) {
        return new ${entityName}TreeNode(
                entity.getId(),
<#list columns as col>
                entity.get${col.pascalFieldName}(),
</#list>
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                children
        );
    }
</#if>
<#if isMasterDetailTemplate>

    /**
     * 查询主记录关联的子表明细行（主子表扩展挂接点，二次开发可直接替换为子表 Mapper 查询）。
     *
     * @param masterId 主表记录 ID
     * @return 明细行列表
     */
    public List<Map<String, Object>> listDetailItems(Long masterId) {
        requireEntity(masterId);
        return List.of();
    }

    /**
     * 保存主记录关联的子表明细行（主子表扩展挂接点）。
     *
     * @param masterId 主表记录 ID
     * @param items    明细行列表
     * @return 已接收保存的明细条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int saveDetailItems(Long masterId, List<Map<String, Object>> items) {
        requireEntity(masterId);
        return items == null ? 0 : items.size();
    }
</#if>

    private LambdaQueryWrapper<${entityName}Entity> buildKeywordWrapper(String keyword) {
        LambdaQueryWrapper<${entityName}Entity> wrapper = new LambdaQueryWrapper<>();
<#if (searchableStringColumns?size > 0)>
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w
<#list searchableStringColumns as col>
                    <#if col_index == 0>.like(${entityName}Entity::get${col.pascalFieldName}, kw)<#else>.or().like(${entityName}Entity::get${col.pascalFieldName}, kw)</#if><#if !col_has_next>);</#if>
</#list>
        }
</#if>
        return wrapper;
    }

    private ${entityName}Entity requireEntity(Long id) {
        ${entityName}Entity entity = mapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(
                    StandardErrorCode.RESOURCE_NOT_FOUND, "${businessTitle}记录不存在: " + id);
        }
        return entity;
    }

    private void applyCommand(${entityName}Entity entity, SaveCommand command) {
<#list columns as col>
        entity.set${col.pascalFieldName}(command.${col.fieldName}());
</#list>
    }

    private ${entityName}View toView(${entityName}Entity entity) {
        return new ${entityName}View(
                entity.getId(),
<#list columns as col>
                entity.get${col.pascalFieldName}(),
</#list>
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    public record SaveCommand(
<#list columns as col>
            ${col.javaType} ${col.fieldName}<#if col_has_next>,</#if>
</#list>
    ) {
    }

    public record ${entityName}View(
            Long id,
<#list columns as col>
            ${col.javaType} ${col.fieldName},
</#list>
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }
<#if isTreeTemplate>

    public record ${entityName}TreeNode(
            Long id,
<#list columns as col>
            ${col.javaType} ${col.fieldName},
</#list>
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            List<${entityName}TreeNode> children
    ) {
    }
</#if>
}
