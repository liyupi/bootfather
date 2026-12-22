package com.bootfather.core.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.mapper.IamUserMapper;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * 首次启动内置账号口令自举器。
 *
 * <p>为何不在 Flyway SQL 中硬编码固定密文：
 * 通过在应用首次启动时以当前 {@link SmCryptoToolkit#hashPassword(String)} 动态为占位种子账号生成独立加盐 SM3 哈希，
 * 既确保 MySQL/PG 种子脚本洁净统一，又保证每个部署实例的默认口令拥有独立随机盐值。</p>
 *
 * <p>为何实现 {@link SmartInitializingSingleton} 而非监听 {@code ApplicationReadyEvent}：
 * 确保在 Flyway 迁移与 MyBatis-Plus 全部初始化完成后、Tomcat 正式开放 HTTP 端口接收登录请求之前完成口令自举，
 * 彻底消除容器/K8s 冷启动探针刚通过时首笔登录偶发命中占位哈希的竞态窗口。</p>
 */
@Component
public class IamBootstrapInitializer implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(IamBootstrapInitializer.class);

    private static final Map<String, String> BOOTSTRAP_SECRETS = Map.of(
            "__BOOTSTRAP_ADMIN__", "Admin@2026!",
            "__BOOTSTRAP_LEAD__", "Lead@2026!",
            "__BOOTSTRAP_STAFF__", "Staff@2026!"
    );

    private final IamUserMapper userMapper;

    public IamBootstrapInitializer(IamUserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public void afterSingletonsInstantiated() {
        initializeSeedPasswords();
    }

    public void initializeSeedPasswords() {
        for (Map.Entry<String, String> entry : BOOTSTRAP_SECRETS.entrySet()) {
            var users = userMapper.selectList(new LambdaQueryWrapper<IamUserEntity>()
                    .eq(IamUserEntity::getPasswordHash, entry.getKey()));
            for (IamUserEntity user : users) {
                user.setPasswordHash(SmCryptoToolkit.hashPassword(entry.getValue()));
                userMapper.updateById(user);
                log.info("Initialized SM3 salted password hash for seed account: {}", user.getUsername());
            }
        }
    }
}
