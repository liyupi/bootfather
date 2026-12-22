package com.bootfather.core.framework.json;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/**
 * 面向前端浏览器安全整数精度的 Jackson 3 {@link Long} 序列化器。
 *
 * <p>为何按 {@code 2^53 - 1}（{@code 9007199254740991}）分界，而非将全部 {@code Long} 盲目转为字符串：
 * MyBatis-Plus {@code IdType.ASSIGN_ID} 生成的 19 位雪花主键超出 JavaScript IEEE-754 双精度浮点安全整数上限，
 * 若按 JSON 数字输出会导致前端末两位被四舍五入丢精度（点击已保存会话/文档时出现 404）；而分页总数、Token 统计、
 * 耗时毫秒与小号种子主键均处于安全整数范围内，保持数字输出可避免破坏前端数值运算、图表渲染与既有契约断言。</p>
 */
public final class JsSafeLongSerializer extends ValueSerializer<Long> {

    /** JavaScript {@code Number.MAX_SAFE_INTEGER}（2^53 - 1）。 */
    public static final long JS_MAX_SAFE_INTEGER = 9_007_199_254_740_991L;

    /** JavaScript {@code Number.MIN_SAFE_INTEGER}（-(2^53 - 1)）。 */
    public static final long JS_MIN_SAFE_INTEGER = -9_007_199_254_740_991L;

    public static final JsSafeLongSerializer INSTANCE = new JsSafeLongSerializer();

    private JsSafeLongSerializer() {
    }

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializationContext ctxt) throws JacksonException {
        if (value == null) {
            gen.writeNull();
            return;
        }
        if (value > JS_MAX_SAFE_INTEGER || value < JS_MIN_SAFE_INTEGER) {
            gen.writeString(value.toString());
        } else {
            gen.writeNumber(value);
        }
    }
}
