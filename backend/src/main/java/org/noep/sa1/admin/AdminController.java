package org.noep.sa1.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditEvent;
import org.noep.common.audit.AuditEventRepository;
import org.noep.common.audit.AuditService;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa1.application.ApplicationService;
import org.noep.sa1.application.ApplicationViews.*;
import org.noep.sa1.candidate.CandidateController;
import org.noep.sa1.notification.NotificationRepository;
import org.noep.sa1.notification.NotificationService;
import org.noep.sa1.payment.PaymentService;
import org.noep.sa1.payment.PaymentViews.OrderView;
import org.noep.sa1.payment.PaymentViews.ReconciliationReport;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Admin – applications, reviews, payments, audit")
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final ApplicationService applications;
    private final PaymentService payments;
    private final NotificationRepository notificationRepository;
    private final NotificationService notificationService;
    private final AuditEventRepository auditEvents;
    private final AuditService audit;

    @PreAuthorize("hasAuthority('PERM_APPLICATION_VIEW')")
    @GetMapping("/applications")
    public List<ApplicationSummary> applications(@RequestParam(required = false) String status) {
        return applications.adminList(status);
    }

    @PreAuthorize("hasAuthority('PERM_APPLICATION_VIEW')")
    @GetMapping("/applications/{id}")
    public ApplicationDetail application(@PathVariable Long id) {
        return applications.adminGet(id);
    }

    @PreAuthorize("hasAuthority('PERM_ELIGIBILITY_REVIEW')")
    @GetMapping("/reviews")
    public List<ApplicationSummary> reviewQueue() {
        return applications.reviewQueue();
    }

    @Operation(summary = "Approve or reject an application that needs manual eligibility review")
    @PreAuthorize("hasAuthority('PERM_ELIGIBILITY_REVIEW')")
    @PostMapping("/applications/{id}/review")
    public ApplicationDetail review(@PathVariable Long id, @Valid @RequestBody ReviewRequest req) {
        return applications.review(id, req, CurrentPrincipal.require().displayName());
    }

    @PreAuthorize("hasAuthority('PERM_PAYMENT_VIEW')")
    @GetMapping("/payments")
    public List<OrderView> payments() {
        return payments.allOrders();
    }

    public record RefundRequest(@NotBlank @Size(max = 300) String reason) {}

    @PreAuthorize("hasAuthority('PERM_PAYMENT_REFUND')")
    @PostMapping("/payments/{orderRef}/refund")
    public OrderView refund(@PathVariable String orderRef, @Valid @RequestBody RefundRequest req) {
        return payments.refund(orderRef, req.reason(), CurrentPrincipal.require().displayName());
    }

    @Operation(summary = "Reconcile local payment state and ledger with the payment provider")
    @PreAuthorize("hasAuthority('PERM_PAYMENT_VIEW')")
    @PostMapping("/payments/reconcile")
    public ReconciliationReport reconcile() {
        return payments.reconcile(CurrentPrincipal.require().displayName());
    }

    @PreAuthorize("hasAuthority('PERM_NOTIFICATION_VIEW')")
    @GetMapping("/notifications")
    public List<CandidateController.NotificationView> notifications() {
        return notificationRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 200)).stream()
                .map(CandidateController::notification).toList();
    }

    @PreAuthorize("hasAuthority('PERM_NOTIFICATION_VIEW')")
    @PostMapping("/notifications/{id}/retry")
    public CandidateController.NotificationView retry(@PathVariable Long id) {
        return CandidateController.notification(notificationService.manualRetry(id));
    }

    @PreAuthorize("hasAuthority('PERM_AUDIT_VIEW')")
    @GetMapping("/audit-events")
    public List<AuditEvent> auditEvents(@RequestParam(required = false) String entityType,
                                        @RequestParam(required = false) String entityId,
                                        @RequestParam(defaultValue = "200") int limit) {
        PageRequest page = PageRequest.of(0, Math.min(limit, 500));
        return entityType != null && entityId != null
                ? auditEvents.findByEntityTypeAndEntityIdOrderByIdDesc(entityType, entityId, page).getContent()
                : auditEvents.findAllByOrderByIdDesc(page).getContent();
    }

    @Operation(summary = "Verify the integrity of the hash-chained audit trail")
    @PreAuthorize("hasAuthority('PERM_AUDIT_VIEW')")
    @GetMapping("/audit-events/verify")
    public AuditService.ChainVerification verify() {
        return audit.verifyChain();
    }
}
