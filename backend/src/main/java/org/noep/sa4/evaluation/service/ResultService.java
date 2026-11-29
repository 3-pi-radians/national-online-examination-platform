package org.noep.sa4.evaluation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import lombok.RequiredArgsConstructor;
import org.noep.common.error.ApiException;
import org.noep.common.util.Hashing;
import org.noep.sa1.candidate.api.CandidateDirectoryApi;
import org.noep.sa4.evaluation.data.*;
import org.noep.sa4.evaluation.domain.Normaliser;
import org.noep.sa4.evaluation.domain.Ranker;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Results: configuration (normalisation, tie-breaks, cutoffs), validation, generation of a versioned DRAFT
 * (normalised marks, ranks, category ranks, qualification), approval and publication. Candidates only ever read
 * entries of the PUBLISHED version; a revision supersedes it.
 */
@Service
@RequiredArgsConstructor
public class ResultService {

    static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a").withZone(ZoneId.of("Asia/Kolkata"));

    private final ExamConfigRepository configs;
    private final CutoffRepository cutoffs;
    private final AnswerSheetRepository sheets;
    private final AnswerKeyRepository keys;
    private final ResultVersionRepository versions;
    private final ResultEntryRepository entries;
    private final CandidateDirectoryApi candidates;
    private final EvalSupport support;

    public record Config(String examCode, boolean moderationRequired, Instant evaluationDeadline, String normalisationMethod, List<String> tieBreak,
                         int challengeFeePaise, List<CutoffRow> cutoffs, List<String> methods, List<String> tieBreakOptions,
                         List<Map<String, String>> sections) {}

    public record CutoffRow(String category, String sectionCode, BigDecimal minMarks) {}

    public record ConfigInput(Boolean moderationRequired, Instant evaluationDeadline, String normalisationMethod, List<String> tieBreak,
                              Integer challengeFeePaise, List<CutoffRow> cutoffs) {}

    public record Readiness(boolean ready, int sheets, int evaluated, int invalid, List<String> problems) {}

    public record VersionView(Long id, String examCode, int versionNo, String status, String method, String tieBreak, JsonNode summary, String dataHash,
                              String note, String generatedBy, Instant generatedAt, String approvedBy, Instant approvedAt, String publishedBy,
                              Instant publishedAt, boolean stale) {}

    public record EntryView(String neid, String candidateName, String category, String shiftCode, BigDecimal rawTotal, BigDecimal normalised,
                            BigDecimal maxTotal, JsonNode sections, int overallRank, int categoryRank, boolean qualified, String qualifyNote) {}

    // ------------------------------------------------------------------ configuration

    @Transactional(readOnly = true)
    public Config config(String exam) {
        ExamConfig c = configs.findById(exam).orElseGet(() -> defaults(exam));
        return new Config(exam, c.isModerationRequired(), c.getEvaluationDeadline(), c.getNormalisationMethod(), List.of(c.getTieBreak().split(",")),
                c.getChallengeFeePaise(), cutoffs.findByExamCodeOrderByCategoryAscSectionCodeAsc(exam).stream()
                .map(x -> new CutoffRow(x.getCategory(), x.getSectionCode(), x.getMinMarks())).toList(), Normaliser.METHODS, Ranker.TIE_BREAKS,
                sections(exam));
    }

