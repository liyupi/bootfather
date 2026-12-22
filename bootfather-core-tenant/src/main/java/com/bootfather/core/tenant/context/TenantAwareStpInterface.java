package com.bootfather.core.tenant.context;

import cn.dev33.satoken.stp.StpInterface;
import com.bootfather.core.auth.satoken.BootFatherStpInterface;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 租户感知的 Sa-Token 权限加载适配器。
 *
 * <p>为何在查询指定 {@code loginId} 的角色与权限时临时豁免租户过滤：
 * {@code loginId} 为 Sa-Token 验签后的全局唯一用户雪花主键，当平台级超级管理员（租户 {@code 0}）
 * 携带 {@code X-Tenant-Id} 切换检视子租户数据时，仍需按该管理员自身所属身份加载其 RBAC 权限集。</p>
 */
public class TenantAwareStpInterface implements StpInterface {

    private final BootFatherStpInterface delegate;

    public TenantAwareStpInterface(ObjectProvider<IdentityDirectorySeam> directoryProvider) {
        this.delegate = new BootFatherStpInterface(directoryProvider);
    }

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        return TenantContext.executeIgnoringTenant(() -> delegate.getPermissionList(loginId, loginType));
    }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        return TenantContext.executeIgnoringTenant(() -> delegate.getRoleList(loginId, loginType));
    }
}
