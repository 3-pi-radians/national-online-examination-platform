package org.noep.common.web;

import org.slf4j.MDC;

/** Per-request values (request id, client IP) stored in the logging MDC. */
public final class RequestContext {
    public static final String REQUEST_ID = "requestId";
    public static final String CLIENT_IP = "clientIp";

    private RequestContext() {}

    public static String requestId() {
        return MDC.get(REQUEST_ID);
    }

    public static String clientIp() {
        String ip = MDC.get(CLIENT_IP);
        return ip == null ? "unknown" : ip;
    }
}
