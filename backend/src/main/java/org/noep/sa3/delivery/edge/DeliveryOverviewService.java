package org.noep.sa3.delivery.edge;

import lombok.RequiredArgsConstructor;
import org.noep.sa1.allocation.api.AdmitCardApi;
import org.noep.sa1.examconfig.api.ExamCatalogApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/** Administrator view: delivery rules per exam, edge servers, papers held, sessions and synchronisation. */
@Service
@RequiredArgsConstructor
public class DeliveryOverviewService {

    private final ExamCatalogApi catalog;
    private final AdmitCardApi sa1;
    private final DeliveryConfigService rules;
    private final EdgeNodeRepository nodes;
    private final PaperBundleRepository bundles;
    private final ExamSessionRepository sessions;
    private final AnswerEventRepository events;
    private final SnapshotRepository snapshots;
    private final SessionService sessionService;

    public record ExamRow(String examCode, String examName, List<ExamCatalogApi.Shift> shifts, DeliveryConfigService.Rules rules,
                          Map<String, Long> sessions) {}

    public record NodeRow(String centreCode, String name, String city, boolean cloudLinkUp, Instant lastSyncAt, String lastSyncError,
                          long pendingEvents, long pendingSubmissions, long sessions) {}

    public record BundleRow(String bundleRef, String examCode, String paperRef, int paperVersion, String setLabel, String city, String shiftCode,
                            Instant shiftStartsAt, String status, String integrityDetail, Instant receivedAt, Instant keyReceivedAt) {}

    public record Overview(List<ExamRow> exams, List<NodeRow> centres, List<BundleRow> bundles, long pendingEvents, long pendingSubmissions,
                           Instant serverNow) {}

    @Transactional(readOnly = true)
    public Overview overview() {
        Instant now = Instant.now();
        List<ExamSession> all = sessions.findAll();
        Map<String, Map<String, Long>> byExam = new HashMap<>();
        for (ExamSession s : all) byExam.computeIfAbsent(s.getExamCode(), k -> new TreeMap<>()).merge(sessionService.displayStatus(s, now), 1L, Long::sum);
        List<ExamRow> exams = catalog.exportAll().stream().filter(e -> !e.shifts().isEmpty())
                .map(e -> new ExamRow(e.examCode(), e.examName(), e.shifts(), rules.rules(e.examCode()), byExam.getOrDefault(e.examCode(), Map.of())))
                .sorted(Comparator.comparing(ExamRow::examCode)).toList();
        Map<String, Long> pendingEv = new HashMap<>(), pendingSub = new HashMap<>(), count = new HashMap<>();
        for (ExamSession s : all) {
            count.merge(s.getCentreCode(), 1L, Long::sum);
            pendingEv.merge(s.getCentreCode(), events.countBySessionIdAndCloudSyncedAtIsNull(s.getId()), Long::sum);
            if (snapshots.findBySessionId(s.getId()).map(x -> x.getCloudSyncedAt() == null).orElse(false)) pendingSub.merge(s.getCentreCode(), 1L, Long::sum);
        }
        Map<String, EdgeNode> ns = new HashMap<>();
        nodes.findAll().forEach(n -> ns.put(n.getCentreCode(), n));
        List<NodeRow> centres = sa1.centres().stream().filter(c -> "ACTIVE".equals(c.status()) || ns.containsKey(c.centreCode())).map(c -> {
            EdgeNode n = ns.get(c.centreCode());
            return new NodeRow(c.centreCode(), c.name(), c.city(), n == null || n.isCloudLinkUp(), n == null ? null : n.getLastSyncAt(),
                    n == null ? null : n.getLastSyncError(), pendingEv.getOrDefault(c.centreCode(), 0L), pendingSub.getOrDefault(c.centreCode(), 0L),
                    count.getOrDefault(c.centreCode(), 0L));
        }).toList();
        List<BundleRow> bs = bundles.findAllByOrderByIdDesc().stream().limit(200).map(b -> new BundleRow(b.getBundleRef(), b.getExamCode(),
                b.getPaperRef(), b.getPaperVersion(), b.getSetLabel(), b.getCentreCity(), b.getShiftCode(), b.getShiftStartsAt(), b.getStatus(),
                b.getIntegrityDetail(), b.getReceivedAt(), b.getKeyReceivedAt())).toList();
        return new Overview(exams, centres, bs, events.countByCloudSyncedAtIsNull(), snapshots.countByCloudSyncedAtIsNull(), now);
    }
}
