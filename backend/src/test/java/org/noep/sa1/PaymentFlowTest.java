package org.noep.sa1;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.sa4.gateway.mock.server.MockPaymentServer;
import org.noep.support.ApiTestBase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Payments: mock gateway, signed webhooks, idempotency, enquiry, retry, refund")
class PaymentFlowTest extends ApiTestBase {

    @Autowired MockPaymentServer mockPay;

    private Response webhook(String body, String signature) throws Exception {
        var req = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/integrations/payments/webhook").contentType(MediaType.APPLICATION_JSON).content(body);
        if (signature != null) {
            req.header(MockPaymentServer.SIGNATURE_HEADER, signature);
        }
        var r = mvc.perform(req).andReturn();
        String c = r.getResponse().getContentAsString();
        return new Response(r.getResponse().getStatus(), c.isEmpty() ? mapper.createObjectNode() : mapper.readTree(c));
    }

    private String appStatus(String token, long app, String field) throws Exception {
        return get("/api/applications/" + app, token).expect(200).text(field);
    }

    @Test
    @DisplayName("failed payment → retry → success with duplicate webhooks → single charge → receipt → submit → refund → reconcile")
    void failRetrySuccessRefund() throws Exception {
        String token = login("ananya.iyer@noep.test", "Demo@12345");
        long app = createApplication(token, "IBPS-PO-27", "GRADUATION");
        JsonNode fee = prepareForPayment(token, app);
        assertThat(fee.at("/fee/finalFeePaise").asLong()).isEqualTo(85000);

        // idempotent order creation: same key → same order, no second order row
        JsonNode o1 = createOrder(token, app, "idem-key-attempt-1");
        assertThat(createOrder(token, app, "idem-key-attempt-1").get("orderRef").asText()).isEqualTo(o1.get("orderRef").asText());
        assertThat(o1.get("amountPaise").asLong()).isEqualTo(85000);
        assertThat(count("select count(*) from payment_order where application_id = ?", app)).isEqualTo(1);

        // attempt 1 fails at the bank
        pay(o1.get("providerOrderId").asText(), "FAIL", "NORMAL");
        JsonNode failed = get("/api/payments/" + o1.get("orderRef").asText(), token).expect(200).json();
        assertThat(failed.get("status").asText()).isEqualTo("FAILED");
        assertThat(failed.get("failureReason").asText()).contains("declined");
        assertThat(appStatus(token, app, "paymentStatus")).isEqualTo("FAILED");
        post("/api/applications/" + app + "/submit", token, null).expect(422);

        // attempt 2 succeeds; the provider delivers the webhook three times
        JsonNode o2 = createOrder(token, app, "idem-key-attempt-2");
        assertThat(o2.get("attemptNo").asInt()).isEqualTo(2);
        pay(o2.get("providerOrderId").asText(), "SUCCESS", "DUPLICATE");
        JsonNode paid = get("/api/payments/" + o2.get("orderRef").asText(), token).expect(200).json();
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        assertThat(paid.get("transactions")).hasSize(1);
        assertThat(count("select count(*) from ledger_entry where payment_order_id = (select id from payment_order where order_ref = ?) and entry_type = 'CHARGE'",
                o2.get("orderRef").asText())).isEqualTo(1);
        assertThat(count("select count(*) from payment_webhook_event where result = 'PAID' and payload like ?",
                "%" + o2.get("providerOrderId").asText() + "%")).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where action = 'PAYMENT_WEBHOOK_DUPLICATE'")).isEqualTo(2);

        // receipt + no further orders once paid
        JsonNode receipt = get("/api/payments/" + o2.get("orderRef").asText() + "/receipt", token).expect(200).json();
        assertThat(receipt.get("receiptNumber").asText()).startsWith("RCPT-");
        assertThat(receipt.get("amount").asText()).isEqualTo("850.00");
        var again = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/applications/" + app + "/payments")
                .header("Idempotency-Key", "idem-key-attempt-3");
        assertThat(call(again, token, null).expect(409).code()).isEqualTo("ALREADY_PAID");
        assertThat(get("/api/candidates/me/payments", token).expect(200).json()).hasSize(2);

        JsonNode submitted = post("/api/applications/" + app + "/submit", token, null).expect(200).json();
        assertThat(submitted.get("applicationNumber").asText()).startsWith("NOEP-");

        // refund by finance officer
        String finance = adminLogin("finance", "Finance@12345");
        JsonNode refunded = post("/api/admin/payments/" + o2.get("orderRef").asText() + "/refund", finance,
                json("reason", "Examination cancelled for this candidate (demo)")).expect(200).json();
        assertThat(refunded.get("status").asText()).isEqualTo("REFUNDED");
        post("/api/admin/payments/" + o2.get("orderRef").asText() + "/refund", finance, json("reason", "again")).expect(409);
        assertThat(appStatus(token, app, "paymentStatus")).isEqualTo("REFUNDED");
        assertThat(appStatus(token, app, "status")).isEqualTo("CANCELLED");
        assertThat(count("select count(*) from refund_record")).isEqualTo(1);
        assertThat(count("select count(*) from ledger_entry where entry_type = 'REFUND'")).isEqualTo(1);

        JsonNode report = post("/api/admin/payments/reconcile", finance, null).expect(200).json();
        assertThat(report.get("mismatches")).isEmpty();
        long paidTotal = jdbc.queryForObject("select coalesce(sum(amount_paise), 0) from payment_order where status = 'PAID'", Long.class);
        assertThat(report.get("ledgerNetPaise").asLong()).as("ledger net equals the sum of currently paid orders").isEqualTo(paidTotal);
    }