    @Transactional
    public Config updateConfig(String exam, ConfigInput in) {
        ExamConfig c = configs.findById(exam).orElseGet(() -> defaults(exam));
        if (in.normalisationMethod() != null) {
            if (!Normaliser.METHODS.contains(in.normalisationMethod())) throw ApiException.badRequest("INVALID_METHOD", "Unknown normalisation method");
            c.setNormalisationMethod(in.normalisationMethod());
        }
        if (in.tieBreak() != null) {
            if (in.tieBreak().stream().anyMatch(t -> !Ranker.TIE_BREAKS.contains(t)) || new HashSet<>(in.tieBreak()).size() != in.tieBreak().size()) {
                throw ApiException.badRequest("INVALID_TIE_BREAK", "Unknown or repeated tie-break rule");
            }
            c.setTieBreak(String.join(",", in.tieBreak()));
        }
        if (in.moderationRequired() != null) c.setModerationRequired(in.moderationRequired());
        c.setEvaluationDeadline(in.evaluationDeadline());
        if (in.challengeFeePaise() != null) {
            if (in.challengeFeePaise() < 0 || in.challengeFeePaise() > 1_000_000) throw ApiException.badRequest("INVALID_FEE", "Invalid fee");
            c.setChallengeFeePaise(in.challengeFeePaise());
        }
        c.setUpdatedBy(support.actor());
        c.setUpdatedAt(Instant.now());
        configs.save(c);
        if (in.cutoffs() != null) {
            Set<String> seen = new HashSet<>();
            for (CutoffRow r : in.cutoffs()) {
                String sec = r.sectionCode() == null || r.sectionCode().isBlank() ? "*" : r.sectionCode();
                if (r.category() == null || !r.category().matches("[A-Z]{2,10}") || r.minMarks() == null || r.minMarks().signum() < 0) {
                    throw ApiException.badRequest("INVALID_CUTOFF", "Each cutoff needs a category code and non-negative marks");
                }
                if (!seen.add(r.category() + "|" + sec)) throw ApiException.badRequest("DUPLICATE_CUTOFF", "Duplicate cutoff for " + r.category() + " " + sec);
            }
            cutoffs.deleteAll(cutoffs.findByExamCodeOrderByCategoryAscSectionCodeAsc(exam));
            cutoffs.flush();
            for (CutoffRow r : in.cutoffs()) {
                Cutoff x = new Cutoff();
                x.setExamCode(exam);
                x.setCategory(r.category());
                x.setSectionCode(r.sectionCode() == null || r.sectionCode().isBlank() ? "*" : r.sectionCode());
                x.setMinMarks(r.minMarks());
                cutoffs.save(x);
            }
        }
        support.audit("EV_CONFIG_UPDATED", "EXAMINATION", exam, "method=" + c.getNormalisationMethod() + " tieBreak=" + c.getTieBreak()
                + " moderation=" + c.isModerationRequired() + " cutoffs=" + (in.cutoffs() == null ? "unchanged" : in.cutoffs().size()));
        return config(exam);
    }

    /** Section codes and titles of the examination's paper (from its latest answer key), for section cutoffs. */
    private List<Map<String, String>> sections(String exam) {
        return keys.findByExamCodeOrderByPaperRefAscSetLabelAscVersionNoDesc(exam).stream().findFirst()
                .map(k -> org.noep.sa4.evaluation.domain.AnswerKeyDoc.parse(support.read(k.getKeyJson())).sections().stream()
                        .map(sec -> Map.of("code", sec.code(), "title", sec.title())).toList())
                .orElse(List.of());
    }

    private static ExamConfig defaults(String exam) {
        ExamConfig c = new ExamConfig();
        c.setExamCode(exam);
        c.setModerationRequired(true);
        c.setNormalisationMethod("NONE");
        c.setTieBreak("OBJECTIVE_MARKS,FEWER_WRONG,EARLIER_SUBMISSION");
        return c;
    }

    // ------------------------------------------------------------------ validation and generation

