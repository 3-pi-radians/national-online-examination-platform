package org.noep.sa4.gateway.mock.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.noep.common.config.NoepProperties;
import org.noep.common.util.Money;
import org.noep.sa4.gateway.api.GatewayException;
import org.noep.sa4.gateway.mock.ConditionalOnMockProviders;
import org.noep.sa4.gateway.mock.server.MockDigiLockerServer;
import org.noep.sa4.gateway.mock.server.MockMessagingServer;
import org.noep.sa4.gateway.mock.server.MockPaymentServer;
import org.noep.sa4.gateway.mock.server.SyntheticIdentityRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Endpoints of the SIMULATED external systems (the DigiLocker consent screen, the MockPay hosted checkout
 * and a development outbox for SMS/e-mail). These represent third-party websites, not NOEP APIs, and exist
 * only when mock providers are enabled.
 */
@Tag(name = "Mock external systems (development only)")
@RestController
@RequestMapping("/mock-gateway")
@RequiredArgsConstructor
@ConditionalOnMockProviders
public class MockGatewayController {

    private final SyntheticIdentityRegistry registry;
    private final MockDigiLockerServer digiLocker;
    private final MockPaymentServer payments;
    private final MockMessagingServer messaging;
    private final NoepProperties props;

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mockProviders", true);
        if (props.mock().exposeDevHints()) {
            m.put("testOtp", props.mock().uidai().testOtp());
            m.put("personas", registry.all().stream().map(p -> Map.of(
                    "identityNumber", p.identityNumber(), "name", p.name(), "scenario", p.scenario())).toList());
        }
        return m;
    }

    // ---------------- DigiLocker consent screen ----------------

    @GetMapping("/digilocker/requests/{requestId}")
    public Map<String, Object> consentRequest(@PathVariable String requestId) {
        var r = digiLocker.getRequest(requestId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requestId", r.requestId());
        m.put("scope", r.scope().name());
        m.put("accountName", r.persona().name());
        m.put("digiLockerId", r.persona().digiLockerId());
        m.put("maskedMobile", "******" + r.persona().mobile().substring(6));
        m.put("decided", r.decided());
        m.put("requestedBy", "National Online Examination Platform (NOEP)");
        m.put("dataRequested", r.scope().name().equals("PROFILE")
                ? List.of("Name", "Date of birth", "Gender", "Masked Aadhaar reference")
                : r.persona().documents().stream().map(SyntheticIdentityRegistry.Doc::docType).toList());
        return m;
    }

    public record DecisionRequest(@NotBlank String decision, String simulate) {}

    @PostMapping("/digilocker/requests/{requestId}/decision")
    public MockDigiLockerServer.Decision decide(@PathVariable String requestId, @RequestBody DecisionRequest body) {
        MockDigiLockerServer.Simulation sim = body.simulate() == null ? MockDigiLockerServer.Simulation.NONE
                : MockDigiLockerServer.Simulation.valueOf(body.simulate());
        return digiLocker.decide(requestId, "ALLOW".equalsIgnoreCase(body.decision()), sim);
    }

    // ---------------- MockPay hosted checkout ----------------

    @GetMapping("/payments/orders/{orderId}")
    public Map<String, Object> order(@PathVariable String orderId) {
        var o = payments.getOrder(orderId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", o.id);
        m.put("amountPaise", o.amountPaise);
        m.put("amount", Money.rupees(o.amountPaise));
        m.put("currency", o.currency);
        m.put("receipt", o.receipt);
        m.put("status", o.status());
        m.put("merchant", "NOEP - National Online Examination Platform");
        m.put("description", o.notes.getOrDefault("description", ""));
        synchronized (o) {
            m.put("payments", o.payments.stream().map(p -> Map.of("id", p.id, "state", p.state.name(),
                    "method", p.method)).toList());
        }
        return m;
    }

    public record PayRequest(@NotBlank String method, @NotBlank String outcome, String webhookMode) {}

    @PostMapping("/payments/orders/{orderId}/pay")
    public Map<String, Object> pay(@PathVariable String orderId, @RequestBody PayRequest body) {
        var outcome = MockPaymentServer.Outcome.valueOf(body.outcome());
        var mode = body.webhookMode() == null ? MockPaymentServer.WebhookMode.NORMAL
                : MockPaymentServer.WebhookMode.valueOf(body.webhookMode());
        var p = payments.pay(orderId, body.method(), outcome, mode);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", orderId);
        m.put("outcome", outcome.name());
        if (p != null) {
            m.put("paymentId", p.id);
            m.put("state", p.state.name());
        }
        return m;
    }

    @PostMapping("/payments/orders/{orderId}/resolve-pending")
    public Map<String, Object> resolvePending(@PathVariable String orderId) {
        payments.forceResolvePending(orderId);
        return Map.of("orderId", orderId, "status", payments.getOrder(orderId).status());
    }

    // ---------------- SMS / e-mail outbox ----------------

    @GetMapping("/notifications/outbox")
    public List<MockMessagingServer.OutboxMessage> outbox(@RequestParam(defaultValue = "50") int limit) {
        return messaging.recent(Math.min(limit, 200));
    }

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<Map<String, Object>> onGatewayError(GatewayException e) {
        HttpStatus status = switch (e.getType()) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of("error", e.getMessage()));
    }
}
