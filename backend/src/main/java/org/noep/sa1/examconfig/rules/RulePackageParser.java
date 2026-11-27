package org.noep.sa1.examconfig.rules;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.noep.common.error.ApiException;
import org.noep.sa1.examconfig.model.Category;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Parses and validates rule packages so that only well-formed rules are ever stored or evaluated. */
@Component
public class RulePackageParser {

    private static final Set<String> CATEGORY_KEYS = Set.of("GEN", "OBC", "EWS", "SC", "ST", "PWD");
    private final ObjectMapper strict;

    public RulePackageParser(ObjectMapper mapper) {
        this.strict = mapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    }

    public RulePackage parse(String json) {
        RulePackage pkg;
        try {
            pkg = strict.readValue(json, RulePackage.class);
        } catch (Exception e) {
            throw invalid(List.of("Rules are not valid JSON for the rule schema: " + rootMessage(e)));
        }
        List<String> errors = validate(pkg);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        return pkg;
    }

    public String toJson(RulePackage pkg) {
        try {
            return strict.writeValueAsString(pkg);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    List<String> validate(RulePackage pkg) {
        List<String> errors = new ArrayList<>();
        if (pkg == null) {
            return List.of("Rule package is empty");
        }
        if (pkg.asOnDate() == null) {
            errors.add("asOnDate is required");
        }
        if (pkg.rules() == null || pkg.rules().isEmpty()) {
            errors.add("At least one rule is required");
            return errors;
        }
        for (int i = 0; i < pkg.rules().size(); i++) {
            RuleSpec r = pkg.rules().get(i);
            String at = "rules[" + i + "]";
            if (r == null || r.type() == null) {
                errors.add(at + ": type is required");
                continue;
            }
            switch (r.type()) {
                case AGE -> {
                    if (r.minAge() == null && r.maxAge() == null) errors.add(at + ": AGE needs minAge or maxAge");
                    if (r.minAge() != null && r.maxAge() != null && r.minAge() > r.maxAge()) errors.add(at + ": minAge > maxAge");
                    checkKeys(errors, at, r.ageRelaxationYears());
                }
                case QUALIFICATION -> {
                    if (r.minLevel() == null) errors.add(at + ": QUALIFICATION needs minLevel");
                }
                case MIN_PERCENTAGE -> {
                    if (r.qualification() == null) errors.add(at + ": MIN_PERCENTAGE needs qualification");
                    if (!percent(r.minPercent())) errors.add(at + ": minPercent must be between 0 and 100");
                    checkKeys(errors, at, r.minPercentByCategory());
                    if (r.minPercentByCategory() != null && r.minPercentByCategory().values().stream().anyMatch(v -> !percent(v)))
                        errors.add(at + ": minPercentByCategory values must be between 0 and 100");
                }
                case PASSING_YEAR -> {
                    if (r.qualification() == null) errors.add(at + ": PASSING_YEAR needs qualification");
                    if (r.minYear() == null && r.maxYear() == null) errors.add(at + ": PASSING_YEAR needs minYear or maxYear");
                    if (r.minYear() != null && r.maxYear() != null && r.minYear() > r.maxYear()) errors.add(at + ": minYear > maxYear");
                }
                case CATEGORY -> {
                    if (r.allowedCategories() == null || r.allowedCategories().isEmpty()) errors.add(at + ": CATEGORY needs allowedCategories");
                    else r.allowedCategories().forEach(c -> {
                        if (!isCategory(c)) errors.add(at + ": unknown category " + c);
                    });
                }
                case ATTEMPT_LIMIT -> {
                    if (r.series() == null || r.series().isBlank()) errors.add(at + ": ATTEMPT_LIMIT needs series");
                    if (r.maxAttempts() == null || r.maxAttempts() < 1) errors.add(at + ": maxAttempts must be >= 1");
                    checkKeys(errors, at, r.maxAttemptsByCategory());
                }
                case DOCUMENT -> {
                    if (r.docType() == null) errors.add(at + ": DOCUMENT needs docType");
                    if (r.whenCategoryIn() != null) r.whenCategoryIn().forEach(c -> {
                        if (!isCategory(c)) errors.add(at + ": unknown category " + c);
                    });
                }
            }
        }
        return errors;
    }

    private static boolean percent(BigDecimal v) {
        return v != null && v.compareTo(BigDecimal.ZERO) >= 0 && v.compareTo(BigDecimal.valueOf(100)) <= 0;
    }

    private static boolean isCategory(String c) {
        for (Category k : Category.values()) {
            if (k.name().equals(c)) {
                return true;
            }
        }
        return false;
    }

    private static void checkKeys(List<String> errors, String at, Map<String, ?> map) {
        if (map != null) {
            map.keySet().forEach(k -> {
                if (!CATEGORY_KEYS.contains(k)) errors.add(at + ": unknown category key " + k);
            });
        }
    }

    private static String rootMessage(Exception e) {
        String m = e.getMessage() == null ? "parse error" : e.getMessage();
        int nl = m.indexOf('\n');
        return nl > 0 ? m.substring(0, nl) : m;
    }

    private static ApiException invalid(List<String> errors) {
        return new ApiException(HttpStatus.BAD_REQUEST, "RULES_INVALID", "The eligibility rule package is invalid",
                Map.of("errors", errors));
    }
}
