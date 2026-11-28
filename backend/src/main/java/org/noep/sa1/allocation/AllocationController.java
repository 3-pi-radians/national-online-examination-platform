package org.noep.sa1.allocation;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.common.security.CurrentPrincipal;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class AllocationController {

    private final AllocationService service;
    private final AllocationQueries queries;
    private final AdmitCardService admitCards;

    public record PreviewRequest(boolean useFallback) {}

    public record Reason(String reason) {}

    // ---------------------------------------------------------------- admin
    @Tag(name = "Admin – centre allocation")
    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @GetMapping("/api/admin/allocations/exams/{examId}")
    public AllocationQueries.Overview overview(@PathVariable Long examId) {
        return queries.overview(examId);
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @GetMapping("/api/admin/allocations/exams/{examId}/runs")
    public List<AllocationService.RunView> runs(@PathVariable Long examId) {
        return service.runs(examId);
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @PostMapping("/api/admin/allocations/exams/{examId}/preview")
    public AllocationService.RunView preview(@PathVariable Long examId, @RequestBody(required = false) PreviewRequest req) {
        return service.preview(examId, req != null && req.useFallback());
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @GetMapping("/api/admin/allocations/runs/{runRef}")
    public AllocationService.RunView run(@PathVariable String runRef) {
        return service.run(runRef);
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @PostMapping("/api/admin/allocations/runs/{runRef}/confirm")
    public AllocationService.RunView confirm(@PathVariable String runRef) {
        return service.confirm(runRef);
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @PostMapping("/api/admin/allocations/runs/{runRef}/discard")
    public Map<String, String> discard(@PathVariable String runRef) {
        service.discard(runRef);
        return Map.of("status", "DISCARDED");
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @PostMapping("/api/admin/allocations/manual")
    public AllocationQueries.AllocationRow assign(@RequestBody AllocationService.ManualRequest req) {
        return service.assign(req);
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @PostMapping("/api/admin/allocations/{id}/reassign")
    public AllocationQueries.AllocationRow reassign(@PathVariable Long id, @RequestBody AllocationService.ReassignRequest req) {
        return service.reassign(id, req);
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @PostMapping("/api/admin/allocations/{id}/cancel")
    public Map<String, String> cancel(@PathVariable Long id, @RequestBody Reason r) {
        service.cancel(id, r.reason());
        return Map.of("status", "CANCELLED");
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @GetMapping("/api/admin/allocations/exams/{examId}/export.csv")
    public ResponseEntity<byte[]> csv(@PathVariable Long examId) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=allocations-" + examId + ".csv")
                .body(queries.csv(examId).getBytes(StandardCharsets.UTF_8));
    }

    @PreAuthorize("hasAuthority('PERM_ALLOCATION_MANAGE')")
    @GetMapping("/api/admin/admit-cards/{cardNo}/pdf")
    public ResponseEntity<byte[]> adminPdf(@PathVariable String cardNo) {
        return pdf(cardNo, admitCards.pdfForAdmin(cardNo));
    }

    // ---------------------------------------------------------------- candidate
    @Tag(name = "Candidate – centre and admit card")
    @GetMapping("/api/candidates/me/allocations")
    public List<AllocationQueries.CandidateAllocation> mine() {
        return queries.forCandidate(CurrentPrincipal.candidateId());
    }

    @GetMapping("/api/candidates/me/admit-cards/{cardNo}/pdf")
    public ResponseEntity<byte[]> myPdf(@PathVariable String cardNo) {
        return pdf(cardNo, admitCards.pdfForCandidate(CurrentPrincipal.candidateId(), cardNo));
    }

    // ---------------------------------------------------------------- public (centre entry check)
    @Tag(name = "Public – admit card verification")
    @GetMapping("/api/public/admit-cards/verify")
    public AdmitCardService.Verification verify(@RequestParam String token) {
        return admitCards.verify(token);
    }

    private static ResponseEntity<byte[]> pdf(String cardNo, byte[] body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=admit-card-" + cardNo + ".pdf").body(body);
    }
}
