package org.noep.sa2.vault.security;

import lombok.RequiredArgsConstructor;
import org.noep.sa1.examconfig.api.ExamCatalogApi;
import org.noep.sa1.examconfig.api.ExamCatalogApi.ExamConfigurationExport;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Adapter for the SA1 exam-configuration contract. In this deployable it calls the published in-process
 * API; deployed separately it would call {@code GET /api/integration/sa1/exam-configurations}. SA2 never
 * reads SA1's tables.
 */
@Component
@RequiredArgsConstructor
public class Sa1ExamConfigurationAdapter implements ExamConfigurationSource {

    private final ExamCatalogApi sa1;

    @Override
    public List<ExamConfiguration> fetchAll() {
        return sa1.exportAll().stream().map(Sa1ExamConfigurationAdapter::map).toList();
    }

    @Override
    public Optional<ExamConfiguration> fetch(String examCode) {
        return sa1.export(examCode).map(Sa1ExamConfigurationAdapter::map);
    }

    private static ExamConfiguration map(ExamConfigurationExport e) {
        return new ExamConfiguration(e.contractVersion(), e.examCode(), e.examName(), e.examBodyCode(), e.examBodyName(),
                e.published(),
                e.papers().stream().map(p -> new Paper(p.code(), p.name(), p.stream())).toList(),
                e.shifts().stream().map(s -> new Shift(s.code(), s.stage(), s.startsAt(), s.durationMinutes())).toList(),
                e.cities(), e.languages());
    }
}
