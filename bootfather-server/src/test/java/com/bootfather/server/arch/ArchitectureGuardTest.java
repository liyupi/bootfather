package com.bootfather.server.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * BootFather 架构红线自动门禁测试（CI 必跑）。
 *
 * <p>强制守护 AGENTS.md 定义的架构边界：AI 防腐层隔离、分层约束、可插拔模块解耦、
 * Jakarta EE 11 纯净性及 100% 净室原创命名纪律。</p>
 */
class ArchitectureGuardTest {

    private static final Set<String> FORBIDDEN_COMPETITOR_SIMPLE_NAMES = Set.of(
            "AjaxResult", "TableDataInfo", "LoginBody", "RuoYiConfig", "RuoyiApplication"
    );

    private static final Set<String> FORBIDDEN_COMPETITOR_SUBSTRINGS = Set.of(
            "ruoyi", "jeecg", "yudao", "vben"
    );

    private static JavaClasses importedClasses;

    @BeforeAll
    static void loadClasses() {
        importedClasses = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.bootfather");
    }

    @Test
    @DisplayName("AI Anti-Corruption Layer: only ..adapter.springai.. may depend on Spring AI / Spring AI Alibaba")
    void onlySpringAiAdapterMayImportSpringAi() {
        ArchRule rule = noClasses()
                .that().resideOutsideOfPackage("..adapter.springai..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework.ai..", "com.alibaba.cloud.ai..")
                .allowEmptyShould(true);
        rule.check(importedClasses);
    }

    @Test
    @DisplayName("Strict Layering: web controllers must not depend directly on MyBatis mappers")
    void controllersMustNotDependOnMappers() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("..web..")
                .or().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat()
                .resideInAPackage("..mapper..")
                .allowEmptyShould(true);
        rule.check(importedClasses);
    }

    @Test
    @DisplayName("Jakarta EE 11 Purity: no legacy javax.servlet or javax.persistence imports")
    void noLegacyJavaxEnterpriseImports() {
        ArchRule rule = noClasses()
                .should().dependOnClassesThat()
                .resideInAnyPackage("javax.servlet..", "javax.persistence..")
                .allowEmptyShould(true);
        rule.check(importedClasses);
    }

    @Test
    @DisplayName("Clean-Room Originality: forbid competitor signature class names")
    void forbidCompetitorSignatureClassNames() {
        ArchRule ruoyiRule = noClasses()
                .should().haveSimpleNameContaining("RuoYi")
                .allowEmptyShould(true);
        ArchRule jeecgRule = noClasses()
                .should().haveSimpleNameContaining("Jeecg")
                .allowEmptyShould(true);
        ruoyiRule.check(importedClasses);
        jeecgRule.check(importedClasses);

        importedClasses.forEach(javaClass -> {
            String simpleName = javaClass.getSimpleName();
            if (FORBIDDEN_COMPETITOR_SIMPLE_NAMES.contains(simpleName)) {
                throw new AssertionError("Forbidden competitor class name detected: " + javaClass.getFullName());
            }
            String lower = simpleName.toLowerCase(java.util.Locale.ROOT);
            for (String token : FORBIDDEN_COMPETITOR_SUBSTRINGS) {
                if (lower.contains(token)) {
                    throw new AssertionError("Forbidden competitor identifier '" + token
                            + "' detected in class: " + javaClass.getFullName());
                }
            }
        });
    }

    @Test
    @DisplayName("Reversible Plugins: peer optional modules must not directly cross-depend on each other")
    void peerOptionalModulesMustStayDecoupled() {
        String[] optionalModules = {
                "com.bootfather.module.aibridge..",
                "com.bootfather.module.pay..",
                "com.bootfather.module.social..",
                "com.bootfather.module.chatbi..",
                "com.bootfather.module.workflow.."
        };
        for (String sourcePkg : optionalModules) {
            for (String targetPkg : optionalModules) {
                if (!sourcePkg.equals(targetPkg)) {
                    ArchRule rule = noClasses()
                            .that().resideInAPackage(sourcePkg)
                            .should().dependOnClassesThat()
                            .resideInAPackage(targetPkg)
                            .allowEmptyShould(true);
                    rule.check(importedClasses);
                }
            }
        }
    }
}
