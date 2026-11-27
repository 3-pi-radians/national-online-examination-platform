package org.noep.sa2.vault.workflow;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Hashing;
import org.noep.sa2.vault.data.ExamReference;
import org.noep.sa2.vault.data.ExamReferenceRepository;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.security.ExamConfigurationSource;
import org.noep.sa2.vault.security.ExamConfigurationSource.ExamConfiguration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Receives exam configuration from SA1 (contract sa1.exam-configuration.v1), validates it and keeps an SA2-owned
 * snapshot. Papers, blueprints and distribution refer to these snapshots, never to SA1 data directly.
 */
@Service
@RequiredArgsConstructor
public class ExamReferenceService {

    public static final String EXPECTED_CONTRACT = "sa1.exam-configuration.v1";

    private final ExamConfigurationSource source;
    private final ExamReferenceRepository references;
    private final StaffContext ctx;
    private final AuditService audit;

    public record SyncResult(String examCode, String outcome, List<String> problems) {}

    public record ExamRefView(String examCode, String examName, String examBodyCode, String examBodyName,
                              String contractVersion, String configHash, Instant syncedAt, String syncedBy,
                              ExamConfiguration configuration) {}

    /** Pull every exam of the caller's exam bodies from SA1. */
    @Transactional
    public List<SyncResult> syncMine() {
        StaffContext.Me me = ctx.require(Permissions.EXAM_CONFIG_SYNC);
        List<SyncResult> out = new ArrayList<>();
        for (ExamConfiguration c : source.fetchAll()) {
            if (me.examBodies().contains(c.examBodyCode())) out.add(store(c, me.code()));
        }
        audit.record("EXAM_CONFIG_SYNCED", "EXAM_REFERENCE", null, "as=" + me.roleList() + " exams=" + out.size());
        return out;
    }

    @Transactional
    public SyncResult sync(String examCode) {
        StaffContext.Me me = ctx.require(Permissions.EXAM_CONFIG_SYNC);
        ExamConfiguration c = source.fetch(examCode).orElseThrow(() -> ApiException.notFound("Examination in SA1"));
        ctx.requireExamBody(me, c.examBodyCode());
        SyncResult r = store(c, me.code());
        audit.record("EXAM_CONFIG_SYNCED", "EXAM_REFERENCE", examCode, "as=" + me.roleList() + " outcome=" + r.outcome());
        return r;
    }

    /** Used by the seeder and by tests (no caller context). */
    @Transactional
    public SyncResult syncAsSystem(String examCode) {
        return source.fetch(examCode).map(c -> store(c, "SYSTEM")).orElseThrow(() -> ApiException.notFound("Examination in SA1"));
    }

    @Transactional(readOnly = true)
    public List<ExamRefView> list() {
        ctx.current();
        return references.findAllByOrderByExamCodeAsc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public ExamRefView get(String examCode) {
        ctx.current();
        return view(require(examCode));
    }

    public ExamReference require(String examCode) {
        return references.findByExamCode(examCode).orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                "EXAM_NOT_SYNCED", "Exam " + examCode + " has not been received from SA1 yet; synchronise it first"));
    }

    public ExamConfiguration configuration(ExamReference r) {
        try {
            return VaultJson.CANONICAL.readValue(r.getConfigJson(), ExamConfiguration.class);
        } catch (Exception e) {
            throw new IllegalStateException("Stored exam configuration is unreadable", e);
        }
    }

    static List<String> validate(ExamConfiguration c) {
        List<String> p = new ArrayList<>();
        if (!EXPECTED_CONTRACT.equals(c.contractVersion())) p.add("unsupported contract version " + c.contractVersion());
        if (c.examCode() == null || c.examCode().isBlank()) p.add("exam code missing");
        if (c.examBodyCode() == null || c.examBodyCode().isBlank()) p.add("exam body missing");
        if (c.papers() == null || c.papers().isEmpty()) p.add("no papers / subjects defined");
        Set<String> codes = new HashSet<>();
        if (c.papers() != null) c.papers().forEach(x -> { if (!codes.add(x.code())) p.add("paper code " + x.code() + " repeated"); });
        Set<String> shiftCodes = new HashSet<>();
        if (c.shifts() != null) c.shifts().forEach(s -> {
            if (!shiftCodes.add(s.code())) p.add("shift code " + s.code() + " repeated");
            if (s.durationMinutes() <= 0) p.add("shift " + s.code() + " has no duration");
            if (s.startsAt() == null) p.add("shift " + s.code() + " has no start time");
        });
        return p;
    }

    private SyncResult store(ExamConfiguration c, String actor) {
        List<String> problems = validate(c);
        if (!problems.isEmpty()) return new SyncResult(c.examCode(), "REJECTED", problems);
        String json = VaultJson.write(c);
        String hash = Hashing.sha256Hex(json);
        ExamReference r = references.findByExamCode(c.examCode()).orElseGet(ExamReference::new);
        String outcome = r.getId() == null ? "CREATED" : hash.equals(r.getConfigHash()) ? "UNCHANGED" : "UPDATED";
        r.setExamCode(c.examCode());
        r.setExamName(c.examName());
        r.setExamBodyCode(c.examBodyCode());
        r.setExamBodyName(c.examBodyName());
        r.setContractVersion(c.contractVersion());
        r.setConfigJson(json);
        r.setConfigHash(hash);
        r.setSyncedAt(Instant.now());
        r.setSyncedBy(actor);
        references.save(r);
        return new SyncResult(c.examCode(), outcome, List.of());
    }

    private ExamRefView view(ExamReference r) {
        return new ExamRefView(r.getExamCode(), r.getExamName(), r.getExamBodyCode(), r.getExamBodyName(), r.getContractVersion(),
                r.getConfigHash(), r.getSyncedAt(), r.getSyncedBy(), configuration(r));
    }
}
