package org.noep.sa4.evaluation.web;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.sa1.admin.api.AdminDirectoryApi;
import org.noep.sa4.evaluation.service.*;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Staff API for SA4: evaluation, moderation, answer keys and challenges, results, grievances, team and reports. */
@Tag(name = "SA4 – evaluation, results and grievances (staff)")
@RestController
@RequestMapping("/api/admin/eval")
@RequiredArgsConstructor
public class EvaluationAdminController {

    private final ManualEvaluationService manual;
    private final AnswerKeyService keys;
    private final ResultService results;
    private final GrievanceService grievances;
    private final TeamService team;
    private final ReportService reports;
    private final AdminDirectoryApi directory;

    public record AssignRequest(String evaluator) {}

    public record MarksRequest(List<ManualEvaluationService.MarkInput> marks, boolean submit) {}

    public record ModerateRequest(List<ManualEvaluationService.Revision> revisions) {}

    public record ReviseRequest(String questionKey, BigDecimal marks, String reason, String grievanceRef) {}

    public record DeadlineRequest(Instant deadline) {}

    public record NoteRequest(String note) {}

    public record ExpertRequest(String expert) {}

    public record DecisionRequest(boolean accept, String reason, JsonNode correctedKey) {}

    public record OfficerRequest(String officer) {}

    public record ActRequest(String action, String text, String outcome) {}

    public record TeamUpdate(List<String> roles, List<String> scopes, Boolean active) {}

