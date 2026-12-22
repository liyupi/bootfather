package com.bootfather.core.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.system.domain.IamPermissionEntity;
import com.bootfather.core.system.domain.IamRolePermissionEntity;
import com.bootfather.core.system.mapper.IamPermissionMapper;
import com.bootfather.core.system.mapper.IamRolePermissionMapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ClassUtils;

/**
 * 菜单与权限资源树管理服务（同时为前端动态路由提供当前登录用户的授权导航树）。
 */
@Service
public class IamPermissionService {

    private static final Set<String> VALID_PERM_TYPES = Set.of("DIRECTORY", "MENU", "BUTTON", "API");
    private static final List<PluginMenuRule> OPTIONAL_PLUGIN_RULES = List.of(
            new PluginMenuRule("plugin:aibridge:", "bootfather.plugins.ai-bridge.enabled",
                    "com.bootfather.module.aibridge.config.BootFatherAiBridgeAutoConfiguration"),
            new PluginMenuRule("plugin:chatbi:", "bootfather.plugins.chatbi.enabled",
                    "com.bootfather.module.chatbi.config.BootFatherChatBiAutoConfiguration"),
            new PluginMenuRule("plugin:pay:", "bootfather.plugins.pay.enabled",
                    "com.bootfather.module.pay.config.BootFatherPayAutoConfiguration"),
            new PluginMenuRule("plugin:social:", "bootfather.plugins.social-sso.enabled",
                    "com.bootfather.module.social.config.BootFatherSocialSsoAutoConfiguration"),
            new PluginMenuRule("plugin:workflow:", "bootfather.plugins.workflow.enabled",
                    "com.bootfather.module.workflow.config.BootFatherWorkflowAutoConfiguration")
    );

    private final IamPermissionMapper permissionMapper;
    private final IamRolePermissionMapper rolePermissionMapper;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;
    private final Environment environment;

    public IamPermissionService(IamPermissionMapper permissionMapper) {
        this(permissionMapper, null, null, null);
    }

    public IamPermissionService(IamPermissionMapper permissionMapper,
                                ObjectProvider<IamRolePermissionMapper> rolePermissionMapperProvider,
                                ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this(permissionMapper, rolePermissionMapperProvider, tenantLifecycleProvider, null);
    }

    @Autowired
    public IamPermissionService(IamPermissionMapper permissionMapper,
                                ObjectProvider<IamRolePermissionMapper> rolePermissionMapperProvider,
                                ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                                ObjectProvider<Environment> environmentProvider) {
        this.permissionMapper = permissionMapper;
        this.rolePermissionMapper = rolePermissionMapperProvider != null
                ? rolePermissionMapperProvider.getIfAvailable() : null;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
        this.environment = environmentProvider != null ? environmentProvider.getIfAvailable() : null;
    }

    /**
     * 获取权限菜单树（平台租户 0 返回全量树；子租户按套餐边界裁剪且隐藏平台多租户治理权限）。
     *
     * @return 树形权限节点列表
     */
    public List<PermissionNode> fullTree() {
        List<IamPermissionEntity> all = filterActiveOptionalPluginPermissions(permissionMapper.selectList(
                new LambdaQueryWrapper<IamPermissionEntity>()
                        .orderByAsc(IamPermissionEntity::getSortOrder, IamPermissionEntity::getId)));
        Optional<AuthSubject> subjectOpt = AuthContextHelper.currentSubject();
        if (subjectOpt.isPresent()) {
            Long subjectTenant = subjectOpt.get().tenantId();
            if (subjectTenant != null && !Long.valueOf(0L).equals(subjectTenant)) {
                Optional<Set<Long>> packageIds = resolvePackagePermissionIds(subjectTenant);
                List<IamPermissionEntity> filtered = all.stream()
                        .filter(p -> p.getPermCode() == null || !p.getPermCode().startsWith("tenant:manage:"))
                        .filter(p -> packageIds.isEmpty() || packageIds.get().contains(p.getId()))
                        .toList();
                return buildTree(filtered);
            }
        }
        return buildTree(all);
    }

