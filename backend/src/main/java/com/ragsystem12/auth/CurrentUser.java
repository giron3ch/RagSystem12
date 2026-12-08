package com.ragsystem12.auth;

import com.ragsystem12.common.ApiException;
import org.springframework.security.core.context.SecurityContextHolder;

public final class CurrentUser {
    private CurrentUser() {}

    public static Actor require() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Actor actor)) {
            throw new ApiException(401, "请先登录");
        }
        return actor;
    }

    public static Actor requireAdmin() {
        var actor = require();
        if (!actor.isAdmin()) throw ApiException.forbidden();
        return actor;
    }

    public static Actor requireSuperAdmin() {
        var actor = require();
        if (!actor.isSuperAdmin()) throw ApiException.forbidden();
        return actor;
    }
}
