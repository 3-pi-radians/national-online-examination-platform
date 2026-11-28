package org.noep.sa3.delivery.edge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.noep.common.audit.AuditService;
import org.noep.common.util.Refs;
import org.noep.sa3.delivery.api.PaperIntakeApi;
import org.noep.sa3.delivery.security.EdgeCrypto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Receives encrypted paper bundles and release keys from SA2 (contract sa3.paper-intake.v1) and keeps them at the
 * edge. A paper is decrypted only for a candidate session, and only once its shift has started.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BundleStore implements PaperIntakeApi {

    public static final String RECEIVED = "RECEIVED", REJECTED = "REJECTED", KEY_HELD = "KEY_HELD";

    private final PaperBundleRepository bundles;
    private final ReleaseKeyRecordRepository keys;
    private final EdgeCrypto crypto;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Map<String, Set<String>> questionKeysByBundle = new ConcurrentHashMap<>();

    /** A paper that may be shown: plaintext JSON plus the bundle it came from. */
    public record ReleasedPaper(PaperBundle bundle, JsonNode paper, Set<String> questionKeys) {}

    @Override
    @Transactional
    public BundleReceipt receiveBundle(Bundle b) {
        Optional<PaperBundle> existing = bundles.findByBundleRef(b.bundleRef());
        if (existing.isPresent()) {
            PaperBundle e = existing.get();
            return new BundleReceipt(e.getBundleRef(), true, !REJECTED.equals(e.getStatus()), "SA3-" + e.getId(), e.getReceivedAt(),
                    "already held (" + e.getStatus() + ")");
        }
        boolean ok = b.ciphertext() != null && EdgeCrypto.sha256(b.ciphertext()).equals(b.ciphertextSha256());
        PaperBundle p = new PaperBundle();
        p.setBundleRef(b.bundleRef());
        p.setCeremonyRef(b.ceremonyRef());
        p.setExamCode(b.examCode());
        p.setPaperRef(b.paperRef());
        p.setPaperVersion(b.paperVersion());
        p.setSetLabel(b.setLabel());
        p.setCentreCity(b.centreCity());
        p.setShiftCode(b.shiftCode());
        p.setShiftStartsAt(b.shiftStartsAt());
        p.setReleaseNotBefore(b.releaseNotBefore());
        p.setIv(b.iv());
        p.setCiphertext(b.ciphertext() == null ? new byte[0] : b.ciphertext());
        p.setCiphertextSha256(b.ciphertextSha256());
        p.setAad(b.aad());
        p.setManifestJson(b.manifestJson());
        p.setStatus(ok ? RECEIVED : REJECTED);
        p.setIntegrityDetail(ok ? "SHA-256 verified on receipt" : "SHA-256 mismatch: bundle rejected");
        p.setReceivedAt(Instant.now());
        p = bundles.save(p);
        audit.recordAs("SYSTEM", "SA2", ok ? "CBT_BUNDLE_RECEIVED" : "CBT_BUNDLE_REJECTED", "BUNDLE", b.bundleRef(),
                b.examCode() + " " + b.centreCity() + " " + b.shiftCode());
        return new BundleReceipt(b.bundleRef(), true, ok, Refs.prefixed("SA3RCV", 10), p.getReceivedAt(), p.getIntegrityDetail());
    }

    @Override
    @Transactional
    public KeyReceipt receiveReleaseKey(ReleaseKey k) {
        boolean keyOk = k.key() != null && EdgeCrypto.sha256(k.key()).equals(k.keySha256());
        List<BundleCheck> checks = new ArrayList<>();
        for (String ref : k.bundleRefs()) {
            PaperBundle b = bundles.findByBundleRef(ref).orElse(null);
            if (b == null || REJECTED.equals(b.getStatus())) {
                checks.add(new BundleCheck(ref, false, b == null ? "bundle not held at the edge" : "bundle failed its integrity check"));
                continue;
            }
            try {
                byte[] plain = EdgeCrypto.decrypt(k.key(), b.getIv(), b.getCiphertext(), b.getAad());
                checks.add(new BundleCheck(ref, true, "decrypted " + plain.length + " bytes"));
                Arrays.fill(plain, (byte) 0);
            } catch (SecurityException e) {
                checks.add(new BundleCheck(ref, false, e.getMessage()));
            }
        }
        boolean accepted = keyOk && !checks.isEmpty() && checks.stream().allMatch(BundleCheck::decrypted);
        if (accepted) {
            EdgeCrypto.Sealed w = crypto.wrap(k.key(), "release-key|" + k.ceremonyRef());
            ReleaseKeyRecord r = keys.findById(k.ceremonyRef()).orElseGet(ReleaseKeyRecord::new);
            r.setCeremonyRef(k.ceremonyRef());
            r.setKeySha256(k.keySha256());
            r.setWrappedIv(w.iv());
            r.setWrappedKey(w.ciphertext());
            r.setReceivedAt(Instant.now());
            keys.save(r);
            for (String ref : k.bundleRefs()) {
                bundles.findByBundleRef(ref).ifPresent(b -> { b.setStatus(KEY_HELD); b.setKeyReceivedAt(Instant.now()); });
            }
        }
        audit.recordAs("SYSTEM", "SA2", accepted ? "CBT_RELEASE_KEY_ACCEPTED" : "CBT_RELEASE_KEY_REJECTED", "KEY_CEREMONY",
                k.ceremonyRef(), "bundles=" + checks.size());
        return new KeyReceipt(k.ceremonyRef(), accepted, checks, Instant.now());
    }

    /** The bundle for an exam / city / shift, newest first (empty if none received). */
    @Transactional(readOnly = true)
    public Optional<PaperBundle> bundleFor(String examCode, String city, String shiftCode) {
        return bundles.findByExamCodeAndCentreCityIgnoreCaseAndShiftCodeOrderByIdDesc(examCode, city, shiftCode).stream()
                .filter(b -> !REJECTED.equals(b.getStatus())).findFirst();
    }

    /** Why the paper is not yet available, or null when it may be shown now. */
    public String unavailableReason(Optional<PaperBundle> b, Instant now) {
        if (b.isEmpty()) return "The question paper has not reached this centre yet";
        if (!KEY_HELD.equals(b.get().getStatus())) return "The question paper is held encrypted; its release key has not been issued yet";
        if (now.isBefore(b.get().getShiftStartsAt())) return "The question paper is released at the scheduled start time";
        return null;
    }

    /** Decrypts a bundle for display. Callers must have checked {@link #unavailableReason}. */
    @Transactional(readOnly = true)
    public ReleasedPaper open(String bundleRef, Instant now) {
        PaperBundle b = bundles.findByBundleRef(bundleRef).orElseThrow();
        String why = unavailableReason(Optional.of(b), now);
        if (why != null) throw new IllegalStateException(why);
        ReleaseKeyRecord r = keys.findById(b.getCeremonyRef()).orElseThrow();
        byte[] key = crypto.unwrap(new EdgeCrypto.Sealed(r.getWrappedIv(), r.getWrappedKey()), "release-key|" + b.getCeremonyRef());
        try {
            byte[] plain = EdgeCrypto.decrypt(key, b.getIv(), b.getCiphertext(), b.getAad());
            JsonNode paper = json.readTree(new String(plain, StandardCharsets.UTF_8));
            Set<String> qk = questionKeysByBundle.computeIfAbsent(bundleRef, x -> questionKeys(paper));
            return new ReleasedPaper(b, paper, qk);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Paper could not be read", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public static String questionKey(String section, int q) {
        return section + "-" + q;
    }

    static Set<String> questionKeys(JsonNode paper) {
        Set<String> s = new LinkedHashSet<>();
        for (JsonNode sec : paper.path("sections")) {
            for (JsonNode q : sec.path("questions")) s.add(questionKey(sec.path("code").asText(), q.path("q").asInt()));
        }
        return s;
    }

    public JsonNode manifest(PaperBundle b) {
        try {
            return json.readTree(b.getManifestJson());
        } catch (java.io.IOException e) {
            return json.createObjectNode();
        }
    }
}
