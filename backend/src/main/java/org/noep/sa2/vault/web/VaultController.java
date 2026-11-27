package org.noep.sa2.vault.web;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.workflow.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** SA2 – secure vault, keys, key ceremonies, distribution to SA3 and answer-key export to SA4. */
@Tag(name = "SA2 – secure vault and release")
@RestController
@RequestMapping("/api/vault")
@RequiredArgsConstructor
public class VaultController {

    private final VaultService vault;
    private final ReleaseService releases;
    private final AnswerKeyExportService exports;
    private final Sa3AcknowledgementHandler sa3Acks;

    public record AnswerKeyRevision(List<VaultService.AnswerChange> changes) {}

    public record CancelRequest(String reason) {}

    @Operation(summary = "Encrypt a frozen paper version into the vault (papers and answer keys under separate keys)")
    @PreAuthorize("hasAuthority('PERM_SA2_VAULT_MANAGE')")
    @PostMapping("/paper-versions/{versionId}/seal")
    public PaperService.PaperDetail seal(@PathVariable Long versionId) {
        return vault.seal(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_VAULT_MANAGE')")
    @GetMapping("/paper-versions/{versionId}/objects")
    public List<VaultService.ObjectView> objects(@PathVariable Long versionId) {
        return vault.objects(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_VAULT_MANAGE')")
    @GetMapping("/paper-versions/{versionId}/sealed-paper")
    public JsonNode readPaper(@PathVariable Long versionId, @RequestParam String set) {
        return vault.readPaper(versionId, set);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_ANSWER_KEY_EXPORT')")
    @GetMapping("/paper-versions/{versionId}/answer-key")
    public JsonNode readAnswerKey(@PathVariable Long versionId, @RequestParam String set) {
        return vault.readAnswerKey(versionId, set);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_VAULT_MANAGE')")
    @PostMapping("/paper-versions/{versionId}/verify")
    public VaultService.IntegrityReport verify(@PathVariable Long versionId) {
        return vault.verify(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_ANSWER_KEY_EXPORT')")
    @PostMapping("/paper-versions/{versionId}/answer-key/{set}/revisions")
    public VaultService.ObjectView revise(@PathVariable Long versionId, @PathVariable String set, @RequestBody AnswerKeyRevision r) {
        return vault.reviseAnswerKey(versionId, set, r.changes());
    }

    @PreAuthorize("hasAuthority('PERM_SA2_VAULT_MANAGE')")
    @GetMapping("/keys")
    public VaultService.KeyStatusView keys() {
        return vault.keyStatus();
    }

    @PreAuthorize("hasAuthority('PERM_SA2_VAULT_MANAGE')")
    @PostMapping("/keys/{alias}/rotate")
    public Map<String, Object> rotate(@PathVariable String alias) {
        return vault.rotate(alias);
    }

    // ---------------- key ceremonies & distribution
    @GetMapping("/key-ceremonies")
    public List<ReleaseService.CeremonyView> ceremonies() {
        return releases.list();
    }

    @GetMapping("/key-ceremonies/{id}")
    public ReleaseService.CeremonyView ceremony(@PathVariable Long id) {
        return releases.get(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_RELEASE_MANAGE')")
    @GetMapping("/custodians")
    public List<ReleaseService.CustodianOption> custodians(@RequestParam(required = false) String examBody) {
        return releases.custodians(examBody);
    }

    @Operation(summary = "Schedule a release: build encrypted centre/shift bundles and split the release key among custodians")
    @PreAuthorize("hasAuthority('PERM_SA2_RELEASE_MANAGE')")
    @PostMapping("/key-ceremonies")
    public ReleaseService.CeremonyView schedule(@RequestBody ReleaseService.ScheduleRequest r) {
        return releases.schedule(r);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_CUSTODIAN_APPROVE')")
    @PostMapping("/key-ceremonies/{id}/approvals")
    public ReleaseService.CeremonyView decide(@PathVariable Long id, @RequestBody ReleaseService.DecisionRequest r) {
        return releases.decide(id, r);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_RELEASE_MANAGE')")
    @PostMapping("/key-ceremonies/{id}/dispatch")
    public ReleaseService.CeremonyView dispatch(@PathVariable Long id) {
        return releases.dispatch(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_RELEASE_MANAGE')")
    @PostMapping("/key-ceremonies/{id}/release")
    public ReleaseService.CeremonyView release(@PathVariable Long id) {
        return releases.release(id);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_RELEASE_MANAGE')")
    @PostMapping("/key-ceremonies/{id}/cancel")
    public ReleaseService.CeremonyView cancel(@PathVariable Long id, @RequestBody CancelRequest r) {
        return releases.cancel(id, r.reason());
    }

    // ---------------- SA4 export
    @PreAuthorize("hasAuthority('PERM_SA2_ANSWER_KEY_EXPORT')")
    @PostMapping("/paper-versions/{versionId}/answer-key-exports")
    public AnswerKeyExportService.ExportView export(@PathVariable Long versionId) {
        return exports.export(versionId);
    }

    @PreAuthorize("hasAuthority('PERM_SA2_ANSWER_KEY_EXPORT')")
    @GetMapping("/paper-versions/{versionId}/answer-key-exports")
    public List<AnswerKeyExportService.ExportView> exportList(@PathVariable Long versionId) {
        return exports.list(versionId);
    }

    // ---------------- inbound SA3 → SA2 (signed, no session)
    @Operation(summary = "SA3 acknowledges receipt and integrity of a bundle (HMAC-SHA256 in X-SA3-Signature)")
    @PostMapping(value = "/integration/sa3/acknowledgements", consumes = "application/json")
    public Map<String, Object> sa3Ack(@RequestBody String raw, @RequestHeader(value = "X-SA3-Signature", required = false) String sig) {
        return sa3Acks.handle(raw, sig);
    }
}
