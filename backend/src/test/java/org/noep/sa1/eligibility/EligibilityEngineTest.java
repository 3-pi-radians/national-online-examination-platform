package org.noep.sa1.eligibility;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noep.common.error.ApiException;
import org.noep.sa1.eligibility.CandidateFacts.DocFact;
import org.noep.sa1.eligibility.EligibilityDecision.Result;
import org.noep.sa1.eligibility.RuleResult.Outcome;
import org.noep.sa1.examconfig.model.Category;
import org.noep.sa1.examconfig.model.DocType;
import org.noep.sa1.examconfig.model.QualificationLevel;
import org.noep.sa1.examconfig.rules.RulePackage;
import org.noep.sa1.examconfig.rules.RulePackageParser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Pure unit tests of the configurable eligibility engine (no Spring context). */
@DisplayName("Eligibility engine")
class EligibilityEngineTest {

    private final RulePackageParser parser = new RulePackageParser(new ObjectMapper().registerModule(new JavaTimeModule()));
    private final EligibilityEngine engine = new EligibilityEngine();

    private static final String BANK_RULES = """
            {"asOnDate":"2026-11-01","rules":[
              {"type":"AGE","minAge":20,"maxAge":30,"ageRelaxationYears":{"OBC":3,"SC":5,"ST":5,"PWD":10}},
              {"type":"QUALIFICATION","minLevel":"GRADUATION"},
              {"type":"MIN_PERCENTAGE","qualification":"GRADUATION","minPercent":60,"minPercentByCategory":{"SC":55,"ST":55,"PWD":55}},
              {"type":"PASSING_YEAR","qualification":"GRADUATION","maxYear":2026},
              {"type":"CATEGORY","allowedCategories":["GEN","OBC","EWS","SC","ST"]},
              {"type":"ATTEMPT_LIMIT","series":"BANK-PO","maxAttempts":4,"maxAttemptsByCategory":{"SC":99,"ST":99}},
              {"type":"DOCUMENT","docType":"CATEGORY_CERTIFICATE","whenCategoryIn":["OBC","EWS","SC","ST"]},
              {"type":"DOCUMENT","docType":"PWD_CERTIFICATE","whenPwd":true}
            ]}""";

    private static DocFact ok(Integer year, double pct) {
        return new DocFact(true, true, year, BigDecimal.valueOf(pct));
    }

    private static CandidateFacts facts(LocalDate dob, Category cat, boolean pwd, QualificationLevel declared,
                                        Map<DocType, DocFact> docs, int attempts) {
        return new CandidateFacts(dob, "F", cat, pwd, declared, docs, Map.of("BANK-PO", attempts));
    }

    private static Map<DocType, DocFact> graduateDocs(double pct) {
        Map<DocType, DocFact> docs = new EnumMap<>(DocType.class);
        docs.put(DocType.CLASS_10_MARKSHEET, ok(2015, 85));
        docs.put(DocType.CLASS_12_MARKSHEET, ok(2017, 80));
        docs.put(DocType.GRADUATION_MARKSHEET, ok(2020, pct));
        return docs;
    }

    private EligibilityDecision run(CandidateFacts f) {
        return engine.evaluate(parser.parse(BANK_RULES), f, List.of(DocType.GRADUATION_MARKSHEET));
    }

    @Test
    @DisplayName("candidate satisfying every rule is ELIGIBLE and each satisfied condition is listed")
    void eligible() {
        EligibilityDecision d = run(facts(LocalDate.of(1999, 9, 9), Category.GEN, false, QualificationLevel.GRADUATION, graduateDocs(78), 0));
        assertThat(d.result()).isEqualTo(Result.ELIGIBLE);
        assertThat(d.results()).extracting(RuleResult::outcome).doesNotContain(Outcome.FAIL, Outcome.MISSING, Outcome.UNVERIFIABLE);
        assertThat(d.results()).filteredOn(r -> r.ruleType().equals("DOCUMENT")).extracting(RuleResult::outcome)
                .containsOnly(Outcome.NOT_APPLICABLE);
    }

    @Test
    @DisplayName("declared qualification below the requirement → NOT_ELIGIBLE")
    void failsQualification() {
        Map<DocType, DocFact> docs = new EnumMap<>(DocType.class);
        docs.put(DocType.CLASS_12_MARKSHEET, ok(2024, 90));
        EligibilityDecision d = run(facts(LocalDate.of(2005, 1, 1), Category.GEN, false, QualificationLevel.CLASS_12, docs, 0));
        assertThat(d.result()).isEqualTo(Result.NOT_ELIGIBLE);
        assertThat(d.reasons()).anyMatch(r -> r.contains("below the required Graduation"));
    }

    @Test
    @DisplayName("over the age limit → NOT_ELIGIBLE; category relaxation is applied correctly")
    void ageAndRelaxation() {
        LocalDate age32 = LocalDate.of(1994, 6, 1);
        EligibilityDecision gen = run(facts(age32, Category.GEN, false, QualificationLevel.GRADUATION, graduateDocs(70), 0));
        assertThat(gen.result()).isEqualTo(Result.NOT_ELIGIBLE);
        assertThat(gen.reasons()).anyMatch(r -> r.contains("maximum allowed is 30"));

        Map<DocType, DocFact> obcDocs = graduateDocs(70);
        obcDocs.put(DocType.CATEGORY_CERTIFICATE, new DocFact(true, true, null, null));
        EligibilityDecision obc = run(facts(age32, Category.OBC, false, QualificationLevel.GRADUATION, obcDocs, 0));
        assertThat(obc.result()).isEqualTo(Result.ELIGIBLE);

        EligibilityDecision tooYoung = run(facts(LocalDate.of(2008, 1, 1), Category.GEN, false, QualificationLevel.GRADUATION, graduateDocs(70), 0));
        assertThat(tooYoung.result()).isEqualTo(Result.NOT_ELIGIBLE);
    }

