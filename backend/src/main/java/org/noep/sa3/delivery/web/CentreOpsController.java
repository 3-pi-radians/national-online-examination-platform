package org.noep.sa3.delivery.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.sa1.allocation.api.AdmitCardApi;
import org.noep.sa3.delivery.cloud.NationalReportService;
import org.noep.sa3.delivery.cloud.NationalStore;
import org.noep.sa3.delivery.edge.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Invigilator and administrator API for exam delivery. */
@Tag(name = "SA3 – centre operations and delivery administration")
@RestController
@RequestMapping("/api/admin/cbt")
@RequiredArgsConstructor
public class CentreOpsController {

    private final CentreAccess access;
    private final CheckinService checkins;
    private final MonitoringService monitoring;
    private final SessionService sessions;
    private final EdgeNodeService nodes;
    private final EdgeSyncService sync;
    private final DeliveryConfigService rules;
    private final DeliveryOverviewService overview;
    private final NationalReportService national;
    private final NationalStore nationalStore;
    @Value("${noep.mock.enabled:false}")
    private boolean devControls;

    public record LookupRequest(String admitCard, String centreCode) {}

    public record IncidentRequest(String centreCode, String sessionRef, String kind, String description) {}

    public record Resolution(String resolution) {}

    public record LinkRequest(boolean up) {}

    public record ExtraTime(int minutes, String reason) {}

    public record RulesRequest(int reportingOpensMinutes, int lateEntryMinutes, boolean proctoringEnabled) {}

    // ------------------------------------------------------------ invigilator
    @PreAuthorize("hasAuthority('PERM_CBT_INVIGILATE') or hasAuthority('PERM_CBT_MANAGE')")
    @GetMapping("/centres")
    public Map<String, Object> centres() {
        return Map.of("centres", access.visibleCentres(), "manager", access.manager(), "devControls", devControls);
    }

    @PreAuthorize("hasAuthority('PERM_CBT_INVIGILATE') or hasAuthority('PERM_CBT_MANAGE')")
    @GetMapping("/centres/{centre}/dashboard")
    public MonitoringService.Dashboard dashboard(@PathVariable String centre, @RequestParam(required = false) String exam) {
        return monitoring.dashboard(centre, exam);
    }

    @PreAuthorize("hasAuthority('PERM_CBT_INVIGILATE') or hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/checkin/lookup")
    public CheckinService.Lookup lookup(@RequestBody LookupRequest r) {
        return checkins.lookup(r.admitCard(), r.centreCode());
    }

    @PreAuthorize("hasAuthority('PERM_CBT_INVIGILATE') or hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/checkin")
    public Map<String, Object> checkIn(@RequestBody CheckinService.CheckinRequest r) {
        return checkins.checkIn(r);
    }

    @PreAuthorize("hasAuthority('PERM_CBT_INVIGILATE') or hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/incidents")
    public MonitoringService.IncidentView report(@RequestBody IncidentRequest r) {
        return monitoring.report(r.centreCode(), r.sessionRef(), r.kind(), r.description());
    }

    @PreAuthorize("hasAuthority('PERM_CBT_INVIGILATE') or hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/incidents/{id}/resolve")
    public Map<String, String> resolve(@PathVariable Long id, @RequestBody Resolution r) {
        monitoring.resolve(id, r.resolution());
        return Map.of("status", "RESOLVED");
    }

    /** Development control: simulate the centre's internet link going down or coming back. */
    @PreAuthorize("hasAuthority('PERM_CBT_INVIGILATE') or hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/centres/{centre}/link")
    public Map<String, Object> link(@PathVariable String centre, @RequestBody LinkRequest r) {
        if (!devControls) throw ApiException.forbidden("Link simulation is available only in development mode");
        access.require(centre);
        String city = access.visibleCentres().stream().filter(c -> c.centreCode().equals(centre)).map(AdmitCardApi.Centre::city).findFirst()
                .orElseThrow(() -> ApiException.notFound("Centre"));
        nodes.setLink(centre, city, r.up());
        EdgeSyncService.SyncResult res = r.up() ? sync.syncAll() : null;
        return Map.of("cloudLinkUp", r.up(), "synced", res == null ? Map.of() : Map.of("events", res.events(), "submissions", res.submissions()));
    }

    // ------------------------------------------------------------ administrator
    @PreAuthorize("hasAuthority('PERM_CBT_MANAGE')")
    @GetMapping("/overview")
    public DeliveryOverviewService.Overview overview() {
        return overview.overview();
    }

    @PreAuthorize("hasAuthority('PERM_CBT_MANAGE')")
    @GetMapping("/national/submissions")
    public List<NationalReportService.SubmissionRow> submissions() {
        return national.submissions();
    }

    @PreAuthorize("hasAuthority('PERM_CBT_MANAGE')")
    @PutMapping("/exams/{exam}/rules")
    public DeliveryConfigService.Rules rules(@PathVariable String exam, @RequestBody RulesRequest r) {
        return rules.update(exam, r.reportingOpensMinutes(), r.lateEntryMinutes(), r.proctoringEnabled());
    }

    @PreAuthorize("hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/sync")
    public EdgeSyncService.SyncResult syncNow() {
        EdgeSyncService.SyncResult r = sync.syncAll();
        nationalStore.retrySa4();
        return r;
    }

    @PreAuthorize("hasAuthority('PERM_CBT_MANAGE')")
    @PostMapping("/sessions/{ref}/extra-time")
    public Map<String, String> extraTime(@PathVariable String ref, @RequestBody ExtraTime r) {
        sessions.grantExtraTime(ref, r.minutes(), r.reason());
        return Map.of("status", "GRANTED");
    }
}
