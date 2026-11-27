package org.noep.sa1.eligibility;

import org.noep.sa1.eligibility.CandidateFacts.DocFact;
import org.noep.sa1.eligibility.RuleResult.Outcome;
import org.noep.sa1.examconfig.model.DocType;
import org.noep.sa1.examconfig.model.QualificationLevel;
import org.noep.sa1.examconfig.rules.RulePackage;
import org.noep.sa1.examconfig.rules.RuleSpec;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Period;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Deterministic eligibility engine. Evaluates every configured rule against the candidate's facts:
 * <ul>
 *   <li>any FAIL → NOT_ELIGIBLE</li>
 *   <li>otherwise any MISSING / UNVERIFIABLE information → MANUAL_REVIEW (never auto-approved)</li>
 *   <li>otherwise → ELIGIBLE</li>
 * </ul>
 * It contains no candidate-specific logic; everything comes from the versioned rule package.
 */
@Component
public class EligibilityEngine {

    public EligibilityDecision evaluate(RulePackage pkg, CandidateFacts f, Collection<DocType> mandatoryDocuments) {
        List<RuleResult> results = new ArrayList<>();
        for (RuleSpec r : pkg.rules()) {
            results.add(switch (r.type()) {
                case AGE -> age(r, f, pkg);
                case QUALIFICATION -> qualification(r, f);
                case MIN_PERCENTAGE -> minPercentage(r, f);
                case PASSING_YEAR -> passingYear(r, f);
                case CATEGORY -> category(r, f);
                case ATTEMPT_LIMIT -> attempts(r, f);
                case DOCUMENT -> document(r, f);
            });
        }
        for (DocType d : mandatoryDocuments) {
            DocFact doc = f.documents().get(d);
            String desc = "Required document: " + d.label();
            if (doc == null) {
                results.add(new RuleResult("REQUIRED_DOCUMENT", desc, Outcome.MISSING, d.label() + " was not found in DigiLocker"));
            } else if (!doc.usable()) {
                results.add(new RuleResult("REQUIRED_DOCUMENT", desc, Outcome.UNVERIFIABLE, unverifiableReason(d, doc)));
            } else {
                results.add(new RuleResult("REQUIRED_DOCUMENT", desc, Outcome.PASS, d.label() + " verified"));
            }
        }

        List<String> reasons = new ArrayList<>();
        boolean fail = false;
        boolean review = false;
        for (RuleResult r : results) {
            if (r.outcome() == Outcome.FAIL) {
                fail = true;
                reasons.add(r.detail());
            }
        }
        if (!fail) {
            for (RuleResult r : results) {
                if (r.outcome() == Outcome.MISSING || r.outcome() == Outcome.UNVERIFIABLE) {
                    review = true;
                    reasons.add(r.detail());
                }
            }
        }
        EligibilityDecision.Result result = fail ? EligibilityDecision.Result.NOT_ELIGIBLE
                : review ? EligibilityDecision.Result.MANUAL_REVIEW : EligibilityDecision.Result.ELIGIBLE;
        if (result == EligibilityDecision.Result.ELIGIBLE) {
            reasons.add("All eligibility conditions are satisfied");
        } else if (result == EligibilityDecision.Result.MANUAL_REVIEW) {
            reasons.add(0, "Some information is missing or could not be verified; an officer will review your application");
        }
        return new EligibilityDecision(result, results, reasons);
    }

    // ---------------- rule evaluators ----------------

    private RuleResult age(RuleSpec r, CandidateFacts f, RulePackage pkg) {
        int age = Period.between(f.dateOfBirth(), pkg.asOnDate()).getYears();
        int relaxation = lookup(r.ageRelaxationYears(), f.category().name(), 0)
                + (f.pwd() ? lookup(r.ageRelaxationYears(), "PWD", 0) : 0);
        String desc = describe(r, "Age limit" + range(r.minAge(), r.maxAge(), " years") + " as on " + pkg.asOnDate());
        if (r.minAge() != null && age < r.minAge()) {
            return new RuleResult("AGE", desc, Outcome.FAIL,
                    "Age on " + pkg.asOnDate() + " is " + age + " years; minimum is " + r.minAge());
        }
        if (r.maxAge() != null && age > r.maxAge() + relaxation) {
            return new RuleResult("AGE", desc, Outcome.FAIL, "Age on " + pkg.asOnDate() + " is " + age
                    + " years; maximum allowed is " + (r.maxAge() + relaxation) + relaxationNote(relaxation, f));
        }
        return new RuleResult("AGE", desc, Outcome.PASS, "Age on " + pkg.asOnDate() + " is " + age + " years"
                + (r.maxAge() != null ? " (maximum " + (r.maxAge() + relaxation) + relaxationNote(relaxation, f) + ")" : ""));
    }