    @Transactional(readOnly = true)
    public Readiness readiness(String exam) {
        List<AnswerSheet> all = sheets.findByExamCodeOrderByIdAsc(exam);
        List<String> p = new ArrayList<>();
        int evaluated = 0, invalid = 0;
        Set<Long> keyIds = new HashSet<>();
        for (AnswerSheet s : all) {
            switch (s.getStatus()) {
                case EvaluationEngine.EVALUATED -> { evaluated++; keyIds.add(s.getKeyId()); }
                case EvaluationEngine.INVALID -> invalid++;
                default -> { }
            }
        }
        long awaitingKey = all.stream().filter(s -> EvaluationEngine.AWAITING_KEY.equals(s.getStatus())).count();
        long awaitingEval = all.stream().filter(s -> EvaluationEngine.AWAITING_EVALUATION.equals(s.getStatus())).count();
        if (all.isEmpty()) p.add("No answer sheets have been received");
        if (awaitingKey > 0) p.add(awaitingKey + " sheet(s) are waiting for an answer key");
        if (awaitingEval > 0) p.add(awaitingEval + " sheet(s) still have descriptive answers to evaluate or moderate");
        for (Long id : keyIds) {
            AnswerKey k = keys.findById(id).orElseThrow();
            if (!"FINAL".equals(k.getStatus())) p.add("Answer key " + k.getKeyRef() + " (" + k.getPaperRef() + " set " + k.getSetLabel() + ") is not final");
        }
        if (cutoffs.findByExamCodeOrderByCategoryAscSectionCodeAsc(exam).stream().noneMatch(c -> "GEN".equals(c.getCategory()) && "*".equals(c.getSectionCode()))) {
            p.add("Set at least the general (GEN) cutoff on total marks");
        }
        return new Readiness(p.isEmpty(), all.size(), evaluated, invalid, p);
    }

