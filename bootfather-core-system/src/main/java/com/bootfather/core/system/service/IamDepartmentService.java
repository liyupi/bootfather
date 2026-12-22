package com.bootfather.core.system.service;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.system.domain.IamDepartmentEntity;
import com.bootfather.core.system.domain.IamRoleDeptEntity;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.mapper.IamDepartmentMapper;
import com.bootfather.core.system.mapper.IamRoleDeptMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 部门组织树管理服务（维护物化路径 {@code ancestors} 以支撑高效行级数据权限与权限感知 RAG 过滤）。
 */
@Service
public class IamDepartmentService {

    private final IamDepartmentMapper departmentMapper;
    private final IamUserMapper userMapper;
    private final ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider;
    private final IamRoleDeptMapper roleDeptMapper;

    public IamDepartmentService(IamDepartmentMapper departmentMapper) {
        this(departmentMapper, null, null, null);
    }

    public IamDepartmentService(IamDepartmentMapper departmentMapper, IamUserMapper userMapper) {
        this(departmentMapper, userMapper, null, null);
    }

    public IamDepartmentService(IamDepartmentMapper departmentMapper,
                                IamUserMapper userMapper,
                                ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider) {
        this(departmentMapper, userMapper, identityDirectoryProvider, null);
    }

    @Autowired
    public IamDepartmentService(IamDepartmentMapper departmentMapper,
                                IamUserMapper userMapper,
                                ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider,
                                ObjectProvider<IamRoleDeptMapper> roleDeptMapperProvider) {
        this.departmentMapper = departmentMapper;
        this.userMapper = userMapper;
        this.identityDirectoryProvider = identityDirectoryProvider;
        this.roleDeptMapper = roleDeptMapperProvider != null ? roleDeptMapperProvider.getIfAvailable() : null;
    }

    public List<DepartmentNode> departmentTree() {
        List<IamDepartmentEntity> list = departmentMapper.selectList(
                new LambdaQueryWrapper<IamDepartmentEntity>()
                        .orderByAsc(IamDepartmentEntity::getSortOrder, IamDepartmentEntity::getId));
        Map<Long, List<IamDepartmentEntity>> byParent = new LinkedHashMap<>();
        for (IamDepartmentEntity dept : list) {
            long parentId = dept.getParentId() == null ? 0L : dept.getParentId();
            byParent.computeIfAbsent(parentId, k -> new ArrayList<>()).add(dept);
        }
        return assembleChildren(0L, byParent);
    }

