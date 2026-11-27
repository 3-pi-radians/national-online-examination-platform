package org.noep.sa2.vault.web;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.workflow.*;
import org.noep.sa2.vault.workflow.PaperService.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** SA2 – exam configuration from SA1, blueprints, paper assembly and review. */
@Tag(name = "SA2 – exams, blueprints and papers")
@RestController
@RequestMapping("/api/vault")
@RequiredArgsConstructor
public class PaperController {

    private final ExamReferenceService exams;
    private final BlueprintService blueprints;
    private final PaperService papers;

    public record FromTemplateRequest(String examCode, String paperCode, String name) {}

    // ---------------- exam configuration (received from SA1)
    @GetMapping("/exams")
    public List<ExamReferenceService.ExamRefView> exams() {
        return exams.list();
    }

    @GetMapping("/exams/{code}")
    public ExamReferenceService.ExamRefView exam(@PathVariable String code) {
        return exams.get(code);
    }

    @Operation(summary = "Receive exam configuration from SA1 for all exams of my exam bodies")
    @PreAuthorize("hasAuthority('PERM_SA2_EXAM_CONFIG_SYNC')")
    @PostMapping("/exams/sync")
    public List<ExamReferenceService.SyncResult> syncAll() {
        return exams.syncMine();
    }

    @PreAuthorize("hasAuthority('PERM_SA2_EXAM_CONFIG_SYNC')")
    @PostMapping("/exams/{code}/sync")
    public ExamReferenceService.SyncResult sync(@PathVariable String code) {
        return exams.sync(code);
    }

    // ---------------- blueprints
    @GetMapping("/blueprints")
    public List<BlueprintService.BlueprintView> blueprints() {
        return blueprints.list();
    }

    @GetMapping("/blueprints/{id}")
    public BlueprintService.BlueprintView blueprint(@PathVariable Long id) {
        return blueprints.get(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_BLUEPRINT_MANAGE')")
    @PostMapping("/blueprints")
    @ResponseStatus(HttpStatus.CREATED)
    public BlueprintService.BlueprintView createBlueprint(@RequestBody BlueprintService.SaveRequest r) {
        return blueprints.create(r);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_BLUEPRINT_MANAGE')")
    @PostMapping("/blueprints/{id}/versions")
    public BlueprintService.BlueprintView newBlueprintVersion(@PathVariable Long id, @RequestBody JsonNode spec) {
        return blueprints.newVersion(id, spec);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_BLUEPRINT_MANAGE')")
    @PostMapping("/blueprints/{id}/instantiate")
    public BlueprintService.BlueprintView instantiate(@PathVariable Long id, @RequestBody FromTemplateRequest r) {
        return blueprints.fromTemplate(id, r.examCode(), r.paperCode(), r.name());
    }

    @PreAuthorize("hasAuthority('PERM_SA2_BLUEPRINT_MANAGE')")
    @GetMapping("/blueprint-versions/{versionId}/coverage")
    public List<BlueprintService.Coverage> coverage(@PathVariable Long versionId) {
        return blueprints.coverage(versionId);
    }

    // ---------------- papers
    @GetMapping("/papers")
    public PageView<PaperSummary> papers(@RequestParam(required = false) String status, @RequestParam(required = false) String examCode,
                                         @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return papers.list(status, examCode, page, size);
    }

    @GetMapping("/papers/{id}")
    public PaperDetail paper(@PathVariable Long id) {
        return papers.get(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @PostMapping("/papers/manual")
    @ResponseStatus(HttpStatus.CREATED)
    public PaperDetail createManual(@RequestBody CreateManualRequest r) {
        return papers.createManual(r);
    }

    @Operation(summary = "Assemble paper sets automatically from a valid blueprint version")
    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @PostMapping("/papers/auto")
    @ResponseStatus(HttpStatus.CREATED)
    public PaperDetail auto(@RequestBody AutoRequest r) {
        return papers.autoAssemble(r);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @PostMapping("/papers/{paperId}/versions")
    public PaperDetail newVersion(@PathVariable Long paperId) {
        return papers.newVersion(paperId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @PostMapping("/paper-versions/{versionId}/items")
    public PaperDetail addItem(@PathVariable Long versionId, @RequestBody ItemRequest r) {
        return papers.addQuestion(versionId, r);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @DeleteMapping("/paper-versions/{versionId}/items/{itemId}")
    public PaperDetail removeItem(@PathVariable Long versionId, @PathVariable Long itemId) {
        return papers.removeQuestion(versionId, itemId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @PostMapping("/paper-versions/{versionId}/items/{itemId}/move")
    public PaperDetail moveItem(@PathVariable Long versionId, @PathVariable Long itemId, @RequestParam int direction) {
        return papers.moveQuestion(versionId, itemId, direction);
    }

    @GetMapping("/paper-versions/{versionId}/preview")
    public JsonNode preview(@PathVariable Long versionId, @RequestParam String set, @RequestParam(defaultValue = "false") boolean answers) {
        return papers.preview(versionId, set, answers);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @PostMapping("/paper-versions/{versionId}/submit")
    public PaperDetail submit(@PathVariable Long versionId) {
        return papers.submit(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_REVIEW')")
    @PostMapping("/paper-versions/{versionId}/review/claim")
    public PaperDetail claim(@PathVariable Long versionId) {
        return papers.claimReview(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_REVIEW')")
    @PostMapping("/paper-versions/{versionId}/review")
    public PaperDetail review(@PathVariable Long versionId, @RequestBody ReviewRequest r) {
        return papers.review(versionId, r);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_PAPER_ASSEMBLE')")
    @PostMapping("/paper-versions/{versionId}/reopen")
    public PaperDetail reopen(@PathVariable Long versionId) {
        return papers.reopen(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_VAULT_MANAGE')")
    @PostMapping("/paper-versions/{versionId}/freeze")
    public PaperDetail freeze(@PathVariable Long versionId) {
        return papers.freeze(versionId);
    }
}
