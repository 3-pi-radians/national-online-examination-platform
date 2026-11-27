package org.noep.sa2.vault.web;

import org.noep.sa2.vault.workflow.StaffOnboardingService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;

final class Files {
    private Files() {}

    static ResponseEntity<byte[]> download(StaffOnboardingService.Document d) {
        return download(d.fileName(), d.contentType(), d.content());
    }

    static ResponseEntity<byte[]> download(String fileName, String contentType, byte[] content) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(contentType))
                .body(content);
    }
}
