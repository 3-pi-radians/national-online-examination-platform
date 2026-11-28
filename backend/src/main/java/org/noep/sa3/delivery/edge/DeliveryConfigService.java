package org.noep.sa3.delivery.edge;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.security.CurrentPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** Per-examination delivery rules (reporting window, late entry, proctoring). Defaults apply until set. */
@Service
@RequiredArgsConstructor
public class DeliveryConfigService {

    private final DeliveryConfigRepository configs;
    private final AuditService audit;

    public record Rules(String examCode, int reportingOpensMinutes, int lateEntryMinutes, boolean proctoringEnabled, boolean custom) {}

    @Transactional(readOnly = true)
    public Rules rules(String examCode) {
        return configs.findById(examCode)
                .map(c -> new Rules(examCode, c.getReportingOpensMinutes(), c.getLateEntryMinutes(), c.isProctoringEnabled(), true))
                .orElse(new Rules(examCode, 90, 15, true, false));
    }

    @Transactional
    public Rules update(String examCode, int reportingOpensMinutes, int lateEntryMinutes, boolean proctoring) {
        if (reportingOpensMinutes < 0 || reportingOpensMinutes > 360) throw ApiException.badRequest("INVALID_RULE", "Check-in may open 0–360 minutes before the start");
        if (lateEntryMinutes < 0 || lateEntryMinutes > 120) throw ApiException.badRequest("INVALID_RULE", "Late entry may be 0–120 minutes");
        DeliveryConfig c = configs.findById(examCode).orElseGet(DeliveryConfig::new);
        c.setExamCode(examCode);
        c.setReportingOpensMinutes(reportingOpensMinutes);
        c.setLateEntryMinutes(lateEntryMinutes);
        c.setProctoringEnabled(proctoring);
        c.setUpdatedBy(CurrentPrincipal.optional().map(p -> p.displayName()).orElse("SYSTEM"));
        c.setUpdatedAt(Instant.now());
        configs.save(c);
        audit.record("CBT_RULES_UPDATED", "EXAMINATION", examCode, "reporting=" + reportingOpensMinutes + " late=" + lateEntryMinutes
                + " proctoring=" + proctoring);
        return rules(examCode);
    }
}
