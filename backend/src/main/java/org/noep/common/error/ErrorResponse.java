package org.noep.common.error;

import java.time.Instant;
import java.util.Map;

/** Uniform error body returned by every API. */
public record ErrorResponse(Instant timestamp, int status, String code, String message,
                            Map<String, Object> details, String requestId) {}
