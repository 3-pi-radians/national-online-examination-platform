package org.noep.sa2.vault.web;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.workflow.*;
import org.noep.sa2.vault.workflow.QuestionService.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** SA2 – question bank, moderation and translation. */
@Tag(name = "SA2 – question bank")
@RestController
@RequestMapping("/api/vault")
@RequiredArgsConstructor
public class QuestionBankController {

    private final QuestionService questions;
    private final ModerationService moderation;
    private final TranslationService translations;

    public record ArchiveRequest(String reason) {}

    public record AttachmentRequest(String fileName, String contentType, String base64) {}

    public record TranslationRequest(Long questionVersionId, String language, JsonNode body) {}

    @GetMapping("/questions")
    public PageView<QuestionSummary> list(@RequestParam(defaultValue = "subjects") String scope, @RequestParam(required = false) String subject,
                                          @RequestParam(required = false) String status, @RequestParam(required = false) String type,
                                          @RequestParam(required = false) String difficulty, @RequestParam(required = false) String q,
                                          @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return questions.list(scope, subject, status, type, difficulty, q, page, size);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_QUESTION_AUTHOR')")
    @PostMapping("/questions")
    @ResponseStatus(HttpStatus.CREATED)
    public QuestionDetail create(@RequestBody CreateRequest req) {
        return questions.create(req);
    }

    @GetMapping("/questions/{id}")
    public QuestionDetail get(@PathVariable Long id) {
        return questions.get(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_QUESTION_AUTHOR')")
    @PutMapping("/questions/{id}/draft")
    public QuestionDetail updateDraft(@PathVariable Long id, @RequestBody VersionInput in) {
        return questions.updateDraft(id, in);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_QUESTION_AUTHOR')")
    @PostMapping("/questions/{id}/submit")
    public QuestionDetail submit(@PathVariable Long id) {
        return questions.submit(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_QUESTION_AUTHOR')")
    @PostMapping("/questions/{id}/versions")
    public QuestionDetail revise(@PathVariable Long id, @RequestBody VersionInput in) {
        return questions.revise(id, in);
    }

    @PostMapping("/questions/{id}/archive")
    public QuestionDetail archive(@PathVariable Long id, @RequestBody ArchiveRequest r) {
        return questions.archive(id, r.reason());
    }

    @PreAuthorize("hasAuthority('PERM_SA2_QUESTION_AUTHOR')")
    @PostMapping("/questions/{id}/attachments")
    public QuestionDetail attach(@PathVariable Long id, @RequestBody AttachmentRequest r) {
        return questions.addAttachment(id, r.fileName(), r.contentType(), r.base64());
    }

    @GetMapping("/questions/{id}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> attachment(@PathVariable Long id, @PathVariable Long attachmentId) {
        Attachment a = questions.attachment(id, attachmentId);
        return Files.download(a.fileName(), a.contentType(), a.content());
    }

    // ---------------- moderation
    @GetMapping("/moderation/queue")
    public List<ModerationService.QueueItem> queue() {
        return moderation.queue();
    }

    @PreAuthorize("hasAuthority('PERM_SA2_QUESTION_MODERATE')")
    @PostMapping("/moderation/question-versions/{versionId}/claim")
    public QuestionDetail claim(@PathVariable Long versionId) {
        return moderation.claim(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_QUESTION_MODERATE')")
    @PostMapping("/moderation/question-versions/{versionId}/decision")
    public QuestionDetail decide(@PathVariable Long versionId, @RequestBody ModerationService.DecisionRequest r) {
        return moderation.decide(versionId, r);
    }

    // ---------------- translations
    @PreAuthorize("hasAuthority('PERM_SA2_TRANSLATION_AUTHOR')")
    @GetMapping("/translations/worklist")
    public List<TranslationService.WorkItem> worklist() {
        return translations.workList();
    }

    @PreAuthorize("hasAuthority('PERM_SA2_TRANSLATION_AUTHOR')")
    @PostMapping("/translations")
    public TranslationView save(@RequestBody TranslationRequest r) {
        return translations.save(r.questionVersionId(), r.language(), r.body());
    }

    @PreAuthorize("hasAuthority('PERM_SA2_TRANSLATION_AUTHOR')")
    @PostMapping("/translations/{id}/submit")
    public TranslationView submitTranslation(@PathVariable Long id) {
        return translations.submit(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_TRANSLATION_REVIEW')")
    @PostMapping("/translations/{id}/review")
    public TranslationView reviewTranslation(@PathVariable Long id, @RequestBody TranslationService.ReviewRequest r) {
        return translations.review(id, r);
    }
}
