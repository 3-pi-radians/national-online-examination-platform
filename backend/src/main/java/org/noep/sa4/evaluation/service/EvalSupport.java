package org.noep.sa4.evaluation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.security.AuthPrincipal;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa1.candidate.api.CandidateDirectoryApi;
import org.noep.sa4.evaluation.data.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;

/** Shared helpers for SA4: the acting user, exam scopes, histories, notifications and JSON. */
@Component
@RequiredArgsConstructor
public class EvalSupport {

    public static final ObjectMapper JSON = JsonMapper.builder().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true).build();
    public static final Set<String> DOC_TYPES = Set.of("application/pdf", "image/png", "image/jpeg");
    public static final int MAX_DOC_BYTES = 2 * 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final EventRepository events;
    private final CandidateDirectoryApi candidates;
    private final AuditService audit;

    public String actor() {
        return CurrentPrincipal.optional().map(AuthPrincipal::displayName).orElse("SYSTEM");
    }

    public boolean has(String perm) {
        return CurrentPrincipal.optional().map(p -> p.authorities().contains("PERM_" + perm)).orElse(false);
    }

    public boolean superAdmin() {
        return CurrentPrincipal.optional().map(p -> p.authorities().contains("ROLE_ADMIN_SUPER_ADMIN")).orElse(false);
    }

    /** Examinations a team member may work on ('*' = all); administrators with EVAL_MANAGE see everything. */
    public boolean inScope(String username, String examCode) {
        List<String> s = jdbc.queryForList("select exam_code from ev_scope where username = ?", String.class, username);
        return s.contains("*") || s.contains(examCode);
    }

    public void requireScope(String examCode) {
        if (has("EVAL_MANAGE")) return;
        if (!inScope(actor(), examCode)) throw ApiException.forbidden("You are not assigned to examination " + examCode);
    }

    public void event(String type, Long id, String action, String note, boolean visibleToCandidate) {
        Event e = new Event();
        e.setEntityType(type);
        e.setEntityId(id);
        e.setActor(actor());
        e.setAction(action);
        e.setNote(note);
        e.setPublicNote(visibleToCandidate);
        e.setAt(Instant.now());
        events.save(e);
    }

    public void audit(String action, String entityType, Object entityId, String details) {
        audit.record(action, entityType, entityId, details);
    }

    public void notifyCandidate(Long candidateId, String subject, String body) {
        if (candidateId != null) candidates.notify(candidateId, subject, body);
    }

    public JsonNode read(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("Invalid stored JSON", e);
        }
    }

    public String write(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public record Upload(String name, String type, byte[] content, String sha256) {}

    /** Validates an optional base64 document (PDF, PNG or JPEG up to 2 MB). */
    public Upload upload(String name, String type, String base64) {
        if (base64 == null || base64.isBlank()) return null;
        if (!DOC_TYPES.contains(type)) throw ApiException.badRequest("DOC_TYPE", "Attach a PDF, PNG or JPEG file");
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("DOC_INVALID", "The attachment could not be read");
        }
        if (bytes.length == 0 || bytes.length > MAX_DOC_BYTES) throw ApiException.badRequest("DOC_SIZE", "Attachments must be up to 2 MB");
        boolean pdf = bytes.length > 4 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F';
        boolean png = bytes.length > 4 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
        boolean jpg = bytes.length > 3 && (bytes[0] & 0xff) == 0xFF && (bytes[1] & 0xff) == 0xD8;
        if (!(pdf && type.equals("application/pdf") || png && type.equals("image/png") || jpg && type.equals("image/jpeg"))) {
            throw ApiException.badRequest("DOC_CONTENT", "The file content does not match its type");
        }
        String safe = name == null ? "document" : name.replaceAll("[^A-Za-z0-9._ -]", "_");
        return new Upload(safe.substring(0, Math.min(150, safe.length())), type, bytes, org.noep.common.util.Hashing.sha256Hex(Base64.getEncoder().encodeToString(bytes)));
    }
}
