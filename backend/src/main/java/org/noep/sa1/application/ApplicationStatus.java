package org.noep.sa1.application;

/**
 * DRAFT → DOCUMENTS_FETCHED → ELIGIBLE | NOT_ELIGIBLE | UNDER_REVIEW (→ ELIGIBLE/NOT_ELIGIBLE by an officer)
 * → SUBMITTED. CANCELLED after a refund. Payment progress is tracked separately in {@link PaymentStatus}.
 */
public enum ApplicationStatus { DRAFT, DOCUMENTS_FETCHED, ELIGIBLE, NOT_ELIGIBLE, UNDER_REVIEW, SUBMITTED, CANCELLED }
