package org.noep.sa1.examconfig;

import lombok.RequiredArgsConstructor;
import org.noep.sa1.examconfig.api.ExamCatalogApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Read-only export of exam configuration for other NOEP applications (contract {@link ExamCatalogApi}). */
@Service
@RequiredArgsConstructor
public class ExamCatalogApiImpl implements ExamCatalogApi {

    private final ExaminationRepository exams;

    @Override
    @Transactional(readOnly = true)
    public List<ExamConfigurationExport> exportAll() {
        return exams.findAllByOrderByCreatedAtDesc().stream()
                .sorted(Comparator.comparing(Examination::getCode)).map(this::toExport).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ExamConfigurationExport> export(String examCode) {
        return exams.findByCode(examCode).map(this::toExport);
    }

    private ExamConfigurationExport toExport(Examination e) {
        List<SubjectPaper> papers = e.getPapers().stream().filter(ExamPaper::isActive)
                .map(p -> new SubjectPaper(p.getCode(), p.getName(), p.getStream())).toList();
        if (papers.isEmpty()) {
            papers = List.of(new SubjectPaper(e.getCode(), e.getName(), null));
        }
        return new ExamConfigurationExport(CONTRACT_VERSION, e.getCode(), e.getName(), e.getExamBody().getCode(),
                e.getExamBody().getName(), e.getSeriesCode(), e.isPublished(), e.getApplicationCloseAt(), papers,
                e.getShifts().stream().filter(ExamShift::isActive)
                        .map(s -> new Shift(s.getCode(), s.getStage(), s.getStartsAt(), s.getDurationMinutes())).toList(),
                e.getCities().stream().filter(ExamCity::isActive).map(ExamCity::getCityName).toList(),
                e.getLanguages().stream().map(ExamLanguage::getLanguage).toList(),
                Instant.now());
    }
}
