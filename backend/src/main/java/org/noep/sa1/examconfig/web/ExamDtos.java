package org.noep.sa1.examconfig.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.noep.common.util.Money;
import org.noep.sa1.examconfig.EligibilityRuleVersion;
import org.noep.sa1.examconfig.Examination;
import org.noep.sa1.examconfig.FeeRule;

import java.time.Instant;
import java.util.List;

public final class ExamDtos {
    private ExamDtos() {}

    public record CityDto(Long id, @NotBlank @Size(max = 100) String cityName, @NotBlank @Size(max = 100) String stateName,
                          boolean active) {}

    public record DocumentDto(@NotBlank String docType, boolean mandatory, String label) {}

    public record FeeRuleDto(@NotBlank @Pattern(regexp = "[A-Z0-9_]{2,40}") String ruleCode,
                             @NotBlank @Size(max = 200) String description,
                             @NotBlank String conditionType, @NotBlank String conditionValue,
                             @NotBlank String adjustmentType, @PositiveOrZero long adjustmentValue) {}

    public record PaperDto(@NotBlank @Pattern(regexp = "[A-Z0-9-]{1,20}", message = "use 1-20 upper-case letters, digits or '-'") String code,
                           @NotBlank @Size(max = 150) String name, @Size(max = 60) String stream, boolean active) {}

    /** Paper / subject configuration. maxPapers = 0 removes the paper choice from the exam. */
    public record PaperConfigRequest(@Min(0) @Max(5) int maxPapers, boolean feePerPaper,
                                     @NotNull @Size(max = 60) List<@Valid PaperDto> papers) {}

    public record ShiftDto(@NotBlank @Pattern(regexp = "[A-Z0-9-]{1,20}") String code, @NotBlank @Size(max = 60) String stage,
                           @NotNull Instant startsAt, @Min(15) @Max(600) int durationMinutes, boolean active) {}

    public record ShiftConfigRequest(@NotNull @Size(max = 40) List<@Valid ShiftDto> shifts) {}

    public record ExamUpsertRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9-]{3,40}", message = "use 3-40 upper-case letters, digits or '-'") String code,
            @NotBlank String examBodyCode,
            @NotBlank @Pattern(regexp = "[A-Z0-9-]{2,40}") String seriesCode,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 4000) String description,
            @Size(max = 2000) String eligibilitySummary,
            @NotBlank String requiredQualification,
            @Size(max = 4000) String instructions,
            @NotNull Instant applicationOpenAt,
            @NotNull Instant applicationCloseAt,
            @PositiveOrZero long baseFeePaise,
            boolean allowMultipleApplications,
            @NotEmpty List<@NotBlank String> languages,
            @NotEmpty List<@Valid CityDto> cities,
            List<@Valid DocumentDto> requiredDocuments,
            List<@Valid FeeRuleDto> feeRules) {}

    public record ExamView(Long id, String code, String name, String description, String examBodyCode,
                           String examBodyName, String seriesCode, String eligibilitySummary,
                           String requiredQualification, String instructions, Instant applicationOpenAt,
                           Instant applicationCloseAt, boolean applicationOpen, boolean published,
                           boolean allowMultipleApplications, long baseFeePaise, String baseFee,
                           List<String> languages, List<CityDto> cities, List<DocumentDto> requiredDocuments,
                           List<FeeRuleDto> feeRules, Integer activeRuleVersion, int maxPapers, boolean feePerPaper,
                           List<PaperDto> papers, List<ShiftDto> shifts) {

        public static ExamView of(Examination e, Instant now, Integer activeRuleVersion, boolean includeInactiveCities) {
            return new ExamView(e.getId(), e.getCode(), e.getName(), e.getDescription(), e.getExamBody().getCode(),
                    e.getExamBody().getName(), e.getSeriesCode(), e.getEligibilitySummary(),
                    e.getRequiredQualification().name(), e.getInstructions(), e.getApplicationOpenAt(),
                    e.getApplicationCloseAt(), e.isApplicationWindowOpen(now), e.isPublished(),
                    e.isAllowMultipleApplications(), e.getBaseFeePaise(), Money.rupees(e.getBaseFeePaise()),
                    e.getLanguages().stream().map(l -> l.getLanguage()).toList(),
                    e.getCities().stream().filter(c -> includeInactiveCities || c.isActive())
                            .map(c -> new CityDto(c.getId(), c.getCityName(), c.getStateName(), c.isActive())).toList(),
                    e.getRequiredDocuments().stream().map(d -> new DocumentDto(d.getDocType().name(), d.isMandatory(),
                            d.getDocType().label())).toList(),
                    e.getFeeRules().stream().map(ExamView::fee).toList(),
                    activeRuleVersion, e.getMaxPapers(), e.isFeePerPaper(),
                    e.getPapers().stream().filter(p -> includeInactiveCities || p.isActive())
                            .map(p -> new PaperDto(p.getCode(), p.getName(), p.getStream(), p.isActive())).toList(),
                    e.getShifts().stream().filter(s -> includeInactiveCities || s.isActive())
                            .map(s -> new ShiftDto(s.getCode(), s.getStage(), s.getStartsAt(), s.getDurationMinutes(), s.isActive())).toList());
        }

        private static FeeRuleDto fee(FeeRule f) {
            return new FeeRuleDto(f.getRuleCode(), f.getDescription(), f.getConditionType(), f.getConditionValue(),
                    f.getAdjustmentType(), f.getAdjustmentValue());
        }
    }

    public record RuleVersionView(Long id, int versionNo, boolean active, String createdBy, Instant createdAt,
                                  String rulesJson) {
        public static RuleVersionView of(EligibilityRuleVersion v) {
            return new RuleVersionView(v.getId(), v.getVersionNo(), v.isActive(), v.getCreatedBy(), v.getCreatedAt(),
                    v.getRulesJson());
        }
    }

    public record NewRuleVersionRequest(@NotBlank @Size(max = 19000) String rulesJson, boolean activate) {}
}
