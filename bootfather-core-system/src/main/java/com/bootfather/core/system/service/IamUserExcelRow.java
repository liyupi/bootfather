package com.bootfather.core.system.service;

import cn.idev.excel.annotation.ExcelProperty;

/**
 * 系统用户 FastExcel 批量导入导出行模型（严禁包含口令明文或哈希字段）。
 */
public class IamUserExcelRow {

    @ExcelProperty("登录账号")
    private String username;

    @ExcelProperty("显示姓名")
    private String displayName;

    @ExcelProperty("电子邮箱")
    private String email;

    @ExcelProperty("手机号(导出脱敏/导入明文)")
    private String phone;

    @ExcelProperty("部门ID")
    private Long departmentId;

    @ExcelProperty("状态(ACTIVE/DISABLED)")
    private String status;

    public IamUserExcelRow() {
    }

    public IamUserExcelRow(String username,
                           String displayName,
                           String email,
                           String phone,
                           Long departmentId,
                           String status) {
        this.username = username;
        this.displayName = displayName;
        this.email = email;
        this.phone = phone;
        this.departmentId = departmentId;
        this.status = status;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
