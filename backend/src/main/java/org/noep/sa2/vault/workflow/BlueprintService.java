package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.BlueprintSpec;
import org.noep.sa2.vault.domain.BlueprintValidator;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.domain.QuestionTypes;
import org.noep.sa2.vault.security.ExamConfigurationSource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Exam blueprints and reusable templates. Every change is a new immutable version, validated on save; papers
 * record the blueprint version they were generated from, so later changes never alter existing papers.
 */
@Service
@RequiredArgsConstructor
public class BlueprintService {

    private final BlueprintRepository blueprints;
    private final BlueprintVersionRepository versions;
    private final SubjectRepository subjects;
    private final QuestionRepository questions;
    private final QuestionVersionRepository questionVersions;
    private final ExamReferenceService exams;
    private final QuestionTypes types;
    private final StaffContext ctx;
    private final AuditService audit;

    public record SaveRequest(String name, String examCode, String paperCode, boolean template, JsonNode spec) {}

    public record VersionView(Long id, int versionNo, JsonNode spec, java.math.BigDecimal totalMarks, int durationMinutes,
                              int setCount, boolean valid, List<String> problems, Instant createdAt) {}

    public record BlueprintView(Long id, String name, String examCode, String paperCode, boolean template, int latestVersionNo,
                                Instant createdAt, List<VersionView> versions) {}

    public record Coverage(String section, String subjectCode, int required, int available, boolean sufficient) {}

    @Transactional
    public BlueprintView create(SaveRequest r) {
        StaffContext.Me me = ctx.require(Permissions.BLUEPRINT_MANAGE);
        if (StaffOnboardingService.blank(r.name())) throw ApiException.badRequest("NAME_REQUIRED", "Name is required");
        if (!r.template()) checkExamPaper(me, r.examCode(), r.paperCode());
        Blueprint b = new Blueprint();
        b.setName(StaffOnboardingService.trim(r.name(), 150));
        b.setExamCode(r.template() ? null : r.examCode());
        b.setPaperCode(r.template() ? null : r.paperCode());
        b.setTemplate(r.template());
        b.setCreatedBy(me.id());
        b.setCreatedAt(Instant.now());
        b.setLatestVersionNo(1);
        b = blueprints.save(b);
        BlueprintVersion v = store(b, 1, r.spec(), me);
        audit.record("BLUEPRINT_CREATED", "BLUEPRINT", b.getId(), "as=" + me.roleList() + " exam=" + b.getExamCode() + " valid=" + v.isValid());
        return view(b);
    }

    @Transactional
    public BlueprintView newVersion(Long blueprintId, JsonNode spec) {
        StaffContext.Me me = ctx.require(Permissions.BLUEPRINT_MANAGE);
        Blueprint b = blueprints.findById(blueprintId).orElseThrow(() -> ApiException.notFound("Blueprint"));
        if (!b.isTemplate()) ctx.requireExamBody(me, exams.require(b.getExamCode()).getExamBodyCode());
        int no = b.getLatestVersionNo() + 1;
        b.setLatestVersionNo(no);
        blueprints.save(b);
        BlueprintVersion v = store(b, no, spec, me);
        audit.record("BLUEPRINT_VERSION_CREATED", "BLUEPRINT", b.getId(), "as=" + me.roleList() + " version=" + no + " valid=" + v.isValid());
        return view(b);
    }

    /** Instantiates a reusable template for a concrete exam paper. */
    @Transactional
    public BlueprintView fromTemplate(Long templateId, String examCode, String paperCode, String name) {
        Blueprint t = blueprints.findById(templateId).orElseThrow(() -> ApiException.notFound("Blueprint"));
        if (!t.isTemplate()) throw ApiException.badRequest("NOT_A_TEMPLATE", "This blueprint is not a template");
        BlueprintVersion latest = versions.findByBlueprintIdAndVersionNo(t.getId(), t.getLatestVersionNo()).orElseThrow();
        return create(new SaveRequest(name == null ? t.getName() + " – " + examCode : name, examCode, paperCode, false,
                VaultJson.read(latest.getSpecJson())));
    }

