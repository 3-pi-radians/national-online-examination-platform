package org.noep.sa2.vault.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.noep.common.util.Hashing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Canonical JSON (sorted keys) for hashing and sealing, so the same content always yields the same hash. */
final class VaultJson {
    static final ObjectMapper CANONICAL = JsonMapper.builder()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private VaultJson() {}

    static String write(Object o) {
        try {
            if (o instanceof JsonNode n) return CANONICAL.writeValueAsString(CANONICAL.treeToValue(n, Object.class));
            return CANONICAL.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialisation failed", e);
        }
    }

    static byte[] bytes(Object o) {
        return write(o).getBytes(StandardCharsets.UTF_8);
    }

    static JsonNode read(String json) {
        try {
            return CANONICAL.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("Stored JSON is invalid", e);
        }
    }

    static JsonNode read(byte[] json) {
        try {
            return CANONICAL.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("Decrypted JSON is invalid", e);
        }
    }

    static String hash(Object o) {
        return Hashing.sha256Hex(write(o));
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