    /**
     * 返回当前登录用户可见的动态导航菜单树（仅包含 DIRECTORY / MENU 类型且用户已授权的节点）。
     *
     * @return 当前用户授权菜单树
     */
    public List<PermissionNode> myNavigationTree() {
        AuthSubject subject = AuthContextHelper.requireSubject();
        boolean isPlatformSuperAdmin = subject.isPlatformSuperAdmin();
        Set<String> allowedPerms = new HashSet<>(subject.permissions());

        List<IamPermissionEntity> menus = filterActiveOptionalPluginPermissions(permissionMapper.selectList(
                new LambdaQueryWrapper<IamPermissionEntity>()
                        .in(IamPermissionEntity::getPermType, List.of("DIRECTORY", "MENU"))
                        .eq(IamPermissionEntity::getStatus, "ACTIVE")
                        .eq(IamPermissionEntity::getVisible, 1)
                        .orderByAsc(IamPermissionEntity::getSortOrder, IamPermissionEntity::getId)));

        if (isPlatformSuperAdmin) {
            return buildTree(menus);
        }

        // 递归向上回溯 N 级祖先目录，保留全部拥有授权叶菜单的任意深度菜单子树
        Map<Long, IamPermissionEntity> byId = new LinkedHashMap<>();
        for (IamPermissionEntity item : menus) {
            if (item.getId() != null) {
                byId.put(item.getId(), item);
            }
        }
        boolean isSubTenant = subject.tenantId() != null && subject.tenantId() != 0L;
        List<IamPermissionEntity> authorizedLeafMenus = menus.stream()
                .filter(m -> "MENU".equals(m.getPermType())
                        && (!isSubTenant || m.getPermCode() == null || !m.getPermCode().startsWith("tenant:manage:"))
                        && (m.getPermCode() == null || m.getPermCode().isBlank() || allowedPerms.contains(m.getPermCode())))
                .toList();
        Set<Long> keptIds = new HashSet<>();
        for (IamPermissionEntity menu : authorizedLeafMenus) {
            collectWithAllAncestors(menu, byId, keptIds);
        }
        List<IamPermissionEntity> filtered = menus.stream()
                .filter(m -> keptIds.contains(m.getId()))
                .toList();
        return buildTree(filtered);
    }

    private void collectWithAllAncestors(IamPermissionEntity node,
                                         Map<Long, IamPermissionEntity> byId,
                                         Set<Long> keptIds) {
        Set<Long> visited = new HashSet<>();
        IamPermissionEntity current = node;
        while (current != null && current.getId() != null && visited.add(current.getId())) {
            keptIds.add(current.getId());
            Long parentId = current.getParentId();
            if (parentId == null || parentId <= 0L) {
                break;
            }
            current = byId.get(parentId);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public PermissionNode createPermission(SavePermissionCommand command) {
        assertPlatformTenant();
        String permCode = command.permCode().trim();
        Long dup = permissionMapper.selectCount(new LambdaQueryWrapper<IamPermissionEntity>()
                .eq(IamPermissionEntity::getPermCode, permCode));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "权限标识码已存在: " + permCode);
        }
        long resolvedParentId = command.parentId() == null ? 0L : command.parentId();
        assertValidParent(resolvedParentId);
        String resolvedType = validatePermType(command.permType());
        int resolvedVisible = validateVisible(command.visible(), 1);
        String resolvedStatus = validateStatus(command.status(), "ACTIVE");
        IamPermissionEntity entity = new IamPermissionEntity();
        entity.setParentId(resolvedParentId);
        entity.setPermCode(permCode);
        entity.setPermName(command.permName().trim());
        entity.setPermType(resolvedType);
        entity.setRoutePath(command.routePath());
        entity.setComponentPath(command.componentPath());
        entity.setIcon(command.icon());
        entity.setSortOrder(command.sortOrder() == null ? 0 : command.sortOrder());
        entity.setVisible(resolvedVisible);
        entity.setStatus(resolvedStatus);
        permissionMapper.insert(entity);
        return toNode(entity, List.of());
    }

