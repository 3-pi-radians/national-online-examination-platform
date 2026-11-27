package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Hashing;
import org.noep.sa2.vault.security.VaultProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Inbound SA3 → SA2 contract: bundle receipt acknowledgements, signed with HMAC-SHA256 over the raw body
 * (header X-SA3-Signature). Unsigned or forged acknowledgements are rejected and audited.
 */
@Component
@RequiredArgsConstructor
public class Sa3AcknowledgementHandler {
    private final VaultProperties props;
    private final ReleaseService releases;
    private final AuditService audit;

    public Map<String, Object> handle(String rawBody, String signature) {
        String expected = Hashing.hmacSha256Hex(props.sa3AckSecret(), rawBody == null ? "" : rawBody);
        if (!Hashing.constantTimeEquals(expected, signature)) {
            audit.recordAs("SYSTEM", "SA3", "BUNDLE_ACK_REJECTED", "BUNDLE", null, "reason=invalid signature");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE", "Acknowledgement signature is not valid");
        }
        JsonNode n = VaultJson.read(rawBody);
        if (!n.hasNonNull("bundleRef")) throw ApiException.badRequest("INVALID_ACK", "bundleRef is required");
        return releases.acknowledge(n.get("bundleRef").asText(), n.path("integrityVerified").asBoolean(false),
                n.path("receiverRef").asText(null), n.path("detail").asText(null));
    }

    /** Signature an SA3 implementation must send for {@code rawBody} (used by tests and the integration guide). */
    public String sign(String rawBody) {
        return Hashing.hmacSha256Hex(props.sa3AckSecret(), rawBody);
    }
}
