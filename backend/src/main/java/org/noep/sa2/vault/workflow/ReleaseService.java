package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Refs;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.security.AesGcmCipher;
import org.noep.sa2.vault.security.DeliveryPlatformGateway;
import org.noep.sa2.vault.security.ExamConfigurationSource;
import org.noep.sa2.vault.security.KeyManagementService;
import org.noep.sa2.vault.security.ShamirSecretSharing;
import org.noep.sa2.vault.security.StaffMessaging;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Key ceremonies, distribution to SA3 and release. Scheduling re-encrypts each centre/shift bundle under a fresh
 * release key, splits that key into n Shamir shares (any k reconstruct it) wrapped for each custodian, and
 * discards the key: until k custodians approve, the key exists nowhere. Release additionally requires the
 * scheduled time and SA3's receipt of every bundle; every attempt, successful or blocked, is recorded.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReleaseService {

    private final PaperRepository papers;
    private final PaperVersionRepository versions;
    private final KeyCeremonyRepository ceremonies;
    private final KeyShareRepository shares;
    private final CustodianApprovalRepository approvals;
    private final DistributionBundleRepository bundles;
    private final ReleaseAttemptRepository attempts;
    private final StaffRepository staffRepository;
    private final StaffRoleGrantRepository roleGrants;
    private final StaffScopeRepository scopes;
    private final PaperService paperService;
    private final VaultService vault;
    private final ExamReferenceService exams;
    private final QuestionService questionService;
    private final KeyManagementService kms;
    private final DeliveryPlatformGateway sa3;
    private final StaffMessaging messaging;
    private final StaffContext ctx;
    private final AuditService audit;

    public record ScheduleRequest(Long paperVersionId, List<Long> custodianIds, int threshold, Instant releaseNotBefore,
                                  List<String> centres, List<String> shifts) {}

    public record DecisionRequest(String decision, String comment) {}

    public record ApprovalView(String custodian, Long custodianId, String decision, String comment, Instant at) {}

    public record BundleView(String bundleRef, String setLabel, String centreCity, String shiftCode, Instant shiftStartsAt,
                             int ciphertextBytes, String ciphertextSha256, String status, Instant dispatchedAt,
                             Instant acknowledgedAt, String receiverRef, String ackDetail) {}

    public record AttemptView(String actor, String outcome, String reason, Instant at) {}

    public record CeremonyView(Long id, String ceremonyRef, Long paperVersionId, String paperRef, String paperTitle, String examCode,
                               int paperVersionNo, String paperStatus, int threshold, int custodianCount, Instant releaseNotBefore,
                               String status, String createdBy, Instant createdAt, Instant releasedAt, List<String> custodians,
                               List<ApprovalView> approvals, int approvalsCount, List<BundleView> bundles, List<AttemptView> attempts,
                               boolean myTurn, String myDecision) {}

    public record CustodianOption(Long id, String staffCode, String name, List<String> examBodies) {}

    // ------------------------------------------------------------------ scheduling

    @Transactional(readOnly = true)
    public List<CustodianOption> custodians(String examBodyCode) {
        ctx.require(Permissions.RELEASE_MANAGE);
        List<CustodianOption> out = new ArrayList<>();
        for (StaffRoleGrant g : roleGrants.findByRoleAndActiveTrue(StaffRole.KEY_CUSTODIAN)) {
            Staff s = staffRepository.findById(g.getStaffId()).orElseThrow();
            if (s.getStatus() != StaffStatus.APPROVED) continue;
            List<String> bodies = scopes.findByStaffId(s.getId()).stream().filter(x -> x.getScopeType() == ScopeType.EXAM_BODY)
                    .map(StaffScope::getScopeValue).sorted().toList();
            if (examBodyCode == null || bodies.contains(examBodyCode)) out.add(new CustodianOption(s.getId(), s.getStaffCode(), s.getFullName(), bodies));
        }
        return out;
    }

    @Transactional
    public CeremonyView schedule(ScheduleRequest r) {
        StaffContext.Me me = ctx.require(Permissions.RELEASE_MANAGE);
        PaperVersion v = paperService.lockInScope(r.paperVersionId(), me);
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        if (v.getStatus() != PaperStatus.ENCRYPTED) {
            throw ApiException.conflict("INVALID_TRANSITION", "Only an encrypted paper can be scheduled for release (status " + v.getStatus() + ")");
        }
        List<String> errors = new ArrayList<>();
        List<Long> custodianIds = r.custodianIds() == null ? List.of() : r.custodianIds().stream().distinct().toList();
        int n = custodianIds.size();
        if (n < 2) errors.add("assign at least two key custodians");
        if (r.threshold() < 2 || r.threshold() > n) errors.add("the approval threshold must be between 2 and the number of custodians");
        if (custodianIds.contains(me.id())) errors.add("the person scheduling a release cannot be one of its custodians");
        for (Long id : custodianIds) {
            Staff s = staffRepository.findById(id).orElse(null);
            boolean ok = s != null && s.getStatus() == StaffStatus.APPROVED
                    && roleGrants.findByStaffIdAndRole(id, StaffRole.KEY_CUSTODIAN).map(StaffRoleGrant::isActive).orElse(false)
                    && scopes.findByStaffIdAndScopeTypeAndScopeValue(id, ScopeType.EXAM_BODY, p.getExamBodyCode()).isPresent();
            if (!ok) errors.add("staff #" + id + " is not an approved key custodian for " + p.getExamBodyCode());
        }
        Instant now = Instant.now();
        if (r.releaseNotBefore() == null || !r.releaseNotBefore().isAfter(now)) errors.add("the release time must be in the future");
        ExamConfigurationSource.ExamConfiguration config = exams.configuration(exams.require(p.getExamCode()));
        List<String> centres = r.centres() == null || r.centres().isEmpty() ? config.cities() : r.centres();
        List<ExamConfigurationSource.Shift> shifts = config.shifts().stream()
                .filter(s -> r.shifts() == null || r.shifts().isEmpty() || r.shifts().contains(s.code())).toList();
        if (centres.isEmpty()) errors.add("the exam has no examination cities in its SA1 configuration");
        centres.stream().filter(c -> !config.cities().contains(c)).forEach(c -> errors.add("unknown centre city " + c));
        if (shifts.isEmpty()) errors.add("the exam has no shifts in its SA1 configuration; configure shifts in SA1 and synchronise");
        if (r.releaseNotBefore() != null) {
            shifts.stream().filter(s -> s.startsAt().isBefore(r.releaseNotBefore()))
                    .forEach(s -> errors.add("shift " + s.code() + " starts before the release time"));
        }
        if (!errors.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The release cannot be scheduled", Map.of("errors", errors));

        KeyCeremony c = new KeyCeremony();
        c.setCeremonyRef(Refs.prefixed("KC", 10));
        c.setPaperVersionId(v.getId());
        c.setPurpose("EXAM_RELEASE");
        c.setThreshold(r.threshold());
        c.setCustodianCount(n);
        c.setReleaseNotBefore(r.releaseNotBefore());
        c.setStatus(CeremonyStatus.AWAITING_APPROVALS);
        c.setCreatedBy(me.id());
        c.setCreatedAt(now);
        byte[] releaseKey = AesGcmCipher.newKey();
        try {
            c.setReleaseKeySha256(VaultJson.sha256(releaseKey));
            c = ceremonies.save(c);
            // bundles: one per centre × shift, sets rotated across centres
            List<String> sets = paperService.setLabels(v);
            Map<String, byte[]> plainBySet = new HashMap<>();
            try {
                for (String set : sets) plainBySet.put(set, vault.decrypt(vault.latestObject(v.getId(), VaultObjectType.QUESTION_PAPER, set)));
                int i = 0;
                for (ExamConfigurationSource.Shift shift : shifts) {
                    for (String centre : centres) {
                        String set = sets.get(i++ % sets.size());
                        createBundle(c, p, v, set, centre, shift, releaseKey, plainBySet.get(set));
                    }
                }
            } finally {
                plainBySet.values().forEach(AesGcmCipher::wipe);
            }
            // split the release key among custodians; the key itself is not stored
            List<ShamirSecretSharing.Share> parts = ShamirSecretSharing.split(releaseKey, n, r.threshold());
            for (int k = 0; k < n; k++) {
                KeyShare s = new KeyShare();
                s.setCeremonyId(c.getId());
                s.setCustodianId(custodianIds.get(k));
                s.setShareIndex(parts.get(k).index());
                KeyManagementService.Wrapped w = kms.wrap(VaultService.SHARE_KEY_ALIAS, parts.get(k).data(), shareContext(c, s));
                AesGcmCipher.wipe(parts.get(k).data());
                s.setKmsKeyVersion(w.keyVersion());
                s.setWrappedShare(w.wrapped());
                shares.save(s);
                messaging.send(custodianIds.get(k), "EMAIL", "Key ceremony " + c.getCeremonyRef(), "You are a key custodian for "
                        + p.getTitle() + " (v" + v.getVersionNo() + "). " + r.threshold() + " of " + n + " approvals are required; release not before "
                        + r.releaseNotBefore() + ".");
            }
        } finally {
            AesGcmCipher.wipe(releaseKey);
        }
        paperService.move(v, PaperStatus.SCHEDULED, me, "SCHEDULED", "ceremony " + c.getCeremonyRef() + ", " + r.threshold() + "-of-" + n);
        audit.record("KEY_CEREMONY_SCHEDULED", "KEY_CEREMONY", c.getCeremonyRef(), "as=" + me.roleList() + " threshold=" + r.threshold()
                + " custodians=" + n + " bundles=" + bundles.findByCeremonyIdOrderByIdAsc(c.getId()).size() + " notBefore=" + r.releaseNotBefore());
        return view(c, me);
    }

    private void createBundle(KeyCeremony c, Paper p, PaperVersion v, String set, String centre, ExamConfigurationSource.Shift shift,
                              byte[] releaseKey, byte[] plain) {
        DistributionBundle b = new DistributionBundle();
        b.setBundleRef(Refs.prefixed("BDL", 10));
        b.setCeremonyId(c.getId());
        b.setPaperVersionId(v.getId());
        b.setSetLabel(set);
        b.setCentreCity(centre);
        b.setShiftCode(shift.code());
        b.setShiftStartsAt(shift.startsAt());
        AesGcmCipher.Sealed s = AesGcmCipher.encrypt(releaseKey, plain, bundleAad(b, c));
        b.setIv(s.iv());
        b.setCiphertext(s.ciphertext());
        b.setCiphertextSha256(VaultJson.sha256(s.ciphertext()));
        ObjectNode m = VaultJson.CANONICAL.createObjectNode();
        m.put("contract", DeliveryPlatformGateway.CONTRACT_VERSION);
        m.put("bundleRef", b.getBundleRef());
        m.put("ceremonyRef", c.getCeremonyRef());
        m.put("examCode", p.getExamCode());
        m.put("paperRef", p.getPaperRef());
        m.put("paperVersion", v.getVersionNo());
        m.put("set", set);
        m.put("centreCity", centre);
        m.put("shift", shift.code());
        m.put("shiftStartsAt", shift.startsAt().toString());
        m.put("durationMinutes", v.getDurationMinutes());
        m.put("releaseNotBefore", c.getReleaseNotBefore().toString());
        m.put("algorithm", "AES-256-GCM");
        m.put("ciphertextSha256", b.getCiphertextSha256());
        m.put("plaintextSha256", VaultJson.sha256(plain));
        m.put("contentHash", v.getContentHash());
        b.setManifestJson(VaultJson.write(m));
        b.setStatus(BundleStatus.CREATED);
        b.setCreatedAt(Instant.now());
        bundles.save(b);
    }

    // ------------------------------------------------------------------ distribution to SA3

    @Transactional
    public CeremonyView dispatch(Long ceremonyId) {
        StaffContext.Me me = ctx.require(Permissions.RELEASE_MANAGE);
        KeyCeremony c = lockInScope(ceremonyId, me);
        if (c.getStatus() == CeremonyStatus.RELEASED || c.getStatus() == CeremonyStatus.CANCELLED) {
            throw ApiException.conflict("INVALID_STATE", "This ceremony is " + c.getStatus());
        }
        PaperVersion v = versions.findById(c.getPaperVersionId()).orElseThrow();
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        int sent = 0;
        for (DistributionBundle b : bundles.findByCeremonyIdOrderByIdAsc(c.getId())) {
            if (b.getStatus() == BundleStatus.ACKNOWLEDGED || b.getStatus() == BundleStatus.KEY_RELEASED) continue;
            DeliveryPlatformGateway.DispatchReceipt rcpt = sa3.dispatch(new DeliveryPlatformGateway.BundleTransfer(b.getBundleRef(),
                    c.getCeremonyRef(), p.getExamCode(), p.getPaperRef(), v.getVersionNo(), b.getSetLabel(), b.getCentreCity(),
                    b.getShiftCode(), b.getShiftStartsAt(), c.getReleaseNotBefore(), b.getIv(), b.getCiphertext(), b.getCiphertextSha256(),
                    bundleAad(b, c), b.getManifestJson()));
            b.setDispatchedAt(Instant.now());
            b.setStatus(rcpt.integrityVerified() ? BundleStatus.ACKNOWLEDGED : BundleStatus.VERIFICATION_FAILED);
            b.setAcknowledgedAt(rcpt.integrityVerified() ? rcpt.receivedAt() : null);
            b.setReceiverRef(rcpt.receiverRef());
            b.setAckDetail(StaffOnboardingService.trim(rcpt.detail(), 500));
            bundles.save(b);
            sent++;
        }
        audit.record("BUNDLES_DISPATCHED", "KEY_CEREMONY", c.getCeremonyRef(), "as=" + me.roleList() + " bundles=" + sent + " receiver=SA3");
        return view(c, me);
    }

    /** Inbound SA3 → SA2 acknowledgement (signature checked by the web layer). */
    @Transactional
    public Map<String, Object> acknowledge(String bundleRef, boolean integrityVerified, String receiverRef, String detail) {
        DistributionBundle b = bundles.findByBundleRef(bundleRef).orElseThrow(() -> ApiException.notFound("Bundle"));
        if (b.getStatus() == BundleStatus.KEY_RELEASED) return Map.of("bundleRef", bundleRef, "status", b.getStatus().name());
        b.setStatus(integrityVerified ? BundleStatus.ACKNOWLEDGED : BundleStatus.VERIFICATION_FAILED);
        b.setAcknowledgedAt(integrityVerified ? Instant.now() : null);
        b.setReceiverRef(StaffOnboardingService.trim(receiverRef, 60));
        b.setAckDetail(StaffOnboardingService.trim(detail, 500));
        bundles.save(b);
        audit.recordAs("SYSTEM", "SA3", "BUNDLE_ACKNOWLEDGED", "BUNDLE", bundleRef, "verified=" + integrityVerified);
        return Map.of("bundleRef", bundleRef, "status", b.getStatus().name());
    }

    // ------------------------------------------------------------------ custodians

    @Transactional
    public CeremonyView decide(Long ceremonyId, DecisionRequest r) {
        StaffContext.Me me = ctx.require(Permissions.CUSTODIAN_APPROVE);
        KeyCeremony c = ceremonies.lockById(ceremonyId).orElseThrow(() -> ApiException.notFound("Key ceremony"));
        if (c.getStatus() != CeremonyStatus.AWAITING_APPROVALS && c.getStatus() != CeremonyStatus.THRESHOLD_MET) {
            throw ApiException.conflict("CEREMONY_CLOSED", "This ceremony is " + c.getStatus());
        }
        KeyShare share = shares.findByCeremonyIdOrderByShareIndexAsc(c.getId()).stream()
                .filter(s -> s.getCustodianId().equals(me.id())).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "NOT_A_CUSTODIAN", "You are not a custodian of this ceremony"));
        Paper p = papers.findById(versions.findById(c.getPaperVersionId()).orElseThrow().getPaperId()).orElseThrow();
        ctx.requireExamBody(me, p.getExamBodyCode());
        if (c.getStatus() != CeremonyStatus.AWAITING_APPROVALS && c.getStatus() != CeremonyStatus.THRESHOLD_MET) {
            throw ApiException.conflict("CEREMONY_CLOSED", "This ceremony is " + c.getStatus());
        }
        if (approvals.findByCeremonyIdAndCustodianId(c.getId(), me.id()).isPresent()) {
            throw ApiException.conflict("DUPLICATE_DECISION", "You have already recorded your decision for this ceremony");
        }
        if (!Set.of("APPROVE", "DECLINE").contains(r.decision())) throw ApiException.badRequest("INVALID_DECISION", "Decision must be APPROVE or DECLINE");
        if ("DECLINE".equals(r.decision()) && StaffOnboardingService.blank(r.comment())) throw ApiException.badRequest("COMMENT_REQUIRED", "A reason is required");
        CustodianApproval a = new CustodianApproval();
        a.setCeremonyId(c.getId());
        a.setCustodianId(me.id());
        a.setDecision(r.decision());
        a.setComment(StaffOnboardingService.trim(r.comment(), 500));
        a.setDecidedAt(Instant.now());
        approvals.save(a);
        long approved = approvals.findByCeremonyIdOrderByIdAsc(c.getId()).stream().filter(x -> "APPROVE".equals(x.getDecision())).count();
        if (approved >= c.getThreshold() && c.getStatus() == CeremonyStatus.AWAITING_APPROVALS) {
            c.setStatus(CeremonyStatus.THRESHOLD_MET);
            ceremonies.save(c);
        }
        audit.record("CUSTODIAN_" + r.decision(), "KEY_CEREMONY", c.getCeremonyRef(), "as=" + me.roleList() + " share=" + share.getShareIndex()
                + " approvals=" + approved + "/" + c.getThreshold());
        return view(c, me);
    }

    // ------------------------------------------------------------------ release

    /** Manual release by an exam-body administrator; all checks apply exactly as for the scheduled release. */
    @Transactional(noRollbackFor = ApiException.class)
    public CeremonyView release(Long ceremonyId) {
        StaffContext.Me me = ctx.require(Permissions.RELEASE_MANAGE);
        KeyCeremony c = lockInScope(ceremonyId, me);
        doRelease(c, me.id(), me.roleList());
        return view(c, me);
    }

    /** Releases every ceremony whose threshold is met, whose time has come and whose bundles SA3 holds. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApiException.class)
    public int releaseDue() {
        int released = 0;
        Instant now = Instant.now();
        for (KeyCeremony c : ceremonies.findAllByOrderByIdDesc()) {
            if (c.getStatus() != CeremonyStatus.THRESHOLD_MET || now.isBefore(c.getReleaseNotBefore())) continue;
            boolean allAcked = bundles.findByCeremonyIdOrderByIdAsc(c.getId()).stream().allMatch(b -> b.getStatus() == BundleStatus.ACKNOWLEDGED);
            if (!allAcked) continue;
            try {
                doRelease(ceremonies.lockById(c.getId()).orElseThrow(), null, "SCHEDULER");
                released++;
            } catch (ApiException e) {
                log.warn("Scheduled release of {} blocked: {}", c.getCeremonyRef(), e.getMessage());
            }
        }
        return released;
    }

    private void doRelease(KeyCeremony c, Long actorId, String actorRoles) {
        Instant now = Instant.now();
        PaperVersion v = versions.lockById(c.getPaperVersionId()).orElseThrow();
        List<DistributionBundle> bs = bundles.findByCeremonyIdOrderByIdAsc(c.getId());
        long approved = approvals.findByCeremonyIdOrderByIdAsc(c.getId()).stream().filter(a -> "APPROVE".equals(a.getDecision())).count();
        String blocked = null;
        String code = null;
        if (c.getStatus() == CeremonyStatus.RELEASED) { blocked = "already released"; code = "ALREADY_RELEASED"; }
        else if (c.getStatus() == CeremonyStatus.CANCELLED) { blocked = "ceremony cancelled"; code = "CEREMONY_CLOSED"; }
        else if (approved < c.getThreshold()) { blocked = "custodian approvals " + approved + " of " + c.getThreshold() + " required"; code = "THRESHOLD_NOT_MET"; }
        else if (now.isBefore(c.getReleaseNotBefore())) { blocked = "scheduled release time " + c.getReleaseNotBefore() + " not reached"; code = "RELEASE_TOO_EARLY"; }
        else if (v.getStatus() != PaperStatus.SCHEDULED) { blocked = "paper is " + v.getStatus(); code = "INVALID_STATE"; }
        else if (bs.isEmpty() || bs.stream().anyMatch(b -> b.getStatus() != BundleStatus.ACKNOWLEDGED)) { blocked = "not every bundle has been received and verified by SA3"; code = "BUNDLES_NOT_ACKNOWLEDGED"; }
        if (blocked != null) {
            attempt(c, actorId, "BLOCKED", blocked);
            audit.record("KEY_RELEASE_BLOCKED", "KEY_CEREMONY", c.getCeremonyRef(), "as=" + actorRoles + " reason=" + blocked);
            throw new ApiException(HttpStatus.CONFLICT, code, "Release blocked: " + blocked);
        }
        // reconstruct the release key from the shares of approving custodians only
        Set<Long> approvers = new HashSet<>();
        approvals.findByCeremonyIdOrderByIdAsc(c.getId()).stream().filter(a -> "APPROVE".equals(a.getDecision())).forEach(a -> approvers.add(a.getCustodianId()));
        List<ShamirSecretSharing.Share> parts = new ArrayList<>();
        for (KeyShare s : shares.findByCeremonyIdOrderByShareIndexAsc(c.getId())) {
            if (!approvers.contains(s.getCustodianId()) || parts.size() >= c.getThreshold()) continue;
            parts.add(new ShamirSecretSharing.Share(s.getShareIndex(),
                    kms.unwrap(VaultService.SHARE_KEY_ALIAS, s.getKmsKeyVersion(), s.getWrappedShare(), shareContext(c, s))));
        }
        byte[] key = ShamirSecretSharing.combine(parts);
        parts.forEach(x -> AesGcmCipher.wipe(x.data()));
        try {
            if (!VaultJson.sha256(key).equals(c.getReleaseKeySha256())) {
                attempt(c, actorId, "BLOCKED", "reconstructed key does not match its fingerprint");
                audit.record("KEY_RELEASE_BLOCKED", "KEY_CEREMONY", c.getCeremonyRef(), "reason=key fingerprint mismatch");
                throw ApiException.conflict("KEY_RECONSTRUCTION_FAILED", "The release key could not be reconstructed from the custodian shares");
            }
            DeliveryPlatformGateway.KeyReleaseReceipt rcpt = sa3.releaseKey(new DeliveryPlatformGateway.KeyRelease(c.getCeremonyRef(), key,
                    c.getReleaseKeySha256(), bs.stream().map(DistributionBundle::getBundleRef).toList(), now));
            if (!rcpt.accepted()) {
                attempt(c, actorId, "BLOCKED", "SA3 could not verify every bundle with the released key");
                audit.record("KEY_RELEASE_BLOCKED", "KEY_CEREMONY", c.getCeremonyRef(), "reason=SA3 verification failed");
                throw ApiException.conflict("SA3_VERIFICATION_FAILED", "SA3 could not decrypt every bundle with the released key");
            }
        } finally {
            AesGcmCipher.wipe(key);
        }
        bs.forEach(b -> { b.setStatus(BundleStatus.KEY_RELEASED); bundles.save(b); });
        c.setStatus(CeremonyStatus.RELEASED);
        c.setReleasedAt(now);
        c.setReleasedBy(actorId);
        ceremonies.save(c);
        v.setReleasedAt(now);
        v.setStatus(PaperStatus.RELEASED);
        versions.save(v);
        attempt(c, actorId, "RELEASED", c.getThreshold() + " custodian shares combined; key delivered to SA3");
        audit.record("KEY_RELEASED", "KEY_CEREMONY", c.getCeremonyRef(), "as=" + actorRoles + " bundles=" + bs.size() + " paperVersion=" + v.getId());
    }

    @Transactional
    public CeremonyView cancel(Long ceremonyId, String reason) {
        StaffContext.Me me = ctx.require(Permissions.RELEASE_MANAGE);
        KeyCeremony c = lockInScope(ceremonyId, me);
        if (c.getStatus() == CeremonyStatus.RELEASED || c.getStatus() == CeremonyStatus.CANCELLED) throw ApiException.conflict("CEREMONY_CLOSED", "This ceremony is " + c.getStatus());
        if (StaffOnboardingService.blank(reason)) throw ApiException.badRequest("REASON_REQUIRED", "A reason is required");
        c.setStatus(CeremonyStatus.CANCELLED);
        ceremonies.save(c);
        shares.deleteAll(shares.findByCeremonyIdOrderByShareIndexAsc(c.getId())); // the release key becomes unrecoverable
        PaperVersion v = versions.lockById(c.getPaperVersionId()).orElseThrow();
        if (v.getStatus() == PaperStatus.SCHEDULED) paperService.move(v, PaperStatus.ENCRYPTED, me, "RELEASE_CANCELLED", reason);
        audit.record("KEY_CEREMONY_CANCELLED", "KEY_CEREMONY", c.getCeremonyRef(), "as=" + me.roleList() + " reason=" + reason);
        return view(c, me);
    }

    // ------------------------------------------------------------------ reading

    @Transactional(readOnly = true)
    public List<CeremonyView> list() {
        StaffContext.Me me = ctx.current();
        boolean manager = me.has(Permissions.RELEASE_MANAGE);
        boolean custodian = me.has(Permissions.CUSTODIAN_APPROVE);
        if (!manager && !custodian) throw ApiException.forbidden("Your role does not include key ceremonies");
        Set<Long> mine = new HashSet<>();
        shares.findByCustodianId(me.id()).forEach(s -> mine.add(s.getCeremonyId()));
        List<CeremonyView> out = new ArrayList<>();
        for (KeyCeremony c : ceremonies.findAllByOrderByIdDesc()) {
            Paper p = papers.findById(versions.findById(c.getPaperVersionId()).orElseThrow().getPaperId()).orElseThrow();
            boolean visible = (manager && me.examBodies().contains(p.getExamBodyCode())) || mine.contains(c.getId());
            if (visible) out.add(view(c, me));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public CeremonyView get(Long id) {
        StaffContext.Me me = ctx.current();
        KeyCeremony c = ceremonies.findById(id).orElseThrow(() -> ApiException.notFound("Key ceremony"));
        Paper p = papers.findById(versions.findById(c.getPaperVersionId()).orElseThrow().getPaperId()).orElseThrow();
        boolean custodian = shares.findByCeremonyIdOrderByShareIndexAsc(c.getId()).stream().anyMatch(s -> s.getCustodianId().equals(me.id()));
        if (!custodian && !(me.has(Permissions.RELEASE_MANAGE) && me.examBodies().contains(p.getExamBodyCode()))) {
            throw ApiException.forbidden("You are not involved in this key ceremony");
        }
        return view(c, me);
    }

    // ------------------------------------------------------------------ helpers

    static String shareContext(KeyCeremony c, KeyShare s) {
        return "share|" + c.getCeremonyRef() + "|custodian=" + s.getCustodianId() + "|i=" + s.getShareIndex();
    }

    static String bundleAad(DistributionBundle b, KeyCeremony c) {
        return "noep-bundle|" + b.getBundleRef() + "|" + c.getCeremonyRef() + "|" + b.getCentreCity() + "|" + b.getShiftCode() + "|" + b.getSetLabel();
    }

    private KeyCeremony lockInScope(Long ceremonyId, StaffContext.Me me) {
        KeyCeremony c = ceremonies.lockById(ceremonyId).orElseThrow(() -> ApiException.notFound("Key ceremony"));
        Paper p = papers.findById(versions.findById(c.getPaperVersionId()).orElseThrow().getPaperId()).orElseThrow();
        ctx.requireExamBody(me, p.getExamBodyCode());
        return c;
    }

    private void attempt(KeyCeremony c, Long actorId, String outcome, String reason) {
        ReleaseAttempt a = new ReleaseAttempt();
        a.setCeremonyId(c.getId());
        a.setActorId(actorId);
        a.setOutcome(outcome);
        a.setReason(StaffOnboardingService.trim(reason, 300));
        a.setAttemptedAt(Instant.now());
        attempts.save(a);
    }

    CeremonyView view(KeyCeremony c, StaffContext.Me me) {
        Map<Long, String> names = new HashMap<>();
        PaperVersion v = versions.findById(c.getPaperVersionId()).orElseThrow();
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        List<KeyShare> sh = shares.findByCeremonyIdOrderByShareIndexAsc(c.getId());
        List<CustodianApproval> ap = approvals.findByCeremonyIdOrderByIdAsc(c.getId());
        Optional<CustodianApproval> mineDecision = ap.stream().filter(a -> a.getCustodianId().equals(me.id())).findFirst();
        boolean isCustodian = sh.stream().anyMatch(s -> s.getCustodianId().equals(me.id()));
        List<String> custodianNames = new ArrayList<>();
        sh.forEach(s -> custodianNames.add(questionService.name(names, s.getCustodianId())));
        return new CeremonyView(c.getId(), c.getCeremonyRef(), v.getId(), p.getPaperRef(), p.getTitle(), p.getExamCode(), v.getVersionNo(),
                v.getStatus().name(), c.getThreshold(), c.getCustodianCount(), c.getReleaseNotBefore(), c.getStatus().name(),
                questionService.name(names, c.getCreatedBy()), c.getCreatedAt(), c.getReleasedAt(), custodianNames,
                ap.stream().map(a -> new ApprovalView(questionService.name(names, a.getCustodianId()), a.getCustodianId(), a.getDecision(),
                        a.getComment(), a.getDecidedAt())).toList(),
                (int) ap.stream().filter(a -> "APPROVE".equals(a.getDecision())).count(),
                bundles.findByCeremonyIdOrderByIdAsc(c.getId()).stream().map(b -> new BundleView(b.getBundleRef(), b.getSetLabel(),
                        b.getCentreCity(), b.getShiftCode(), b.getShiftStartsAt(), b.getCiphertext().length, b.getCiphertextSha256(),
                        b.getStatus().name(), b.getDispatchedAt(), b.getAcknowledgedAt(), b.getReceiverRef(), b.getAckDetail())).toList(),
                attempts.findByCeremonyIdOrderByIdAsc(c.getId()).stream().map(a -> new AttemptView(a.getActorId() == null ? "Scheduler"
                        : questionService.name(names, a.getActorId()), a.getOutcome(), a.getReason(), a.getAttemptedAt())).toList(),
                isCustodian && mineDecision.isEmpty() && (c.getStatus() == CeremonyStatus.AWAITING_APPROVALS || c.getStatus() == CeremonyStatus.THRESHOLD_MET),
                mineDecision.map(CustodianApproval::getDecision).orElse(null));
    }
}
