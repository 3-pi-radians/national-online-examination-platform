package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Refs;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.PaperDocuments;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.domain.QuestionTypes;
import org.noep.sa2.vault.security.AesGcmCipher;
import org.noep.sa2.vault.security.IntegrityException;
import org.noep.sa2.vault.security.KeyManagementService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * The secure paper vault. Frozen papers are sealed with envelope encryption: each document gets a fresh AES-256
 * data key, the document is encrypted with AES-GCM (bound to its reference through associated data) and the data
 * key is wrapped by the KMS. Question papers and answer keys live in separate compartments under separate KMS
 * master keys. Plaintext exists only in memory during an authorised, audited operation.
 */
@Service
@RequiredArgsConstructor
public class VaultService {

    public static final String PAPER_KEY_ALIAS = "sa2-papers";
    public static final String ANSWER_KEY_ALIAS = "sa2-answer-keys";
    public static final String SHARE_KEY_ALIAS = "sa2-custodian-shares";

    private final PaperRepository papers;
    private final PaperVersionRepository versions;
    private final VaultObjectRepository objects;
    private final KeyReferenceRepository keyRefs;
    private final KeyShareRepository shares;
    private final KeyCeremonyRepository ceremonies;
    private final DistributionBundleRepository bundles;
    private final PaperService paperService;
    private final ExamReferenceService exams;
    private final KeyManagementService kms;
    private final QuestionTypes types;
    private final StaffContext ctx;
    private final AuditService audit;

    public record ObjectView(String objectRef, String compartment, String objectType, String setLabel, int revisionNo,
                             String keyRef, String kmsAlias, int kmsKeyVersion, int ciphertextBytes, String plaintextSha256,
                             String ciphertextSha256, String revisionReason, String createdBy, Instant createdAt) {}

    public record IntegrityReport(Long paperVersionId, int objects, int verified, List<String> failures) {}

    public record KeyStatusView(String provider, List<KeyManagementService.MasterKeyStatus> masterKeys,
                                List<Map<String, Object>> dataKeys) {}

    public record AnswerChange(int q, String sectionCode, JsonNode key, String reason) {}

    // ------------------------------------------------------------------ sealing

