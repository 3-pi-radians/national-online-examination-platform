package org.noep.sa4.gateway.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Razorpay-style payment gateway contract (orders, hosted checkout, signed webhooks, status enquiry, refunds). */
public interface PaymentGateway {

    String providerName();

    ProviderOrder createOrder(CreateOrder request);

    /** Status enquiry: authoritative state of an order and its payment attempts. */
    ProviderOrderStatus fetchOrder(String providerOrderId);

    boolean verifyWebhookSignature(String rawBody, String signature);

    WebhookEvent parseWebhook(String rawBody);

    ProviderRefund refund(String providerPaymentId, long amountPaise, String reason);

    record CreateOrder(long amountPaise, String currency, String receipt, String idempotencyKey,
                       Map<String, String> notes) {}

    record ProviderOrder(String providerOrderId, String status, String checkoutUrl, Instant createdAt) {}

    enum PaymentState { CAPTURED, FAILED, PENDING, REFUNDED }

    record ProviderPayment(String paymentId, PaymentState state, String method, long amountPaise,
                           String errorReason, Instant createdAt) {}

    record ProviderOrderStatus(String providerOrderId, String status, long amountPaise,
                               List<ProviderPayment> payments) {}

    record WebhookEvent(String eventId, String eventType, String providerOrderId, ProviderPayment payment) {}

    record ProviderRefund(String refundId, String status) {}
}
