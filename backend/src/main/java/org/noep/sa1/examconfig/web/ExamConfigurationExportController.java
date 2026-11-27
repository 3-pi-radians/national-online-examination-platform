package org.noep.sa1.examconfig.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.sa1.examconfig.api.ExamCatalogApi;
import org.noep.sa1.examconfig.api.ExamCatalogApi.ExamConfigurationExport;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** HTTP form of the SA1 → SA2 exam-configuration contract (for an SA2 deployed separately). */
@Tag(name = "Integration – SA1 exam configuration export")
@RestController
@RequestMapping("/api/integration/sa1/exam-configurations")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('PERM_EXAM_MANAGE') or hasAuthority('PERM_SA2_EXAM_CONFIG_SYNC')")
public class ExamConfigurationExportController {

    private final ExamCatalogApi catalog;

    @Operation(summary = "All exam configurations (contract " + ExamCatalogApi.CONTRACT_VERSION + ")")
    @GetMapping
    public List<ExamConfigurationExport> all() {
        return catalog.exportAll();
    }

    @GetMapping("/{code}")
    public ExamConfigurationExport one(@PathVariable String code) {
        return catalog.export(code).orElseThrow(() -> ApiException.notFound("Examination"));
    }
}