    @Transactional
    public PaperService.PaperDetail seal(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.VAULT_MANAGE);
        PaperVersion v = paperService.lockInScope(versionId, me);
        if (v.getStatus() != PaperStatus.FROZEN) throw ApiException.conflict("INVALID_TRANSITION", "Only a frozen version can be sealed (status " + v.getStatus() + ")");
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        String hash = paperService.contentHash(p, v);
        if (!hash.equals(v.getContentHash())) {
            audit.record("VAULT_SEAL_BLOCKED", "PAPER_VERSION", v.getId(), "as=" + me.roleList() + " reason=content changed since freeze");
            throw ApiException.conflict("CONTENT_CHANGED", "Paper content no longer matches the frozen hash; create a new version");
        }
        for (String set : paperService.setLabels(v)) {
            PaperDocuments.SetContent c = paperService.content(p, v, set);
            store(v, set, VaultObjectType.QUESTION_PAPER, 1, PaperDocuments.questionPaper(c, types), null, me.code());
            store(v, set, VaultObjectType.ANSWER_KEY, 1, PaperDocuments.answerKey(c, types), null, me.code());
        }
        v.setEncryptedAt(Instant.now());
        paperService.move(v, PaperStatus.ENCRYPTED, me, "ENCRYPTED", "AES-256-GCM, separate keys for papers and answer keys");
        return paperService.detail(p, me);
    }

    // ------------------------------------------------------------------ reading (authorised + audited)

    @Transactional(readOnly = true)
    public List<ObjectView> objects(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.VAULT_MANAGE);
        PaperVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        ctx.requireExamBody(me, papers.findById(v.getPaperId()).orElseThrow().getExamBodyCode());
        return objects.findByPaperVersionIdOrderByObjectTypeAscSetLabelAscRevisionNoAsc(versionId).stream().map(this::view).toList();
    }

    /** Decrypts a sealed question paper for an authorised exam-body administrator; integrity is verified. */
    @Transactional(readOnly = true)
    public JsonNode readPaper(Long versionId, String setLabel) {
        StaffContext.Me me = ctx.require(Permissions.VAULT_MANAGE);
        PaperVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        ctx.requireExamBody(me, papers.findById(v.getPaperId()).orElseThrow().getExamBodyCode());
        VaultObject o = latestObject(v.getId(), VaultObjectType.QUESTION_PAPER, setLabel);
        JsonNode doc = VaultJson.read(decrypt(o));
        audit.record("VAULT_PAPER_READ", "VAULT_OBJECT", o.getObjectRef(), "as=" + me.roleList() + " set=" + setLabel);
        return doc;
    }

    /**
     * Answer keys stay sealed until the examination is over: only an exam-body administrator holding the
     * answer-key permission can read one, and only after release and the end of the last shift.
     */
    @Transactional(readOnly = true)
    public JsonNode readAnswerKey(Long versionId, String setLabel) {
        StaffContext.Me me = ctx.require(Permissions.ANSWER_KEY_EXPORT);
        PaperVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        ctx.requireExamBody(me, p.getExamBodyCode());
        requireExamOver(p, v, me);
        VaultObject o = latestObject(v.getId(), VaultObjectType.ANSWER_KEY, setLabel);
        JsonNode doc = VaultJson.read(decrypt(o));
        audit.record("VAULT_ANSWER_KEY_READ", "VAULT_OBJECT", o.getObjectRef(), "as=" + me.roleList() + " set=" + setLabel);
        return doc;
    }

    /** Decrypts every object of a version and checks plaintext and ciphertext hashes (no content returned). */
    @Transactional(readOnly = true)
    public IntegrityReport verify(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.VAULT_MANAGE);
        PaperVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        ctx.requireExamBody(me, papers.findById(v.getPaperId()).orElseThrow().getExamBodyCode());
        List<VaultObject> all = objects.findByPaperVersionIdOrderByObjectTypeAscSetLabelAscRevisionNoAsc(versionId);
        List<String> failures = new ArrayList<>();
        for (VaultObject o : all) {
            try {
                byte[] plain = decrypt(o);
                AesGcmCipher.wipe(plain);
            } catch (ApiException e) {
                failures.add(o.getObjectRef() + ": " + e.getMessage());
            }
        }
        audit.record("VAULT_INTEGRITY_CHECKED", "PAPER_VERSION", versionId, "as=" + me.roleList() + " objects=" + all.size() + " failures=" + failures.size());
        return new IntegrityReport(versionId, all.size(), all.size() - failures.size(), failures);
    }

    // ------------------------------------------------------------------ key management

    @Transactional(readOnly = true)
    public KeyStatusView keyStatus() {
        ctx.require(Permissions.VAULT_MANAGE);
        List<Map<String, Object>> keys = new ArrayList<>();
        for (KeyReference k : keyRefs.findAllByOrderByIdDesc()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("keyRef", k.getKeyRef());
            m.put("purpose", k.getPurpose().name());
            m.put("kmsAlias", k.getKmsAlias());
            m.put("kmsKeyVersion", k.getKmsKeyVersion());
            m.put("status", k.getStatus());
            m.put("createdAt", k.getCreatedAt());
            m.put("rewrappedAt", k.getRewrappedAt());
            keys.add(m);
        }
        return new KeyStatusView(kms.providerName(), kms.status(), keys);
    }

    /**
     * Rotates a KMS master key and re-wraps every data key (or custodian share) under the new version. Ciphertext
     * is untouched: only the small wrapped keys change.
     */
    @Transactional
    public Map<String, Object> rotate(String alias) {
        StaffContext.Me me = ctx.require(Permissions.VAULT_MANAGE);
        if (!Set.of(PAPER_KEY_ALIAS, ANSWER_KEY_ALIAS, SHARE_KEY_ALIAS).contains(alias)) {
            throw ApiException.badRequest("UNKNOWN_KEY", "Unknown master key alias " + alias);
        }
        int newVersion = kms.rotate(alias);
        int rewrapped = 0;
        if (SHARE_KEY_ALIAS.equals(alias)) {
            for (KeyCeremony c : ceremonies.findAllByOrderByIdDesc()) {
                if (c.getStatus() == CeremonyStatus.RELEASED || c.getStatus() == CeremonyStatus.CANCELLED) continue;
                for (KeyShare s : shares.findByCeremonyIdOrderByShareIndexAsc(c.getId())) {
                    String context = ReleaseService.shareContext(c, s);
                    byte[] plain = kms.unwrap(alias, s.getKmsKeyVersion(), s.getWrappedShare(), context);
                    KeyManagementService.Wrapped w = kms.wrap(alias, plain, context);
                    AesGcmCipher.wipe(plain);
                    s.setWrappedShare(w.wrapped());
                    s.setKmsKeyVersion(w.keyVersion());
                    shares.save(s);
                    rewrapped++;
                }
            }
        } else {
            for (KeyReference k : keyRefs.findByKmsAliasAndStatus(alias, "ACTIVE")) {
                byte[] plain = kms.unwrap(alias, k.getKmsKeyVersion(), k.getWrappedKey(), k.getKeyRef());
                KeyManagementService.Wrapped w = kms.wrap(alias, plain, k.getKeyRef());
                AesGcmCipher.wipe(plain);
                k.setWrappedKey(w.wrapped());
                k.setKmsKeyVersion(w.keyVersion());
                k.setRewrappedAt(Instant.now());
                keyRefs.save(k);
                rewrapped++;
            }
        }
        audit.record("KMS_KEY_ROTATED", "KMS_KEY", alias, "as=" + me.roleList() + " newVersion=" + newVersion + " rewrapped=" + rewrapped);
        return Map.of("alias", alias, "newVersion", newVersion, "rewrapped", rewrapped);
    }

    // ------------------------------------------------------------------ answer-key revision (after challenges)

    @Transactional
    public ObjectView reviseAnswerKey(Long versionId, String setLabel, List<AnswerChange> changes) {
        StaffContext.Me me = ctx.require(Permissions.ANSWER_KEY_EXPORT);
        PaperVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        ctx.requireExamBody(me, p.getExamBodyCode());
        requireExamOver(p, v, me);
        if (changes == null || changes.isEmpty()) throw ApiException.badRequest("NO_CHANGES", "List at least one answer change");
        VaultObject current = latestObject(v.getId(), VaultObjectType.ANSWER_KEY, setLabel);
        ObjectNode doc = (ObjectNode) VaultJson.read(decrypt(current));
        List<String> reasons = new ArrayList<>();
        for (AnswerChange c : changes) {
            if (StaffOnboardingService.blank(c.reason())) throw ApiException.badRequest("REASON_REQUIRED", "Every change needs a reason (challenge reference)");
            if (c.key() == null || !c.key().isObject()) throw ApiException.badRequest("INVALID_KEY", "Each change needs the revised key object");
            boolean found = false;
            for (JsonNode sec : doc.withArray("sections")) {
                if (c.sectionCode() != null && !c.sectionCode().equals(sec.path("code").asText())) continue;
                for (JsonNode a : (ArrayNode) sec.get("answers")) {
                    if (a.path("q").asInt() == c.q()) {
                        ((ObjectNode) a).set("key", c.key());
                        ((ObjectNode) a).put("revised", true);
                        ((ObjectNode) a).put("revisionReason", c.reason());
                        found = true;
                    }
                }
            }
            if (!found) throw ApiException.badRequest("UNKNOWN_QUESTION", "Question " + c.q() + " is not in set " + setLabel);
            reasons.add("Q" + c.q() + ": " + c.reason());
        }
        doc.put("revision", current.getRevisionNo() + 1);
        VaultObject o = store(v, setLabel, VaultObjectType.ANSWER_KEY, current.getRevisionNo() + 1, doc,
                StaffOnboardingService.trim(String.join("; ", reasons), 500), me.code());
        audit.record("ANSWER_KEY_REVISED", "VAULT_OBJECT", o.getObjectRef(), "as=" + me.roleList() + " set=" + setLabel + " revision=" + o.getRevisionNo()
                + " changes=" + changes.size());
        return view(o);
    }

    // ------------------------------------------------------------------ shared helpers

    VaultObject latestObject(Long versionId, VaultObjectType type, String setLabel) {
        return objects.findByPaperVersionIdAndObjectTypeOrderByRevisionNoDesc(versionId, type).stream()
                .filter(o -> o.getSetLabel().equals(setLabel)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_IN_VAULT", "No sealed " + type + " for set " + setLabel));
    }

    /** Decrypts a vault object and verifies both hashes. Plaintext is returned to the caller only in memory. */
    byte[] decrypt(VaultObject o) {
        KeyReference k = keyRefs.findById(o.getKeyReferenceId()).orElseThrow();
        if (!VaultJson.sha256(o.getCiphertext()).equals(o.getCiphertextSha256())) {
            integrityFailure(o, "ciphertext hash mismatch");
        }
        byte[] dek = null;
        try {
            dek = kms.unwrap(k.getKmsAlias(), k.getKmsKeyVersion(), k.getWrappedKey(), k.getKeyRef());
            byte[] plain = AesGcmCipher.decrypt(dek, o.getIv(), o.getCiphertext(), aad(o));
            if (!VaultJson.sha256(plain).equals(o.getPlaintextSha256())) integrityFailure(o, "plaintext hash mismatch");
            return plain;
        } catch (IntegrityException e) {
            integrityFailure(o, e.getMessage());
            return null;
        } finally {
            AesGcmCipher.wipe(dek);
        }
    }

    void requireExamOver(Paper p, PaperVersion v, StaffContext.Me me) {
        if (v.getStatus() != PaperStatus.RELEASED) {
            audit.record("ANSWER_KEY_ACCESS_BLOCKED", "PAPER_VERSION", v.getId(), "as=" + me.roleList() + " reason=not released");
            throw new ApiException(HttpStatus.FORBIDDEN, "ANSWER_KEY_SEALED", "Answer keys stay sealed until the paper has been released and the examination is over");
        }
        Instant end = examEnd(p, v);
        if (Instant.now().isBefore(end)) {
            audit.record("ANSWER_KEY_ACCESS_BLOCKED", "PAPER_VERSION", v.getId(), "as=" + me.roleList() + " reason=exam in progress");
            throw new ApiException(HttpStatus.FORBIDDEN, "EXAM_NOT_OVER", "Answer keys stay sealed until the last shift ends (" + end + ")");
        }
    }

    /** End of the last shift that received this version (from the distribution bundles), or release + duration. */
    Instant examEnd(Paper p, PaperVersion v) {
        Instant latestStart = null;
        for (KeyCeremony c : ceremonies.findByPaperVersionIdOrderByIdDesc(v.getId())) {
            if (c.getStatus() != CeremonyStatus.RELEASED) continue;
            Instant s = bundles.findByCeremonyIdOrderByIdAsc(c.getId()).stream().map(DistributionBundle::getShiftStartsAt)
                    .max(Comparator.naturalOrder()).orElse(null);
            if (s != null && (latestStart == null || s.isAfter(latestStart))) latestStart = s;
        }
        Instant base = latestStart != null ? latestStart : v.getReleasedAt() != null ? v.getReleasedAt() : Instant.now();
        return base.plusSeconds(v.getDurationMinutes() * 60L);
    }

    private VaultObject store(PaperVersion v, String set, VaultObjectType type, int revision, JsonNode doc, String reason, String actor) {
        boolean paper = type == VaultObjectType.QUESTION_PAPER;
        String alias = paper ? PAPER_KEY_ALIAS : ANSWER_KEY_ALIAS;
        String keyRef = Refs.prefixed("DEK", 10);
        KeyManagementService.DataKey dk = kms.generateDataKey(alias, keyRef);
        KeyReference k = new KeyReference();
        k.setKeyRef(keyRef);
        k.setPurpose(paper ? KeyPurpose.PAPER_DEK : KeyPurpose.ANSWER_KEY_DEK);
        k.setKmsAlias(alias);
        k.setKmsKeyVersion(dk.keyVersion());
        k.setWrappedKey(dk.wrapped());
        k.setStatus("ACTIVE");
        k.setCreatedAt(Instant.now());
        k = keyRefs.save(k);
        byte[] plain = VaultJson.bytes(doc);
        VaultObject o = new VaultObject();
        o.setObjectRef(Refs.prefixed(paper ? "VOP" : "VOK", 10));
        o.setCompartment(paper ? Compartment.PAPERS : Compartment.ANSWER_KEYS);
        o.setObjectType(type);
        o.setPaperVersionId(v.getId());
        o.setSetLabel(set);
        o.setRevisionNo(revision);
        o.setKeyReferenceId(k.getId());
        try {
            AesGcmCipher.Sealed s = AesGcmCipher.encrypt(dk.plaintext(), plain, aad(o));
            o.setIv(s.iv());
            o.setCiphertext(s.ciphertext());
        } finally {
            AesGcmCipher.wipe(dk.plaintext());
        }
        o.setPlaintextSha256(VaultJson.sha256(plain));
        o.setCiphertextSha256(VaultJson.sha256(o.getCiphertext()));
        AesGcmCipher.wipe(plain);
        o.setRevisionReason(reason);
        o.setCreatedBy(actor);
        o.setCreatedAt(Instant.now());
        o = objects.save(o);
        audit.record("VAULT_OBJECT_SEALED", "VAULT_OBJECT", o.getObjectRef(),
                "type=" + type + " set=" + set + " revision=" + revision + " keyRef=" + keyRef + " kms=" + alias + "/v" + dk.keyVersion());
        return o;
    }

    static String aad(VaultObject o) {
        return "noep-vault|" + o.getObjectRef() + "|pv=" + o.getPaperVersionId() + "|" + o.getObjectType() + "|" + o.getSetLabel() + "|r" + o.getRevisionNo();
    }

    private void integrityFailure(VaultObject o, String detail) {
        audit.record("VAULT_INTEGRITY_FAILURE", "VAULT_OBJECT", o.getObjectRef(), detail);
        throw new ApiException(HttpStatus.CONFLICT, "VAULT_INTEGRITY_FAILURE",
                "Vault object " + o.getObjectRef() + " failed integrity verification (" + detail + ")");
    }

    private ObjectView view(VaultObject o) {
        KeyReference k = keyRefs.findById(o.getKeyReferenceId()).orElseThrow();
        return new ObjectView(o.getObjectRef(), o.getCompartment().name(), o.getObjectType().name(), o.getSetLabel(), o.getRevisionNo(),
                k.getKeyRef(), k.getKmsAlias(), k.getKmsKeyVersion(), o.getCiphertext().length, o.getPlaintextSha256(),
                o.getCiphertextSha256(), o.getRevisionReason(), o.getCreatedBy(), o.getCreatedAt());
    }
}
