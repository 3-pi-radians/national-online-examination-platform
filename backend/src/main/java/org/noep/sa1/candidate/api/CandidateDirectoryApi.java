package org.noep.sa1.candidate.api;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Published SA1 contract "sa1.candidate-directory.v1": read-only candidate facts needed after the examination
 * (evaluation, results, grievances) and a channel to notify a candidate. Consumers never read SA1 tables.
 */
public interface CandidateDirectoryApi {

    String CONTRACT_VERSION = "sa1.candidate-directory.v1";

    record CandidateSummary(Long id, String neid, String fullName, LocalDate dateOfBirth, String gender, String category, boolean pwd) {}

    Optional<CandidateSummary> byNeid(String neid);

    Optional<CandidateSummary> byId(Long candidateId);

    /** Sends an e-mail through SA1's notification service (mock delivery in development). */
    void notify(Long candidateId, String subject, String body);
}
