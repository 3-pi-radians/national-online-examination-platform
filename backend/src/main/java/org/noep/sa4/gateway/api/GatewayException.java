package org.noep.sa4.gateway.api;

import lombok.Getter;

/** Failure reported by an external provider through the gateway. */
@Getter
public class GatewayException extends RuntimeException {

    public enum Type { TIMEOUT, PROVIDER_ERROR, ACCESS_DENIED, INVALID_REQUEST, NOT_FOUND, CONFLICT }

    private final Type type;
    private final String provider;

    public GatewayException(Type type, String provider, String message) {
        super(message);
        this.type = type;
        this.provider = provider;
    }
}
