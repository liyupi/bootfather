package com.bootfather.core.infra.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.monitor.RuntimePerformanceTracker;
import com.bootfather.core.framework.web.guard.OperationLog;
import com.bootfather.core.infra.service.InfraMonitorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 系统运维监控 REST 接口（服务器 JVM/CPU/磁盘/虚拟线程 + HikariCP 连接池 + Redis INFO + 多级缓存 + 在线会话）。
 */
@Tag(name = "Infra Operations Monitor", description = "服务器运行时指标、HikariCP 连接池、Redis INFO、多级缓存与在线会话监控")
@RestController
@RequestMapping("/api/v1/infra/monitor")
public class InfraMonitorController {

    private final InfraMonitorService monitorService;

    public InfraMonitorController(InfraMonitorService monitorService) {
        this.monitorService = monitorService;
    }

    @Operation(summary = "查询当前节点服务器、JVM、虚拟线程、HikariCP 与 Redis 综合指标（仅限平台超管）")
    @SaCheckPermission("infra:monitor:read")
    @GetMapping("/server")
    public ApiResponse<InfraMonitorService.ServerMetricsView> serverMetrics() {
        assertPlatformSuperAdmin();
        return ApiResponse.ok(monitorService.getServerMetrics());
    }

    @Operation(summary = "查询真实 HikariCP 数据库连接池运行时状态（仅限平台超管）")
    @SaCheckPermission("infra:monitor:read")
    @GetMapping("/datasource")
    public ApiResponse<InfraMonitorService.DatasourcePoolMetrics> datasourceMetrics() {
        assertPlatformSuperAdmin();
        return ApiResponse.ok(monitorService.getDatasourceMetrics());
    }

    @Operation(summary = "查询真实 Redis 服务端 INFO 指标（离线时安全降级返回，仅限平台超管）")
    @SaCheckPermission("infra:monitor:read")
    @GetMapping("/redis")
    public ApiResponse<InfraMonitorService.RedisServerInfo> redisInfo() {
        assertPlatformSuperAdmin();
        return ApiResponse.ok(monitorService.getRedisInfo());
    }

    @Operation(summary = "查询在线用户会话列表（支持按账号/昵称/设备/用户ID关键词过滤）")
    @SaCheckPermission("infra:monitor:read")
    @GetMapping("/sessions")
    public ApiResponse<List<AuthService.OnlineSessionSummary>> onlineSessions(
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(monitorService.listOnlineSessions(keyword));
    }

    @Operation(summary = "查询 L1 Caffeine 与 L2 Redisson 多级缓存实时统计（仅限平台超管）")
    @SaCheckPermission("infra:monitor:read")
    @GetMapping("/cache")
    public ApiResponse<MultiLevelCacheService.CacheRuntimeStats> cacheMetrics() {
        assertPlatformSuperAdmin();
        return ApiResponse.ok(monitorService.getCacheMetrics());
    }

    @Operation(summary = "查询运行时慢接口、慢 SQL 环形缓冲区与热点接口性能统计（仅限平台超管）")
    @SaCheckPermission("infra:monitor:read")
    @GetMapping("/performance")
    public ApiResponse<RuntimePerformanceTracker.PerformanceSnapshot> performanceMetrics() {
        assertPlatformSuperAdmin();
        return ApiResponse.ok(monitorService.getPerformanceMetrics());
    }

    @Operation(summary = "清空当前节点 L1 本地 Caffeine 缓存（仅限平台超管）")
    @SaCheckPermission("infra:monitor:write")
    @OperationLog(module = "INFRA_MONITOR", action = "CLEAR_L1_CACHE", description = "清空 L1 本地缓存")
    @DeleteMapping("/cache/l1")
    public ApiResponse<Void> clearL1Cache() {
        assertPlatformSuperAdmin();
        monitorService.clearLocalL1Cache();
        return ApiResponse.ok();
    }

    private void assertPlatformSuperAdmin() {
        AuthSubject subject = AuthContextHelper.requireSubject();
        if (!subject.isPlatformSuperAdmin()) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "全局主机、连接池、Redis、多级缓存与慢 SQL 性能监控仅限平台超级管理员（租户 0）操作");
        }
    }
}