    @Test
    @DisplayName("minimum percentage uses the lowest applicable category threshold")
    void percentageThresholds() {
        Map<DocType, DocFact> docs = graduateDocs(58);
        assertThat(run(facts(LocalDate.of(2000, 1, 1), Category.GEN, false, QualificationLevel.GRADUATION, docs, 0)).result())
                .isEqualTo(Result.NOT_ELIGIBLE);
        docs.put(DocType.CATEGORY_CERTIFICATE, new DocFact(true, true, null, null));
        assertThat(run(facts(LocalDate.of(2000, 1, 1), Category.ST, false, QualificationLevel.GRADUATION, docs, 0)).result())
                .isEqualTo(Result.ELIGIBLE);
    }

    @Test
    @DisplayName("missing documents → MANUAL_REVIEW (never auto-approved)")
    void missingDocuments() {
        Map<DocType, DocFact> docs = new EnumMap<>(DocType.class);
        docs.put(DocType.CLASS_12_MARKSHEET, ok(2017, 80));
        EligibilityDecision d = run(facts(LocalDate.of(1999, 1, 1), Category.GEN, false, QualificationLevel.GRADUATION, docs, 0));
        assertThat(d.result()).isEqualTo(Result.MANUAL_REVIEW);
        assertThat(d.results()).extracting(RuleResult::outcome).contains(Outcome.MISSING);
        assertThat(d.reasons().get(0)).contains("officer will review");
    }

    @Test
    @DisplayName("unverifiable document or name mismatch → MANUAL_REVIEW")
    void unverifiable() {
        Map<DocType, DocFact> docs = graduateDocs(75);
        docs.put(DocType.PWD_CERTIFICATE, new DocFact(false, true, null, null));
        EligibilityDecision d = run(facts(LocalDate.of(2002, 7, 30), Category.GEN, true, QualificationLevel.GRADUATION, docs, 0));
        assertThat(d.result()).isEqualTo(Result.MANUAL_REVIEW);
        assertThat(d.reasons()).anyMatch(r -> r.contains("could not be verified"));

        Map<DocType, DocFact> mismatch = graduateDocs(75);
        mismatch.put(DocType.GRADUATION_MARKSHEET, new DocFact(true, false, 2020, BigDecimal.valueOf(75)));
        assertThat(run(facts(LocalDate.of(2000, 1, 1), Category.GEN, false, QualificationLevel.GRADUATION, mismatch, 0)).result())
                .isEqualTo(Result.MANUAL_REVIEW);
    }

    @Test
    @DisplayName("a FAIL outranks missing information")
    void failOutranksMissing() {
        Map<DocType, DocFact> docs = new EnumMap<>(DocType.class);
        EligibilityDecision d = run(facts(LocalDate.of(1980, 1, 1), Category.GEN, false, QualificationLevel.GRADUATION, docs, 0));
        assertThat(d.result()).isEqualTo(Result.NOT_ELIGIBLE);
    }

    @Test
    @DisplayName("attempt limits apply per category")
    void attemptLimit() {
        assertThat(run(facts(LocalDate.of(1998, 1, 1), Category.GEN, false, QualificationLevel.GRADUATION, graduateDocs(70), 4)).result())
                .isEqualTo(Result.NOT_ELIGIBLE);
        assertThat(run(facts(LocalDate.of(1998, 1, 1), Category.GEN, false, QualificationLevel.GRADUATION, graduateDocs(70), 3)).result())
                .isEqualTo(Result.ELIGIBLE);
        Map<DocType, DocFact> sc = graduateDocs(70);
        sc.put(DocType.CATEGORY_CERTIFICATE, new DocFact(true, true, null, null));
        assertThat(run(facts(LocalDate.of(1998, 1, 1), Category.SC, false, QualificationLevel.GRADUATION, sc, 10)).result())
                .isEqualTo(Result.ELIGIBLE);
    }

    @Test
    @DisplayName("invalid rule packages are rejected before they can be stored")
    void invalidRules() {
        assertThatThrownBy(() -> parser.parse("{\"asOnDate\":\"2026-01-01\",\"rules\":[{\"type\":\"AGE\"}]}"))
                .isInstanceOf(ApiException.class).hasMessageContaining("invalid");
        assertThatThrownBy(() -> parser.parse("{\"asOnDate\":\"2026-01-01\",\"rules\":[{\"type\":\"MIN_PERCENTAGE\",\"qualification\":\"CLASS_12\",\"minPercent\":120}]}"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> parser.parse("{\"asOnDate\":\"2026-01-01\",\"rules\":[{\"type\":\"CATEGORY\",\"allowedCategories\":[\"XYZ\"]}]}"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> parser.parse("{\"asOnDate\":\"2026-01-01\",\"rules\":[{\"type\":\"AGE\",\"minAge\":18,\"typo\":1}]}"))
                .isInstanceOf(ApiException.class);
        RulePackage ok = parser.parse(BANK_RULES);
        assertThat(ok.rules()).hasSize(8);
    }
}
