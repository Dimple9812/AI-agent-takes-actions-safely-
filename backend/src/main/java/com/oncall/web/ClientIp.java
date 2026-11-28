package com.oncall.web;

import com.oncall.common.Hashing;
import jakarta.servlet.http.HttpServletRequest;

public final class ClientIp {
    private ClientIp() {
    }

    /**
     * The client address as the servlet container resolved it. Behind a proxy set
     * server.forward-headers-strategy=native so Tomcat takes it from X-Forwarded-For, walking from the
     * right past trusted internal proxies; a client-supplied left-most value is never trusted.
     */
    public static String of(HttpServletRequest req) {
        return req.getRemoteAddr();
    }

    /** Stored instead of the IP. */
    public static String hash(HttpServletRequest req) {
        return Hashing.sha256("agent-client:" + of(req)).substring(0, 16);
    }
}
