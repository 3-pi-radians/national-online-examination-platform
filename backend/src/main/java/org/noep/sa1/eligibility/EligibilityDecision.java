package org.noep.sa1.eligibility;

import java.util.List;

public record EligibilityDecision(Result result, List<RuleResult> results, List<String> reasons) {
    public enum Result { ELIGIBLE, NOT_ELIGIBLE, MANUAL_REVIEW }
}