    @Transactional(readOnly = true)
    public List<BlueprintView> list() {
        StaffContext.Me me = ctx.current();
        boolean manage = me.has(Permissions.BLUEPRINT_MANAGE) || me.has(Permissions.PAPER_ASSEMBLE) || me.has(Permissions.PAPER_REVIEW);
        if (!manage) throw ApiException.forbidden("Your role does not include blueprints");
        return blueprints.findAllByOrderByIdDesc().stream()
                .filter(b -> b.isTemplate() || inScope(me, b.getExamCode()))
                .map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public BlueprintView get(Long id) {
        StaffContext.Me me = ctx.current();
        Blueprint b = blueprints.findById(id).orElseThrow(() -> ApiException.notFound("Blueprint"));
        if (!b.isTemplate() && !inScope(me, b.getExamCode())) throw ApiException.forbidden("This blueprint belongs to another exam body");
        return view(b);
    }

    /** How many eligible approved questions the bank holds for each section (before assembly). */
    @Transactional(readOnly = true)
    public List<Coverage> coverage(Long versionId) {
        ctx.require(Permissions.BLUEPRINT_MANAGE);
        BlueprintVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Blueprint version"));
        BlueprintSpec spec = parse(VaultJson.read(v.getSpecJson()));
        List<Coverage> out = new ArrayList<>();
        for (BlueprintSpec.Section s : spec.sections()) {
            int need = s.count() * (spec.allowRepeatAcrossSets() ? 1 : spec.sets());
            int available = (int) questions.findBySubjectCodeInOrderByIdDesc(List.of(s.subjectCode())).stream()
                    .filter(q -> q.getApprovedVersionNo() != null && !q.isArchived())
                    .map(q -> questionVersions.findByQuestionIdAndVersionNo(q.getId(), q.getApprovedVersionNo()).orElseThrow())
                    .filter(qv -> s.questionTypes().contains(qv.getQuestionType())).count();
            out.add(new Coverage(s.code(), s.subjectCode(), need, available, available >= need));
        }
        return out;
    }

    BlueprintSpec parse(JsonNode spec) {
        try {
            return VaultJson.CANONICAL.treeToValue(spec, BlueprintSpec.class);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "BLUEPRINT_INVALID", "The blueprint could not be read",
                    Map.of("errors", List.of(rootMessage(e))));
        }
    }

    private BlueprintVersion store(Blueprint b, int no, JsonNode specJson, StaffContext.Me me) {
        if (specJson == null || !specJson.isObject()) throw ApiException.badRequest("BLUEPRINT_INVALID", "Blueprint specification is required");
        BlueprintSpec spec = parse(specJson);
        Set<String> known = subjects.findAll().stream().map(Subject::getCode).collect(Collectors.toSet());
        List<String> problems = BlueprintValidator.validate(spec, types, known);
        BlueprintVersion v = new BlueprintVersion();
        v.setBlueprintId(b.getId());
        v.setVersionNo(no);
        v.setSpecJson(VaultJson.write(specJson));
        v.setTotalMarks(spec.totalMarks() == null ? java.math.BigDecimal.ZERO : spec.totalMarks());
        v.setDurationMinutes(spec.durationMinutes());
        v.setSetCount(Math.max(spec.sets(), 0));
        v.setValid(problems.isEmpty());
        v.setValidationJson(VaultJson.write(problems));
        v.setCreatedBy(me.id());
        v.setCreatedAt(Instant.now());
        return versions.save(v);
    }

    private void checkExamPaper(StaffContext.Me me, String examCode, String paperCode) {
        ExamReference ref = exams.require(examCode);
        ctx.requireExamBody(me, ref.getExamBodyCode());
        ExamConfigurationSource.ExamConfiguration c = exams.configuration(ref);
        if (paperCode == null || c.papers().stream().noneMatch(p -> p.code().equals(paperCode))) {
            throw ApiException.badRequest("UNKNOWN_PAPER", "Paper " + paperCode + " is not defined for " + examCode + " in SA1");
        }
    }

    private boolean inScope(StaffContext.Me me, String examCode) {
        return examCode != null && exams.list().stream().anyMatch(e -> e.examCode().equals(examCode) && me.examBodies().contains(e.examBodyCode()));
    }

    private BlueprintView view(Blueprint b) {
        return new BlueprintView(b.getId(), b.getName(), b.getExamCode(), b.getPaperCode(), b.isTemplate(), b.getLatestVersionNo(), b.getCreatedAt(),
                versions.findByBlueprintIdOrderByVersionNoAsc(b.getId()).stream().map(v -> new VersionView(v.getId(), v.getVersionNo(),
                        VaultJson.read(v.getSpecJson()), v.getTotalMarks(), v.getDurationMinutes(), v.getSetCount(), v.isValid(),
                        problems(v), v.getCreatedAt())).toList());
    }

    static List<String> problems(BlueprintVersion v) {
        List<String> out = new ArrayList<>();
        VaultJson.read(v.getValidationJson() == null ? "[]" : v.getValidationJson()).forEach(n -> out.add(n.asText()));
        return out;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) t = t.getCause();
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return m.length() > 200 ? m.substring(0, 200) : m;
    }
}
