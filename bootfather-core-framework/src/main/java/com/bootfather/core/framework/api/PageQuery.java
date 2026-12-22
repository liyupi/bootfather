package com.bootfather.core.framework.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 统一分页查询入参契约（限制单页上限以防止恶意大分页拖垮数据库）。
 */
public class PageQuery {

    /** 当前页码（从 1 开始）。 */
    @Min(value = 1, message = "页码最小为 1")
    private long page = 1;

    /** 每页记录数（默认 20，最大允许 200）。 */
    @Min(value = 1, message = "每页条数最小为 1")
    @Max(value = 200, message = "每页条数不能超过 200")
    private long pageSize = 20;

    /** 可选关键字模糊检索词。 */
    private String keyword;

    public long getPage() {
        return page;
    }

    public void setPage(long page) {
        this.page = Math.max(1, page);
    }

    public long getPageSize() {
        return pageSize;
    }

    public void setPageSize(long pageSize) {
        this.pageSize = Math.min(200, Math.max(1, pageSize));
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }
}
