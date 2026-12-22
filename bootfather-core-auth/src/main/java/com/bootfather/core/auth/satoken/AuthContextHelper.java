package com.bootfather.core.auth.satoken;

import cn.dev33.satoken.stp.StpUtil;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.util.Optional;

/**
 * 当前登录认证主体读取工具类（供行级数据权限、权限感知 RAG、MCP 鉴权与业务服务复用）。
 */
public final class AuthContextHelper {

    public static final String SESSION_SUBJECT_KEY = "bf:auth:subject";

    private AuthContextHelper() {
    }

    /**
     * 安全判断当前请求是否携带了有效登录 Token（即使 Session 中主体快照缺失也会返回 {@code true}）。
     *
     * @return 当前存在有效 Sa-Token 登录态返回 {@code true}
     */
    public static boolean isLoggedIn() {
        try {
            return StpUtil.isLogin();
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * 安全尝试读取当前请求对应的登录主体；非 Web 请求或未登录场景返回空而不抛异常。
     *
     * @return 当前认证主体
     */
    public static Optional<AuthSubject> currentSubject() {
        try {
            if (!StpUtil.isLogin()) {
                return Optional.empty();
            }
            Object raw = StpUtil.getSession().get(SESSION_SUBJECT_KEY);
            if (raw instanceof AuthSubject subject) {
                return Optional.of(subject);
            }
            return Optional.empty();
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    /**
     * 强制要求当前已登录并返回主体快照，未登录抛出 HTTP 401 业务异常。
     *
     * @return 当前认证主体
     */
    public static AuthSubject requireSubject() {
        return currentSubject().orElseThrow(
                () -> new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED));
    }

    /**
     * 将主体快照写入当前登录用户的 Sa-Token Session。
     *
     * @param subject 主体快照
     */
    public static void bindSubject(AuthSubject subject) {
        StpUtil.getSession().set(SESSION_SUBJECT_KEY, subject);
    }
}
