package org.noep.sa1.candidate;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.common.security.CurrentPrincipal;
import org.noep.common.util.Masking;
import org.noep.sa1.consent.ConsentRecord;
import org.noep.sa1.consent.ConsentRepository;
import org.noep.sa1.documents.DocumentView;
import org.noep.sa1.documents.EducationDocumentRepository;
import org.noep.sa1.notification.Notification;
import org.noep.sa1.notification.NotificationRepository;
import org.noep.sa1.payment.PaymentService;
import org.noep.sa1.payment.PaymentViews.OrderView;
import org.noep.sa1.registration.IdentityVerificationRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Tag(name = "Candidate profile")
@RestController
@RequestMapping("/api/candidates/me")
@RequiredArgsConstructor
public class CandidateController {

    private final CandidateRepository candidates;
    private final IdentityVerificationRepository verifications;
    private final ConsentRepository consents;
    private final EducationDocumentRepository documents;
    private final NotificationRepository notifications;
    private final PaymentService payments;

    public record ProfileView(String neid, String fullName, LocalDate dateOfBirth, String gender, String category,
                              boolean pwd, String email, String mobile, String maskedIdentityRef, boolean identityVerified,
                              String profileSource, Instant registeredAt, List<VerificationView> verificationHistory) {}

    public record VerificationView(String provider, String method, String status, String verificationRef, Instant at) {}

    public record ConsentView(String consentRef, String consentType, String purpose, String provider, boolean granted,
                              Instant recordedAt, Long applicationId) {}

    public record NotificationView(Long id, String channel, String templateCode, String recipient, String subject,
                                   String body, String status, int attempts, Instant createdAt, Instant sentAt) {}

    @GetMapping
    public ProfileView me() {
        CandidateProfile c = candidates.findById(CurrentPrincipal.candidateId()).orElseThrow(() -> ApiException.notFound("Candidate"));
        return new ProfileView(c.getNeid(), c.getFullName(), c.getDateOfBirth(), c.getGender(), c.getCategory().name(),
                c.isPwd(), c.getEmail(), Masking.mobile(c.getMobile()), c.getMaskedIdentityRef(), c.isIdentityVerified(),
                c.getProfileSource(), c.getCreatedAt(),
                verifications.findByCandidateIdOrderByVerifiedAtDesc(c.getId()).stream()
                        .map(v -> new VerificationView(v.getProvider(), v.getMethod(), v.getStatus(), v.getVerificationRef(), v.getVerifiedAt()))
                        .toList());
    }

    @GetMapping("/documents")
    public List<DocumentView> documents() {
        return documents.findByCandidateIdOrderByDocTypeAsc(CurrentPrincipal.candidateId()).stream().map(DocumentView::of).toList();
    }

    @GetMapping("/consents")
    public List<ConsentView> consents() {
        return consents.findByCandidateIdOrderByRecordedAtDesc(CurrentPrincipal.candidateId()).stream().map(this::consent).toList();
    }

    @GetMapping("/notifications")
    public List<NotificationView> notifications() {
        return notifications.findByCandidateIdOrderByCreatedAtDesc(CurrentPrincipal.candidateId()).stream().map(CandidateController::notification).toList();
    }

    @GetMapping("/payments")
    public List<OrderView> payments() {
        return payments.ordersForCandidate(CurrentPrincipal.candidateId());
    }

    private ConsentView consent(ConsentRecord c) {
        return new ConsentView(c.getConsentRef(), c.getConsentType(), c.getPurpose(), c.getProvider(), c.isGranted(),
                c.getRecordedAt(), c.getApplicationId());
    }

    public static NotificationView notification(Notification n) {
        return new NotificationView(n.getId(), n.getChannel(), n.getTemplateCode(),
                "SMS".equals(n.getChannel()) ? Masking.mobile(n.getRecipient()) : Masking.email(n.getRecipient()),
                n.getSubject(), n.getBody(), n.getStatus(), n.getAttempts(), n.getCreatedAt(), n.getSentAt());
    }
}
