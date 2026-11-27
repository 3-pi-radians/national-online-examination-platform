package org.noep.sa1.payment;

import org.noep.common.util.Money;

import java.time.Instant;
import java.util.List;

public final class PaymentViews {
    private PaymentViews() {}

    public record TransactionView(String providerPaymentId, String method, String status, long amountPaise,
                                  String failureReason, String source, Instant eventAt) {
        static TransactionView of(PaymentTransaction t) {
            return new TransactionView(t.getProviderPaymentId(), t.getMethod(), t.getStatus(), t.getAmountPaise(),
                    t.getFailureReason(), t.getSource(), t.getEventAt());
        }
    }

    public record OrderView(String orderRef, Long applicationId, String provider, String providerOrderId,
                            String checkoutUrl, long amountPaise, String amount, String currency, String status,
                            int attemptNo, String failureReason, String receiptNumber, Instant createdAt,
                            Instant paidAt, List<TransactionView> transactions, String examName) {
        static OrderView of(PaymentOrder o, List<PaymentTransaction> txns, String examName) {
            boolean payable = o.getStatus() == PaymentOrder.Status.CREATED || o.getStatus() == PaymentOrder.Status.FAILED;
            return new OrderView(o.getOrderRef(), o.getApplicationId(), o.getProvider(), o.getProviderOrderId(),
                    payable ? o.getCheckoutUrl() : null, o.getAmountPaise(), Money.rupees(o.getAmountPaise()),
                    o.getCurrency(), o.getStatus().name(), o.getAttemptNo(), o.getFailureReason(), o.getReceiptNumber(),
                    o.getCreatedAt(), o.getPaidAt(), txns.stream().map(TransactionView::of).toList(), examName);
        }
    }

    public record Receipt(String receiptNumber, String orderRef, String providerPaymentId, String method,
                          long amountPaise, String amount, Instant paidAt, String candidateName, String neid,
                          String examName, Long applicationId) {}

    public record WebhookResult(String eventId, String result) {}

    public record ReconciliationReport(Instant runAt, int ordersChecked, int ordersUpdated, List<String> mismatches,
                                       long ledgerNetPaise) {}
}
