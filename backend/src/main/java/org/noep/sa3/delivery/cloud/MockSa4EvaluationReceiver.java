package org.noep.sa3.delivery.cloud;

import lombok.extern.slf4j.Slf4j;
import org.noep.common.util.Refs;
import org.noep.sa3.delivery.security.EdgeCrypto;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local stand-in for SA4 (evaluation), which is not built yet. Verifies each snapshot's SHA-256, keeps it in
 * memory and returns a receipt. {@link #setAvailable} lets tests simulate SA4 being down.
 */
@Slf4j
@Component
public class MockSa4EvaluationReceiver implements EvaluationHandoff {

    private final Map<String, AnswerSnapshot> received = new ConcurrentHashMap<>();
    private volatile boolean available = true;

    @Override
    public Receipt deliver(AnswerSnapshot s) {
        if (!available) throw new IllegalStateException("SA4 is unavailable");
        if (!EdgeCrypto.sha256(s.snapshotJson()).equals(s.sha256())) {
            return new Receipt(false, null, Instant.now(), "SHA-256 mismatch: snapshot rejected by SA4");
        }
        received.putIfAbsent(s.sessionRef(), s);
        log.info("Mock SA4 received answer snapshot {} ({} events)", s.sessionRef(), s.finalSeq());
        return new Receipt(true, Refs.prefixed("SA4RCV", 10), Instant.now(), "Snapshot hash verified by SA4 (simulated receiver)");
    }

    public boolean holds(String sessionRef) {
        return received.containsKey(sessionRef);
    }

    public void setAvailable(boolean available) {
        this.available = available;
    }
}
