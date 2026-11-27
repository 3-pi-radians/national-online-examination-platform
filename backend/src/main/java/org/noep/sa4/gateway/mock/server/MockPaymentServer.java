package org.noep.sa4.gateway.mock.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.config.NoepProperties;
import org.noep.common.util.Hashing;
import org.noep.common.util.Refs;
import org.noep.sa4.gateway.api.GatewayException;
import org.noep.sa4.gateway.api.PaymentGateway.PaymentState;
import org.noep.sa4.gateway.mock.ConditionalOnMockProviders;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Simulated Razorpay-like payment gateway ("MockPay"). Holds orders and payments, renders the hosted
 * checkout (via the mock web controller), sends HMAC-signed webhooks to the platform and answers
 * status enquiries and refunds.
 */
@Slf4j
@Component
@ConditionalOnMockProviders
public class MockPaymentServer {

    public static final String SIGNATURE_HEADER = "X-MockPay-Signature";

    public enum Outcome { SUCCESS, FAIL, PENDING, CANCEL }

    /** How the webhook for a payment is delivered: once, several times, late, or never. */
    public enum WebhookMode { NORMAL, DUPLICATE, DELAYED, NONE }

    public static final class Payment {
        public final String id;
        public final String method;
        public final long amountPaise;
        public final Instant createdAt;
        public volatile PaymentState state;
        public volatile String errorReason;
        public volatile Instant resolveAt;

        Payment(String id, String method, long amountPaise, PaymentState state, String errorReason) {
            this.id = id;
            this.method = method;
            this.amountPaise = amountPaise;
            this.state = state;
            this.errorReason = errorReason;
            this.createdAt = Instant.now();
        }
    }

    public static final class Order {
        public final String id;
        public final long amountPaise;
        public final String currency;
        public final String receipt;
        public final Map<String, String> notes;
        public final Instant createdAt = Instant.now();
        public final List<Payment> payments = new ArrayList<>();

        Order(String id, long amountPaise, String currency, String receipt, Map<String, String> notes) {
            this.id = id;
            this.amountPaise = amountPaise;
            this.currency = currency;
            this.receipt = receipt;
            this.notes = notes;
        }

        public synchronized String status() {
            if (payments.stream().anyMatch(p -> p.state == PaymentState.CAPTURED || p.state == PaymentState.REFUNDED)) {
                return "paid";
            }
            return payments.isEmpty() ? "created" : "attempted";
        }
    }

    private final Map<String, Order> orders = new ConcurrentHashMap<>();
    private final Map<String, String> idempotency = new ConcurrentHashMap<>();
    private final Map<String, String> refundsByPayment = new ConcurrentHashMap<>();
    private final NoepProperties.Mock.Payment config;
    private final ObjectMapper mapper;
    private final Environment environment;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public MockPaymentServer(NoepProperties props, ObjectMapper mapper, Environment environment) {
        this.config = props.mock().payment();
        this.mapper = mapper;
        this.environment = environment;
    }

    public Order createOrder(long amountPaise, String currency, String receipt, String idempotencyKey, Map<String, String> notes) {
        if (amountPaise <= 0) {
            throw new GatewayException(GatewayException.Type.INVALID_REQUEST, "PAYGATE", "amount must be positive");
        }
        String existing = idempotency.get(idempotencyKey);
        if (existing != null) {
            return orders.get(existing);
        }
        Order o = new Order("order_" + Refs.token().substring(0, 14), amountPaise, currency, receipt, Map.copyOf(notes));
        orders.put(o.id, o);
        idempotency.put(idempotencyKey, o.id);
        return o;
    }

    public Order getOrder(String orderId) {
        Order o = orders.get(orderId);
        if (o == null) {
            throw new GatewayException(GatewayException.Type.NOT_FOUND, "PAYGATE", "order not found");
        }
        resolvePending(o);
        return o;
    }