    private RuleResult qualification(RuleSpec r, CandidateFacts f) {
        String desc = describe(r, "Minimum qualification: " + pretty(r.minLevel()));
        if (f.declaredQualification() == null || !f.declaredQualification().atLeast(r.minLevel())) {
            return new RuleResult("QUALIFICATION", desc, Outcome.FAIL, "Declared highest qualification ("
                    + pretty(f.declaredQualification()) + ") is below the required " + pretty(r.minLevel()));
        }
        DocFact unusable = null;
        DocType unusableType = null;
        for (QualificationLevel level : QualificationLevel.values()) {
            if (!level.atLeast(r.minLevel())) {
                continue;
            }
            DocFact doc = f.documents().get(level.proof());
            if (doc != null && doc.usable()) {
                return new RuleResult("QUALIFICATION", desc, Outcome.PASS, pretty(level) + " verified via DigiLocker");
            }
            if (doc != null && unusable == null) {
                unusable = doc;
                unusableType = level.proof();
            }
        }
        if (unusable != null) {
            return new RuleResult("QUALIFICATION", desc, Outcome.UNVERIFIABLE, unverifiableReason(unusableType, unusable));
        }
        return new RuleResult("QUALIFICATION", desc, Outcome.MISSING,
                "No " + pretty(r.minLevel()) + " (or higher) document was found in DigiLocker");
    }

    private RuleResult minPercentage(RuleSpec r, CandidateFacts f) {
        BigDecimal threshold = r.minPercent();
        BigDecimal cat = r.minPercentByCategory() == null ? null : r.minPercentByCategory().get(f.category().name());
        if (cat != null && cat.compareTo(threshold) < 0) threshold = cat;
        BigDecimal pwd = f.pwd() && r.minPercentByCategory() != null ? r.minPercentByCategory().get("PWD") : null;
        if (pwd != null && pwd.compareTo(threshold) < 0) threshold = pwd;
        String desc = describe(r, "Minimum " + threshold.stripTrailingZeros().toPlainString() + "% in " + pretty(r.qualification()));
        DocType type = r.qualification().proof();
        DocFact doc = f.documents().get(type);
        if (doc == null) {
            return new RuleResult("MIN_PERCENTAGE", desc, Outcome.MISSING, type.label() + " is needed to check marks but was not found");
        }
        if (!doc.usable() || doc.percentage() == null) {
            return new RuleResult("MIN_PERCENTAGE", desc, Outcome.UNVERIFIABLE, unverifiableReason(type, doc));
        }
        String got = doc.percentage().stripTrailingZeros().toPlainString() + "%";
        return doc.percentage().compareTo(threshold) >= 0
                ? new RuleResult("MIN_PERCENTAGE", desc, Outcome.PASS, pretty(r.qualification()) + " marks " + got
                    + " meet the required " + threshold.stripTrailingZeros().toPlainString() + "%")
                : new RuleResult("MIN_PERCENTAGE", desc, Outcome.FAIL, pretty(r.qualification()) + " marks " + got
                    + " are below the required " + threshold.stripTrailingZeros().toPlainString() + "%");
    }

    private RuleResult passingYear(RuleSpec r, CandidateFacts f) {
        String desc = describe(r, pretty(r.qualification()) + " passing year" + range(r.minYear(), r.maxYear(), ""));
        DocType type = r.qualification().proof();
        DocFact doc = f.documents().get(type);
        if (doc == null) {
            return new RuleResult("PASSING_YEAR", desc, Outcome.MISSING, type.label() + " is needed to check the passing year");
        }
        if (!doc.usable() || doc.passingYear() == null) {
            return new RuleResult("PASSING_YEAR", desc, Outcome.UNVERIFIABLE, unverifiableReason(type, doc));
        }
        int y = doc.passingYear();
        boolean ok = (r.minYear() == null || y >= r.minYear()) && (r.maxYear() == null || y <= r.maxYear());
        return new RuleResult("PASSING_YEAR", desc, ok ? Outcome.PASS : Outcome.FAIL,
                pretty(r.qualification()) + " passed in " + y + (ok ? "" : ", outside the allowed years" + range(r.minYear(), r.maxYear(), "")));
    }

