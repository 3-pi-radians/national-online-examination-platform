package org.noep.seed;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** DEVELOPMENT ONLY: creates a practice CBT drill (see {@link CbtDrillService}). Absent when mocks are disabled. */
@Tag(name = "Development – practice drill")
@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "noep.mock.enabled", havingValue = "true")
public class CbtDrillController {

    private final CbtDrillService drills;

    public record DrillRequest(Integer startsInMinutes, Integer durationMinutes) {}

    @PreAuthorize("hasAuthority('PERM_EVAL_MANAGE')")
    @PostMapping("/api/admin/eval/dev/export-key")
    public Map<String, Object> exportKey(@RequestParam String exam) {
        return drills.exportAnswerKey(exam);
    }

    @PreAuthorize("hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/api/admin/cbt/dev/drill")
    public Map<String, Object> drill(@RequestBody(required = false) DrillRequest r) {
        return drills.createDrill(r == null || r.startsInMinutes() == null ? 4 : r.startsInMinutes(),
                r == null || r.durationMinutes() == null ? 20 : r.durationMinutes());
    }
}
