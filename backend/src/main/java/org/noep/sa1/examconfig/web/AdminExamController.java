package org.noep.sa1.examconfig.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.noep.common.security.CurrentPrincipal;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.web.ExamDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Admin – examination configuration")
@RestController
@RequestMapping("/api/admin/exams")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('PERM_EXAM_MANAGE')")
public class AdminExamController {

    private final ExamConfigService service;

    @GetMapping
    public List<ExamView> list() {
        return service.allForAdmin();
    }

    @GetMapping("/{id}")
    public ExamView get(@PathVariable Long id) {
        return service.adminView(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExamView create(@Valid @RequestBody ExamUpsertRequest req) {
        return service.create(req);
    }

    @PutMapping("/{id}")
    public ExamView update(@PathVariable Long id, @Valid @RequestBody ExamUpsertRequest req) {
        return service.update(id, req);
    }

    @PostMapping("/{id}/publish")
    public ExamView publish(@PathVariable Long id) {
        return service.setPublished(id, true);
    }

    @PostMapping("/{id}/unpublish")
    public ExamView unpublish(@PathVariable Long id) {
        return service.setPublished(id, false);
    }

    @Operation(summary = "Configure the papers / subjects candidates choose from (e.g. GATE CS, ME, CE)")
    @PutMapping("/{id}/papers")
    public ExamView papers(@PathVariable Long id, @Valid @RequestBody PaperConfigRequest req) {
        return service.configurePapers(id, req);
    }

    @Operation(summary = "Configure exam stages and shifts (dates, start times, duration)")
    @PutMapping("/{id}/shifts")
    public ExamView shifts(@PathVariable Long id, @Valid @RequestBody ShiftConfigRequest req) {
        return service.configureShifts(id, req);
    }

    @GetMapping("/{id}/rule-versions")
    public List<RuleVersionView> ruleVersions(@PathVariable Long id) {
        return service.ruleVersions(id);
    }

    @Operation(summary = "Add a new (immutable) eligibility rule version; optionally activate it")
    @PostMapping("/{id}/rule-versions")
    @ResponseStatus(HttpStatus.CREATED)
    public RuleVersionView addRuleVersion(@PathVariable Long id, @Valid @RequestBody NewRuleVersionRequest req) {
        return service.addRuleVersion(id, req.rulesJson(), req.activate(), CurrentPrincipal.require().displayName());
    }

    @PostMapping("/{id}/rule-versions/{versionId}/activate")
    public RuleVersionView activate(@PathVariable Long id, @PathVariable Long versionId) {
        return service.activate(id, versionId);
    }
}