    @Transactional(rollbackFor = Exception.class)
    public PermissionNode updatePermission(Long id, SavePermissionCommand command) {
        assertPlatformTenant();
        IamPermissionEntity entity = permissionMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "权限节点不存在: " + id);
        }
        if (command.parentId() != null) {
            if (command.parentId().equals(id)) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "权限节点的父级不能设置为自身");
            }
            assertValidParent(command.parentId());
            assertNoParentCycle(id, command.parentId());
            entity.setParentId(command.parentId());
        }
        if (command.permCode() != null && !command.permCode().isBlank()) {
            String newCode = command.permCode().trim();
            if (!newCode.equals(entity.getPermCode())) {
                Long dup = permissionMapper.selectCount(new LambdaQueryWrapper<IamPermissionEntity>()
                        .eq(IamPermissionEntity::getPermCode, newCode)
                        .ne(IamPermissionEntity::getId, id));
                if (dup != null && dup > 0) {
                    throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "权限标识码已存在: " + newCode);
                }
                entity.setPermCode(newCode);
            }
        }
        if (command.permName() != null) {
            entity.setPermName(command.permName().trim());
        }
        if (command.permType() != null) {
            entity.setPermType(validatePermType(command.permType()));
        }
        entity.setRoutePath(command.routePath());
        entity.setComponentPath(command.componentPath());
        entity.setIcon(command.icon());
        if (command.sortOrder() != null) {
            entity.setSortOrder(command.sortOrder());
        }
        if (command.visible() != null) {
            entity.setVisible(validateVisible(command.visible(), 1));
        }
        if (command.status() != null) {
            entity.setStatus(validateStatus(command.status(), "ACTIVE"));
        }
        permissionMapper.updateById(entity);
        return toNode(entity, List.of());
    }

    @Transactional(rollbackFor = Exception.class)
    public void deletePermission(Long id) {
        assertPlatformTenant();
        IamPermissionEntity entity = permissionMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "权限节点不存在: " + id);
        }
        Long childCount = permissionMapper.selectCount(new LambdaQueryWrapper<IamPermissionEntity>()
                .eq(IamPermissionEntity::getParentId, id));
        if (childCount != null && childCount > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "该权限节点下仍有 " + childCount + " 个子节点，请先删除或迁移子节点");
        }
        if (rolePermissionMapper != null) {
            rolePermissionMapper.delete(new LambdaQueryWrapper<IamRolePermissionEntity>()
                    .eq(IamRolePermissionEntity::getPermissionId, id));
        }
        permissionMapper.deleteById(id);
    }

    private void assertPlatformTenant() {
        Optional<AuthSubject> subjectOpt = AuthContextHelper.currentSubject();
        if (subjectOpt.isPresent()) {
            Long subjectTenant = subjectOpt.get().tenantId();
            if (subjectTenant != null && !Long.valueOf(0L).equals(subjectTenant)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "全局菜单与权限资源定义仅限平台级租户（租户 0）维护");
            }
            return;
        }
        if (tenantLifecycleProvider != null) {
            TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
            if (seam != null) {
                Optional<Long> explicit = seam.currentExplicitTenantId();
                if (explicit != null && explicit.isPresent() && !Long.valueOf(0L).equals(explicit.get())) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "全局菜单与权限资源定义仅限平台级租户（租户 0）维护");
                }
            }
        }
    }

    private Optional<Set<Long>> resolvePackagePermissionIds(Long tenantId) {
        if (tenantLifecycleProvider == null) {
            return Optional.empty();
        }
        TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
        if (seam == null) {
            return Optional.empty();
        }
        Optional<List<Long>> ids = seam.getPackagePermissionIds(tenantId);
        // 严格保留 Optional.of(Set.of()) 零权限空套餐语义，仅未绑定套餐返回 Optional.empty()
        if (ids == null || ids.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new HashSet<>(ids.get()));
    }

    private List<IamPermissionEntity> filterActiveOptionalPluginPermissions(List<IamPermissionEntity> source) {
        if (source == null || source.isEmpty() || environment == null) {
            return source == null ? List.of() : source;
        }
        boolean anyPluginActive = false;
        Set<String> disabledPrefixes = new HashSet<>();
        ClassLoader cl = IamPermissionService.class.getClassLoader();
        for (PluginMenuRule rule : OPTIONAL_PLUGIN_RULES) {
            boolean enabled = Boolean.TRUE.equals(environment.getProperty(rule.propertyKey(), Boolean.class, true))
                    && ClassUtils.isPresent(rule.autoConfigClass(), cl);
            if (enabled) {
                anyPluginActive = true;
            } else {
                disabledPrefixes.add(rule.permPrefix());
            }
        }
        if (disabledPrefixes.isEmpty()) {
            return source;
        }
        boolean keepPluginRoot = anyPluginActive;
        return source.stream()
                .filter(item -> {
                    String code = item.getPermCode();
                    if (code == null || code.isBlank()) {
                        return true;
                    }
                    if (!keepPluginRoot && "plugin:root".equals(code)) {
                        return false;
                    }
                    for (String disabledPrefix : disabledPrefixes) {
                        if (code.startsWith(disabledPrefix)) {
                            return false;
                        }
                    }
                    return true;
                })
                .toList();
    }

    private void assertValidParent(long parentId) {
        if (parentId < 0L) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "父级权限节点 ID 不能为负数");
        }
        if (parentId > 0L && permissionMapper.selectById(parentId) == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "父级权限节点不存在: " + parentId);
        }
    }

    private String validatePermType(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "权限节点类型不能为空");
        }
        String normalized = rawType.trim().toUpperCase(Locale.ROOT);
        if (!VALID_PERM_TYPES.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法权限节点类型（仅支持 DIRECTORY / MENU / BUTTON / API）: " + rawType);
        }
        return normalized;
    }

    private int validateVisible(Integer rawVisible, int defaultValue) {
        int val = rawVisible == null ? defaultValue : rawVisible;
        if (val != 0 && val != 1) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "可见标志仅支持 0 或 1");
        }
        return val;
    }

    private String validateStatus(String rawStatus, String defaultValue) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return defaultValue;
        }
        String normalized = rawStatus.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法权限状态（仅支持 ACTIVE / DISABLED）: " + rawStatus);
        }
        return normalized;
    }

    private record PluginMenuRule(String permPrefix, String propertyKey, String autoConfigClass) {
    }

    private void assertNoParentCycle(Long nodeId, Long newParentId) {
        if (newParentId <= 0L) {
            return;
        }
        Set<Long> visited = new HashSet<>();
        Long cursor = newParentId;
        while (cursor != null && cursor > 0L && visited.add(cursor)) {
            if (cursor.equals(nodeId)) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "禁止将权限节点移动至其子孙节点下（循环引用）");
            }
            IamPermissionEntity parent = permissionMapper.selectById(cursor);
            cursor = parent != null ? parent.getParentId() : null;
        }
    }

    private List<PermissionNode> buildTree(List<IamPermissionEntity> list) {
        Map<Long, List<IamPermissionEntity>> byParent = new LinkedHashMap<>();
        Set<Long> existingIds = new HashSet<>();
        for (IamPermissionEntity item : list) {
            if (item.getId() != null) {
                existingIds.add(item.getId());
            }
        }
        for (IamPermissionEntity item : list) {
            long parentId = item.getParentId() == null ? 0L : item.getParentId();
            // 若父节点不在当前可见集合中则自动归位至根节点，支持任意深度的孤立子树安全展示
            long effectiveParent = (parentId == 0L || existingIds.contains(parentId)) ? parentId : 0L;
            byParent.computeIfAbsent(effectiveParent, k -> new ArrayList<>()).add(item);
        }
        return assembleChildren(0L, byParent, new HashSet<>());
    }

    private List<PermissionNode> assembleChildren(Long parentId,
                                                  Map<Long, List<IamPermissionEntity>> byParent,
                                                  Set<Long> recursionPath) {
        List<IamPermissionEntity> children = byParent.getOrDefault(parentId, List.of());
        List<PermissionNode> result = new ArrayList<>();
        for (IamPermissionEntity entity : children.stream()
                .sorted(Comparator.comparingInt(e -> e.getSortOrder() == null ? 0 : e.getSortOrder()))
                .toList()) {
            Long id = entity.getId();
            if (id != null && !recursionPath.add(id)) {
                continue;
            }
            List<PermissionNode> subChildren = id == null
                    ? List.of()
                    : assembleChildren(id, byParent, recursionPath);
            if (id != null) {
                recursionPath.remove(id);
            }
            result.add(toNode(entity, subChildren));
        }
        return result;
    }

    private PermissionNode toNode(IamPermissionEntity e, List<PermissionNode> children) {
        return new PermissionNode(
                e.getId(),
                e.getParentId(),
                e.getPermCode(),
                e.getPermName(),
                e.getPermType(),
                e.getRoutePath(),
                e.getComponentPath(),
                e.getIcon(),
                e.getSortOrder(),
                e.getVisible(),
                e.getStatus(),
                children
        );
    }

    public record PermissionNode(
            Long id,
            Long parentId,
            String permCode,
            String permName,
            String permType,
            String routePath,
            String componentPath,
            String icon,
            Integer sortOrder,
            Integer visible,
            String status,
            List<PermissionNode> children
    ) {
    }

    public record SavePermissionCommand(
            Long parentId,
            String permCode,
            String permName,
            String permType,
            String routePath,
            String componentPath,
            String icon,
            Integer sortOrder,
            Integer visible,
            String status
    ) {
    }
}
