package org.noep.sa4.evaluation.service;

import lombok.RequiredArgsConstructor;
import org.noep.sa4.evaluation.data.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

/** Dashboards and reports (read side). */
@Service
@RequiredArgsConstructor
public class ReportService {

    private final AnswerSheetRepository sheets;
    private final AssignmentRepository assignments;
    private final ChallengeRepository challenges;
    private final GrievanceRepository grievances;
    private final ResultVersionRepository versions;
    private final ResultEntryRepository entries;
    private final CutoffRepository cutoffs;
    private final ItemRepository items;
    private final MarkHistoryRepository history;
    private final EvalSupport support;

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard() {
        List<AnswerSheet> all = sheets.findAll();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("examinations", all.stream().map(AnswerSheet::getExamCode).distinct().count());
        m.put("sheetsReceived", all.size());
        m.put("awaitingKey", all.stream().filter(s -> EvaluationEngine.AWAITING_KEY.equals(s.getStatus())).count());
        m.put("pendingEvaluation", all.stream().filter(s -> EvaluationEngine.AWAITING_EVALUATION.equals(s.getStatus())).count());
        m.put("evaluated", all.stream().filter(s -> EvaluationEngine.EVALUATED.equals(s.getStatus())).count());
        m.put("invalid", all.stream().filter(s -> EvaluationEngine.INVALID.equals(s.getStatus())).count());
        m.put("awaitingModeration", assignments.findByStatusOrderBySubmittedAtAsc("SUBMITTED").size());
        m.put("pendingChallenges", challenges.countByStatusIn(List.of("SUBMITTED", "ASSIGNED", "RECOMMENDED_ACCEPT", "RECOMMENDED_REJECT")));
        m.put("resultsAwaitingPublication", versions.findAll().stream().filter(v -> Set.of("DRAFT", "APPROVED").contains(v.getStatus())).count());
        m.put("grievances", grievances.count());
        m.put("pendingGrievances", grievances.countByStatusIn(List.of("SUBMITTED", "UNDER_REVIEW", "INFO_REQUIRED")));
        List<Map<String, Object>> exams = new ArrayList<>();
        all.stream().collect(Collectors.groupingBy(AnswerSheet::getExamCode, TreeMap::new, Collectors.toList())).forEach((exam, list) -> {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("examCode", exam);
            e.put("sheets", list.size());
            e.put("byStatus", list.stream().collect(Collectors.groupingBy(AnswerSheet::getStatus, TreeMap::new, Collectors.counting())));
            e.put("published", versions.findByExamCodeOrderByVersionNoDesc(exam).stream().filter(v -> "PUBLISHED".equals(v.getStatus()))
                    .map(ResultVersion::getVersionNo).findFirst().orElse(null));
            exams.add(e);
        });
        m.put("exams", exams);
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> evaluatorDashboard() {
        String me = support.actor();
        List<Assignment> mine = assignments.findByEvaluatorOrderByAssignedAtDesc(me).stream().filter(a -> !"REASSIGNED".equals(a.getStatus())).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("assigned", mine.size());
        m.put("pending", mine.stream().filter(a -> "ASSIGNED".equals(a.getStatus())).count());
        m.put("submitted", mine.stream().filter(a -> "SUBMITTED".equals(a.getStatus())).count());
        m.put("completed", mine.stream().filter(a -> "FINAL".equals(a.getStatus())).count());
        m.put("nextDeadline", mine.stream().filter(a -> "ASSIGNED".equals(a.getStatus()) && a.getDeadline() != null).map(Assignment::getDeadline).min(Comparator.naturalOrder()).orElse(null));
        return m;
    }

    /** Sheets of an exam with their evaluation status and marks (evaluation and candidate score report). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> sheets(String exam) {
        return sheets.findByExamCodeOrderByIdAsc(exam).stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sheetRef", s.getSheetRef());
            m.put("sessionRef", s.getSessionRef());
            m.put("neid", s.getNeid());
            m.put("centre", s.getCentreCode());
            m.put("shift", s.getShiftCode());
            m.put("paper", s.getPaperRef() + " v" + s.getPaperVersion() + " set " + s.getSetLabel());
            m.put("status", s.getStatus());
            m.put("problem", s.getProblem());
            m.put("answered", s.getAnswered());
            m.put("objective", s.getObjectiveTotal());
            m.put("manual", s.getManualTotal());
            m.put("raw", s.getRawTotal());
            m.put("max", s.getMaxTotal());
            m.put("receivedAt", s.getReceivedAt());
            m.put("evaluator", assignments.findBySheetIdOrderByIdDesc(s.getId()).stream().filter(a -> !"REASSIGNED".equals(a.getStatus()))
                    .map(a -> a.getEvaluator() + " (" + a.getStatus().toLowerCase() + ")").findFirst().orElse(null));
            return m;
        }).toList();
    }

    /** One sheet with every question record and the full marks history (evaluation administrators and moderators). */
    @Transactional(readOnly = true)
    public Map<String, Object> sheetDetail(String sheetRef) {
        AnswerSheet s = sheets.findBySheetRef(sheetRef).orElseThrow(() -> org.noep.common.error.ApiException.notFound("Answer sheet"));
        support.requireScope(s.getExamCode());
        Map<Long, String> keyOf = new HashMap<>();
        List<Map<String, Object>> its = items.findBySheetIdOrderByIdAsc(s.getId()).stream().map(i -> {
            keyOf.put(i.getId(), i.getQuestionKey());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("questionKey", i.getQuestionKey());
            m.put("section", i.getSectionCode());
            m.put("type", i.getQType());
            m.put("mode", i.getMode());
            m.put("answer", i.getAnswerJson() == null ? null : support.read(i.getAnswerJson()));
            m.put("outcome", i.getOutcome());
            m.put("awarded", i.getAwarded());
            m.put("max", i.getMaxMarks());
            m.put("negative", i.getNegMarks());
            m.put("keyVersion", i.getKeyVersion());
            return m;
        }).toList();
        List<Map<String, Object>> hist = history.findBySheetIdOrderByAtAsc(s.getId()).stream().map(h -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", h.getAt());
            m.put("questionKey", keyOf.get(h.getItemId()));
            m.put("kind", h.getKind());
            m.put("from", h.getOldMarks());
            m.put("to", h.getNewMarks());
            m.put("reason", h.getReason());
            m.put("actor", h.getActor());
            return m;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>(sheets(s.getExamCode()).stream().filter(x -> sheetRef.equals(x.get("sheetRef"))).findFirst().orElseThrow());
        out.put("sections", s.getSectionJson() == null ? null : support.read(s.getSectionJson()));
        out.put("submittedAt", s.getSubmittedAt());
        out.put("sha256", s.getSha256());
        out.put("items", its);
        out.put("history", hist);
        return out;
    }

    @Transactional(readOnly = true)
    public List<String> exams() {
        TreeSet<String> s = new TreeSet<>();
        sheets.findAll().forEach(x -> s.add(x.getExamCode()));
        return new ArrayList<>(s);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> evaluatorWorkload() {
        return assignments.findAllByOrderByIdDesc().stream().filter(a -> !"REASSIGNED".equals(a.getStatus()))
                .collect(Collectors.groupingBy(Assignment::getEvaluator, TreeMap::new, Collectors.toList())).entrySet().stream().map(en -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("evaluator", en.getKey());
                    m.put("assigned", en.getValue().size());
                    m.put("pending", en.getValue().stream().filter(a -> "ASSIGNED".equals(a.getStatus())).count());
                    m.put("submitted", en.getValue().stream().filter(a -> "SUBMITTED".equals(a.getStatus())).count());
                    m.put("final", en.getValue().stream().filter(a -> "FINAL".equals(a.getStatus())).count());
                    return m;
                }).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> cutoffReport(String exam) {
        Optional<ResultVersion> v = versions.findByExamCodeOrderByVersionNoDesc(exam).stream()
                .filter(x -> Set.of("PUBLISHED", "APPROVED", "DRAFT").contains(x.getStatus())).findFirst();
        Map<String, List<ResultEntry>> byCat = v.map(x -> entries.findByVersionIdOrderByOverallRankAsc(x.getId())).orElse(List.of()).stream()
                .collect(Collectors.groupingBy(ResultEntry::getCategory, TreeMap::new, Collectors.toList()));
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, BigDecimal> cut = new HashMap<>();
        cutoffs.findByExamCodeOrderByCategoryAscSectionCodeAsc(exam).stream().filter(c -> "*".equals(c.getSectionCode())).forEach(c -> cut.put(c.getCategory(), c.getMinMarks()));
        Set<String> cats = new TreeSet<>(cut.keySet());
        cats.addAll(byCat.keySet());
        for (String c : cats) {
            List<ResultEntry> es = byCat.getOrDefault(c, List.of());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("category", c);
            m.put("cutoff", cut.getOrDefault(c, cut.get("GEN")));
            m.put("candidates", es.size());
            m.put("qualified", es.stream().filter(ResultEntry::isQualified).count());
            m.put("highest", es.stream().map(ResultEntry::getNormalised).max(Comparator.naturalOrder()).orElse(null));
            m.put("lowestQualified", es.stream().filter(ResultEntry::isQualified).map(ResultEntry::getNormalised).min(Comparator.naturalOrder()).orElse(null));
            out.add(m);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> challengeReport() {
        List<Challenge> all = challenges.findAll();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", all.size());
        m.put("byStatus", all.stream().collect(Collectors.groupingBy(Challenge::getStatus, TreeMap::new, Collectors.counting())));
        m.put("byQuestion", all.stream().collect(Collectors.groupingBy(c -> c.getExamCode() + " " + c.getQuestionKey(), TreeMap::new, Collectors.counting())));
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> grievanceReport() {
        List<Grievance> all = grievances.findAll();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", all.size());
        m.put("byStatus", all.stream().collect(Collectors.groupingBy(Grievance::getStatus, TreeMap::new, Collectors.counting())));
        m.put("byCategory", all.stream().collect(Collectors.groupingBy(Grievance::getCategory, TreeMap::new, Collectors.counting())));
        m.put("byOutcome", all.stream().filter(g -> g.getOutcome() != null).collect(Collectors.groupingBy(Grievance::getOutcome, TreeMap::new, Collectors.counting())));
        OptionalDouble hours = all.stream().filter(g -> Set.of("RESOLVED", "REJECTED").contains(g.getStatus()))
                .mapToLong(g -> Duration.between(g.getCreatedAt(), g.getUpdatedAt()).toMinutes()).average();
        m.put("averageResolutionMinutes", hours.isPresent() ? Math.round(hours.getAsDouble()) : null);
        return m;
    }

    /** CSV of a result version (merit list), optionally one category; spreadsheet formula injection neutralised. */
    @Transactional(readOnly = true)
    public String meritCsv(List<ResultService.EntryView> rows) {
        StringBuilder sb = new StringBuilder("rank,category_rank,neid,name,category,shift,raw,normalised,max,qualified,note\n");
        for (ResultService.EntryView e : rows) {
            sb.append(String.join(",", cell(e.overallRank()), cell(e.categoryRank()), cell(e.neid()), cell(e.candidateName()), cell(e.category()),
                    cell(e.shiftCode()), cell(e.rawTotal()), cell(e.normalised()), cell(e.maxTotal()), cell(e.qualified()), cell(e.qualifyNote()))).append('\n');
        }
        return sb.toString();
    }

    private static String cell(Object v) {
        if (v == null) return "";
        String s = String.valueOf(v);
        if (s.matches("^[=+\\-@].*")) s = "'" + s;
        return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
