package org.noep.sa1.payment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Money;
import org.noep.common.util.Refs;
import org.noep.sa1.application.*;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.fee.FeeAssessment;
import org.noep.sa1.fee.FeeAssessmentRepository;
import org.noep.sa1.notification.NotificationService;
import org.noep.sa1.payment.PaymentViews.*;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.Examination;
import org.noep.sa4.gateway.api.GatewayException;
import org.noep.sa4.gateway.api.PaymentGateway;
import org.noep.sa4.gateway.api.PaymentGateway.ProviderPayment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Payment orchestration (SA1) over the provider-neutral SA4 PaymentGateway.
 * <ul>
 *   <li>Amounts come only from the server-side fee assessment.</li>
 *   <li>Order creation is idempotent (Idempotency-Key header + unique constraint).</li>
 *   <li>An application is marked paid only from a signature-verified webhook or a server-side status enquiry.</li>
 *   <li>Webhooks are de-duplicated by event id and serialised per order with a row lock; the ledger has a
 *       unique (type, reference) key so a payment can never be charged twice.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentGateway gateway;
    private final PaymentOrderRepository orders;
    private final PaymentTransactionRepository transactions;
    private final PaymentWebhookEventRepository webhookEvents;
    private final LedgerEntryRepository ledger;
    private final RefundRecordRepository refunds;
    private final ExamApplicationRepository applications;
    private final FeeAssessmentRepository fees;
    private final CandidateRepository candidates;
    private final ExamConfigService examConfig;
    private final NumberSequences sequences;
    private final NotificationService notifications;
    private final AuditService audit;

    // ---------------- order creation ----------------

    @Transactional(noRollbackFor = ApiException.class)
    public OrderView createOrder(Long candidateId, Long applicationId, String idempotencyKey) {
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{8,100}")) {
            throw ApiException.badRequest("IDEMPOTENCY_KEY_REQUIRED", "A valid Idempotency-Key header (8-100 characters) is required");
        }
        Optional<PaymentOrder> replay = orders.findByIdempotencyKey(idempotencyKey);
        if (replay.isPresent()) {
            PaymentOrder o = replay.get();
            if (!o.getApplicationId().equals(applicationId) || !ownedBy(o, candidateId)) {
                throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED", "This Idempotency-Key was already used for another request");
            }
            return view(o);
        }

        ExamApplication app = applications.lockById(applicationId).filter(a -> a.getCandidateId().equals(candidateId))
                .orElseThrow(() -> ApiException.notFound("Application"));
        Examination exam = examConfig.requireExam(app.getExamId());
        if (!exam.isApplicationWindowOpen(Instant.now())) {
            throw ApiException.unprocessable("APPLICATION_WINDOW_CLOSED", "The application window for this examination is closed");
        }
        if (app.getStatus() != ApplicationStatus.ELIGIBLE) {
            throw ApiException.unprocessable("NOT_ELIGIBLE_FOR_PAYMENT", "Payment is allowed only after eligibility is established");
        }
        if (!app.isPreferencesSaved()) {
            throw ApiException.unprocessable("PREFERENCES_REQUIRED", "Save your examination city preferences first");
        }
        FeeAssessment fee = fees.findByApplicationIdAndIsCurrentTrue(applicationId)
                .orElseThrow(() -> ApiException.unprocessable("FEE_NOT_ASSESSED", "Review the examination fee first"));
        if (fee.getFinalFeePaise() == 0) {
            throw ApiException.unprocessable("ZERO_FEE", "No fee is payable for this application; confirm the fee waiver instead");
        }
        if (app.getPaymentStatus().settled()) {
            throw ApiException.conflict("ALREADY_PAID", "The fee for this application has already been settled");
        }
        if (app.getPaymentStatus() == PaymentStatus.PENDING) {
            throw ApiException.conflict("PAYMENT_PENDING", "A payment is still being confirmed by the bank. Check its status before retrying.");
        }
        for (PaymentOrder o : orders.findByApplicationIdOrderByCreatedAtDesc(applicationId)) {
            if (o.getStatus() == PaymentOrder.Status.CREATED && o.getFeeAssessmentId().equals(fee.getId())) {
                return view(o); // reuse the open, unattempted order instead of creating a duplicate
            }
        }

        Instant now = Instant.now();
        PaymentOrder o = new PaymentOrder();
        o.setOrderRef(Refs.prefixed("ORD", 12));
        o.setProvider(gateway.providerName());
        o.setApplicationId(applicationId);
        o.setFeeAssessmentId(fee.getId());
        o.setAmountPaise(fee.getFinalFeePaise());
        o.setCurrency("INR");
        o.setStatus(PaymentOrder.Status.CREATED);
        o.setIdempotencyKey(idempotencyKey);
        o.setAttemptNo((int) orders.countByApplicationId(applicationId) + 1);
        o.setCreatedAt(now);
        o.setUpdatedAt(now);
        orders.saveAndFlush(o);
        try {
            var po = gateway.createOrder(new PaymentGateway.CreateOrder(o.getAmountPaise(), "INR", o.getOrderRef(),
                    o.getOrderRef(), Map.of("description", exam.getName() + " – application fee",
                    "applicationId", String.valueOf(applicationId))));
            o.setProviderOrderId(po.providerOrderId());
            o.setCheckoutUrl(po.checkoutUrl());
        } catch (GatewayException e) {
            o.setStatus(PaymentOrder.Status.FAILED);
            o.setFailureReason("Could not create order with payment provider");
            audit.record("PAYMENT_ORDER_FAILED", "PAYMENT_ORDER", o.getOrderRef(), e.getType().name());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PAYMENT_PROVIDER_UNAVAILABLE",
                    "The payment provider is unavailable. Please try again shortly.");
        }
        audit.record("PAYMENT_ORDER_CREATED", "PAYMENT_ORDER", o.getOrderRef(),
                "application=" + applicationId + " amount=" + o.getAmountPaise() + " attempt=" + o.getAttemptNo());
        return OrderView.of(o, List.of(), exam.getName());
    }

    // ---------------- webhook ----------------

    @Transactional(noRollbackFor = ApiException.class)
    public WebhookResult handleWebhook(String rawBody, String signature) {
        if (rawBody == null || rawBody.length() > 3900) {
            throw ApiException.badRequest("INVALID_WEBHOOK", "Invalid webhook payload");
        }
        if (!gateway.verifyWebhookSignature(rawBody, signature)) {
            saveEvent("rejected-" + UUID.randomUUID(), "unknown", false, rawBody, "REJECTED");
            audit.recordAs("SYSTEM", gateway.providerName(), "PAYMENT_WEBHOOK_REJECTED", "WEBHOOK", null, "invalid signature");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_SIGNATURE", "Webhook signature verification failed");
        }
        PaymentGateway.WebhookEvent event;
        try {
            event = gateway.parseWebhook(rawBody);
        } catch (GatewayException e) {
            throw ApiException.badRequest("INVALID_WEBHOOK", "Malformed webhook payload");
        }
        Optional<PaymentOrder> locked = orders.lockByProviderOrderId(event.providerOrderId());
        if (webhookEvents.existsByProviderEventId(event.eventId())) {
            audit.recordAs("SYSTEM", gateway.providerName(), "PAYMENT_WEBHOOK_DUPLICATE", "WEBHOOK", event.eventId(), null);
            return new WebhookResult(event.eventId(), "DUPLICATE");
        }
        if (locked.isEmpty()) {
            saveEvent(event.eventId(), event.eventType(), true, rawBody, "IGNORED_UNKNOWN_ORDER");
            return new WebhookResult(event.eventId(), "IGNORED");
        }
        String outcome = apply(locked.get(), event.payment(), "WEBHOOK");
        saveEvent(event.eventId(), event.eventType(), true, rawBody, outcome);
        return new WebhookResult(event.eventId(), outcome);
    }

    // ---------------- status enquiry / cancel / retry ----------------

    @Transactional
    public OrderView refreshStatus(Long candidateId, String orderRef) {
        PaymentOrder o = orders.lockByOrderRef(orderRef).filter(x -> ownedBy(x, candidateId))
                .orElseThrow(() -> ApiException.notFound("Payment order"));
        enquire(o);
        return view(o);
    }

    @Transactional
    public OrderView getOrder(Long candidateId, String orderRef) {
        PaymentOrder o = orders.findByOrderRef(orderRef).filter(x -> ownedBy(x, candidateId))
                .orElseThrow(() -> ApiException.notFound("Payment order"));
        return view(o);
    }

    /** Candidate abandoned/cancelled the checkout. The provider is asked first, so a paid order is never cancelled. */
    @Transactional
    public OrderView cancel(Long candidateId, String orderRef) {
        PaymentOrder o = orders.lockByOrderRef(orderRef).filter(x -> ownedBy(x, candidateId))
                .orElseThrow(() -> ApiException.notFound("Payment order"));
        enquire(o);
        if (o.getStatus() == PaymentOrder.Status.CREATED || o.getStatus() == PaymentOrder.Status.FAILED) {
            o.setStatus(PaymentOrder.Status.CANCELLED);
            o.setFailureReason(o.getFailureReason() == null ? "Cancelled by candidate" : o.getFailureReason());
            o.setUpdatedAt(Instant.now());
            applications.findById(o.getApplicationId()).ifPresent(a -> {
                if (a.getPaymentStatus().allowsNewOrder() || a.getPaymentStatus() == PaymentStatus.NOT_STARTED) {
                    a.setPaymentStatus(PaymentStatus.CANCELLED);
                    a.setUpdatedAt(Instant.now());
                }
            });
            audit.record("PAYMENT_CANCELLED", "PAYMENT_ORDER", o.getOrderRef(), null);
        } else if (o.getStatus() == PaymentOrder.Status.PENDING || o.getStatus() == PaymentOrder.Status.PAID) {
            throw ApiException.conflict("CANNOT_CANCEL", "This payment is " + o.getStatus() + " and cannot be cancelled");
        }
        return view(o);
    }

    // ---------------- refunds & reconciliation (admin) ----------------

    @Transactional
    public OrderView refund(String orderRef, String reason, String adminName) {
        PaymentOrder o = orders.lockByOrderRef(orderRef).orElseThrow(() -> ApiException.notFound("Payment order"));
        if (o.getStatus() == PaymentOrder.Status.REFUNDED || refunds.findByPaymentOrderId(o.getId()).isPresent()) {
            throw ApiException.conflict("ALREADY_REFUNDED", "This payment has already been refunded");
        }
        if (o.getStatus() != PaymentOrder.Status.PAID) {
            throw ApiException.unprocessable("NOT_REFUNDABLE", "Only paid orders can be refunded");
        }
        PaymentTransaction txn = transactions.findByPaymentOrderIdOrderByCreatedAtAsc(o.getId()).stream()
                .filter(t -> "SUCCESS".equals(t.getStatus())).findFirst()
                .orElseThrow(() -> ApiException.unprocessable("NOT_REFUNDABLE", "No successful transaction found"));
        PaymentGateway.ProviderRefund pr;
        try {
            pr = gateway.refund(txn.getProviderPaymentId(), o.getAmountPaise(), reason);
        } catch (GatewayException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "REFUND_FAILED", "The payment provider could not process the refund");
        }
        Instant now = Instant.now();
        RefundRecord r = new RefundRecord();
        r.setRefundRef(Refs.prefixed("RFD", 12));
        r.setProviderRefundId(pr.refundId());
        r.setPaymentOrderId(o.getId());
        r.setAmountPaise(o.getAmountPaise());
        r.setReason(reason);
        r.setStatus("PROCESSED");
        r.setRequestedBy(adminName);
        r.setCreatedAt(now);
        r.setProcessedAt(now);
        refunds.save(r);
        ledger.save(entry("REFUND", o, r.getRefundRef(), now));
        o.setStatus(PaymentOrder.Status.REFUNDED);
        o.setUpdatedAt(now);
        txn.setStatus("REFUNDED");
        txn.setUpdatedAt(now);
        ExamApplication app = applications.lockById(o.getApplicationId()).orElseThrow();
        app.setPaymentStatus(PaymentStatus.REFUNDED);
        app.setStatus(ApplicationStatus.CANCELLED);
        app.setDedupeKey(app.getDedupeKey() + ":cancelled:" + app.getId());
        app.setUpdatedAt(now);
        audit.record("PAYMENT_REFUNDED", "PAYMENT_ORDER", o.getOrderRef(), "refund=" + r.getRefundRef() + " reason=" + reason);
        CandidateProfile c = candidates.findById(app.getCandidateId()).orElseThrow();
        Examination exam = examConfig.requireExam(app.getExamId());
        notifications.notify(c.getId(), "EMAIL", "PAYMENT_REFUNDED", c.getEmail(), Map.of("name", c.getFullName(),
                "examName", exam.getName(), "amount", Money.rupees(o.getAmountPaise()), "refundRef", r.getRefundRef(),
                "orderRef", o.getOrderRef()));
        return view(o);
    }

    @Transactional
    public ReconciliationReport reconcile(String adminName) {
        int checked = 0;
        int updated = 0;
        List<String> mismatches = new ArrayList<>();
        long net = 0;
        for (PaymentOrder o : orders.findAllByOrderByCreatedAtDesc()) {
            if (o.getProviderOrderId() == null) {
                continue;
            }
            checked++;
            PaymentOrder.Status before = o.getStatus();
            PaymentGateway.ProviderOrderStatus ps;
            try {
                ps = gateway.fetchOrder(o.getProviderOrderId());
            } catch (GatewayException e) {
                mismatches.add(o.getOrderRef() + ": provider has no record (" + e.getType() + ")");
                continue;
            }
            if (before == PaymentOrder.Status.CREATED || before == PaymentOrder.Status.PENDING
                    || before == PaymentOrder.Status.FAILED || before == PaymentOrder.Status.CANCELLED) {
                PaymentOrder lockedOrder = orders.lockByOrderRef(o.getOrderRef()).orElseThrow();
                ps.payments().forEach(p -> apply(lockedOrder, p, "STATUS_ENQUIRY"));
                if (lockedOrder.getStatus() != before) {
                    updated++;
                }
            }
            boolean providerPaid = "paid".equals(ps.status());
            if (o.getStatus() == PaymentOrder.Status.PAID && !providerPaid) {
                mismatches.add(o.getOrderRef() + ": PAID locally but provider status is " + ps.status());
            }
            if (providerPaid && o.getStatus() != PaymentOrder.Status.PAID && o.getStatus() != PaymentOrder.Status.REFUNDED) {
                mismatches.add(o.getOrderRef() + ": provider shows paid but local status is " + o.getStatus());
            }
            long orderNet = ledger.netForOrder(o.getId());
            long expected = o.getStatus() == PaymentOrder.Status.PAID ? o.getAmountPaise() : 0;
            if (orderNet != expected) {
                mismatches.add(o.getOrderRef() + ": ledger net " + orderNet + " ≠ expected " + expected);
            }
            net += orderNet;
        }
        audit.recordAs("ADMIN", adminName, "PAYMENT_RECONCILIATION", "PAYMENT", null,
                "checked=" + checked + " updated=" + updated + " mismatches=" + mismatches.size());
        return new ReconciliationReport(Instant.now(), checked, updated, mismatches, net);
    }

    // ---------------- queries ----------------

    @Transactional(readOnly = true)
    public List<OrderView> ordersForApplication(Long applicationId) {
        return orders.findByApplicationIdOrderByCreatedAtDesc(applicationId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<OrderView> ordersForCandidate(Long candidateId) {
        List<Long> appIds = applications.findByCandidateIdOrderByCreatedAtDesc(candidateId).stream().map(ExamApplication::getId).toList();
        if (appIds.isEmpty()) {
            return List.of();
        }
        return orders.findByApplicationIdInOrderByCreatedAtDesc(appIds).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<OrderView> allOrders() {
        return orders.findAllByOrderByCreatedAtDesc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Receipt receipt(Long candidateId, String orderRef) {
        PaymentOrder o = orders.findByOrderRef(orderRef).filter(x -> ownedBy(x, candidateId))
                .orElseThrow(() -> ApiException.notFound("Payment order"));
        if (o.getReceiptNumber() == null) {
            throw ApiException.unprocessable("NO_RECEIPT", "A receipt is available only after a successful payment");
        }
        PaymentTransaction t = transactions.findByPaymentOrderIdOrderByCreatedAtAsc(o.getId()).stream()
                .filter(x -> "SUCCESS".equals(x.getStatus()) || "REFUNDED".equals(x.getStatus())).findFirst().orElseThrow();
        ExamApplication app = applications.findById(o.getApplicationId()).orElseThrow();
        CandidateProfile c = candidates.findById(app.getCandidateId()).orElseThrow();
        Examination exam = examConfig.requireExam(app.getExamId());
        return new Receipt(o.getReceiptNumber(), o.getOrderRef(), t.getProviderPaymentId(), t.getMethod(), o.getAmountPaise(),
                Money.rupees(o.getAmountPaise()), o.getPaidAt(), c.getFullName(), c.getNeid(), exam.getName(), app.getId());
    }

    // ---------------- internals ----------------

    private void enquire(PaymentOrder o) {
        if (o.getProviderOrderId() == null) {
            return;
        }
        try {
            PaymentGateway.ProviderOrderStatus ps = gateway.fetchOrder(o.getProviderOrderId());
            ps.payments().forEach(p -> apply(o, p, "STATUS_ENQUIRY"));
            audit.record("PAYMENT_STATUS_ENQUIRY", "PAYMENT_ORDER", o.getOrderRef(), "provider=" + ps.status() + " local=" + o.getStatus());
        } catch (GatewayException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PAYMENT_PROVIDER_UNAVAILABLE",
                    "Could not reach the payment provider to check the status. Please try again.");
        }
    }

    /** Applies a provider-reported payment to the order (idempotent). Caller must hold the order row lock. */
    String apply(PaymentOrder o, ProviderPayment p, String source) {
        Instant now = Instant.now();
        PaymentTransaction txn = transactions.findByProviderPaymentId(p.paymentId()).orElse(null);
        if (txn != null && ("SUCCESS".equals(txn.getStatus()) || "REFUNDED".equals(txn.getStatus()))) {
            return "ALREADY_APPLIED";
        }
        if (txn == null) {
            txn = new PaymentTransaction();
            txn.setPaymentOrderId(o.getId());
            txn.setProviderPaymentId(p.paymentId());
            txn.setCreatedAt(now);
        }
        txn.setMethod(p.method());
        txn.setAmountPaise(p.amountPaise());
        txn.setSource(source);
        txn.setEventAt(p.createdAt() == null ? now : p.createdAt());
        txn.setUpdatedAt(now);

        if (p.amountPaise() != o.getAmountPaise()) {
            txn.setStatus("FAILED");
            txn.setFailureReason("AMOUNT_MISMATCH: provider reported " + p.amountPaise() + ", expected " + o.getAmountPaise());
            transactions.save(txn);
            audit.recordAs("SYSTEM", source, "PAYMENT_AMOUNT_MISMATCH", "PAYMENT_ORDER", o.getOrderRef(), txn.getFailureReason());
            return "AMOUNT_MISMATCH";
        }
        String outcome;
        switch (p.state()) {
            case CAPTURED -> {
                txn.setStatus("SUCCESS");
                txn.setFailureReason(null);
                transactions.save(txn);
                if (o.getStatus() == PaymentOrder.Status.PAID || o.getStatus() == PaymentOrder.Status.REFUNDED) {
                    audit.recordAs("SYSTEM", source, "DUPLICATE_PAYMENT_DETECTED", "PAYMENT_ORDER", o.getOrderRef(),
                            "payment=" + p.paymentId());
                    outcome = "DUPLICATE_PAYMENT_FLAGGED";
                } else {
                    markPaid(o, txn, now);
                    outcome = "PAID";
                }
            }
            case FAILED -> {
                txn.setStatus("FAILED");
                txn.setFailureReason(p.errorReason());
                transactions.save(txn);
                if (o.getStatus() != PaymentOrder.Status.PAID && o.getStatus() != PaymentOrder.Status.REFUNDED) {
                    o.setStatus(PaymentOrder.Status.FAILED);
                    o.setFailureReason(p.errorReason());
                    o.setUpdatedAt(now);
                    ExamApplication app = applications.findById(o.getApplicationId()).orElseThrow();
                    if (!app.getPaymentStatus().settled()) {
                        app.setPaymentStatus(PaymentStatus.FAILED);
                        app.setUpdatedAt(now);
                    }
                    audit.recordAs("SYSTEM", source, "PAYMENT_FAILED", "PAYMENT_ORDER", o.getOrderRef(), p.errorReason());
                    notifyCandidate(app, "SMS", "PAYMENT_FAILED", Map.of("reason", nz(p.errorReason())), o);
                }
                outcome = "FAILED";
            }
            case PENDING -> {
                txn.setStatus("PENDING");
                transactions.save(txn);
                if (o.getStatus() == PaymentOrder.Status.CREATED || o.getStatus() == PaymentOrder.Status.FAILED
                        || o.getStatus() == PaymentOrder.Status.CANCELLED) {
                    o.setStatus(PaymentOrder.Status.PENDING);
                    o.setUpdatedAt(now);
                    ExamApplication app = applications.findById(o.getApplicationId()).orElseThrow();
                    if (!app.getPaymentStatus().settled()) {
                        app.setPaymentStatus(PaymentStatus.PENDING);
                        app.setUpdatedAt(now);
                    }
                    audit.recordAs("SYSTEM", source, "PAYMENT_PENDING", "PAYMENT_ORDER", o.getOrderRef(), null);
                }
                outcome = "PENDING";
            }
            default -> outcome = "IGNORED";
        }
        return outcome;
    }

    private void markPaid(PaymentOrder o, PaymentTransaction txn, Instant now) {
        o.setStatus(PaymentOrder.Status.PAID);
        o.setFailureReason(null);
        o.setPaidAt(now);
        o.setUpdatedAt(now);
        o.setReceiptNumber(sequences.nextReceiptNumber());
        if (!ledger.existsByEntryTypeAndReference("CHARGE", txn.getProviderPaymentId())) {
            ledger.save(entry("CHARGE", o, txn.getProviderPaymentId(), now));
        }
        ExamApplication app = applications.findById(o.getApplicationId()).orElseThrow();
        app.setPaymentStatus(PaymentStatus.PAID);
        app.setUpdatedAt(now);
        audit.recordAs("SYSTEM", txn.getSource(), "PAYMENT_CONFIRMED", "PAYMENT_ORDER", o.getOrderRef(),
                "payment=" + txn.getProviderPaymentId() + " amount=" + o.getAmountPaise() + " receipt=" + o.getReceiptNumber());
        Map<String, String> vars = Map.of("method", nz(txn.getMethod()), "receiptNumber", o.getReceiptNumber());
        notifyCandidate(app, "SMS", "PAYMENT_SUCCESS", vars, o);
        notifyCandidate(app, "EMAIL", "PAYMENT_RECEIPT", vars, o);
    }

    private void notifyCandidate(ExamApplication app, String channel, String template, Map<String, String> extra,
                                 PaymentOrder o) {
        CandidateProfile c = candidates.findById(app.getCandidateId()).orElseThrow();
        Examination exam = examConfig.requireExam(app.getExamId());
        Map<String, String> vars = new HashMap<>(extra);
        vars.put("name", c.getFullName());
        vars.put("examName", exam.getName());
        vars.put("amount", Money.rupees(o.getAmountPaise()));
        vars.put("orderRef", o.getOrderRef());
        notifications.notify(c.getId(), channel, template, "SMS".equals(channel) ? c.getMobile() : c.getEmail(), vars);
    }

    private static LedgerEntry entry(String type, PaymentOrder o, String reference, Instant now) {
        LedgerEntry l = new LedgerEntry();
        l.setEntryType(type);
        l.setPaymentOrderId(o.getId());
        l.setApplicationId(o.getApplicationId());
        l.setAmountPaise(o.getAmountPaise());
        l.setReference(reference);
        l.setCreatedAt(now);
        return l;
    }

    private void saveEvent(String id, String type, boolean valid, String payload, String result) {
        PaymentWebhookEvent e = new PaymentWebhookEvent();
        e.setProviderEventId(id);
        e.setEventType(type);
        e.setSignatureValid(valid);
        e.setPayload(payload.length() > 3900 ? payload.substring(0, 3900) : payload);
        e.setResult(result);
        e.setReceivedAt(Instant.now());
        webhookEvents.save(e);
    }

    private boolean ownedBy(PaymentOrder o, Long candidateId) {
        return applications.findById(o.getApplicationId()).map(a -> a.getCandidateId().equals(candidateId)).orElse(false);
    }

    private OrderView view(PaymentOrder o) {
        String examName = applications.findById(o.getApplicationId())
                .map(a -> examConfig.requireExam(a.getExamId()).getName()).orElse(null);
        return OrderView.of(o, transactions.findByPaymentOrderIdOrderByCreatedAtAsc(o.getId()), examName);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
