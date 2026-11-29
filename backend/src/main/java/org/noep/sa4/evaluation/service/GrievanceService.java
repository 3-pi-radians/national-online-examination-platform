package org.noep.sa4.evaluation.service;

import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.common.security.CurrentPrincipal;
import org.noep.common.util.Refs;
import org.noep.sa1.admin.api.AdminDirectoryApi;
import org.noep.sa4.evaluation.data.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Candidate grievances: SUBMITTED → UNDER_REVIEW ⇄ INFO_REQUIRED → RESOLVED / REJECTED. A grievance that changes
 * marks is resolved only after a moderator has revised the sheet (recorded against the grievance), which in turn
 * makes the published result stale so a revised result must be published.
 */
@Service
@RequiredArgsConstructor
public class GrievanceService {

    public static final List<String> CATEGORIES = List.of("INCORRECT_MARKS", "MISSING_ANSWERS", "INCORRECT_EVALUATION", "RESULT_DISCREPANCY",
            "INCORRECT_DETAILS", "OTHER");
    public static final List<String> OUTCOMES = List.of("NO_CHANGE", "MARKS_REVISED", "DETAILS_CORRECTED");

    private final GrievanceRepository grievances;
    private final AnswerSheetRepository sheets;
    private final MarkHistoryRepository history;
    private final EventRepository events;
    private final AdminDirectoryApi directory;
    private final EvalSupport support;

    public record GrievanceView(Long id, String grievanceRef, String examCode, String category, String description, String docName, String status,
                                String assignedTo, String resolution, String outcome, String neid, Instant createdAt, Instant updatedAt,
                                List<Map<String, Object>> history) {}

    public record SubmitRequest(String examCode, String category, String description, String docName, String docType, String docBase64) {}

    // ------------------------------------------------------------------ candidate

    @Transactional
    public GrievanceView submit(Long candidateId, String neid, SubmitRequest r) {
        if (!CATEGORIES.contains(r.category())) throw ApiException.badRequest("CATEGORY", "Choose a grievance category");
        if (r.description() == null || r.description().trim().length() < 20 || r.description().length() > 2000) {
            throw ApiException.badRequest("DESCRIPTION", "Describe the issue in 20–2000 characters");
        }
        boolean wrote = sheets.findByCandidateIdOrderByIdDesc(candidateId).stream().anyMatch(s -> s.getExamCode().equals(r.examCode()));
        if (!wrote) throw ApiException.forbidden("You can raise a grievance only for an examination you took");
        EvalSupport.Upload doc = support.upload(r.docName(), r.docType(), r.docBase64());
        Grievance g = new Grievance();
        g.setGrievanceRef(Refs.prefixed("GRV", 10));
        g.setCandidateId(candidateId);
        g.setNeid(neid);
        g.setExamCode(r.examCode());
        g.setCategory(r.category());
        g.setDescription(r.description().trim());
        if (doc != null) {
            g.setDocName(doc.name());
            g.setDocType(doc.type());
            g.setDocContent(doc.content());
            g.setDocSha256(doc.sha256());
        }
        g.setStatus("SUBMITTED");
        g.setCreatedAt(Instant.now());
        g.setUpdatedAt(g.getCreatedAt());
        grievances.save(g);
        support.event("GRIEVANCE", g.getId(), "SUBMITTED", "Grievance submitted", true);
        support.audit("EV_GRIEVANCE_SUBMITTED", "GRIEVANCE", g.getGrievanceRef(), r.examCode() + " " + r.category());
        support.notifyCandidate(candidateId, "Grievance " + g.getGrievanceRef() + " received", "we have received your grievance about "
                + r.examCode() + ". Track it on the Grievances page.");
        return view(g, false);
    }

    @Transactional(readOnly = true)
    public List<GrievanceView> mine(Long candidateId) {
        return grievances.findByCandidateIdOrderByCreatedAtDesc(candidateId).stream().map(g -> view(g, false)).toList();
    }

