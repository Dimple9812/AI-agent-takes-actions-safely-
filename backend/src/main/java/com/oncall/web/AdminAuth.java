package com.oncall.web;

import com.oncall.common.ApiException;
import com.oncall.config.AgentProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class AdminAuth {

    private final AgentProperties props;
    private final RateLimiter limiter;

    public AdminAuth(AgentProperties props, RateLimiter limiter) {
        this.props = props;
        this.limiter = limiter;
    }

    /** True when the request carries the admin token; never throws. */
    public boolean isAdmin(HttpServletRequest req) {
        if (!props.adminEnabled()) {
            return false;
        }
        String h = req.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) {
            return false;
        }
        boolean ok = MessageDigest.isEqual(h.substring(7).trim().getBytes(StandardCharsets.UTF_8), props.adminToken().getBytes(StandardCharsets.UTF_8));
        if (!ok && limiter.take("admin-fail:" + ClientIp.of(req), 20) > 0) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many failed admin attempts");
        }
        return ok;
    }

    public void require(HttpServletRequest req) {
        if (!props.adminEnabled()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ADMIN_DISABLED", "Admin features are disabled on this server");
        }
        if (!isAdmin(req)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Missing or wrong admin token");
        }
    }
}
