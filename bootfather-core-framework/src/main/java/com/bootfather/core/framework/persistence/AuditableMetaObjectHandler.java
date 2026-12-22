package com.bootfather.core.framework.persistence;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.bootfather.core.framework.context.OperatorContextProvider;
import java.time.LocalDateTime;
import org.apache.ibatis.reflection.MetaObject;

/**
 * MyBatis-Plus 审计字段自动填充器。
 *
 * <p>为何通过 {@link OperatorContextProvider} 获取操作人与租户：
 * 保证核心框架层不反向依赖 {@code core-auth} 与 {@code core-tenant}，且在定时任务等无登录态场景下可回退为 {@code system}。</p>
 */
public class AuditableMetaObjectHandler implements MetaObjectHandler {

    private static final String SYSTEM_OPERATOR = "system";

    private final OperatorContextProvider operatorContextProvider;

    public AuditableMetaObjectHandler(OperatorContextProvider operatorContextProvider) {
        this.operatorContextProvider = operatorContextProvider;
    }

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now();
        String operator = operatorContextProvider.currentUsername().orElse(SYSTEM_OPERATOR);
        Long tenantId = operatorContextProvider.currentTenantId();

        this.strictInsertFill(metaObject, "createdAt", LocalDateTime.class, now);
        this.strictInsertFill(metaObject, "updatedAt", LocalDateTime.class, now);
        this.strictInsertFill(metaObject, "createdBy", String.class, operator);
        this.strictInsertFill(metaObject, "updatedBy", String.class, operator);
        this.strictInsertFill(metaObject, "tenantId", Long.class, tenantId == null ? 0L : tenantId);
        this.strictInsertFill(metaObject, "deleted", Integer.class, 0);
        this.strictInsertFill(metaObject, "version", Integer.class, 0);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        String operator = operatorContextProvider.currentUsername().orElse(SYSTEM_OPERATOR);
        // 必须强制覆写而非 strictUpdateFill：先查后改（selectById -> updateById）时实体字段已带旧值非 null，
        // strictUpdateFill 会跳过填充导致 updatedAt/updatedBy 永久冻结。
        if (metaObject.hasSetter("updatedAt")) {
            this.setFieldValByName("updatedAt", LocalDateTime.now(), metaObject);
        }
        if (metaObject.hasSetter("updatedBy")) {
            this.setFieldValByName("updatedBy", operator, metaObject);
        }
    }
}