    @Test
    @DisplayName("missing callback: the backend recovers the payment through a status enquiry")
    void missingCallback() throws Exception {
        Registered kavya = register("999900000008", "OBC", false);
        long app = createApplication(kavya.token(), "IBPS-PO-27", "GRADUATION");
        prepareForPayment(kavya.token(), app);
        JsonNode o = createOrder(kavya.token(), app, "kavya-order-1");
        pay(o.get("providerOrderId").asText(), "SUCCESS", "NONE");

        // the browser saying "success" is not enough – nothing changes without verification
        assertThat(get("/api/payments/" + o.get("orderRef").asText(), kavya.token()).expect(200).text("status")).isEqualTo("CREATED");
        assertThat(appStatus(kavya.token(), app, "paymentStatus")).isEqualTo("NOT_STARTED");
        post("/api/applications/" + app + "/submit", kavya.token(), null).expect(422);

        JsonNode refreshed = post("/api/payments/" + o.get("orderRef").asText() + "/refresh", kavya.token(), null).expect(200).json();
        assertThat(refreshed.get("status").asText()).isEqualTo("PAID");
        assertThat(refreshed.at("/transactions/0/source").asText()).isEqualTo("STATUS_ENQUIRY");
        post("/api/applications/" + app + "/submit", kavya.token(), null).expect(200);
    }