    // ------------------------------------------------------------ overview
    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_VIEW','PERM_EVAL_MODERATE','PERM_CHALLENGE_REVIEW','PERM_GRIEVANCE_HANDLE','PERM_EVAL_MARK','PERM_RESULT_PUBLISH')")
    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() {
        Map<String, Object> d = new java.util.LinkedHashMap<>(reports.dashboard());
        d.put("evaluator", reports.evaluatorDashboard());
        return d;
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_VIEW','PERM_EVAL_MODERATE','PERM_RESULT_PUBLISH')")
    @GetMapping("/exams")
    public List<String> exams() {
        return reports.exams();
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_VIEW','PERM_EVAL_MODERATE')")
    @GetMapping("/exams/{exam}/sheets")
    public List<Map<String, Object>> sheets(@PathVariable String exam) {
        return reports.sheets(exam);
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_EVAL_MODERATE')")
    @GetMapping("/sheets/{ref}")
    public Map<String, Object> sheet(@PathVariable String ref) {
        return reports.sheetDetail(ref);
    }

    // ------------------------------------------------------------ assignment and marking
    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @GetMapping("/exams/{exam}/evaluators")
    public List<AdminDirectoryApi.StaffAccount> evaluators(@PathVariable String exam) {
        return manual.evaluatorsFor(exam);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/sheets/{ref}/assign")
    public ManualEvaluationService.AssignmentView assign(@PathVariable String ref, @RequestBody AssignRequest r) {
        return manual.assign(ref, r.evaluator());
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/exams/{exam}/auto-assign")
    public Map<String, Integer> autoAssign(@PathVariable String exam) {
        return manual.autoAssign(exam);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MARK')")
    @GetMapping("/my/assignments")
    public List<ManualEvaluationService.AssignmentView> mine() {
        return manual.mine();
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MARK','PERM_EVAL_MODERATE','PERM_EVAL_MANAGE')")
    @GetMapping("/assignments/{id}")
    public ManualEvaluationService.AssignmentView assignment(@PathVariable Long id) {
        return manual.open(id);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MARK')")
    @PutMapping("/assignments/{id}")
    public ManualEvaluationService.AssignmentView saveMarks(@PathVariable Long id, @RequestBody MarksRequest r) {
        return manual.save(id, r.marks(), r.submit());
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MODERATE')")
    @GetMapping("/moderation")
    public List<ManualEvaluationService.AssignmentView> moderation() {
        return manual.moderationQueue();
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MODERATE')")
    @PostMapping("/assignments/{id}/moderate")
    public ManualEvaluationService.AssignmentView moderate(@PathVariable Long id, @RequestBody ModerateRequest r) {
        return manual.moderate(id, r.revisions());
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MODERATE')")
    @PostMapping("/sheets/{ref}/revise")
    public Map<String, Object> revise(@PathVariable String ref, @RequestBody ReviseRequest r) {
        boolean grievance = r.grievanceRef() != null && !r.grievanceRef().isBlank();
        manual.revise(ref, r.questionKey(), r.marks(), (grievance ? "[" + r.grievanceRef().trim() + "] " : "") + (r.reason() == null ? "" : r.reason()),
                grievance ? "GRIEVANCE" : "MODERATION");
        return reports.sheetDetail(ref);
    }

    // ------------------------------------------------------------ answer keys and challenges
    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_CHALLENGE_REVIEW','PERM_RESULT_VIEW')")
    @GetMapping("/keys")
    public List<AnswerKeyService.KeyRow> keys(@RequestParam(required = false) String exam) {
        return keys.list(exam);
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_CHALLENGE_REVIEW')")
    @GetMapping("/keys/{ref}")
    public AnswerKeyService.KeyDetail key(@PathVariable String ref) {
        return keys.detail(ref);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/keys/{ref}/provisional")
    public AnswerKeyService.KeyRow provisional(@PathVariable String ref, @RequestBody DeadlineRequest r) {
        return keys.publishProvisional(ref, r.deadline());
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/keys/{ref}/final")
    public AnswerKeyService.KeyRow publishFinal(@PathVariable String ref, @RequestBody(required = false) NoteRequest r) {
        return keys.publishFinal(ref, r == null ? null : r.note());
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_CHALLENGE_REVIEW')")
    @GetMapping("/challenges")
    public List<AnswerKeyService.ChallengeView> challenges(@RequestParam(required = false) String exam) {
        return keys.listChallenges(exam);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @GetMapping("/experts")
    public List<AdminDirectoryApi.StaffAccount> experts() {
        return directory.withAnyRole(List.of("SUBJECT_EXPERT"));
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/challenges/{ref}/assign")
    public AnswerKeyService.ChallengeView assignExpert(@PathVariable String ref, @RequestBody ExpertRequest r) {
        return keys.assignExpert(ref, r.expert());
    }

    @PreAuthorize("hasAuthority('PERM_CHALLENGE_REVIEW')")
    @PostMapping("/challenges/{ref}/recommend")
    public AnswerKeyService.ChallengeView recommend(@PathVariable String ref, @RequestBody DecisionRequest r) {
        return keys.recommend(ref, r.accept(), r.reason(), r.correctedKey());
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/challenges/{ref}/decide")
    public AnswerKeyService.ChallengeView decide(@PathVariable String ref, @RequestBody DecisionRequest r) {
        return keys.decide(ref, r.accept(), r.reason(), r.correctedKey());
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_CHALLENGE_REVIEW')")
    @GetMapping("/challenges/{ref}/document")
    public ResponseEntity<byte[]> challengeDoc(@PathVariable String ref) {
        return file(keys.document(ref, null));
    }

    // ------------------------------------------------------------ results
    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_PUBLISH','PERM_RESULT_VIEW')")
    @GetMapping("/exams/{exam}/config")
    public ResultService.Config config(@PathVariable String exam) {
        return results.config(exam);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PutMapping("/exams/{exam}/config")
    public ResultService.Config updateConfig(@PathVariable String exam, @RequestBody ResultService.ConfigInput in) {
        return results.updateConfig(exam, in);
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_PUBLISH','PERM_RESULT_VIEW')")
    @GetMapping("/exams/{exam}/readiness")
    public ResultService.Readiness readiness(@PathVariable String exam) {
        return results.readiness(exam);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/exams/{exam}/results")
    public ResultService.VersionView generate(@PathVariable String exam, @RequestBody(required = false) NoteRequest r) {
        return results.generate(exam, r == null ? null : r.note());
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_PUBLISH','PERM_RESULT_VIEW')")
    @GetMapping("/exams/{exam}/results")
    public List<ResultService.VersionView> versions(@PathVariable String exam) {
        return results.versions(exam);
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_PUBLISH','PERM_RESULT_VIEW')")
    @GetMapping("/results/{id}/entries")
    public List<ResultService.EntryView> entries(@PathVariable Long id, @RequestParam(required = false) String category) {
        return results.entries(id, category);
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_PUBLISH','PERM_RESULT_VIEW')")
    @GetMapping("/results/{id}/merit.csv")
    public ResponseEntity<byte[]> meritCsv(@PathVariable Long id, @RequestParam(required = false) String category) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=merit-list-" + id + (category == null ? "" : "-" + category) + ".csv")
                .body(reports.meritCsv(results.entries(id, category)).getBytes(StandardCharsets.UTF_8));
    }

    @PreAuthorize("hasAuthority('PERM_RESULT_PUBLISH')")
    @PostMapping("/results/{id}/approve")
    public ResultService.VersionView approve(@PathVariable Long id) {
        return results.approve(id);
    }

    @PreAuthorize("hasAuthority('PERM_RESULT_PUBLISH')")
    @PostMapping("/results/{id}/publish")
    public ResultService.VersionView publish(@PathVariable Long id, @RequestBody(required = false) NoteRequest r) {
        return results.publish(id, r == null ? null : r.note());
    }

    // ------------------------------------------------------------ grievances
    @PreAuthorize("hasAuthority('PERM_GRIEVANCE_HANDLE')")
    @GetMapping("/grievances")
    public List<GrievanceService.GrievanceView> grievances(@RequestParam(required = false) String status) {
        return grievances.list(status);
    }

    @PreAuthorize("hasAuthority('PERM_GRIEVANCE_HANDLE')")
    @GetMapping("/grievances/{ref}")
    public GrievanceService.GrievanceView grievance(@PathVariable String ref) {
        return grievances.get(ref);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @GetMapping("/grievance-officers")
    public List<AdminDirectoryApi.StaffAccount> officers() {
        return directory.withAnyRole(List.of("GRIEVANCE_OFFICER", "EVALUATION_ADMIN"));
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/grievances/{ref}/assign")
    public GrievanceService.GrievanceView assignGrievance(@PathVariable String ref, @RequestBody OfficerRequest r) {
        return grievances.assign(ref, r.officer());
    }

    @PreAuthorize("hasAuthority('PERM_GRIEVANCE_HANDLE')")
    @PostMapping("/grievances/{ref}/act")
    public GrievanceService.GrievanceView act(@PathVariable String ref, @RequestBody ActRequest r) {
        return grievances.act(ref, r.action(), r.text(), r.outcome());
    }

    @PreAuthorize("hasAuthority('PERM_GRIEVANCE_HANDLE')")
    @GetMapping("/grievances/{ref}/document")
    public ResponseEntity<byte[]> grievanceDoc(@PathVariable String ref) {
        return file(grievances.document(ref, null));
    }

    // ------------------------------------------------------------ reports and team
    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_VIEW')")
    @GetMapping("/reports/workload")
    public List<Map<String, Object>> workload() {
        return reports.evaluatorWorkload();
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_VIEW')")
    @GetMapping("/reports/cutoffs")
    public List<Map<String, Object>> cutoffReport(@RequestParam String exam) {
        return reports.cutoffReport(exam);
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_VIEW')")
    @GetMapping("/reports/challenges")
    public Map<String, Object> challengeReport() {
        return reports.challengeReport();
    }

    @PreAuthorize("hasAnyAuthority('PERM_EVAL_MANAGE','PERM_RESULT_VIEW')")
    @GetMapping("/reports/grievances")
    public Map<String, Object> grievanceReport() {
        return reports.grievanceReport();
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @GetMapping("/team")
    public Map<String, Object> team() {
        return Map.of("members", team.list(), "roles", TeamService.ROLES);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/team")
    public TeamService.Member createMember(@RequestBody TeamService.CreateRequest r) {
        return team.create(r);
    }

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PutMapping("/team/{username}")
    public TeamService.Member updateMember(@PathVariable String username, @RequestBody TeamUpdate r) {
        return team.update(username, r.roles(), r.scopes(), r.active());
    }

    static ResponseEntity<byte[]> file(EvalSupport.Upload u) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(u.type()))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + u.name() + "\"").body(u.content());
    }
}
