package com.bootfather.core.system.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 系统治理（IAM 用户、角色、菜单权限、部门与审计）自动装配入口。
 *
 * <p>为何显式声明 {@link MapperScan} 与 {@link ComponentScan}：
 * 确保下游商业模板工程即使采用独立根包名（非 {@code com.bootfather}），
 * 仅引入 {@code bootfather-core-system} 依赖即可零配置自动装配全部 IAM 能力。</p>
 */
@AutoConfiguration
@MapperScan("com.bootfather.core.system.mapper")
@ComponentScan("com.bootfather.core.system")
public class BootFatherSystemAutoConfiguration {
}
