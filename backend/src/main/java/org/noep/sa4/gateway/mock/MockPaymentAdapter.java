package org.noep.sa4.gateway.mock;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.noep.sa4.gateway.api.GatewayException;
import org.noep.sa4.gateway.api.PaymentGateway;
import org.noep.sa4.gateway.mock.server.MockPaymentServer;
import org.noep.sa4.gateway.support.GatewayInvoker;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Adapter SA1 → (simulated) MockPay. A Razorpay adapter would implement the same interface. */
@Component
@ConditionalOnMockProviders
public class MockPaymentAdapter implements PaymentGateway {

    private static final String PROVIDER = "PAYGATE";
    private final MockPaymentServer server;
    private final ObjectMapper mapper;

    public MockPaymentAdapter(MockPaymentServer server, ObjectMapper mapper) {
        this.server = server;
        this.mapper = mapper;
    }

    @Override
    public String providerName() {
        return PROVIDER;
    }

    @Override
    public ProviderOrder createOrder(CreateOrder request) {
        var o = GatewayInvoker.call(PROVIDER, 5000, () -> server.createOrder(request.amountPaise(), request.currency(),
                request.receipt(), request.idempotencyKey(), request.notes()));
        return new ProviderOrder(o.id, o.status(), "/checkout/" + o.id, o.createdAt);
    }

    @Override
    public ProviderOrderStatus fetchOrder(String providerOrderId) {
        return GatewayInvoker.call(PROVIDER, 5000, () -> {
            var o = server.getOrder(providerOrderId);
            synchronized (o) {
                var payments = o.payments.stream().map(p -> new ProviderPayment(p.id, p.state, p.method, p.amountPaise,
                        p.errorReason, p.createdAt)).toList();
                return new ProviderOrderStatus(o.id, o.status(), o.amountPaise, payments);
            }
        });
    }

    @Override
    public boolean verifyWebhookSignature(String rawBody, String signature) {
        return server.verifySignature(rawBody, signature);
    }

    @Override
    public WebhookEvent parseWebhook(String rawBody) {
        try {
            JsonNode root = mapper.readTree(rawBody);
            JsonNode p = root.path("payload").path("payment");
            PaymentState state = switch (p.path("status").asText()) {
                case "captured" -> PaymentState.CAPTURED;
                case "failed" -> PaymentState.FAILED;
                case "refunded" -> PaymentState.REFUNDED;
                default -> PaymentState.PENDING;
            };
            ProviderPayment payment = new ProviderPayment(p.path("id").asText(), state, p.path("method").asText(null),
                    p.path("amount").asLong(), p.hasNonNull("error_reason") ? p.get("error_reason").asText() : null,
                    Instant.ofEpochSecond(p.path("created_at").asLong()));
            return new WebhookEvent(root.path("id").asText(), root.path("event").asText(), p.path("order_id").asText(), payment);
        } catch (Exception e) {
            throw new GatewayException(GatewayException.Type.INVALID_REQUEST, PROVIDER, "Malformed webhook payload");
        }
    }

    @Override
    public ProviderRefund refund(String providerPaymentId, long amountPaise, String reason) {
        String id = GatewayInvoker.call(PROVIDER, 5000, () -> server.refund(providerPaymentId, amountPaise));
        return new ProviderRefund(id, "processed");
    }
}
