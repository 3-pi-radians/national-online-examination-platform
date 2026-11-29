package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Refs;
import org.noep.sa2.vault.data.*;
import org.noep.sa2.vault.domain.Permissions;
import org.noep.sa2.vault.security.AesGcmCipher;
import org.noep.sa2.vault.security.EvaluationPlatformGateway;
import org.noep.sa2.vault.security.KeyManagementService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Controlled transfer of sealed answer keys, model answers, rubrics and marking schemes to SA4 (evaluation),
 * permitted only after release and the end of the last shift. The package is encrypted under a one-time key
 * wrapped for SA4's transport key; revised keys (after challenges) are exported as new revisions.
 */
@Service
@RequiredArgsConstructor
public class AnswerKeyExportService {

    private final PaperRepository papers;
    private final PaperVersionRepository versions;
    private final AnswerKeyExportRepository exports;
    private final VaultObjectRepository objects;
    private final VaultService vault;
    private final PaperService paperService;
    private final QuestionService questionService;
    private final KeyManagementService kms;
    private final EvaluationPlatformGateway sa4;
    private final StaffContext ctx;
    private final AuditService audit;

    public record ExportView(String exportRef, Long paperVersionId, String paperRef, int revisionNo, String packageSha256,
                             String status, String receiverRef, String exportedBy, Instant exportedAt) {}

    @Transactional
    public ExportView export(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.ANSWER_KEY_EXPORT);
        PaperVersion v = paperService.lockInScope(versionId, me);
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        vault.requireExamOver(p, v, me);
        List<String> sets = paperService.setLabels(v);
        int revision = 0;
        ObjectNode pkg = VaultJson.CANONICAL.createObjectNode();
        String exportRef = Refs.prefixed("AKX", 10);
        pkg.put("contract", EvaluationPlatformGateway.CONTRACT_VERSION);
        pkg.put("exportRef", exportRef);
        pkg.put("examCode", p.getExamCode());
        pkg.put("paperRef", p.getPaperRef());
        pkg.put("paperCode", p.getPaperCode());
        pkg.put("paperVersion", v.getVersionNo());
        pkg.put("contentHash", v.getContentHash());
        ArrayNode setDocs = pkg.putArray("sets");
        for (String set : sets) {
            VaultObject o = vault.latestObject(v.getId(), VaultObjectType.ANSWER_KEY, set);
            revision = Math.max(revision, o.getRevisionNo());
            byte[] plain = vault.decrypt(o);
            setDocs.add(VaultJson.read(plain));
            AesGcmCipher.wipe(plain);
        }
        pkg.put("revision", revision);
        // the question papers travel with the keys so that candidates can review questions when keys are published
        ArrayNode paperDocs = pkg.putArray("papers");
        for (String set : sets) {
            byte[] paper = vault.decrypt(vault.latestObject(v.getId(), VaultObjectType.QUESTION_PAPER, set));
            paperDocs.add(VaultJson.read(paper));
            AesGcmCipher.wipe(paper);
        }
        final int rev = revision;
        if (exports.findByPaperVersionIdOrderByRevisionNoAsc(v.getId()).stream()
                .anyMatch(e -> e.getRevisionNo() == rev && !"REJECTED".equals(e.getStatus()))) {
            throw ApiException.conflict("ALREADY_EXPORTED", "Answer-key revision " + rev + " has already been exported; revise the key to export again");
        }
        byte[] plain = VaultJson.bytes(pkg);
        KeyManagementService.DataKey dk = kms.generateDataKey(EvaluationPlatformGateway.SA4_TRANSPORT_KEY_ALIAS, exportRef);
        String aad = "noep-answer-key-export|" + exportRef + "|" + p.getPaperRef() + "|v" + v.getVersionNo() + "|r" + rev;
        AesGcmCipher.Sealed sealed;
        try {
            sealed = AesGcmCipher.encrypt(dk.plaintext(), plain, aad);
        } finally {
            AesGcmCipher.wipe(dk.plaintext());
            AesGcmCipher.wipe(plain);
        }
        String sha = VaultJson.sha256(sealed.ciphertext());
        EvaluationPlatformGateway.ExportReceipt r = sa4.deliver(new EvaluationPlatformGateway.AnswerKeyPackage(exportRef, p.getExamCode(),
                p.getPaperRef(), v.getVersionNo(), rev, sealed.iv(), sealed.ciphertext(), aad, dk.wrapped(), dk.keyVersion(), sha));
        AnswerKeyExport e = new AnswerKeyExport();
        e.setExportRef(exportRef);
        e.setPaperVersionId(v.getId());
        e.setRevisionNo(rev);
        e.setPackageSha256(sha);
        e.setStatus(r.accepted() ? "ACKNOWLEDGED" : "REJECTED");
        e.setReceiverRef(r.receiverRef());
        e.setExportedBy(me.id());
        e.setExportedAt(Instant.now());
        exports.save(e);
        audit.record("ANSWER_KEY_EXPORTED", "PAPER_VERSION", v.getId(), "as=" + me.roleList() + " export=" + exportRef + " revision=" + rev
                + " sets=" + sets.size() + " receiver=SA4 accepted=" + r.accepted());
        return view(e, p);
    }

    @Transactional(readOnly = true)
    public List<ExportView> list(Long versionId) {
        StaffContext.Me me = ctx.require(Permissions.ANSWER_KEY_EXPORT);
        PaperVersion v = versions.findById(versionId).orElseThrow(() -> ApiException.notFound("Paper version"));
        Paper p = papers.findById(v.getPaperId()).orElseThrow();
        ctx.requireExamBody(me, p.getExamBodyCode());
        return exports.findByPaperVersionIdOrderByRevisionNoAsc(versionId).stream().map(e -> view(e, p)).toList();
    }

    private ExportView view(AnswerKeyExport e, Paper p) {
        return new ExportView(e.getExportRef(), e.getPaperVersionId(), p.getPaperRef(), e.getRevisionNo(), e.getPackageSha256(), e.getStatus(),
                e.getReceiverRef(), questionService.name(new HashMap<>(), e.getExportedBy()), e.getExportedAt());
    }
}
