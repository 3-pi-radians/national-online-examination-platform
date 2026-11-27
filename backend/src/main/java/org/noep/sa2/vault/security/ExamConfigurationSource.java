package org.noep.sa2.vault.security;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Port: exam configuration received from SA1 (source of truth for exam administration). */
public interface ExamConfigurationSource {

    record ExamConfiguration(String contractVersion, String examCode, String examName, String examBodyCode,
                             String examBodyName, boolean published, List<Paper> papers, List<Shift> shifts,
                             List<String> cities, List<String> languages) {}

    record Paper(String code, String name, String stream) {}

    record Shift(String code, String stage, Instant startsAt, int durationMinutes) {}

    List<ExamConfiguration> fetchAll();

    Optional<ExamConfiguration> fetch(String examCode);
}