    @Test
    @DisplayName("pending payment blocks a new order until resolved; category fee concession applied")
    void pendingPayment() throws Exception {
        Registered arjun = register("999900000005", "ST", false);
        long app = createApplication(arjun.token(), "IBPS-PO-27", "GRADUATION");
        JsonNode fee = prepareForPayment(arjun.token(), app);
        assertThat(fee.at("/fee/finalFeePaise").asLong()).isEqualTo(17500);
        assertThat(fee.at("/fee/appliedRule").asText()).isEqualTo("ST_FEE");

        JsonNode o = createOrder(arjun.token(), app, "arjun-order-1");
        assertThat(o.get("amountPaise").asLong()).isEqualTo(17500);
        pay(o.get("providerOrderId").asText(), "PENDING", "NORMAL");
        assertThat(appStatus(arjun.token(), app, "paymentStatus")).isEqualTo("PENDING");
        var retry = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/applications/" + app + "/payments")
                .header("Idempotency-Key", "arjun-order-2");
        assertThat(call(retry, arjun.token(), null).expect(409).code()).isEqualTo("PAYMENT_PENDING");
        post("/api/payments/" + o.get("orderRef").asText() + "/cancel", arjun.token(), null).expect(409);

        // still pending at the bank
        assertThat(post("/api/payments/" + o.get("orderRef").asText() + "/refresh", arjun.token(), null).expect(200).text("status")).isEqualTo("PENDING");
        mockPay.forceResolvePending(o.get("providerOrderId").asText());
        assertThat(post("/api/payments/" + o.get("orderRef").asText() + "/refresh", arjun.token(), null).expect(200).text("status")).isEqualTo("PAID");
        assertThat(appStatus(arjun.token(), app, "paymentStatus")).isEqualTo("PAID");
    }

    @Test
    @DisplayName("forged or tampered webhooks never mark an application as paid; cancelled checkout can be retried")
    void tamperedAndInvalidWebhooks() throws Exception {
        Registered priya = register("999900000002", "GEN", false);
        long app = createApplication(priya.token(), "IBPS-PO-27", "GRADUATION");
        prepareForPayment(priya.token(), app);
        JsonNode o = createOrder(priya.token(), app, "priya-order-1");
        String providerOrderId = o.get("providerOrderId").asText();

        // forged webhook with an invalid signature
        String forged = "{\"id\":\"evt_forged\",\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"id\":\"pay_forged\",\"order_id\":\""
                + providerOrderId + "\",\"amount\":85000,\"currency\":\"INR\",\"status\":\"captured\",\"method\":\"upi\",\"created_at\":1}}}";
        assertThat(webhook(forged, "deadbeef").expect(401).code()).isEqualTo("INVALID_SIGNATURE");
        webhook(forged, null).expect(401);

        // correctly signed but tampered amount (Rs 1 instead of Rs 850)
        String tampered = forged.replace("evt_forged", "evt_tampered").replace("pay_forged", "pay_tampered").replace("85000", "100");
        assertThat(webhook(tampered, mockPay.sign(tampered)).expect(200).text("result")).isEqualTo("AMOUNT_MISMATCH");
        assertThat(get("/api/payments/" + o.get("orderRef").asText(), priya.token()).expect(200).text("status")).isEqualTo("CREATED");
        assertThat(appStatus(priya.token(), app, "paymentStatus")).isEqualTo("NOT_STARTED");
        assertThat(count("select count(*) from audit_event where action = 'PAYMENT_AMOUNT_MISMATCH'")).isEqualTo(1);
        assertThat(count("select count(*) from payment_webhook_event where result = 'REJECTED'")).isEqualTo(2);

        // candidate cancels the checkout, then retries with a new order and pays
        pay(providerOrderId, "CANCEL", "NORMAL");
        assertThat(post("/api/payments/" + o.get("orderRef").asText() + "/cancel", priya.token(), null).expect(200).text("status")).isEqualTo("CANCELLED");
        assertThat(appStatus(priya.token(), app, "paymentStatus")).isEqualTo("CANCELLED");
        JsonNode o2 = createOrder(priya.token(), app, "priya-order-2");
        assertThat(o2.get("orderRef").asText()).isNotEqualTo(o.get("orderRef").asText());
        pay(o2.get("providerOrderId").asText(), "SUCCESS", "DELAYED");
        assertThat(appStatus(priya.token(), app, "paymentStatus")).isEqualTo("PAID");

        // the same Idempotency-Key cannot be replayed for a different application
        long other = createApplication(priya.token(), "SSC-CGL-27", "GRADUATION");
        var reuse = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/applications/" + other + "/payments")
                .header("Idempotency-Key", "priya-order-2");
        assertThat(call(reuse, priya.token(), null).expect(409).code()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }
}