    @Transactional
    public GrievanceView reply(Long candidateId, String ref, String message, String docName, String docType, String docBase64) {
        Grievance g = owned(ref, candidateId);
        if (!"INFO_REQUIRED".equals(g.getStatus())) throw ApiException.conflict("INVALID_STATE", "No information has been requested");
        if (message == null || message.isBlank()) throw ApiException.badRequest("MESSAGE_REQUIRED", "Enter your reply");
        EvalSupport.Upload doc = support.upload(docName, docType, docBase64);
        if (doc != null) {
            g.setDocName(doc.name());
            g.setDocType(doc.type());
            g.setDocContent(doc.content());
            g.setDocSha256(doc.sha256());
        }
        g.setStatus("UNDER_REVIEW");
        g.setUpdatedAt(Instant.now());
        support.event("GRIEVANCE", g.getId(), "CANDIDATE_REPLY", message.trim() + (doc != null ? " (attached " + doc.name() + ")" : ""), true);
        return view(g, false);
    }

    // ------------------------------------------------------------------ officials

    @Transactional(readOnly = true)
    public List<GrievanceView> list(String status) {
        boolean admin = support.has("EVAL_MANAGE");
        String me = support.actor();
        return grievances.findAllByOrderByUpdatedAtDesc().stream().filter(g -> admin || me.equals(g.getAssignedTo()))
                .filter(g -> status == null || status.equals(g.getStatus())).map(g -> view(g, true)).toList();
    }

    @Transactional(readOnly = true)
    public GrievanceView get(String ref) {
        Grievance g = visible(ref);
        return view(g, true);
    }

    @Transactional
    public GrievanceView assign(String ref, String officer) {
        Grievance g = find(ref);
        if (!support.has("EVAL_MANAGE")) throw ApiException.forbidden("Only an evaluation administrator assigns grievances");
        if (Set.of("RESOLVED", "REJECTED").contains(g.getStatus())) throw ApiException.conflict("CLOSED", "This grievance is closed");
        boolean ok = directory.withAnyRole(List.of("GRIEVANCE_OFFICER", "EVALUATION_ADMIN", "SUPER_ADMIN")).stream().anyMatch(a -> a.active() && a.username().equals(officer));
        if (!ok) throw ApiException.unprocessable("OFFICER_NOT_ELIGIBLE", officer + " cannot handle grievances");
        g.setAssignedTo(officer);
        if ("SUBMITTED".equals(g.getStatus())) {
            g.setStatus("UNDER_REVIEW");
            support.event("GRIEVANCE", g.getId(), "UNDER_REVIEW", "Your grievance is under review", true);
        }
        g.setUpdatedAt(Instant.now());
        support.event("GRIEVANCE", g.getId(), "ASSIGNED", "Assigned to " + officer, false);
        support.audit("EV_GRIEVANCE_ASSIGNED", "GRIEVANCE", ref, "officer=" + officer);
        return view(g, true);
    }

