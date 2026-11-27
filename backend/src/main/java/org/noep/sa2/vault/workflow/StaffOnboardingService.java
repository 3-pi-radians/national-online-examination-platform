package org.noep.sa2.vault.workflow;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.ratelimit.RateLimiter;
import org.noep.common.security.CurrentPrincipal;
import org.noep.common.security.PrincipalType;
import org.noep.common.security.SessionTokenService;
import org.noep.common.util.Refs;
import org.noep.common.web.RequestContext;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.domain.StaffLifecycle;
import org.noep.sa2.vault.security.DocumentVerificationService;
import org.noep.sa2.vault.security.ExamConfigurationSource;
import org.noep.sa2.vault.security.StaffMessaging;
import org.noep.sa2.vault.security.VaultProperties;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Examination-staff onboarding: application with qualifications and documents, system-administrator review,
 * approval with explicit roles and scopes, rejection, suspension, reinstatement and revocation. Every decision
 * is stored in an append-only history and audited.
 */
@Service
@RequiredArgsConstructor
public class StaffOnboardingService {

    public static final List<String> LANGUAGES = List.of("English", "Assamese", "Bengali", "Bodo", "Dogri", "Gujarati",
            "Hindi", "Kannada", "Kashmiri", "Konkani", "Maithili", "Malayalam", "Manipuri", "Marathi", "Nepali", "Odia",
            "Punjabi", "Sanskrit", "Santali", "Sindhi", "Tamil", "Telugu", "Urdu");
    private static final Set<String> DOC_TYPES = Set.of("DEGREE", "EXPERIENCE_LETTER", "ID_PROOF", "CERTIFICATE", "OTHER");
    private static final Set<String> CONTENT_TYPES = Set.of("application/pdf", "image/png", "image/jpeg");
    private static final Set<StaffRole> SUBJECT_ROLES = EnumSet.of(StaffRole.QUESTION_SETTER, StaffRole.MODERATOR, StaffRole.TRANSLATOR);
    private static final Set<StaffRole> BODY_ROLES = EnumSet.of(StaffRole.PAPER_REVIEWER, StaffRole.KEY_CUSTODIAN, StaffRole.EXAM_BODY_ADMIN);

    private final StaffRepository staff;
    private final StaffDocumentRepository documents;
    private final StaffRoleGrantRepository roles;
    private final StaffScopeRepository scopes;
    private final StaffDecisionRepository decisions;
    private final StaffNotificationRepository notifications;
    private final SubjectRepository subjects;
    private final ExamConfigurationSource examSource;
    private final DocumentVerificationService verifier;
    private final StaffMessaging messaging;
    private final PasswordEncoder encoder;
    private final SessionTokenService sessions;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final VaultProperties props;
    private final StaffPrincipalResolver resolver;
    private final org.noep.common.config.NoepProperties noep;

    // ------------------------------------------------------------------ views

    public record DocumentUpload(String docType, String fileName, String contentType, String base64) {
        @Override
        public String toString() {
            return "DocumentUpload[" + docType + ", " + fileName + "]";
        }
    }

    public record ApplyRequest(String fullName, String email, String phone, String password, String requestedRole,
                               String qualifications, int experienceYears, String experience, List<String> expertise,
                               String specialisation, List<String> languages, String certifications, String institution,
                               List<DocumentUpload> documents) {
        @Override
        public String toString() {
            return "ApplyRequest[" + email + ", role=" + requestedRole + "]";
        }
    }

    public record DocumentView(Long id, String docType, String fileName, String contentType, int sizeBytes, String sha256,
                               String verificationStatus, String verificationRef, Instant uploadedAt) {}

    public record DecisionView(String action, String fromStatus, String toStatus, String remarks, String actor, Instant at) {}

    public record RoleView(String role, boolean active, String grantedBy, Instant grantedAt, Instant revokedAt) {}

    public record NotificationView(String channel, String subject, String body, String status, Instant at) {}

    public record StaffSummary(Long id, String staffCode, String fullName, String email, String status, String requestedRole,
                               List<String> activeRoles, Instant appliedAt) {}

