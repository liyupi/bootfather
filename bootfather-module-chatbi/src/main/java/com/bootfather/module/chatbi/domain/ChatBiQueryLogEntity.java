package com.bootfather.module.chatbi.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * ChatBI 问数安全审计日志实体（对应表 {@code bf_chatbi_query_log}，仅追加不删除）。
 *
 * <p>同时落库成功查询（{@code SUCCESS}）、AST 门禁阻断尝试（{@code BLOCKED}）及执行异常（{@code FAILED}），
 * 满足等保数据访问可追溯审计要求。</p>
 */
@TableName("bf_chatbi_query_log")
public class ChatBiQueryLogEntity {

    /** 雪花主键。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属租户 ID。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 提问用户主键。 */
    private Long userId;

    /** 提问用户账号。 */
    private String username;

    /** 原始自然语言问题或自定义 SQL 说明。 */
    private String question;

    /** 实际生成或尝试执行的 SQL 语句。 */
    private String generatedSql;

    /** 执行状态（{@code SUCCESS} / {@code BLOCKED} / {@code FAILED}）。 */
    private String status;

    /** 返回结果行数。 */
    private Integer rowCount;

    /** 执行耗时（毫秒）。 */
    private Long latencyMs;

    /** 拦截原因或异常信息。 */
    private String errorMessage;

    /** 审计写入时间。 */
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public String getGeneratedSql() {
        return generatedSql;
    }

    public void setGeneratedSql(String generatedSql) {
        this.generatedSql = generatedSql;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getRowCount() {
        return rowCount;
    }

    public void setRowCount(Integer rowCount) {
        this.rowCount = rowCount;
    }

    public Long getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(Long latencyMs) {
        this.latencyMs = latencyMs;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
