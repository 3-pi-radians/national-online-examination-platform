package org.noep.sa1.application;

import jakarta.validation.constraints.*;
import org.noep.sa1.documents.DocumentView;
import org.noep.sa1.eligibility.RuleResult;
import org.noep.sa1.fee.FeeCalculator;
import org.noep.sa1.payment.PaymentViews.OrderView;

import java.time.Instant;
import java.util.List;

public final class ApplicationViews {
    private ApplicationViews() {}

    public record CreateApplicationRequest(@NotNull Long examId, @NotBlank @Size(max = 40) String examLanguage,
                                           @NotBlank @Pattern(regexp = "CLASS_10|CLASS_12|GRADUATION|POST_GRADUATION")
                                           String declaredQualification) {}

    /** City preferences plus, for exams that offer papers / subjects, the chosen paper codes in order. */
    public record CityPreferencesRequest(@NotEmpty @Size(max = 10) List<@NotNull Long> cityIds,
                                         @Size(max = 5) List<@NotBlank String> paperCodes) {}

    public record DocumentsCallbackRequest(@NotBlank String state, String code, String error) {}

    public record ReviewRequest(@NotBlank @Pattern(regexp = "APPROVE|REJECT") String decision,
                                @NotBlank @Size(max = 500) String note) {}

    public record ExamInfo(Long id, String code, String name, String examBodyName, Instant applicationCloseAt,
                           boolean applicationOpen, List<String> languages) {}

    public record RequiredDocumentStatus(String docType, String label, boolean mandatory, String status) {}

    public record EligibilityView(String outcome, int ruleVersionNo, Instant evaluatedAt, List<RuleResult> results,
                                  List<String> reasons, String reviewStatus, String reviewNote, Instant reviewedAt) {}

    public record FeeView(long baseFeePaise, String baseFee, long discountPaise, String discount, long finalFeePaise,
                          String finalFee, String appliedRule, String appliedRuleDescription,
                          List<FeeCalculator.MatchedRule> matchedRules, Instant assessedAt, boolean zeroFee,
                          int papers, long perPaperFeePaise, String perPaperFee) {}

    public record PreferenceView(int priority, Long cityId, String cityName, String stateName, boolean stillValid) {}

    public record CityOption(Long id, String cityName, String stateName) {}

    public record PaperOption(String code, String name, String stream) {}

    public record PaperChoiceView(int priority, String code, String name, boolean stillValid) {}

    /** maxPapers = 0 when the exam has no paper choice. */
    public record PaperSelection(int maxPapers, boolean feePerPaper, List<PaperOption> available, List<PaperChoiceView> selected,
                                 boolean locked) {}

    public record ApplicationSummary(Long id, String applicationNumber, Long examId, String examCode, String examName,
                                     String examBodyName, String status, String eligibilityStatus, String paymentStatus,
                                     Instant createdAt, Instant submittedAt, String nextStep) {}

    public record ApplicationDetail(Long id, String applicationNumber, String neid, String candidateName,
                                    ExamInfo exam, String status, String eligibilityStatus, String paymentStatus,
                                    String declaredQualification, String examLanguage, Instant documentsFetchedAt,
                                    List<DocumentView> documents, List<RequiredDocumentStatus> requiredDocuments,
                                    EligibilityView eligibility, List<PreferenceView> cityPreferences,
                                    List<CityOption> availableCities, PaperSelection papers, FeeView fee, List<OrderView> payments,
                                    Instant createdAt, Instant submittedAt, String nextStep, List<String> submissionBlockers) {}
}