    public record StaffDetail(Long id, String staffCode, String fullName, String email, String phone, String status,
                              String requestedRole, String qualifications, int experienceYears, String experience,
                              List<String> expertise, String specialisation, List<String> languages, String certifications,
                              String institution, Instant appliedAt, List<RoleView> roles, List<String> subjects,
                              List<String> examBodies, List<String> permissions, List<DocumentView> documents,
                              List<DecisionView> decisions, List<NotificationView> notifications) {}

    public record LoginResult(String token, Instant expiresAt, int idleTimeoutMinutes, String role, String name,
                              String staffCode, String staffStatus, List<String> permissions) {}

    public record AccessRequest(List<String> roles, List<String> subjects, List<String> examBodies, String remarks) {}

    public record Reference(List<Map<String, String>> subjects, List<String> applicableRoles, List<String> allRoles,
                            List<String> languages, List<String> documentTypes, List<String> examBodies) {}

    public record Document(String fileName, String contentType, byte[] content) {}

    // ------------------------------------------------------------------ public

    @Transactional(readOnly = true)
    public Reference reference() {
        return new Reference(
                subjects.findAllByOrderByNameAsc().stream().map(s -> Map.of("code", s.getCode(), "name", s.getName())).toList(),
                Permissions.APPLICABLE_ROLES.stream().map(Enum::name).sorted().toList(),
                Arrays.stream(StaffRole.values()).map(Enum::name).toList(),
                LANGUAGES, DOC_TYPES.stream().sorted().toList(), examBodies());
    }

    @Transactional
    public StaffDetail apply(ApplyRequest r) {
        rateLimiter.check("staff-apply:" + RequestContext.clientIp(), noep.rateLimit().loginPerIp(), Duration.ofMinutes(noep.rateLimit().loginWindowMinutes()));
        List<String> errors = new ArrayList<>();
        String email = r.email() == null ? "" : r.email().trim().toLowerCase(Locale.ROOT);
        if (blank(r.fullName()) || r.fullName().length() > 150) errors.add("full name is required (max 150 characters)");
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || email.length() > 200) errors.add("a valid e-mail is required");
        if (r.phone() == null || !r.phone().matches("[6-9]\\d{9}")) errors.add("phone must be a 10-digit Indian mobile number");
        errors.addAll(passwordProblems(r.password()));
        StaffRole role = parseRole(r.requestedRole());
        if (role == null || !Permissions.APPLICABLE_ROLES.contains(role)) errors.add("requested role must be one of " + Permissions.APPLICABLE_ROLES);
        if (blank(r.qualifications())) errors.add("educational qualifications are required");
        if (r.experienceYears() < 0 || r.experienceYears() > 60) errors.add("experience must be between 0 and 60 years");
        Set<String> knownSubjects = subjects.findAll().stream().map(Subject::getCode).collect(Collectors.toSet());
        List<String> expertise = r.expertise() == null ? List.of() : r.expertise().stream().distinct().toList();
        if (expertise.isEmpty()) errors.add("select at least one subject of expertise");
        expertise.stream().filter(s -> !knownSubjects.contains(s)).forEach(s -> errors.add("unknown subject " + s));
        List<String> langs = r.languages() == null ? List.of() : r.languages().stream().distinct().toList();
        if (langs.isEmpty()) errors.add("select at least one language");
        langs.stream().filter(l -> !LANGUAGES.contains(l)).forEach(l -> errors.add("unknown language " + l));
        if (role == StaffRole.TRANSLATOR && langs.size() < 2) errors.add("translators must know at least two languages");
        List<DocumentUpload> docs = r.documents() == null ? List.of() : r.documents();
        if (docs.isEmpty()) errors.add("upload at least one supporting document (degree or experience certificate)");
        if (docs.size() > 6) errors.add("at most 6 documents can be uploaded");
        List<byte[]> contents = new ArrayList<>();
        for (DocumentUpload d : docs) {
            byte[] bytes = decode(d, errors);
            contents.add(bytes);
        }
        if (!errors.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields are invalid", Map.of("errors", errors));
        if (staff.findByEmail(email).isPresent()) throw ApiException.conflict("STAFF_EXISTS", "An application with this e-mail already exists");

        Instant now = Instant.now();
        Staff s = new Staff();
        s.setStaffCode(Refs.prefixed("STF", 8));
        s.setFullName(r.fullName().trim());
        s.setEmail(email);
        s.setPhone(r.phone());
        s.setPasswordHash(encoder.encode(r.password()));
        s.setStatus(StaffStatus.APPLIED);
        s.setRequestedRole(role);
        s.setQualifications(trim(r.qualifications(), 2000));
        s.setExperienceYears(r.experienceYears());
        s.setExperience(trim(r.experience(), 2000));
        s.setExpertise(String.join(",", expertise));
        s.setSpecialisation(trim(r.specialisation(), 300));
        s.setLanguages(String.join(",", langs));
        s.setCertifications(trim(r.certifications(), 1000));
        s.setInstitution(trim(r.institution(), 200));
        s.setAppliedAt(now);
        s.setUpdatedAt(now);
        s = staff.save(s);
        for (int i = 0; i < docs.size(); i++) {
            DocumentUpload d = docs.get(i);
            byte[] bytes = contents.get(i);
            String sha = VaultJson.sha256(bytes);
            DocumentVerificationService.Result v = verifier.verify(d.docType(), d.fileName(), sha);
            StaffDocument doc = new StaffDocument();
            doc.setStaffId(s.getId());
            doc.setDocType(d.docType());
            doc.setFileName(trim(d.fileName(), 200));
            doc.setContentType(d.contentType());
            doc.setSizeBytes(bytes.length);
            doc.setSha256(sha);
            doc.setContent(bytes);
            doc.setVerificationStatus(v.status());
            doc.setVerificationRef(v.reference());
            doc.setUploadedAt(now);
            documents.save(doc);
        }
        decision(s, "APPLIED", null, StaffStatus.APPLIED, "Applied for " + role, s.getStaffCode());
        messaging.send(s.getId(), "EMAIL", "NOEP staff application received",
                "Dear " + s.getFullName() + ", your application " + s.getStaffCode() + " for the role " + role
                        + " has been received. You cannot access examination material until a system administrator approves it.");
        audit.recordAs("STAFF", s.getStaffCode(), "STAFF_APPLICATION_SUBMITTED", "STAFF", s.getId(),
                "role=" + role + " documents=" + docs.size());
        return detail(s);
    }