    @Transactional(rollbackFor = Exception.class)
    public DepartmentNode createDepartment(SaveDepartmentCommand command) {
        long parentId = command.parentId() == null ? 0L : command.parentId();
        if (parentId < 0L) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "上级部门 ID 不能为负数");
        }
        assertParentScopeAllowed(parentId);
        String normalizedCode = command.deptCode().trim().toUpperCase(Locale.ROOT);
        Long dup = departmentMapper.selectCount(new LambdaQueryWrapper<IamDepartmentEntity>()
                .eq(IamDepartmentEntity::getDeptCode, normalizedCode));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "部门编码已存在: " + normalizedCode);
        }
        String normalizedStatus = validateStatus(command.status(), "ACTIVE");
        String ancestors = resolveAncestors(parentId);
        IamDepartmentEntity entity = new IamDepartmentEntity();
        entity.setParentId(parentId);
        entity.setAncestors(ancestors);
        entity.setDeptCode(normalizedCode);
        entity.setDeptName(command.deptName().trim());
        entity.setLeaderName(command.leaderName());
        entity.setSortOrder(command.sortOrder() == null ? 0 : command.sortOrder());
        entity.setStatus(normalizedStatus);
        departmentMapper.insert(entity);
        Long tenantId = entity.getTenantId();
        // 新增子部门后同步刷新同租户在线会话，确保 DEPT_AND_CHILDREN 主管立即可见新建子部门
        AfterCommitExecutor.runAfterCommit(() -> refreshTenantOnlineSessionsSafely(tenantId));
        return toNode(entity, List.of());
    }

    @Transactional(rollbackFor = Exception.class)
    public DepartmentNode updateDepartment(Long id, SaveDepartmentCommand command) {
        IamDepartmentEntity entity = departmentMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "部门不存在: " + id);
        }
        assertDepartmentManageable(id);
        String oldAncestors = entity.getAncestors() == null ? "0" : entity.getAncestors();
        String oldStatus = entity.getStatus();
        boolean parentChanged = false;
        String newAncestors = oldAncestors;

        if (command.parentId() != null && !command.parentId().equals(entity.getParentId())) {
            long targetParentId = command.parentId();
            if (targetParentId < 0L) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "上级部门 ID 不能为负数");
            }
            if (targetParentId == id) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "上级部门不能设置为自身");
            }
            assertParentScopeAllowed(targetParentId);
            assertSubtreeManageable(id, oldAncestors);
            if (targetParentId != 0L) {
                IamDepartmentEntity targetParent = departmentMapper.selectById(targetParentId);
                if (targetParent == null) {
                    throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND,
                            "上级部门不存在: " + targetParentId);
                }
                if (isDescendantAncestors(targetParent.getAncestors(), id)) {
                    throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                            "禁止将部门移动到其下级子部门下（会导致组织树循环引用）");
                }
                newAncestors = (targetParent.getAncestors() == null ? "0" : targetParent.getAncestors())
                        + "," + targetParent.getId();
            } else {
                newAncestors = "0";
            }
            entity.setParentId(targetParentId);
            entity.setAncestors(newAncestors);
            parentChanged = true;
        }
        if (command.deptName() != null && !command.deptName().isBlank()) {
            entity.setDeptName(command.deptName().trim());
        }
        if (command.leaderName() != null) {
            entity.setLeaderName(command.leaderName().trim());
        }
        if (command.sortOrder() != null) {
            entity.setSortOrder(command.sortOrder());
        }
        boolean statusChanged = false;
        if (command.status() != null && !command.status().isBlank()) {
            String nextStatus = validateStatus(command.status(), oldStatus == null ? "ACTIVE" : oldStatus);
            statusChanged = !nextStatus.equalsIgnoreCase(oldStatus);
            entity.setStatus(nextStatus);
        }
        departmentMapper.updateById(entity);

        if (parentChanged && !oldAncestors.equals(newAncestors)) {
            cascadeUpdateDescendantAncestors(id, oldAncestors, newAncestors);
        }
        if ((parentChanged && !oldAncestors.equals(newAncestors)) || statusChanged) {
            Long tenantId = entity.getTenantId();
            // 部门改父级或启停变更会改变 DEPT_AND_CHILDREN 主管的 accessibleDeptIds，提交后全量刷新本租户在线会话
            AfterCommitExecutor.runAfterCommit(() -> refreshTenantOnlineSessionsSafely(tenantId));
        }
        return toNode(entity, List.of());
    }

    private void refreshTenantOnlineSessionsSafely(Long tenantId) {
        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            return;
        }
        long targetTenant = tenantId == null ? 0L : tenantId;
        try {
            int offset = 0;
            final int batchSize = 500;
            while (true) {
                // 使用 sortType=true 正序分页，与 RedissonSaTokenDao 早停 SCAN 对齐，避免漏刷后续会话
                List<String> sessionIds = StpUtil.searchSessionId("", offset, batchSize, true);
                if (sessionIds == null || sessionIds.isEmpty()) {
                    break;
                }
                for (String sid : sessionIds) {
                    SaSession session = StpUtil.getSessionBySessionId(sid);
                    if (session == null) {
                        continue;
                    }
                    Object raw = session.get(AuthContextHelper.SESSION_SUBJECT_KEY);
                    if (raw instanceof AuthSubject sub && sub.userId() != null
                            && Objects.equals(targetTenant, sub.tenantId() == null ? 0L : sub.tenantId())) {
                        directory.loadSubjectByUserId(sub.userId(), sub.deviceType()).ifPresentOrElse(
                                fresh -> session.set(AuthContextHelper.SESSION_SUBJECT_KEY, fresh),
                                () -> StpUtil.kickout(sub.userId()));
                    }
                }
                if (sessionIds.size() < batchSize) {
                    break;
                }
                offset += batchSize;
            }
        } catch (Exception ignored) {
            // 非 Web 单元测试环境下忽略 Sa-Token 上下文异常
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteDepartment(Long id) {
        IamDepartmentEntity entity = departmentMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "部门不存在: " + id);
        }
        assertDepartmentManageable(id);
        Long childCount = departmentMapper.selectCount(new LambdaQueryWrapper<IamDepartmentEntity>()
                .eq(IamDepartmentEntity::getParentId, id));
        if (childCount != null && childCount > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "请先删除下级子部门");
        }
        if (userMapper != null) {
            Long activeUsers = userMapper.selectCount(new LambdaQueryWrapper<IamUserEntity>()
                    .eq(IamUserEntity::getDepartmentId, id));
            if (activeUsers != null && activeUsers > 0) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "该部门下仍存在 " + activeUsers + " 名成员，请先调整成员部门后再删除");
            }
        }
        if (roleDeptMapper != null) {
            roleDeptMapper.delete(new LambdaQueryWrapper<IamRoleDeptEntity>()
                    .eq(IamRoleDeptEntity::getDepartmentId, id));
        }
        departmentMapper.deleteById(id);
        Long tenantId = entity.getTenantId();
        AfterCommitExecutor.runAfterCommit(() -> refreshTenantOnlineSessionsSafely(tenantId));
    }

    /**
     * 防止非 ALL 数据权限操作人越权修改/删除范围外兄弟部门或将其改挂到自身部门树下扩张 accessibleDeptIds。
     */
    private void assertDepartmentManageable(Long deptId) {
        AuthContextHelper.currentSubject().ifPresent(operator -> {
            if (operator.isPlatformSuperAdmin() || operator.dataScope() == DataScopeLevel.ALL) {
                return;
            }
            if (operator.dataScope() == null || operator.dataScope() == DataScopeLevel.SELF_ONLY) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "当前账号数据权限仅限本人，无权变更部门架构");
            }
            Set<Long> accessible = operator.accessibleDeptIds() == null
                    ? Collections.emptySet() : operator.accessibleDeptIds();
            if (deptId == null || !accessible.contains(deptId)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "无权操作当前数据权限范围之外的部门: " + deptId);
            }
        });
    }

    private void assertParentScopeAllowed(long parentId) {
        AuthContextHelper.currentSubject().ifPresent(operator -> {
            if (operator.isPlatformSuperAdmin() || operator.dataScope() == DataScopeLevel.ALL) {
                return;
            }
            if (operator.dataScope() == null || operator.dataScope() == DataScopeLevel.SELF_ONLY) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "当前账号数据权限仅限本人，无权变更部门架构");
            }
            Set<Long> accessible = operator.accessibleDeptIds() == null
                    ? Collections.emptySet() : operator.accessibleDeptIds();
            if (parentId <= 0L || !accessible.contains(parentId)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "无权在当前数据权限范围之外的上级部门下创建或挂载部门");
            }
        });
    }

    /**
     * 防止通过将可访问父部门改挂到自身 DEPT_AND_CHILDREN 部门树下，连带吞并其未授权下级子部门。
     */
    private void assertSubtreeManageable(Long deptId, String ancestors) {
        AuthContextHelper.currentSubject().ifPresent(operator -> {
            if (operator.isPlatformSuperAdmin() || operator.dataScope() == DataScopeLevel.ALL) {
                return;
            }
            Set<Long> accessible = operator.accessibleDeptIds() == null
                    ? Collections.emptySet() : operator.accessibleDeptIds();
            String subtreePrefix = (ancestors == null ? "0" : ancestors) + "," + deptId;
            List<IamDepartmentEntity> candidates = departmentMapper.selectList(
                    new LambdaQueryWrapper<IamDepartmentEntity>()
                            .likeRight(IamDepartmentEntity::getAncestors, subtreePrefix));
            if (candidates == null) {
                return;
            }
            for (IamDepartmentEntity descendant : candidates) {
                String current = descendant.getAncestors();
                if (current != null && (current.equals(subtreePrefix)
                        || current.startsWith(subtreePrefix + ","))) {
                    if (descendant.getId() != null && !accessible.contains(descendant.getId())) {
                        throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                                "目标部门包含当前操作人无权访问的下级子部门，禁止调整其上级挂载关系");
                    }
                }
            }
        });
    }

    private String validateStatus(String rawStatus, String defaultStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return defaultStatus;
        }
        String normalized = rawStatus.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法部门状态（仅支持 ACTIVE / DISABLED）: " + rawStatus);
        }
        return normalized;
    }

    private void cascadeUpdateDescendantAncestors(Long movedDeptId, String oldAncestors, String newAncestors) {
        String oldSubtreePrefix = oldAncestors + "," + movedDeptId;
        String newSubtreePrefix = newAncestors + "," + movedDeptId;
        List<IamDepartmentEntity> candidates = departmentMapper.selectList(
                new LambdaQueryWrapper<IamDepartmentEntity>()
                        .likeRight(IamDepartmentEntity::getAncestors, oldSubtreePrefix));
        for (IamDepartmentEntity descendant : candidates) {
            String current = descendant.getAncestors();
            if (current != null && (current.equals(oldSubtreePrefix)
                    || current.startsWith(oldSubtreePrefix + ","))) {
                String updated = newSubtreePrefix + current.substring(oldSubtreePrefix.length());
                descendant.setAncestors(updated);
                departmentMapper.updateById(descendant);
            }
        }
    }

    private boolean isDescendantAncestors(String ancestors, Long deptId) {
        if (ancestors == null || ancestors.isBlank() || deptId == null) {
            return false;
        }
        String idStr = String.valueOf(deptId);
        return ancestors.equals(idStr)
                || ancestors.startsWith(idStr + ",")
                || ancestors.endsWith("," + idStr)
                || ancestors.contains("," + idStr + ",");
    }

    private String resolveAncestors(long parentId) {
        if (parentId == 0L) {
            return "0";
        }
        IamDepartmentEntity parent = departmentMapper.selectById(parentId);
        if (parent == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "上级部门不存在: " + parentId);
        }
        return parent.getAncestors() + "," + parent.getId();
    }

    private List<DepartmentNode> assembleChildren(Long parentId, Map<Long, List<IamDepartmentEntity>> byParent) {
        return byParent.getOrDefault(parentId, List.of()).stream()
                .sorted(Comparator.comparingInt(e -> e.getSortOrder() == null ? 0 : e.getSortOrder()))
                .map(e -> toNode(e, assembleChildren(e.getId(), byParent)))
                .toList();
    }

    private DepartmentNode toNode(IamDepartmentEntity e, List<DepartmentNode> children) {
        return new DepartmentNode(
                e.getId(),
                e.getParentId(),
                e.getDeptCode(),
                e.getDeptName(),
                e.getLeaderName(),
                e.getSortOrder(),
                e.getStatus(),
                children
        );
    }

    public record DepartmentNode(
            Long id,
            Long parentId,
            String deptCode,
            String deptName,
            String leaderName,
            Integer sortOrder,
            String status,
            List<DepartmentNode> children
    ) {
    }

    public record SaveDepartmentCommand(
            Long parentId,
            String deptCode,
            String deptName,
            String leaderName,
            Integer sortOrder,
            String status
    ) {
    }
}
