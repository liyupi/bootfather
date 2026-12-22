package com.bootfather.core.system.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 权限资源与菜单实体（{@code bf_iam_permission}，统一建模目录、菜单、按钮与 API 权限）。
 */
@TableName("bf_iam_permission")
public class IamPermissionEntity extends AuditableEntity {

    /** 父节点 ID（根节点为 0）。 */
    private Long parentId;

    /** 细粒度权限码（例如 {@code iam:user:write}）。 */
    private String permCode;

    /** 菜单或按钮显示名称。 */
    private String permName;

    /** 资源类型（DIRECTORY / MENU / BUTTON / API）。 */
    private String permType;

    /** 前端路由路径。 */
    private String routePath;

    /** 前端组件标识路径。 */
    private String componentPath;

    /** 菜单图标名。 */
    private String icon;

    /** 显示顺序。 */
    private Integer sortOrder;

    /** 是否在侧边栏可见（1=可见，0=隐藏）。 */
    private Integer visible;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }

    public String getPermCode() {
        return permCode;
    }

    public void setPermCode(String permCode) {
        this.permCode = permCode;
    }

    public String getPermName() {
        return permName;
    }

    public void setPermName(String permName) {
        this.permName = permName;
    }

    public String getPermType() {
        return permType;
    }

    public void setPermType(String permType) {
        this.permType = permType;
    }

    public String getRoutePath() {
        return routePath;
    }

    public void setRoutePath(String routePath) {
        this.routePath = routePath;
    }

    public String getComponentPath() {
        return componentPath;
    }

    public void setComponentPath(String componentPath) {
        this.componentPath = componentPath;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Integer getVisible() {
        return visible;
    }

    public void setVisible(Integer visible) {
        this.visible = visible;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
