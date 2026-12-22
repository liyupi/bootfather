package ${packageName}.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
<#if hasBigDecimal>
import java.math.BigDecimal;
</#if>
<#if hasLocalDate>
import java.time.LocalDate;
</#if>
<#if hasLocalDateTime>
import java.time.LocalDateTime;
</#if>

/**
 * ${businessTitle}领域实体（映射物理表 {@code ${tableName}}，由 BootFather 代码生成器生成）。
 *
 * @author ${author}
 */
@TableName("${tableName}")
public class ${entityName}Entity extends AuditableEntity {
<#list columns as col>

    /** ${col.label}（列 {@code ${col.columnName}}）。 */
    private ${col.javaType} ${col.fieldName};
</#list>
<#list columns as col>

    public ${col.javaType} get${col.pascalFieldName}() {
        return ${col.fieldName};
    }

    public void set${col.pascalFieldName}(${col.javaType} ${col.fieldName}) {
        this.${col.fieldName} = ${col.fieldName};
    }
</#list>
}
