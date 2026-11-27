package org.noep.sa1.payment;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Append-only money ledger. (entry_type, reference) is unique, so a payment can be charged only once. */
@Getter
@Setter
@Entity
@Table(name = "ledger_entry")
public class LedgerEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String entryType;
    private Long paymentOrderId;
    private Long applicationId;
    private long amountPaise;
    private String reference;
    private Instant createdAt;
}
