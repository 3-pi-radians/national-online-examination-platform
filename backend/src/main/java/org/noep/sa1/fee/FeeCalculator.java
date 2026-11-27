package org.noep.sa1.fee;

import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.examconfig.Examination;
import org.noep.sa1.examconfig.FeeRule;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Server-side fee calculation from the exam's configured fee rules. All matching concessions are
 * evaluated and the one most beneficial to the candidate (lowest fee) is applied; the breakdown lists
 * every matching rule so the decision is explainable.
 */
@Component
public class FeeCalculator {

    public record MatchedRule(String ruleCode, String description, long resultingFeePaise) {}

    public record FeeResult(long baseFeePaise, long finalFeePaise, long discountPaise, String appliedRuleCode,
                            String appliedRuleDescription, List<MatchedRule> matchedRules, int papers, long perPaperFeePaise) {}

    public FeeResult calculate(Examination exam, CandidateProfile c) {
        return calculate(exam, c, 1);
    }

    /**
     * @param papers number of papers / subjects chosen; when the exam charges per paper the concession-adjusted
     *               fee is multiplied by it (e.g. GATE: two papers cost twice the single-paper fee).
     */
    public FeeResult calculate(Examination exam, CandidateProfile c, int papers) {
        int n = exam.isFeePerPaper() ? Math.max(1, papers) : 1;
        long base = exam.getBaseFeePaise();
        List<MatchedRule> matched = new ArrayList<>();
        MatchedRule best = null;
        for (FeeRule r : exam.getFeeRules()) {
            if (!matches(r, c)) {
                continue;
            }
            long fee = switch (r.getAdjustmentType()) {
                case "WAIVE" -> 0L;
                case "PERCENT_OFF" -> Math.max(0, base - Math.round(base * r.getAdjustmentValue() / 100.0));
                case "FIXED_FEE" -> Math.min(base, r.getAdjustmentValue());
                default -> base;
            };
            MatchedRule m = new MatchedRule(r.getRuleCode(), r.getDescription(), fee);
            matched.add(m);
            if (best == null || fee < best.resultingFeePaise()) {
                best = m;
            }
        }
        long perPaper = best == null ? base : best.resultingFeePaise();
        long finalFee = perPaper * n;
        List<MatchedRule> scaled = matched.stream()
                .map(m -> new MatchedRule(m.ruleCode(), m.description(), m.resultingFeePaise() * n)).toList();
        return new FeeResult(base * n, finalFee, base * n - finalFee, best == null ? null : best.ruleCode(),
                best == null ? null : best.description(), scaled, n, perPaper);
    }

    private static boolean matches(FeeRule r, CandidateProfile c) {
        return switch (r.getConditionType()) {
            case "CATEGORY" -> c.getCategory().name().equals(r.getConditionValue());
            case "GENDER" -> c.getGender().equals(r.getConditionValue());
            case "PWD" -> c.isPwd();
            default -> false;
        };
    }
}
