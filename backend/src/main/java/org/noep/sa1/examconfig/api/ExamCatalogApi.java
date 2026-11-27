package org.noep.sa1.examconfig.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Published integration contract of SA1 exam administration. Other applications (SA2 paper vault)
 * receive exam configuration ONLY through this contract (in-process here, and over HTTP at
 * {@code GET /api/integration/sa1/exam-configurations}); they never read SA1 tables.
 */
public interface ExamCatalogApi {

    String CONTRACT_VERSION = "sa1.exam-configuration.v1";

    List<ExamConfigurationExport> exportAll();

    Optional<ExamConfigurationExport> export(String examCode);

    record ExamConfigurationExport(String contractVersion, String examCode, String examName, String examBodyCode,
                                   String examBodyName, String seriesCode, boolean published,
                                   Instant applicationCloseAt, List<SubjectPaper> papers, List<Shift> shifts,
                                   List<String> cities, List<String> languages, Instant exportedAt) {}

    /** A paper / subject of the exam. Exams without a paper choice export one paper with the exam code. */
    record SubjectPaper(String code, String name, String stream) {}

    record Shift(String code, String stage, Instant startsAt, int durationMinutes) {}
}
