package org.noep.common.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.CurrentPrincipal;
import org.noep.common.util.Hashing;
import org.noep.common.web.RequestContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Append-only, hash-chained audit trail of sensitive actions. Each record stores the hash of the
 * previous record, so any later modification or deletion breaks the chain ({@link #verifyChain()}).
 * Records are written in their own transaction so that rejected attempts are audited too.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    public static final String GENESIS = "GENESIS";
    private final AuditEventRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public synchronized void record(String action, String entityType, Object entityId, String details) {
        AuthPrincipal p = CurrentPrincipal.optional().orElse(null);
        String actorType = p == null ? "ANONYMOUS" : p.type().name();
        String actorId = p == null ? null : p.displayName();
        recordAs(actorType, actorId, action, entityType, entityId, details);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public synchronized void recordAs(String actorType, String actorId, String action, String entityType,
                                      Object entityId, String details) {
        AuditEvent e = new AuditEvent();
        e.setOccurredAt(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        e.setActorType(actorType);
        e.setActorId(actorId);
        e.setAction(action);
        e.setEntityType(entityType);
        e.setEntityId(entityId == null ? null : String.valueOf(entityId));
        e.setDetails(details == null ? null : details.length() > 1900 ? details.substring(0, 1900) : details);
        e.setClientIp(RequestContext.clientIp());
        e.setRequestId(RequestContext.requestId());
        e.setPrevHash(repository.findTopByOrderByIdDesc().map(AuditEvent::getHash).orElse(GENESIS));
        e.setHash(computeHash(e));
        repository.save(e);
        log.info("AUDIT action={} entity={}:{} actor={}:{}", action, entityType, e.getEntityId(), actorType, actorId);
    }

    @Transactional(readOnly = true)
    public ChainVerification verifyChain() {
        List<AuditEvent> all = repository.findAllByOrderByIdAsc();
        String prev = GENESIS;
        for (AuditEvent e : all) {
            if (!prev.equals(e.getPrevHash()) || !computeHash(e).equals(e.getHash())) {
                return new ChainVerification(false, all.size(), e.getId());
            }
            prev = e.getHash();
        }
        return new ChainVerification(true, all.size(), null);
    }

    static String computeHash(AuditEvent e) {
        String material = String.join("|", e.getPrevHash(), e.getOccurredAt().toString(), nz(e.getActorType()),
                nz(e.getActorId()), nz(e.getAction()), nz(e.getEntityType()), nz(e.getEntityId()), nz(e.getDetails()));
        return Hashing.sha256Hex(material);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    public record ChainVerification(boolean valid, int records, Long firstBrokenId) {}
}
