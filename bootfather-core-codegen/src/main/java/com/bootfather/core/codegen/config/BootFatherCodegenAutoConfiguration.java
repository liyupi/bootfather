package com.bootfather.core.codegen.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.ComponentScan;

/**
 * BootFather 双模低代码与代码生成核心模块自动装配入口。
 *
 * <p>聚合轻量化 JSON Schema 动态表单引擎（Mode A）与双原生数据库自省 + FreeMarker 全栈规范代码生成器（Mode B），
 * 全程零 Spring AI 直接依赖，仅通过 {@code bootfather-core-ai} 领域服务按需调用大模型能力。</p>
 */
@AutoConfiguration
@MapperScan({
        "com.bootfather.core.codegen.form.mapper",
        "com.bootfather.core.codegen.generator.mapper"
})
@ComponentScan("com.bootfather.core.codegen")
public class BootFatherCodegenAutoConfiguration {
}
