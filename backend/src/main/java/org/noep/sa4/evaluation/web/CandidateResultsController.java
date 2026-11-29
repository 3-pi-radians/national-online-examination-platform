package org.noep.sa4.evaluation.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa4.evaluation.data.AnswerSheetRepository;
import org.noep.sa4.evaluation.service.AnswerKeyService;
import org.noep.sa4.evaluation.service.GrievanceService;
import org.noep.sa4.evaluation.service.ResultService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Candidate portal API for answer keys, challenges, results, scorecards and grievances. */
@Tag(name = "SA4 – results and grievances (candidate)")
@RestController
@RequestMapping("/api/candidates/me/eval")
@RequiredArgsConstructor
public class CandidateResultsController {

    private final AnswerKeyService keys;
    private final ResultService results;
    private final GrievanceService grievances;
    private final AnswerSheetRepository sheets;

    public record ReplyRequest(String message, String docName, String docType, String docBase64) {}

    private static Long me() {
        return CurrentPrincipal.candidateId();
    }

    private static String neid() {
        return CurrentPrincipal.optional().map(AuthPrincipal::displayName).orElseThrow();
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return Map.of("exams", sheets.findByCandidateIdOrderByIdDesc(me()).stream().map(s -> s.getExamCode()).distinct().toList(),
                "grievanceCategories", GrievanceService.CATEGORIES);
    }

    @GetMapping("/keys")
    public List<Map<String, Object>> answerKeys() {
        return keys.candidateKeys(me());
    }

    @GetMapping("/challenges")
    public List<AnswerKeyService.ChallengeView> challenges() {
        return keys.mine(me());
    }

    @PostMapping("/challenges")
    public AnswerKeyService.ChallengeView challenge(@RequestBody AnswerKeyService.ChallengeRequest r) {
        return keys.submit(me(), neid(), r);
    }

    @GetMapping("/challenges/{ref}/document")
    public ResponseEntity<byte[]> challengeDoc(@PathVariable String ref) {
        return EvaluationAdminController.file(keys.document(ref, me()));
    }

    @GetMapping("/results")
    public List<Map<String, Object>> results() {
        return results.candidateResults(me());
    }

    @GetMapping("/results/{exam}/scorecard.pdf")
    public ResponseEntity<byte[]> scorecard(@PathVariable String exam) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=scorecard-" + exam + ".pdf").body(results.scorecard(me(), exam));
    }

    @GetMapping("/grievances")
    public List<GrievanceService.GrievanceView> grievances() {
        return grievances.mine(me());
    }

    @PostMapping("/grievances")
    public GrievanceService.GrievanceView submitGrievance(@RequestBody GrievanceService.SubmitRequest r) {
        return grievances.submit(me(), neid(), r);
    }

    @PostMapping("/grievances/{ref}/reply")
    public GrievanceService.GrievanceView reply(@PathVariable String ref, @RequestBody ReplyRequest r) {
        return grievances.reply(me(), ref, r.message(), r.docName(), r.docType(), r.docBase64());
    }

    @GetMapping("/grievances/{ref}/document")
    public ResponseEntity<byte[]> grievanceDoc(@PathVariable String ref) {
        return EvaluationAdminController.file(grievances.document(ref, me()));
    }
}
