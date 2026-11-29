package org.noep.sa1.candidate;

import lombok.RequiredArgsConstructor;
import org.noep.sa1.candidate.api.CandidateDirectoryApi;
import org.noep.sa1.notification.NotificationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class CandidateDirectoryApiImpl implements CandidateDirectoryApi {

    private final CandidateRepository candidates;
    private final NotificationService notifications;

    @Override
    @Transactional(readOnly = true)
    public Optional<CandidateSummary> byNeid(String neid) {
        return neid == null ? Optional.empty() : candidates.findByNeid(neid).map(CandidateDirectoryApiImpl::summary);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CandidateSummary> byId(Long candidateId) {
        return candidateId == null ? Optional.empty() : candidates.findById(candidateId).map(CandidateDirectoryApiImpl::summary);
    }

    @Override
    @Transactional
    public void notify(Long candidateId, String subject, String body) {
        candidates.findById(candidateId).ifPresent(c -> notifications.notify(c.getId(), "EMAIL", "EVAL_UPDATE", c.getEmail(),
                Map.of("subject", subject, "name", c.getFullName(), "body", body)));
    }

    private static CandidateSummary summary(CandidateProfile c) {
        return new CandidateSummary(c.getId(), c.getNeid(), c.getFullName(), c.getDateOfBirth(), c.getGender(),
                c.getCategory() == null ? "GEN" : c.getCategory().name(), c.isPwd());
    }
}