    @Transactional
    public VersionView generate(String exam, String note) {
        Readiness r = readiness(exam);
        if (!r.ready()) throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "RESULTS_NOT_READY", "Results cannot be generated yet",
                Map.of("problems", r.problems()));
        Config cfg = config(exam);
        List<AnswerSheet> evaluated = sheets.findByExamCodeOrderByIdAsc(exam).stream().filter(s -> EvaluationEngine.EVALUATED.equals(s.getStatus())).toList();
        Map<Long, CandidateDirectoryApi.CandidateSummary> who = new HashMap<>();
        for (AnswerSheet s : evaluated) who.put(s.getId(), candidates.byNeid(s.getNeid()).orElse(null));
        Map<Long, BigDecimal> norm = Normaliser.normalise(cfg.normalisationMethod(), evaluated.stream()
                .map(s -> new Normaliser.Input(s.getId(), s.getShiftCode(), s.getRawTotal())).toList());
        Map<Long, Ranker.Ranked> ranks = Ranker.rank(evaluated.stream().map(s -> new Ranker.Candidate(s.getId(), category(who.get(s.getId())),
                norm.get(s.getId()), s.getObjectiveTotal(), s.getWrongCount() == null ? 0 : s.getWrongCount(),
                who.get(s.getId()) == null ? null : who.get(s.getId()).dateOfBirth(), s.getSubmittedAt())).toList(), cfg.tieBreak());
        versions.findByExamCodeOrderByVersionNoDesc(exam).stream().filter(v -> Set.of("DRAFT", "APPROVED").contains(v.getStatus()))
                .forEach(v -> { v.setStatus("DISCARDED"); versions.save(v); });
        List<ResultVersion> prior = versions.findByExamCodeOrderByVersionNoDesc(exam);
        ResultVersion v = new ResultVersion();
        v.setExamCode(exam);
        v.setVersionNo(prior.isEmpty() ? 1 : prior.get(0).getVersionNo() + 1);
        v.setStatus("DRAFT");
        v.setMethod(cfg.normalisationMethod());
        v.setTieBreak(String.join(",", cfg.tieBreak()));
        v.setRulesJson(support.write(Map.of("cutoffs", cfg.cutoffs(), "normalisation", cfg.normalisationMethod(), "tieBreak", cfg.tieBreak())));
        v.setNote(note);
        v.setGeneratedBy(support.actor());
        v.setGeneratedAt(Instant.now());
        v.setSummaryJson("{}");
        v.setDataHash("-");
        v = versions.save(v);
        Map<String, Map<String, BigDecimal>> cut = new HashMap<>();
        cfg.cutoffs().forEach(c -> cut.computeIfAbsent(c.category(), k -> new HashMap<>()).put(c.sectionCode(), c.minMarks()));
        StringBuilder canonical = new StringBuilder();
        Map<String, int[]> perCategory = new TreeMap<>();
        int qualifiedCount = 0;
        for (Ranker.Ranked rk : ranks.values()) {
            AnswerSheet s = evaluated.stream().filter(x -> x.getId().equals(rk.id())).findFirst().orElseThrow();
            CandidateDirectoryApi.CandidateSummary c = who.get(s.getId());
            String cat = category(c);
            Map<String, BigDecimal> rule = cut.getOrDefault(cat, cut.get("GEN"));
            List<String> why = new ArrayList<>();
            BigDecimal total = norm.get(s.getId());
            if (rule != null && rule.get("*") != null && total.compareTo(rule.get("*")) < 0) why.add("total below cutoff " + rule.get("*"));
            JsonNode sec = support.read(s.getSectionJson());
            if (rule != null) rule.forEach((code, min) -> {
                if (!"*".equals(code) && sec.path(code).path("marks").decimalValue().compareTo(min) < 0) why.add("section " + code + " below " + min);
            });
            ResultEntry e = new ResultEntry();
            e.setVersionId(v.getId());
            e.setSheetId(s.getId());
            e.setNeid(s.getNeid());
            e.setCandidateId(s.getCandidateId());
            e.setCandidateName(c == null ? s.getNeid() : c.fullName());
            e.setCategory(cat);
            e.setShiftCode(s.getShiftCode());
            e.setRawTotal(s.getRawTotal());
            e.setNormalised(total);
            e.setMaxTotal(s.getMaxTotal());
            e.setObjectiveTotal(s.getObjectiveTotal());
            e.setWrongCount(s.getWrongCount());
            e.setSectionJson(s.getSectionJson());
            e.setOverallRank(rk.overall());
            e.setCategoryRank(rk.category());
            e.setQualified(why.isEmpty());
            e.setQualifyNote(why.isEmpty() ? "Qualified (" + cat + ")" : String.join("; ", why));
            entries.save(e);
            if (e.isQualified()) qualifiedCount++;
            perCategory.computeIfAbsent(cat, k -> new int[2])[0]++;
            if (e.isQualified()) perCategory.get(cat)[1]++;
            canonical.append(s.getSheetRef()).append('|').append(s.getRawTotal()).append('|').append(total).append('|').append(rk.overall())
                    .append('|').append(rk.category()).append('|').append(e.isQualified()).append('\n');
        }
        ObjectNode sum = EvalSupport.JSON.createObjectNode();
        sum.put("candidates", evaluated.size());
        sum.put("qualified", qualifiedCount);
        sum.put("invalidSheets", r.invalid());
        BigDecimal top = evaluated.stream().map(s -> norm.get(s.getId())).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
        sum.put("topScore", top);
        sum.put("meanRaw", evaluated.isEmpty() ? BigDecimal.ZERO : evaluated.stream().map(AnswerSheet::getRawTotal).reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(evaluated.size()), 2, RoundingMode.HALF_UP));
        ObjectNode cats = sum.putObject("byCategory");
        perCategory.forEach((k, a) -> cats.putObject(k).put("candidates", a[0]).put("qualified", a[1]));
        v.setSummaryJson(sum.toString());
        v.setDataHash(Hashing.sha256Hex(canonical.toString()));
        versions.save(v);
        support.audit("EV_RESULT_GENERATED", "RESULT_VERSION", exam + " v" + v.getVersionNo(), "candidates=" + evaluated.size() + " method="
                + cfg.normalisationMethod() + " hash=" + v.getDataHash());
        return view(v);
    }

    @Transactional
    public VersionView approve(Long id) {
        ResultVersion v = versions.findById(id).orElseThrow(() -> ApiException.notFound("Result version"));
        if (!"DRAFT".equals(v.getStatus())) throw ApiException.conflict("INVALID_STATE", "Only a draft can be approved");
        if (stale(v)) throw ApiException.conflict("STALE_RESULT", "Marks changed after this draft was generated; generate it again");
        v.setStatus("APPROVED");
        v.setApprovedBy(support.actor());
        v.setApprovedAt(Instant.now());
        support.audit("EV_RESULT_APPROVED", "RESULT_VERSION", v.getExamCode() + " v" + v.getVersionNo(), "hash=" + v.getDataHash());
        return view(v);
    }

    @Transactional
    public VersionView publish(Long id, String note) {
        ResultVersion v = versions.findById(id).orElseThrow(() -> ApiException.notFound("Result version"));
        if (!"APPROVED".equals(v.getStatus())) throw ApiException.conflict("INVALID_STATE", "Approve the result before publishing it");
        if (stale(v)) throw ApiException.conflict("STALE_RESULT", "Marks changed after this result was generated; generate it again");
        Optional<ResultVersion> live = versions.findByExamCodeOrderByVersionNoDesc(v.getExamCode()).stream().filter(x -> "PUBLISHED".equals(x.getStatus())).findFirst();
        if (live.isPresent() && (note == null || note.isBlank()) && (v.getNote() == null || v.getNote().isBlank())) {
            throw ApiException.badRequest("REVISION_NOTE", "Explain what changed in this revised result");
        }
        live.ifPresent(x -> { x.setStatus("SUPERSEDED"); versions.save(x); });
        if (note != null && !note.isBlank()) v.setNote(note.trim());
        v.setStatus("PUBLISHED");
        v.setPublishedBy(support.actor());
        v.setPublishedAt(Instant.now());
        versions.save(v);
        support.audit("EV_RESULT_PUBLISHED", "RESULT_VERSION", v.getExamCode() + " v" + v.getVersionNo(), (live.isPresent() ? "revision of v"
                + live.get().getVersionNo() + " " : "") + "hash=" + v.getDataHash());
        for (ResultEntry e : entries.findByVersionIdOrderByOverallRankAsc(v.getId())) {
            support.notifyCandidate(e.getCandidateId(), (live.isPresent() ? "Revised result" : "Result") + " published – " + v.getExamCode(),
                    "your " + (live.isPresent() ? "revised " : "") + "result for " + v.getExamCode() + " is available. Download your scorecard from the Results page.");
        }
        return view(v);
    }

    @Transactional(readOnly = true)
    public List<VersionView> versions(String exam) {
        return versions.findByExamCodeOrderByVersionNoDesc(exam).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<EntryView> entries(Long versionId, String category) {
        return entries.findByVersionIdOrderByOverallRankAsc(versionId).stream().filter(e -> category == null || category.equals(e.getCategory()))
                .sorted(category == null ? Comparator.comparingInt(ResultEntry::getOverallRank) : Comparator.comparingInt(ResultEntry::getCategoryRank))
                .map(this::entry).toList();
    }

    /** True when any sheet of the exam was re-scored after the version was generated. */
    public boolean stale(ResultVersion v) {
        return sheets.findByExamCodeOrderByIdAsc(v.getExamCode()).stream()
                .anyMatch(s -> s.getEvaluatedAt() != null && s.getEvaluatedAt().isAfter(v.getGeneratedAt()));
    }

    // ------------------------------------------------------------------ candidate

    @Transactional(readOnly = true)
    public List<Map<String, Object>> candidateResults(Long candidateId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ResultEntry e : entries.findByCandidateId(candidateId)) {
            ResultVersion v = versions.findById(e.getVersionId()).orElseThrow();
            if (!"PUBLISHED".equals(v.getStatus())) continue;
            int total = entries.findByVersionIdOrderByOverallRankAsc(v.getId()).size();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("examCode", v.getExamCode());
            m.put("versionNo", v.getVersionNo());
            m.put("publishedAt", v.getPublishedAt());
            m.put("revised", v.getVersionNo() > 1 && v.getNote() != null);
            m.put("method", v.getMethod());
            m.put("candidates", total);
            m.put("entry", entry(e));
            out.add(m);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public byte[] scorecard(Long candidateId, String exam) {
        for (ResultEntry e : entries.findByCandidateId(candidateId)) {
            ResultVersion v = versions.findById(e.getVersionId()).orElseThrow();
            if ("PUBLISHED".equals(v.getStatus()) && v.getExamCode().equals(exam)) return pdf(e, v);
        }
        throw ApiException.notFound("Published result");
    }

    private byte[] pdf(ResultEntry e, ResultVersion v) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document doc = new Document(PageSize.A4, 42, 42, 42, 42);
            PdfWriter.getInstance(doc, out);
            doc.open();
            Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16), h = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10),
                    n = FontFactory.getFont(FontFactory.HELVETICA, 10), small = FontFactory.getFont(FontFactory.HELVETICA, 8);
            doc.add(new Paragraph("National Online Examination Platform", title));
            doc.add(new Paragraph("SCORECARD – " + v.getExamCode() + (v.getVersionNo() > 1 ? " (revised result v" + v.getVersionNo() + ")" : ""), h));
            doc.add(Chunk.NEWLINE);
            PdfPTable t = new PdfPTable(new float[]{2, 3});
            t.setWidthPercentage(100);
            String[][] rows = {{"Candidate", e.getCandidateName()}, {"NEID", e.getNeid()}, {"Category", e.getCategory()},
                    {"Examination", v.getExamCode()}, {"Shift", String.valueOf(e.getShiftCode())},
                    {"Total marks", e.getRawTotal().stripTrailingZeros().toPlainString() + " / " + e.getMaxTotal().stripTrailingZeros().toPlainString()},
                    {"Normalised score (" + v.getMethod().toLowerCase().replace('_', '-') + ")", e.getNormalised().stripTrailingZeros().toPlainString()},
                    {"All-India rank", String.valueOf(e.getOverallRank())}, {"Category rank", String.valueOf(e.getCategoryRank())},
                    {"Qualification", e.isQualified() ? "QUALIFIED" : "NOT QUALIFIED – " + e.getQualifyNote()}};
            for (String[] r : rows) {
                t.addCell(new PdfPCell(new Phrase(r[0], h)));
                t.addCell(new PdfPCell(new Phrase(r[1], n)));
            }
            doc.add(t);
            doc.add(Chunk.NEWLINE);
            doc.add(new Paragraph("Section-wise marks", h));
            PdfPTable s = new PdfPTable(new float[]{2, 2, 2});
            s.setWidthPercentage(60);
            s.setHorizontalAlignment(Element.ALIGN_LEFT);
            for (String x : new String[]{"Section", "Marks", "Maximum"}) s.addCell(new PdfPCell(new Phrase(x, h)));
            JsonNode sec = support.read(e.getSectionJson());
            sec.fieldNames().forEachRemaining(code -> {
                s.addCell(new PdfPCell(new Phrase(code, n)));
                s.addCell(new PdfPCell(new Phrase(sec.get(code).path("marks").decimalValue().stripTrailingZeros().toPlainString(), n)));
                s.addCell(new PdfPCell(new Phrase(sec.get(code).path("max").decimalValue().stripTrailingZeros().toPlainString(), n)));
            });
            doc.add(s);
            doc.add(Chunk.NEWLINE);
            doc.add(new Paragraph("Result published " + WHEN.format(v.getPublishedAt()) + " · version " + v.getVersionNo() + " · integrity "
                    + v.getDataHash().substring(0, 16), small));
            doc.add(new Paragraph("This scorecard is generated electronically. Verify it on the NOEP candidate portal.", small));
            doc.close();
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("Scorecard could not be rendered", ex);
        }
    }

    private static String category(CandidateDirectoryApi.CandidateSummary c) {
        return c == null || c.category() == null ? "GEN" : c.category();
    }

    private EntryView entry(ResultEntry e) {
        return new EntryView(e.getNeid(), e.getCandidateName(), e.getCategory(), e.getShiftCode(), e.getRawTotal(), e.getNormalised(), e.getMaxTotal(),
                support.read(e.getSectionJson()), e.getOverallRank(), e.getCategoryRank(), e.isQualified(), e.getQualifyNote());
    }

    VersionView view(ResultVersion v) {
        return new VersionView(v.getId(), v.getExamCode(), v.getVersionNo(), v.getStatus(), v.getMethod(), v.getTieBreak(), support.read(v.getSummaryJson()),
                v.getDataHash(), v.getNote(), v.getGeneratedBy(), v.getGeneratedAt(), v.getApprovedBy(), v.getApprovedAt(), v.getPublishedBy(),
                v.getPublishedAt(), Set.of("DRAFT", "APPROVED", "PUBLISHED").contains(v.getStatus()) && stale(v));
    }
}
