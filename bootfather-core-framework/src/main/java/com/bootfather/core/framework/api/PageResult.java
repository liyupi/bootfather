package com.bootfather.core.framework.api;

import com.baomidou.mybatisplus.core.metadata.IPage;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * 统一分页结果模型（符合 OpenAPI 3.1 契约，避免向外部暴露 MyBatis-Plus 内部 IPage 结构）。
 *
 * @param items      当前页数据列表
 * @param total      总记录数
 * @param page       当前页码（从 1 开始）
 * @param pageSize   每页条数
 * @param totalPages 总页数
 * @param <T>        条目类型
 */
public record PageResult<T>(
        List<T> items,
        long total,
        long page,
        long pageSize,
        long totalPages
) {

    /**
     * 构造空分页结果。
     *
     * @param page     当前页码
     * @param pageSize 每页条数
     * @param <T>      元素类型
     * @return 空分页响应
     */
    public static <T> PageResult<T> empty(long page, long pageSize) {
        return new PageResult<>(Collections.emptyList(), 0L, page, pageSize, 0L);
    }

    /**
     * 将 MyBatis-Plus {@link IPage} 转换为标准 {@link PageResult}。
     *
     * @param page MyBatis-Plus 分页对象
     * @param <T>  元素类型
     * @return 标准分页结果
     */
    public static <T> PageResult<T> from(IPage<T> page) {
        List<T> records = page.getRecords() == null ? Collections.emptyList() : List.copyOf(page.getRecords());
        return new PageResult<>(records, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * 将 MyBatis-Plus {@link IPage} 经过 DTO 映射器转换为标准 {@link PageResult}。
     *
     * @param page   MyBatis-Plus 分页对象
     * @param mapper 实体到视图对象的转换函数
     * @param <S>    源实体类型
     * @param <T>    目标视图类型
     * @return 标准分页结果
     */
    public static <S, T> PageResult<T> from(IPage<S> page, Function<S, T> mapper) {
        List<T> mapped = page.getRecords() == null
                ? Collections.emptyList()
                : page.getRecords().stream().map(mapper).toList();
        return new PageResult<>(mapped, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * 基于内存集合构建分页结果。
     *
     * @param items    当前页数据
     * @param total    总记录数
     * @param page     当前页码
     * @param pageSize 每页条数
     * @param <T>      元素类型
     * @return 标准分页结果
     */
    public static <T> PageResult<T> of(List<T> items, long total, long page, long pageSize) {
        long safeSize = Math.max(1, pageSize);
        long totalPages = total == 0 ? 0 : (total + safeSize - 1) / safeSize;
        return new PageResult<>(items == null ? Collections.emptyList() : List.copyOf(items), total, page, safeSize, totalPages);
    }
}
