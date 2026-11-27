package org.noep.sa1.examconfig.rules;

import org.noep.sa1.examconfig.model.DocType;
import org.noep.sa1.examconfig.model.QualificationLevel;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * One configurable eligibility condition. Only the fields relevant to {@link #type()} are used.
 * Category maps are keyed by category (GEN, OBC, EWS, SC, ST) and may contain "PWD".
 *
 * <pre>
 * AGE            minAge, maxAge, ageRelaxationYears (added for the candidate's category, plus PWD)
 * QUALIFICATION  minLevel (CLASS_10 | CLASS_12 | GRADUATION | POST_GRADUATION)
 * MIN_PERCENTAGE qualification, minPercent, minPercentByCategory (lowest applicable threshold wins)
 * PASSING_YEAR   qualification, minYear, maxYear
 * CATEGORY       allowedCategories
 * ATTEMPT_LIMIT  series, maxAttempts, maxAttemptsByCategory
 * DOCUMENT       docType, whenCategoryIn, whenPwd
 * </pre>
 */
public record RuleSpec(
        RuleType type,
        String description,
        Integer minAge,
        Integer maxAge,
        Map<String, Integer> ageRelaxationYears,
        QualificationLevel minLevel,
        QualificationLevel qualification,
        BigDecimal minPercent,
        Map<String, BigDecimal> minPercentByCategory,
        Integer minYear,
        Integer maxYear,
        List<String> allowedCategories,
        String series,
        Integer maxAttempts,
        Map<String, Integer> maxAttemptsByCategory,
        DocType docType,
        List<String> whenCategoryIn,
        Boolean whenPwd) {
}
