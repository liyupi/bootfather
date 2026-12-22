package ${packageName};

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import ${packageName}.domain.${entityName}Entity;
import ${packageName}.mapper.${entityName}Mapper;
import ${packageName}.service.${entityName}Service;
<#if hasBigDecimal>
import java.math.BigDecimal;
</#if>
<#if hasLocalDate>
import java.time.LocalDate;
</#if>
<#if hasLocalDateTime>
import java.time.LocalDateTime;
</#if>
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ${businessTitle}服务核心 CRUD 单元测试（JUnit 5 + Mockito，由 BootFather 代码生成器自动生成）。
 *
 * @author ${author}
 */
@ExtendWith(MockitoExtension.class)
class ${entityName}ServiceTest {

    @Mock
    private ${entityName}Mapper mapper;

    private ${entityName}Service service;

    @BeforeEach
    void setUp() {
        this.service = new ${entityName}Service(mapper);
    }

    @Test
    void createAndGetByIdShouldSucceed() {
        ${entityName}Service.SaveCommand command = new ${entityName}Service.SaveCommand(
<#list columns as col>
                ${col.sampleJavaLiteral}<#if col_has_next>,</#if>
</#list>
        );
        when(mapper.insert(any(${entityName}Entity.class))).thenAnswer(inv -> {
            ${entityName}Entity target = inv.getArgument(0);
            target.setId(1001L);
            return 1;
        });

        ${entityName}Service.${entityName}View created = service.create(command);

        assertThat(created.id()).isEqualTo(1001L);
        verify(mapper).insert(any(${entityName}Entity.class));

        ${entityName}Entity stored = new ${entityName}Entity();
        stored.setId(1001L);
<#list columns as col>
        stored.set${col.pascalFieldName}(${col.sampleJavaLiteral});
</#list>
        when(mapper.selectById(1001L)).thenReturn(stored);

        ${entityName}Service.${entityName}View loaded = service.getById(1001L);
        assertThat(loaded.id()).isEqualTo(1001L);
    }

    @Test
    void getByIdMissingShouldThrowResourceNotFound() {
        when(mapper.selectById(9999L)).thenReturn(null);

        assertThatThrownBy(() -> service.getById(9999L))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void updateAndDeleteShouldDelegateToMapper() {
        ${entityName}Entity existing = new ${entityName}Entity();
        existing.setId(2002L);
        when(mapper.selectById(2002L)).thenReturn(existing);

        ${entityName}Service.SaveCommand updateCmd = new ${entityName}Service.SaveCommand(
<#list columns as col>
                ${col.updatedSampleJavaLiteral}<#if col_has_next>,</#if>
</#list>
        );
        service.update(2002L, updateCmd);
        verify(mapper).updateById(existing);

        service.delete(2002L);
        verify(mapper).deleteById(2002L);
    }
}
