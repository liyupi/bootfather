package com.bootfather.core.auth.satoken;

import cn.dev33.satoken.stp.StpInterface;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import java.util.Collections;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Sa-Token 权限与角色数据源桥接实现（通过 {@link IdentityDirectorySeam} 延迟解耦查询）。
 */
public class BootFatherStpInterface implements StpInterface {

    private final ObjectProvider<IdentityDirectorySeam> directoryProvider;

    public BootFatherStpInterface(ObjectProvider<IdentityDirectorySeam> directoryProvider) {
        this.directoryProvider = directoryProvider;
    }

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        IdentityDirectorySeam directory = directoryProvider.getIfAvailable();
        if (directory == null || loginId == null) {
            return Collections.emptyList();
        }
        return directory.loadPermissionCodes(Long.valueOf(loginId.toString()));
    }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        IdentityDirectorySeam directory = directoryProvider.getIfAvailable();
        if (directory == null || loginId == null) {
            return Collections.emptyList();
        }
        return directory.loadRoleCodes(Long.valueOf(loginId.toString()));
    }
}
