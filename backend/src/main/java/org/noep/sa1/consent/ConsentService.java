package org.noep.sa1.consent;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.util.Refs;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class ConsentService {

    public static final String AADHAAR_EKYC = "AADHAAR_OTP_AUTH";
    public static final String DIGILOCKER_PROFILE = "DIGILOCKER_PROFILE";
    public static final String DIGILOCKER_DOCUMENTS = "DIGILOCKER_DOCUMENTS";
    public static final String NOTIFICATIONS = "NOTIFICATIONS";

    private final ConsentRepository repository;
    private final AuditService audit;

    @Transactional
    public ConsentRecord record(String type, String purpose, String provider, boolean granted,
                                Long candidateId, String registrationSessionId, Long applicationId) {
        ConsentRecord c = new ConsentRecord();
        c.setConsentRef(Refs.prefixed("CNS", 12));
        c.setConsentType(type);
        c.setPurpose(purpose);
        c.setProvider(provider);
        c.setGranted(granted);
        c.setCandidateId(candidateId);
        c.setRegistrationSessionId(registrationSessionId);
        c.setApplicationId(applicationId);
        c.setRecordedAt(Instant.now());
        repository.save(c);
        audit.record(granted ? "CONSENT_GRANTED" : "CONSENT_DENIED", "CONSENT", c.getConsentRef(),
                "type=" + type + " provider=" + provider);
        return c;
    }
}
