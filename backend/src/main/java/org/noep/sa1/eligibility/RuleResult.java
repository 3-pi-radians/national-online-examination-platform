package org.noep.sa1.eligibility;

/** Outcome of one condition. */
public record RuleResult(String ruleType, String description, Outcome outcome, String detail) {
    public enum Outcome { PASS, FAIL, MISSING, UNVERIFIABLE, NOT_APPLICABLE }
}
