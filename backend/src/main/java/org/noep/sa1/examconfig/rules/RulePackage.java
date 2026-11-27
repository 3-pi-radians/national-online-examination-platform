package org.noep.sa1.examconfig.rules;

import java.time.LocalDate;
import java.util.List;

/** A complete eligibility rule package: ages are computed as on {@code asOnDate}. */
public record RulePackage(LocalDate asOnDate, List<RuleSpec> rules) {}