    public LoginResult login(String email, String password) {
        rateLimiter.check("staff-login:" + RequestContext.clientIp(), noep.rateLimit().loginPerIp(), Duration.ofMinutes(noep.rateLimit().loginWindowMinutes()));
        Optional<Staff> found = staff.findByEmail(email == null ? "" : email.trim().toLowerCase(Locale.ROOT));
        ApiException invalid = new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid e-mail or password");
        if (found.isEmpty()) {
            encoder.matches(password == null ? "" : password, dummyHash());
            audit.recordAs("ANONYMOUS", null, "STAFF_LOGIN_FAILED", "STAFF", null, "reason=unknown_account");
            throw invalid;
        }
        return loginKnown(found.get(), password, invalid);
    }

    private volatile String dummyHash;

    /** Real BCrypt hash compared against for unknown accounts, so response time does not reveal them. */
    private String dummyHash() {
        if (dummyHash == null) dummyHash = encoder.encode("timing-equaliser-" + System.nanoTime());
        return dummyHash;
    }

    private LoginResult loginKnown(Staff s, String password, ApiException invalid) {
        Staff fresh = staff.findById(s.getId()).orElseThrow();
        Instant now = Instant.now();
        if (fresh.getLockedUntil() != null && now.isBefore(fresh.getLockedUntil())) {
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "Too many failed attempts. Try again later.");
        }
        if (!encoder.matches(password, fresh.getPasswordHash())) {
            fresh.setFailedLogins(fresh.getFailedLogins() + 1);
            if (fresh.getFailedLogins() >= 5) {
                fresh.setLockedUntil(now.plus(Duration.ofMinutes(15)));
                fresh.setFailedLogins(0);
            }
            staff.save(fresh);
            audit.recordAs("STAFF", fresh.getStaffCode(), "STAFF_LOGIN_FAILED", "STAFF", fresh.getId(), "reason=bad_password");
            throw invalid;
        }
        if (fresh.getStatus() == StaffStatus.SUSPENDED || fresh.getStatus() == StaffStatus.REVOKED) {
            audit.recordAs("STAFF", fresh.getStaffCode(), "STAFF_LOGIN_BLOCKED", "STAFF", fresh.getId(), "status=" + fresh.getStatus());
            throw new ApiException(HttpStatus.FORBIDDEN, "STAFF_ACCESS_" + fresh.getStatus().name(),
                    "Your staff access is " + fresh.getStatus().name().toLowerCase(Locale.ROOT) + ". Contact the system administrator.");
        }
        fresh.setFailedLogins(0);
        fresh.setLockedUntil(null);
        staff.save(fresh);
        SessionTokenService.IssuedToken t = sessions.issue(PrincipalType.STAFF, fresh.getId());
        audit.recordAs("STAFF", fresh.getStaffCode(), "STAFF_LOGIN", "STAFF", fresh.getId(), "status=" + fresh.getStatus());
        List<String> perms = resolver.authorities(fresh).stream().filter(a -> a.startsWith("PERM_SA2_") || a.startsWith("ROLE_STAFF_"))
                .sorted().toList();
        return new LoginResult(t.token(), t.expiresAt(), t.idleTimeoutMinutes(), "STAFF", fresh.getFullName(),
                fresh.getStaffCode(), fresh.getStatus().name(), perms);
    }

    @Transactional(readOnly = true)
    public StaffDetail me() {
        Long id = CurrentPrincipal.require().id();
        return detail(staff.findById(id).orElseThrow(() -> ApiException.notFound("Staff")));
    }

    @Transactional(readOnly = true)
    public Document myDocument(Long docId) {
        Long id = CurrentPrincipal.require().id();
        StaffDocument d = documents.findByIdAndStaffId(docId, id).orElseThrow(() -> ApiException.notFound("Document"));
        return new Document(d.getFileName(), d.getContentType(), d.getContent());
    }

    // ------------------------------------------------------------------ system administrator

    @Transactional(readOnly = true)
    public PageView<StaffSummary> list(String status, String q, int page, int size) {
        List<Staff> all = status == null || status.isBlank() ? staff.findAllByOrderByAppliedAtDesc()
                : staff.findByStatusOrderByAppliedAtDesc(parseStatus(status));
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<StaffSummary> rows = all.stream()
                .filter(s -> needle.isEmpty() || (s.getFullName() + " " + s.getEmail() + " " + s.getStaffCode()).toLowerCase(Locale.ROOT).contains(needle))
                .map(s -> new StaffSummary(s.getId(), s.getStaffCode(), s.getFullName(), s.getEmail(), s.getStatus().name(),
                        s.getRequestedRole().name(), activeRoles(s.getId()), s.getAppliedAt())).toList();
        return PageView.of(rows, page, size);
    }

    @Transactional(readOnly = true)
    public StaffDetail adminGet(Long id) {
        return detail(find(id));
    }

    @Transactional(readOnly = true)
    public Document adminDocument(Long staffId, Long docId) {
        StaffDocument d = documents.findByIdAndStaffId(docId, staffId).orElseThrow(() -> ApiException.notFound("Document"));
        audit.record("STAFF_DOCUMENT_VIEWED", "STAFF", staffId, "document=" + docId);
        return new Document(d.getFileName(), d.getContentType(), d.getContent());
    }

    @Transactional
    public StaffDetail startReview(Long id, String remarks) {
        Staff s = find(id);
        transition(s, StaffStatus.UNDER_REVIEW, "REVIEW_STARTED", remarks);
        return detail(s);
    }

    @Transactional
    public StaffDetail approve(Long id, AccessRequest req) {
        Staff s = find(id);
        if (s.getStatus() != StaffStatus.UNDER_REVIEW) {
            throw ApiException.conflict("INVALID_TRANSITION", "Start the review before approving (status " + s.getStatus() + ")");
        }
        applyAccess(s, req);
        transition(s, StaffStatus.APPROVED, "APPROVED", req.remarks());
        messaging.send(s.getId(), "EMAIL", "NOEP staff access approved", "Dear " + s.getFullName()
                + ", your access has been approved with role(s) " + String.join(", ", activeRoles(s.getId())) + ".");
        return detail(s);
    }

    @Transactional
    public StaffDetail reject(Long id, String reason) {
        requireReason(reason);
        Staff s = find(id);
        transition(s, StaffStatus.REJECTED, "REJECTED", reason);
        messaging.send(s.getId(), "EMAIL", "NOEP staff application", "Dear " + s.getFullName()
                + ", your application was not approved. Reason: " + reason);
        return detail(s);
    }

    @Transactional
    public StaffDetail suspend(Long id, String reason) {
        requireReason(reason);
        Staff s = find(id);
        transition(s, StaffStatus.SUSPENDED, "SUSPENDED", reason);
        messaging.send(s.getId(), "SMS", null, "NOEP: your staff access has been suspended. " + reason);
        return detail(s);
    }

    @Transactional
    public StaffDetail reinstate(Long id, String remarks) {
        Staff s = find(id);
        if (s.getStatus() != StaffStatus.SUSPENDED) throw ApiException.conflict("INVALID_TRANSITION", "Only suspended staff can be reinstated");
        transition(s, StaffStatus.APPROVED, "REINSTATED", remarks);
        return detail(s);
    }

    @Transactional
    public StaffDetail revoke(Long id, String reason) {
        requireReason(reason);
        Staff s = find(id);
        transition(s, StaffStatus.REVOKED, "REVOKED", reason);
        Instant now = Instant.now();
        roles.findByStaffId(s.getId()).stream().filter(StaffRoleGrant::isActive).forEach(g -> {
            g.setActive(false);
            g.setRevokedAt(now);
        });
        messaging.send(s.getId(), "EMAIL", "NOEP staff access revoked", "Dear " + s.getFullName() + ", your staff access has been revoked. " + reason);
        return detail(s);
    }

    @Transactional
    public StaffDetail updateAccess(Long id, AccessRequest req) {
        Staff s = find(id);
        if (s.getStatus() != StaffStatus.APPROVED && s.getStatus() != StaffStatus.SUSPENDED) {
            throw ApiException.conflict("INVALID_STATE", "Roles can be changed only for approved or suspended staff");
        }
        applyAccess(s, req);
        decision(s, "ACCESS_CHANGED", s.getStatus(), s.getStatus(), describe(req), actor());
        audit.record("STAFF_ACCESS_CHANGED", "STAFF", s.getId(), describe(req));
        return detail(s);
    }

    // ------------------------------------------------------------------ helpers

    private void applyAccess(Staff s, AccessRequest req) {
        List<String> errors = new ArrayList<>();
        Set<StaffRole> wanted = EnumSet.noneOf(StaffRole.class);
        for (String r : req.roles() == null ? List.<String>of() : req.roles()) {
            StaffRole role = parseRole(r);
            if (role == null) errors.add("unknown role " + r);
            else wanted.add(role);
        }
        if (wanted.isEmpty()) errors.add("assign at least one role");
        Set<String> subjectCodes = new TreeSet<>(req.subjects() == null ? List.of() : req.subjects());
        Set<String> bodyCodes = new TreeSet<>(req.examBodies() == null ? List.of() : req.examBodies());
        Set<String> knownSubjects = subjects.findAll().stream().map(Subject::getCode).collect(Collectors.toSet());
        subjectCodes.stream().filter(c -> !knownSubjects.contains(c)).forEach(c -> errors.add("unknown subject " + c));
        Set<String> knownBodies = new HashSet<>(examBodies());
        bodyCodes.stream().filter(c -> !knownBodies.contains(c)).forEach(c -> errors.add("unknown exam body " + c));
        if (wanted.stream().anyMatch(SUBJECT_ROLES::contains) && subjectCodes.isEmpty()) {
            errors.add("question setters, moderators and translators need at least one authorised subject");
        }
        if (wanted.stream().anyMatch(BODY_ROLES::contains) && bodyCodes.isEmpty()) {
            errors.add("reviewers, key custodians and exam-body administrators need at least one exam body");
        }
        if (!errors.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid access assignment", Map.of("errors", errors));
        Instant now = Instant.now();
        String actor = actor();
        Map<StaffRole, StaffRoleGrant> existing = new EnumMap<>(StaffRole.class);
        roles.findByStaffId(s.getId()).forEach(g -> existing.put(g.getRole(), g));
        for (StaffRole r : StaffRole.values()) {
            StaffRoleGrant g = existing.get(r);
            if (wanted.contains(r)) {
                if (g == null) {
                    g = new StaffRoleGrant();
                    g.setStaffId(s.getId());
                    g.setRole(r);
                }
                if (!g.isActive()) {
                    g.setActive(true);
                    g.setGrantedBy(actor);
                    g.setGrantedAt(now);
                    g.setRevokedAt(null);
                }
                roles.save(g);
            } else if (g != null && g.isActive()) {
                g.setActive(false);
                g.setRevokedAt(now);
                roles.save(g);
            }
        }
        List<StaffScope> current = scopes.findByStaffId(s.getId());
        for (StaffScope sc : current) {
            Set<String> keep = sc.getScopeType() == ScopeType.SUBJECT ? subjectCodes : bodyCodes;
            if (!keep.contains(sc.getScopeValue())) scopes.delete(sc);
        }
        scopes.flush();
        for (String c : subjectCodes) addScope(s.getId(), ScopeType.SUBJECT, c, actor, now);
        for (String c : bodyCodes) addScope(s.getId(), ScopeType.EXAM_BODY, c, actor, now);
    }

    private void addScope(Long staffId, ScopeType type, String value, String actor, Instant now) {
        if (scopes.findByStaffIdAndScopeTypeAndScopeValue(staffId, type, value).isPresent()) return;
        StaffScope sc = new StaffScope();
        sc.setStaffId(staffId);
        sc.setScopeType(type);
        sc.setScopeValue(value);
        sc.setGrantedBy(actor);
        sc.setGrantedAt(now);
        scopes.save(sc);
    }

    private void transition(Staff s, StaffStatus to, String action, String remarks) {
        StaffStatus from = s.getStatus();
        if (!StaffLifecycle.allowed(from, to)) {
            throw ApiException.conflict("INVALID_TRANSITION", "Cannot change staff status from " + from + " to " + to);
        }
        s.setStatus(to);
        s.setUpdatedAt(Instant.now());
        staff.save(s);
        decision(s, action, from, to, remarks, actor());
        audit.record("STAFF_" + action, "STAFF", s.getId(), "from=" + from + " to=" + to + (remarks == null ? "" : " remarks=" + remarks));
    }

    private void decision(Staff s, String action, StaffStatus from, StaffStatus to, String remarks, String actor) {
        StaffDecision d = new StaffDecision();
        d.setStaffId(s.getId());
        d.setAction(action);
        d.setFromStatus(from == null ? null : from.name());
        d.setToStatus(to == null ? null : to.name());
        d.setRemarks(trim(remarks, 1000));
        d.setActor(actor);
        d.setDecidedAt(Instant.now());
        decisions.save(d);
    }

    private StaffDetail detail(Staff s) {
        List<StaffRoleGrant> grants = roles.findByStaffId(s.getId());
        List<StaffScope> sc = scopes.findByStaffId(s.getId());
        return new StaffDetail(s.getId(), s.getStaffCode(), s.getFullName(), s.getEmail(), s.getPhone(), s.getStatus().name(),
                s.getRequestedRole().name(), s.getQualifications(), s.getExperienceYears(), s.getExperience(), split(s.getExpertise()),
                s.getSpecialisation(), split(s.getLanguages()), s.getCertifications(), s.getInstitution(), s.getAppliedAt(),
                grants.stream().sorted(Comparator.comparing(g -> g.getRole().name()))
                        .map(g -> new RoleView(g.getRole().name(), g.isActive(), g.getGrantedBy(), g.getGrantedAt(), g.getRevokedAt())).toList(),
                sc.stream().filter(x -> x.getScopeType() == ScopeType.SUBJECT).map(StaffScope::getScopeValue).sorted().toList(),
                sc.stream().filter(x -> x.getScopeType() == ScopeType.EXAM_BODY).map(StaffScope::getScopeValue).sorted().toList(),
                Permissions.statusGrantsPermissions(s.getStatus())
                        ? grants.stream().filter(StaffRoleGrant::isActive).flatMap(g -> Permissions.of(g.getRole()).stream()).distinct().sorted().toList()
                        : List.of(),
                documents.findByStaffIdOrderByIdAsc(s.getId()).stream().map(d -> new DocumentView(d.getId(), d.getDocType(), d.getFileName(),
                        d.getContentType(), d.getSizeBytes(), d.getSha256(), d.getVerificationStatus(), d.getVerificationRef(), d.getUploadedAt())).toList(),
                decisions.findByStaffIdOrderByIdAsc(s.getId()).stream().map(d -> new DecisionView(d.getAction(), d.getFromStatus(),
                        d.getToStatus(), d.getRemarks(), d.getActor(), d.getDecidedAt())).toList(),
                notifications.findByStaffIdOrderByIdDesc(s.getId()).stream().limit(20).map(n -> new NotificationView(n.getChannel(),
                        n.getSubject(), n.getBody(), n.getStatus(), n.getCreatedAt())).toList());
    }

    private List<String> activeRoles(Long staffId) {
        return roles.findByStaffId(staffId).stream().filter(StaffRoleGrant::isActive).map(g -> g.getRole().name()).sorted().toList();
    }

    private List<String> examBodies() {
        return examSource.fetchAll().stream().map(ExamConfigurationSource.ExamConfiguration::examBodyCode).distinct().sorted().toList();
    }

    private Staff find(Long id) {
        return staff.findById(id).orElseThrow(() -> ApiException.notFound("Staff member"));
    }

    private byte[] decode(DocumentUpload d, List<String> errors) {
        if (d == null || blank(d.fileName()) || blank(d.base64())) {
            errors.add("every document needs a file");
            return new byte[0];
        }
        if (!DOC_TYPES.contains(d.docType())) errors.add("unknown document type " + d.docType());
        if (!CONTENT_TYPES.contains(d.contentType())) errors.add(d.fileName() + ": only PDF, PNG or JPEG files are accepted");
        try {
            byte[] b = Base64.getDecoder().decode(d.base64());
            if (b.length == 0) errors.add(d.fileName() + " is empty");
            if (b.length > props.maxUploadBytes()) errors.add(d.fileName() + " is larger than " + props.maxUploadBytes() / 1024 + " KB");
            return b;
        } catch (IllegalArgumentException e) {
            errors.add(d.fileName() + " could not be read");
            return new byte[0];
        }
    }

    static List<String> passwordProblems(String p) {
        List<String> e = new ArrayList<>();
        if (p == null || p.length() < 10 || p.length() > 128 || !p.matches(".*[A-Z].*") || !p.matches(".*[a-z].*")
                || !p.matches(".*\\d.*") || !p.matches(".*[^A-Za-z0-9].*")) {
            e.add("password must be 10–128 characters with upper- and lower-case letters, a digit and a symbol");
        }
        return e;
    }

    private static StaffRole parseRole(String r) {
        try {
            return r == null ? null : StaffRole.valueOf(r);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static StaffStatus parseStatus(String s) {
        try {
            return StaffStatus.valueOf(s);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_STATUS", "Unknown status " + s);
        }
    }

    private static void requireReason(String reason) {
        if (blank(reason)) throw ApiException.badRequest("REASON_REQUIRED", "A reason is required");
    }

    private static String describe(AccessRequest r) {
        return "roles=" + r.roles() + " subjects=" + r.subjects() + " examBodies=" + r.examBodies();
    }

    private static String actor() {
        return CurrentPrincipal.optional().map(p -> p.type() + ":" + p.displayName()).orElse("SYSTEM");
    }

    private static List<String> split(String csv) {
        return csv == null || csv.isBlank() ? List.of() : Arrays.stream(csv.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static String trim(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