    /** Candidate action on the hosted checkout page. */
    public Payment pay(String orderId, String method, Outcome outcome, WebhookMode webhookMode) {
        Order o = getOrder(orderId);
        if (outcome == Outcome.CANCEL) {
            return null;
        }
        Payment p;
        synchronized (o) {
            if ("paid".equals(o.status())) {
                throw new GatewayException(GatewayException.Type.CONFLICT, "PAYGATE", "order already paid");
            }
            PaymentState state = switch (outcome) {
                case SUCCESS -> PaymentState.CAPTURED;
                case FAIL -> PaymentState.FAILED;
                default -> PaymentState.PENDING;
            };
            String error = outcome == Outcome.FAIL ? "Payment declined by issuing bank" : null;
            p = new Payment("pay_" + Refs.token().substring(0, 14), method, o.amountPaise, state, error);
            if (state == PaymentState.PENDING) {
                p.resolveAt = Instant.now().plusSeconds(20);
            }
            o.payments.add(p);
        }
        String event = switch (p.state) {
            case CAPTURED -> "payment.captured";
            case FAILED -> "payment.failed";
            default -> "payment.pending";
        };
        dispatchWebhook(o, p, event, webhookMode);
        return p;
    }

    public String refund(String paymentId, long amountPaise) {
        for (Order o : orders.values()) {
            synchronized (o) {
                for (Payment p : o.payments) {
                    if (p.id.equals(paymentId)) {
                        if (refundsByPayment.containsKey(paymentId)) {
                            return refundsByPayment.get(paymentId);
                        }
                        if (p.state != PaymentState.CAPTURED || amountPaise > p.amountPaise) {
                            throw new GatewayException(GatewayException.Type.INVALID_REQUEST, "PAYGATE", "payment not refundable");
                        }
                        p.state = PaymentState.REFUNDED;
                        String id = "rfnd_" + Refs.token().substring(0, 14);
                        refundsByPayment.put(paymentId, id);
                        return id;
                    }
                }
            }
        }
        throw new GatewayException(GatewayException.Type.NOT_FOUND, "PAYGATE", "payment not found");
    }

    public boolean verifySignature(String body, String signature) {
        return Hashing.constantTimeEquals(sign(body), signature);
    }

    public String sign(String body) {
        return Hashing.hmacSha256Hex(config.webhookSecret(), body);
    }

    /** Builds the signed webhook body exactly as it is delivered. Public for tests and the dev panel. */
    public String webhookBody(Order o, Payment p, String event) {
        ObjectNode root = mapper.createObjectNode();
        root.put("id", "evt_" + Refs.token().substring(0, 14));
        root.put("event", event);
        root.put("created_at", Instant.now().getEpochSecond());
        ObjectNode payment = root.putObject("payload").putObject("payment");
        payment.put("id", p.id);
        payment.put("order_id", o.id);
        payment.put("amount", p.amountPaise);
        payment.put("currency", o.currency);
        payment.put("status", p.state.name().toLowerCase());
        payment.put("method", p.method);
        if (p.errorReason != null) {
            payment.put("error_reason", p.errorReason);
        }
        payment.put("created_at", p.createdAt.getEpochSecond());
        return root.toString();
    }

    private void dispatchWebhook(Order o, Payment p, String event, WebhookMode mode) {
        if (mode == WebhookMode.NONE) {
            log.info("MockPay: webhook for {} intentionally NOT delivered (simulated missing callback)", p.id);
            return;
        }
        String body = webhookBody(o, p, event);
        int copies = mode == WebhookMode.DUPLICATE ? 3 : 1;
        long delay = mode == WebhookMode.DELAYED ? config.webhookDelayMs() : 0;
        Runnable task = () -> {
            sleep(delay);
            for (int i = 0; i < copies; i++) {
                deliver(body);
            }
        };
        if (config.webhookAsync()) {
            executor.submit(task);
        } else {
            task.run();
        }
    }

    private void deliver(String body) {
        String url = config.webhookUrl().replace("{port}",
                environment.getProperty("local.server.port", environment.getProperty("server.port", "8080")));
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header(SIGNATURE_HEADER, sign(body))
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            log.info("MockPay webhook delivered status={}", res.statusCode());
        } catch (Exception e) {
            log.warn("MockPay webhook delivery failed: {}", e.getMessage());
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void resolvePending(Order o) {
        synchronized (o) {
            for (Payment p : o.payments) {
                if (p.state == PaymentState.PENDING && p.resolveAt != null && Instant.now().isAfter(p.resolveAt)) {
                    p.state = PaymentState.CAPTURED;
                    p.resolveAt = null;
                }
            }
        }
    }

    /** Test/dev support: resolve a pending payment immediately (bank confirmed). */
    public void forceResolvePending(String orderId) {
        Order o = orders.get(orderId);
        if (o != null) {
            synchronized (o) {
                o.payments.stream().filter(p -> p.state == PaymentState.PENDING).forEach(p -> p.resolveAt = Instant.now().minusSeconds(1));
            }
        }
    }

    private static void sleep(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