    @Transactional
    public GrievanceView act(String ref, String action, String text, String outcome) {
        Grievance g = visible(ref);
        if (!support.has("EVAL_MANAGE") && !support.actor().equals(g.getAssignedTo())) throw ApiException.forbidden("This grievance is not assigned to you");
        if (Set.of("RESOLVED", "REJECTED").contains(g.getStatus())) throw ApiException.conflict("CLOSED", "This grievance is closed");
        if (text == null || text.isBlank()) throw ApiException.badRequest("TEXT_REQUIRED", "Enter the text");
        if (!"REMARK".equals(action) && "SUBMITTED".equals(g.getStatus())) throw ApiException.conflict("NOT_ASSIGNED", "Assign the grievance first");
        String t = text.trim();
        switch (action) {
            case "REMARK" -> support.event("GRIEVANCE", g.getId(), "INTERNAL_REMARK", t, false);
            case "REQUEST_INFO" -> {
                g.setStatus("INFO_REQUIRED");
                support.event("GRIEVANCE", g.getId(), "INFO_REQUIRED", t, true);
                support.notifyCandidate(g.getCandidateId(), "More information needed – " + g.getGrievanceRef(), t);
            }
            case "RESOLVE" -> {
                if (!OUTCOMES.contains(outcome)) throw ApiException.badRequest("OUTCOME", "Choose the outcome");
                if ("MARKS_REVISED".equals(outcome)) {
                    AnswerSheet sh = sheets.findByCandidateIdOrderByIdDesc(g.getCandidateId()).stream().filter(s -> s.getExamCode().equals(g.getExamCode()))
                            .findFirst().orElseThrow(() -> ApiException.notFound("Answer sheet"));
                    boolean revised = history.findBySheetIdOrderByAtAsc(sh.getId()).stream().anyMatch(h -> "GRIEVANCE".equals(h.getKind())
                            && h.getReason() != null && h.getReason().contains(g.getGrievanceRef()) && h.getAt().isAfter(g.getCreatedAt()));
                    if (!revised) throw ApiException.conflict("NO_REVISION", "Revise the marks for " + g.getGrievanceRef()
                            + " (moderator, with the grievance reference in the reason) before resolving with revised marks");
                }
                g.setStatus("RESOLVED");
                g.setOutcome(outcome);
                g.setResolution(t);
                support.event("GRIEVANCE", g.getId(), "RESOLVED", t, true);
                support.notifyCandidate(g.getCandidateId(), "Grievance " + g.getGrievanceRef() + " resolved", t
                        + ("MARKS_REVISED".equals(outcome) ? " A revised result will be published." : ""));
            }
            case "REJECT" -> {
                g.setStatus("REJECTED");
                g.setResolution(t);
                g.setOutcome("NO_CHANGE");
                support.event("GRIEVANCE", g.getId(), "REJECTED", t, true);
                support.notifyCandidate(g.getCandidateId(), "Grievance " + g.getGrievanceRef() + " closed", t);
            }
            default -> throw ApiException.badRequest("UNKNOWN_ACTION", "Unknown action");
        }
        g.setUpdatedAt(Instant.now());
        support.audit("EV_GRIEVANCE_" + action, "GRIEVANCE", ref, outcome == null ? "" : "outcome=" + outcome);
        return view(g, true);
    }

    @Transactional(readOnly = true)
    public EvalSupport.Upload document(String ref, Long candidateId) {
        Grievance g = candidateId != null ? owned(ref, candidateId) : visible(ref);
        if (g.getDocContent() == null) throw ApiException.notFound("Document");
        return new EvalSupport.Upload(g.getDocName(), g.getDocType(), g.getDocContent(), g.getDocSha256());
    }

    private Grievance find(String ref) {
        return grievances.findByGrievanceRef(ref).orElseThrow(() -> ApiException.notFound("Grievance"));
    }

    private Grievance owned(String ref, Long candidateId) {
        Grievance g = find(ref);
        if (!g.getCandidateId().equals(candidateId)) throw ApiException.notFound("Grievance");
        return g;
    }

    private Grievance visible(String ref) {
        Grievance g = find(ref);
        if (!support.has("EVAL_MANAGE") && !support.actor().equals(g.getAssignedTo())) throw ApiException.notFound("Grievance");
        return g;
    }

    private GrievanceView view(Grievance g, boolean staff) {
        List<Map<String, Object>> hist = events.findByEntityTypeAndEntityIdOrderByAtAsc("GRIEVANCE", g.getId()).stream()
                .filter(e -> staff || e.isPublicNote())
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("at", e.getAt());
                    m.put("action", e.getAction());
                    m.put("note", e.getNote());
                    m.put("actor", staff ? e.getActor() : ("CANDIDATE_REPLY".equals(e.getAction()) || "SUBMITTED".equals(e.getAction()) ? "You" : "NOEP"));
                    m.put("internal", !e.isPublicNote());
                    return m;
                }).toList();
        return new GrievanceView(g.getId(), g.getGrievanceRef(), g.getExamCode(), g.getCategory(), g.getDescription(), g.getDocName(), g.getStatus(),
                staff ? g.getAssignedTo() : null, g.getResolution(), g.getOutcome(), staff ? g.getNeid() : null, g.getCreatedAt(), g.getUpdatedAt(), hist);
    }

    public boolean isCandidate() {
        return CurrentPrincipal.optional().map(p -> p.isCandidate()).orElse(false);
    }
}
