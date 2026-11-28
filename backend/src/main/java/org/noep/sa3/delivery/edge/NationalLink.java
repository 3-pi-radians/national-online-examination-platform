package org.noep.sa3.delivery.edge;

import java.time.Instant;
import java.util.List;

/**
 * Port: centre edge server → national (cloud) server. Implemented by the national store; a real deployment would
 * use HTTPS with mutual TLS. Both calls are idempotent (keyed by event id / session ref).
 */
public interface NationalLink {

    record EventRecord(String eventId, String centreCode, String sessionRef, long seq, String questionKey, String payloadHash, Instant receivedAt) {}

    record SubmissionRecord(String sessionRef, String centreCode, String examCode, String neid, long finalSeq, String snapshotJson, String sha256) {}

    /** @return the event ids the national server now holds */
    List<String> pushEvents(List<EventRecord> events);

    /** @return true when the national server holds the snapshot (and has verified its hash) */
    boolean pushSubmission(SubmissionRecord submission);
}
