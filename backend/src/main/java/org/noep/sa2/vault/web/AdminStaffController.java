package org.noep.sa2.vault.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.sa2.vault.workflow.PageView;
import org.noep.sa2.vault.workflow.StaffOnboardingService;
import org.noep.sa2.vault.workflow.StaffOnboardingService.*;
import org.noep.sa2.vault.workflow.VaultDashboardService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** System administrator: staff approvals, roles, suspension and revocation; vault oversight (no paper content). */
@Tag(name = "SA2 – system administrator")
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminStaffController {

    private final StaffOnboardingService onboarding;
    private final VaultDashboardService dashboard;

    public record Remarks(String remarks) {}

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @GetMapping("/staff")
    public PageView<StaffSummary> list(@RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                       @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return onboarding.list(status, q, page, size);
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @GetMapping("/staff/{id}")
    public StaffDetail get(@PathVariable Long id) {
        return onboarding.adminGet(id);
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @GetMapping("/staff/{id}/documents/{docId}")
    public ResponseEntity<byte[]> document(@PathVariable Long id, @PathVariable Long docId) {
        return Files.download(onboarding.adminDocument(id, docId));
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @PostMapping("/staff/{id}/review")
    public StaffDetail startReview(@PathVariable Long id, @RequestBody(required = false) Remarks r) {
        return onboarding.startReview(id, r == null ? null : r.remarks());
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @PostMapping("/staff/{id}/approve")
    public StaffDetail approve(@PathVariable Long id, @RequestBody AccessRequest req) {
        return onboarding.approve(id, req);
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @PostMapping("/staff/{id}/reject")
    public StaffDetail reject(@PathVariable Long id, @RequestBody Remarks r) {
        return onboarding.reject(id, r.remarks());
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @PostMapping("/staff/{id}/suspend")
    public StaffDetail suspend(@PathVariable Long id, @RequestBody Remarks r) {
        return onboarding.suspend(id, r.remarks());
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @PostMapping("/staff/{id}/reinstate")
    public StaffDetail reinstate(@PathVariable Long id, @RequestBody(required = false) Remarks r) {
        return onboarding.reinstate(id, r == null ? null : r.remarks());
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @PostMapping("/staff/{id}/revoke")
    public StaffDetail revoke(@PathVariable Long id, @RequestBody Remarks r) {
        return onboarding.revoke(id, r.remarks());
    }

    @PreAuthorize("hasAuthority('PERM_STAFF_MANAGE')")
    @PutMapping("/staff/{id}/access")
    public StaffDetail access(@PathVariable Long id, @RequestBody AccessRequest req) {
        return onboarding.updateAccess(id, req);
    }

    @PreAuthorize("hasAuthority('PERM_VAULT_OVERSIGHT')")
    @GetMapping("/vault/overview")
    public Map<String, Object> overview() {
        return dashboard.oversight();
    }
}
