package com.bootfather.core.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.domain.AiConversationEntity;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * AI 对话会话 Mapper（{@code bf_ai_conversation}）。
 */
@Mapper
public interface AiConversationMapper extends BaseMapper<AiConversationEntity> {

    /**
     * 原子递增会话消息计数并刷新最新模型元信息，避免同会话并发多轮对话因旧 {@code @Version} 静默丢弃计数更新。
     *
     * @param id           会话主键
     * @param delta        新增消息条数（通常为 2）
     * @param providerCode 本轮实际使用的提供方编码
     * @param modelName    本轮实际使用的模型名称
     * @param updatedAt    更新时间
     * @return 受影响行数
     */
    @Update("UPDATE bf_ai_conversation SET message_count = COALESCE(message_count, 0) + #{delta}, "
            + "provider_code = #{providerCode}, model_name = #{modelName}, updated_at = #{updatedAt} "
            + "WHERE id = #{id} AND deleted = 0")
    int incrementMessageCountAndModel(@Param("id") Long id,
                                      @Param("delta") int delta,
                                      @Param("providerCode") String providerCode,
                                      @Param("modelName") String modelName,
                                      @Param("updatedAt") LocalDateTime updatedAt);
}
