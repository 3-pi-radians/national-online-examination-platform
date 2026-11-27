package org.noep.sa1.application;

public enum PaymentStatus {
    NOT_STARTED, PENDING, PAID, FAILED, CANCELLED, WAIVED, REFUNDED;

    /** A new payment order may be created only from these states. */
    public boolean allowsNewOrder() {
        return this == NOT_STARTED || this == FAILED || this == CANCELLED;
    }

    public boolean settled() {
        return this == PAID || this == WAIVED;
    }
}
