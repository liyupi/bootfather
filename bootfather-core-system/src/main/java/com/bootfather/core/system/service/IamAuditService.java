package com.bootfather.core.system.service;

import cn.idev.excel.FastExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.excel.ExcelCellSecurity;
import com.bootfather.core.system.domain.IamAuditLogEntity;
import com.bootfather.core.system.domain.IamLoginRecordEntity;
import com.bootfather.core.system.mapper.IamAuditLogMapper;
import com.bootfather.core.system.mapper.IamLoginRecordMapper;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 审计日志与登录历史只读检索及合规导出服务（满足等保三级审计留存、多维筛选与 Excel 归档需求）。
 */
@Service
public class IamAuditService {

    private static final int MAX_EXPORT_ROWS = 10_000;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final IamAuditLogMapper auditLogMapper;
    private final IamLoginRecordMapper loginRecordMapper;

    public IamAuditService(IamAuditLogMapper auditLogMapper, IamLoginRecordMapper loginRecordMapper) {
        this.auditLogMapper = auditLogMapper;
        this.loginRecordMapper = loginRecordMapper;
    }

    /**
     * 分页查询操作审计日志（向后兼容无筛选重载）。
     *
     * @param query 分页与关键字条件
     * @return 操作审计分页视图
     */
    public PageResult<IamAuditLogEntity> pageOperationAudits(PageQuery query) {
        return pageOperationAudits(query, null, null, null, null);
    }

    /**
     * 按关键字、模块、成败状态与时间区间分页查询操作审计日志。
     *
     * @param query     分页与关键字条件
     * @param module    可选业务模块
     * @param success   可选执行成败状态
     * @param startTime 可选起始时间
     * @param endTime   可选结束时间
     * @return 操作审计分页视图
     */
    public PageResult<IamAuditLogEntity> pageOperationAudits(PageQuery query,
                                                             String module,
                                                             Boolean success,
                                                             LocalDateTime startTime,
                                                             LocalDateTime endTime) {
        LambdaQueryWrapper<IamAuditLogEntity> wrapper = buildOperationWrapper(
                query.getKeyword(), module, success, startTime, endTime);
        return PageResult.from(auditLogMapper.selectPage(new Page<>(query.getPage(), query.getPageSize()), wrapper));
    }

    /**
     * 使用 FastExcel 导出满足条件的操作审计日志（单次上限 10,000 条防内存打满）。
     *
     * @param keyword   可选关键字
     * @param module    可选业务模块
     * @param success   可选执行成败状态
     * @param startTime 可选起始时间
     * @param endTime   可选结束时间
     * @return XLSX 文件字节数组
     */
    public byte[] exportOperationAuditsToExcel(String keyword,
                                               String module,
                                               Boolean success,
                                               LocalDateTime startTime,
                                               LocalDateTime endTime) {
        LambdaQueryWrapper<IamAuditLogEntity> wrapper = buildOperationWrapper(
                keyword, module, success, startTime, endTime);
        wrapper.last("LIMIT " + MAX_EXPORT_ROWS);
        List<IamAuditExcelRow> rows = auditLogMapper.selectList(wrapper).stream()
                .map(e -> new IamAuditExcelRow(
                        ExcelCellSecurity.neutralizeFormula(e.getOperatorName()),
                        ExcelCellSecurity.neutralizeFormula(e.getModule()),
                        ExcelCellSecurity.neutralizeFormula(e.getAction()),
                        ExcelCellSecurity.neutralizeFormula(e.getHttpMethod()),
                        ExcelCellSecurity.neutralizeFormula(e.getRequestPath()),
                        ExcelCellSecurity.neutralizeFormula(e.getClientIp()),
                        Integer.valueOf(1).equals(e.getSuccess()) ? "成功" : "失败",
                        e.getDurationMs() == null ? 0L : e.getDurationMs(),
                        ExcelCellSecurity.neutralizeFormula(e.getDetail()),
                        e.getCreatedAt() == null ? "" : e.getCreatedAt().format(TS_FMT)
                ))
                .toList();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FastExcel.write(out, IamAuditExcelRow.class)
                .sheet("操作审计日志")
                .doWrite(rows);
        return out.toByteArray();
    }

    /**
     * 分页查询登录历史记录（向后兼容无筛选重载）。
     *
     * @param query 分页与关键字条件
     * @return 登录记录分页视图
     */
    public PageResult<IamLoginRecordEntity> pageLoginRecords(PageQuery query) {
        return pageLoginRecords(query, null, null, null);
    }

    /**
     * 按用户名关键字、成败状态与时间区间分页查询登录记录（含解析后的浏览器与操作系统信息）。
     *
     * @param query     分页与关键字条件
     * @param success   可选登录成败筛选
     * @param startTime 可选起始时间
     * @param endTime   可选结束时间
     * @return 登录记录分页视图
     */
    public PageResult<IamLoginRecordEntity> pageLoginRecords(PageQuery query,
                                                             Boolean success,
                                                             LocalDateTime startTime,
                                                             LocalDateTime endTime) {
        LambdaQueryWrapper<IamLoginRecordEntity> wrapper = new LambdaQueryWrapper<>();
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(IamLoginRecordEntity::getUsername, kw)
                    .or().like(IamLoginRecordEntity::getClientIp, kw)
                    .or().like(IamLoginRecordEntity::getBrowser, kw));
        }
        if (success != null) {
            wrapper.eq(IamLoginRecordEntity::getSuccess, success ? 1 : 0);
        }
        if (startTime != null) {
            wrapper.ge(IamLoginRecordEntity::getCreatedAt, startTime);
        }
        if (endTime != null) {
            wrapper.le(IamLoginRecordEntity::getCreatedAt, endTime);
        }
        wrapper.orderByDesc(IamLoginRecordEntity::getCreatedAt);
        return PageResult.from(loginRecordMapper.selectPage(new Page<>(query.getPage(), query.getPageSize()), wrapper));
    }

    private LambdaQueryWrapper<IamAuditLogEntity> buildOperationWrapper(String keyword,
                                                                        String module,
                                                                        Boolean success,
                                                                        LocalDateTime startTime,
                                                                        LocalDateTime endTime) {
        LambdaQueryWrapper<IamAuditLogEntity> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(IamAuditLogEntity::getOperatorName, kw)
                    .or().like(IamAuditLogEntity::getModule, kw)
                    .or().like(IamAuditLogEntity::getAction, kw)
                    .or().like(IamAuditLogEntity::getDetail, kw));
        }
        if (module != null && !module.isBlank()) {
            wrapper.eq(IamAuditLogEntity::getModule, module.trim());
        }
        if (success != null) {
            wrapper.eq(IamAuditLogEntity::getSuccess, success ? 1 : 0);
        }
        if (startTime != null) {
            wrapper.ge(IamAuditLogEntity::getCreatedAt, startTime);
        }
        if (endTime != null) {
            wrapper.le(IamAuditLogEntity::getCreatedAt, endTime);
        }
        wrapper.orderByDesc(IamAuditLogEntity::getCreatedAt);
        return wrapper;
    }
}