    private RuleResult category(RuleSpec r, CandidateFacts f) {
        String desc = describe(r, "Open to categories " + String.join(", ", r.allowedCategories()));
        boolean ok = r.allowedCategories().contains(f.category().name());
        return new RuleResult("CATEGORY", desc, ok ? Outcome.PASS : Outcome.FAIL,
                "Category " + f.category() + (ok ? " is eligible" : " is not eligible for this examination"));
    }

    private RuleResult attempts(RuleSpec r, CandidateFacts f) {
        int max = lookup(r.maxAttemptsByCategory(), f.category().name(), r.maxAttempts());
        if (f.pwd()) {
            max = Math.max(max, lookup(r.maxAttemptsByCategory(), "PWD", max));
        }
        int used = f.attemptsBySeries().getOrDefault(r.series(), 0);
        String desc = describe(r, "Attempt limit: " + max + " attempts (" + r.series() + ")");
        return used < max
                ? new RuleResult("ATTEMPT_LIMIT", desc, Outcome.PASS, used + " of " + max + " attempts used; this will be attempt " + (used + 1))
                : new RuleResult("ATTEMPT_LIMIT", desc, Outcome.FAIL, "All " + max + " permitted attempts have been used (" + used + " earlier applications)");
    }

    private RuleResult document(RuleSpec r, CandidateFacts f) {
        boolean byCategory = r.whenCategoryIn() != null && r.whenCategoryIn().contains(f.category().name());
        boolean byPwd = Boolean.TRUE.equals(r.whenPwd()) && f.pwd();
        boolean unconditional = (r.whenCategoryIn() == null || r.whenCategoryIn().isEmpty()) && r.whenPwd() == null;
        String desc = describe(r, r.docType().label() + " required" + (unconditional ? "" : " where applicable"));
        if (!(unconditional || byCategory || byPwd)) {
            return new RuleResult("DOCUMENT", desc, Outcome.NOT_APPLICABLE, "Not applicable to this candidate");
        }
        DocFact doc = f.documents().get(r.docType());
        if (doc == null) {
            return new RuleResult("DOCUMENT", desc, Outcome.MISSING, r.docType().label() + " was not found in DigiLocker");
        }
        if (!doc.usable()) {
            return new RuleResult("DOCUMENT", desc, Outcome.UNVERIFIABLE, unverifiableReason(r.docType(), doc));
        }
        return new RuleResult("DOCUMENT", desc, Outcome.PASS, r.docType().label() + " verified");
    }

    // ---------------- helpers ----------------

    private static String unverifiableReason(DocType type, DocFact doc) {
        if (!doc.verified()) {
            return type.label() + " could not be verified with the issuing authority";
        }
        if (!doc.nameMatches()) {
            return "Name on the " + type.label() + " does not match the registered name";
        }
        return type.label() + " does not contain the information needed";
    }

    private static int lookup(Map<String, Integer> map, String key, int dflt) {
        if (map == null) {
            return dflt;
        }
        Integer v = map.get(key);
        return v == null ? dflt : v;
    }

    private static String relaxationNote(int relaxation, CandidateFacts f) {
        return relaxation > 0 ? " incl. " + relaxation + " years relaxation for " + f.category() + (f.pwd() ? "/PwD" : "") : "";
    }

    private static String range(Integer min, Integer max, String unit) {
        if (min != null && max != null) return " " + min + "–" + max + unit;
        if (min != null) return " at least " + min + unit;
        if (max != null) return " up to " + max + unit;
        return "";
    }

    private static String describe(RuleSpec r, String fallback) {
        return r.description() == null || r.description().isBlank() ? fallback : r.description();
    }

    private static String pretty(QualificationLevel l) {
        if (l == null) return "not declared";
        return switch (l) {
            case CLASS_10 -> "Class 10";
            case CLASS_12 -> "Class 12";
            case GRADUATION -> "Graduation";
            case POST_GRADUATION -> "Post-graduation";
        };
    }

}
