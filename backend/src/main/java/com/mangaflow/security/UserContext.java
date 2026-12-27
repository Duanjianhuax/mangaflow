package com.mangaflow.security;

import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;

/**
 * 当前请求的登录上下文。
 * 注意：SSE 返回后异步线程里 ThreadLocal 已清空，需要提前把用户信息取出来传进异步任务。
 */
public final class UserContext {

    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(LoginUser user) {
        HOLDER.set(user);
    }

    public static LoginUser get() {
        return HOLDER.get();
    }

    public static LoginUser require() {
        LoginUser user = HOLDER.get();
        if (user == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, "未登录");
        }
        return user;
    }

    public static Long userId() {
        return require().getId();
    }

    public static Long workspaceId() {
        return require().getWorkspaceId();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
