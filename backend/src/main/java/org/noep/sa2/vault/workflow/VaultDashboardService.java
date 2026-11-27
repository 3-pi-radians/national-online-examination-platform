package org.noep.sa2.vault.workflow;

import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** Role-specific counters for the staff dashboard and an oversight summary for the system administrator. */
@Service
@RequiredArgsConstructor
public class VaultDashboardService {

    private final StaffContext ctx;
    private final QuestionRepository questions;
    private final QuestionVersionRepository versions;
    private final ModerationService moderation;
    private final PaperRepository papers;
    private final PaperVersionRepository paperVersions;
    private final KeyCeremonyRepository ceremonies;
    private final KeyShareRepository shares;
    private final CustodianApprovalRepository approvals;
    private final StaffRepository staff;
    private final VaultObjectRepository vaultObjects;
    private final ExamReferenceRepository exams;

    @Transactional(readOnly = true)
    public Map<String, Object> mine() {
        StaffContext.Me me = ctx.current();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("status", me.staff().getStatus().name());
        d.put("roles", me.roles().stream().map(Enum::name).sorted().toList());
        d.put("permissions", me.permissions().stream().sorted().toList());
        d.put("subjects", me.subjects());
        d.put("examBodies", me.examBodies());
        d.put("languages", me.staff().getLanguages());
        if (me.staff().getStatus() != StaffStatus.APPROVED) return d;
        if (me.has(Permissions.QUESTION_AUTHOR)) {
            Map<String, Long> byStatus = new TreeMap<>();
            for (Question q : questions.findByCreatedByOrderByIdDesc(me.id())) {
                versions.findByQuestionIdAndVersionNo(q.getId(), q.getLatestVersionNo()).ifPresent(v -> byStatus.merge(v.getStatus().name(), 1L, Long::sum));
            }
            d.put("myQuestions", byStatus);
        }
        if (me.has(Permissions.QUESTION_MODERATE) || me.has(Permissions.TRANSLATION_REVIEW)) {
            List<ModerationService.QueueItem> q = moderation.queue();
            d.put("moderationQueue", Map.of("questions", q.stream().filter(i -> i.kind().equals("QUESTION")).count(),
                    "translations", q.stream().filter(i -> i.kind().equals("TRANSLATION")).count()));
        }
        if (me.has(Permissions.PAPER_ASSEMBLE) || me.has(Permissions.PAPER_REVIEW) || me.has(Permissions.VAULT_MANAGE)) {
            Map<String, Long> byStatus = new TreeMap<>();
            for (Paper p : papers.findAllByOrderByIdDesc()) {
                if (!me.examBodies().contains(p.getExamBodyCode())) continue;
                paperVersions.findByPaperIdOrderByVersionNoAsc(p.getId()).stream().reduce((a, b) -> b)
                        .ifPresent(v -> byStatus.merge(v.getStatus().name(), 1L, Long::sum));
            }
            d.put("papers", byStatus);
            d.put("examsReceived", exams.findAllByOrderByExamCodeAsc().stream().filter(e -> me.examBodies().contains(e.getExamBodyCode())).count());
        }
        if (me.has(Permissions.CUSTODIAN_APPROVE)) {
            long pending = shares.findByCustodianId(me.id()).stream().filter(s -> {
                KeyCeremony c = ceremonies.findById(s.getCeremonyId()).orElseThrow();
                return (c.getStatus() == CeremonyStatus.AWAITING_APPROVALS || c.getStatus() == CeremonyStatus.THRESHOLD_MET)
                        && approvals.findByCeremonyIdAndCustodianId(c.getId(), me.id()).isEmpty();
            }).count();
            d.put("pendingCeremonies", pending);
        }
        return d;
    }

    /** System administrator oversight (no paper content). */
    @Transactional(readOnly = true)
    public Map<String, Object> oversight() {
        Map<String, Object> d = new LinkedHashMap<>();
        Map<String, Long> staffByStatus = new TreeMap<>();
        staff.findAll().forEach(s -> staffByStatus.merge(s.getStatus().name(), 1L, Long::sum));
        d.put("staff", staffByStatus);
        Map<String, Long> qByStatus = new TreeMap<>();
        for (Question q : questions.findAll()) {
            versions.findByQuestionIdAndVersionNo(q.getId(), q.getLatestVersionNo()).ifPresent(v -> qByStatus.merge(v.getStatus().name(), 1L, Long::sum));
        }
        d.put("questions", qByStatus);
        List<Map<String, Object>> paperRows = new ArrayList<>();
        for (Paper p : papers.findAllByOrderByIdDesc()) {
            PaperVersion v = paperVersions.findByPaperIdOrderByVersionNoAsc(p.getId()).stream().reduce((a, b) -> b).orElseThrow();
            paperRows.add(Map.of("paperRef", p.getPaperRef(), "title", p.getTitle(), "examCode", p.getExamCode(), "version", v.getVersionNo(),
                    "status", v.getStatus().name(), "vaultObjects", vaultObjects.findByPaperVersionIdOrderByObjectTypeAscSetLabelAscRevisionNoAsc(v.getId()).size()));
        }
        d.put("papers", paperRows);
        Map<String, Long> cByStatus = new TreeMap<>();
        ceremonies.findAll().forEach(c -> cByStatus.merge(c.getStatus().name(), 1L, Long::sum));
        d.put("ceremonies", cByStatus);
        return d;
    }
}
