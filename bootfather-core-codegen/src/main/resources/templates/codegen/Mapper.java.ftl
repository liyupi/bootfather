package ${packageName}.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import ${packageName}.domain.${entityName}Entity;
import org.apache.ibatis.annotations.Mapper;

/**
 * ${businessTitle}持久层 Mapper（基于 MyBatis-Plus Boot 4 双原生方言）。
 *
 * @author ${author}
 */
@Mapper
public interface ${entityName}Mapper extends BaseMapper<${entityName}Entity> {
}
