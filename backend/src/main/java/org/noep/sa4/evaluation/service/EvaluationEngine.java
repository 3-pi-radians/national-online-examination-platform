package org.noep.sa4.evaluation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.noep.sa4.evaluation.data.*;
import org.noep.sa4.evaluation.domain.AnswerKeyDoc;
import org.noep.sa4.evaluation.domain.Scorer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Evaluation pipeline for one answer sheet: build the per-question records from the snapshot and the current answer
 * key, mark objective questions automatically, route descriptive ones to evaluators, and total the sheet. Re-running
 * it with a new key version re-marks only objective questions and records every change in the marks history.
 */
@Service
@RequiredArgsConstructor
public class EvaluationEngine {

    public static final String AWAITING_KEY = "AWAITING_KEY", AWAITING_EVALUATION = "AWAITING_EVALUATION", EVALUATED = "EVALUATED",
            INVALID = "INVALID";

    private final AnswerSheetRepository sheets;
    private final ItemRepository items;
    private final AnswerKeyRepository keys;
    private final MarkHistoryRepository history;
    private final EvalSupport support;

    /** The answer key currently in force for a paper set (latest version that is not superseded). */
    public Optional<AnswerKey> currentKey(String exam, String paperRef, Integer paperVersion, String set) {
        if (paperRef == null || paperVersion == null || set == null) return Optional.empty();
        return keys.findByExamCodeAndPaperRefAndPaperVersionAndSetLabelOrderByVersionNoDesc(exam, paperRef, paperVersion, set).stream()
                .filter(k -> !"SUPERSEDED".equals(k.getStatus())).findFirst();
    }

    @Transactional
    public void evaluate(AnswerSheet sheet, String reason) {
        if (INVALID.equals(sheet.getStatus())) return;
        Optional<AnswerKey> key = currentKey(sheet.getExamCode(), sheet.getPaperRef(), sheet.getPaperVersion(), sheet.getSetLabel());
        if (key.isEmpty()) {
            sheet.setStatus(AWAITING_KEY);
            sheets.save(sheet);
            return;
        }
        AnswerKeyDoc doc = AnswerKeyDoc.parse(support.read(key.get().getKeyJson()));
        Map<String, JsonNode> answers = answers(sheet);
        List<Item> existing = items.findBySheetIdOrderByIdAsc(sheet.getId());
        if (existing.isEmpty()) materialise(sheet, doc, key.get(), answers);
        else recalculate(sheet, doc, key.get(), existing, reason);
        sheet.setKeyId(key.get().getId());
        rescore(sheet, doc);
    }

    private void materialise(AnswerSheet sheet, AnswerKeyDoc doc, AnswerKey key, Map<String, JsonNode> answers) {
        for (AnswerKeyDoc.Section s : doc.sections()) {
            Set<String> notCounted = Scorer.notCounted(s, answers);
            for (AnswerKeyDoc.Item k : s.items()) {
                JsonNode a = answers.get(k.questionKey());
                Item i = new Item();
                i.setSheetId(sheet.getId());
                i.setQuestionKey(k.questionKey());
                i.setSectionCode(s.code());
                i.setQType(k.type());
                i.setMode(k.manual() ? "MANUAL" : "AUTO");
                i.setMaxMarks(k.marks());
                i.setNegMarks(k.negativeMarks() == null ? BigDecimal.ZERO : k.negativeMarks());
                i.setAnswerJson(Scorer.answered(a) ? a.toString() : null);
                i.setKeyVersion(key.getVersionNo());
                apply(i, k, a, notCounted.contains(k.questionKey()));
                items.save(i);
            }
        }
    }

    private void recalculate(AnswerSheet sheet, AnswerKeyDoc doc, AnswerKey key, List<Item> existing, String reason) {
        Map<String, AnswerKeyDoc.Item> byKey = doc.byKey();
        Map<String, JsonNode> answers = answers(sheet);
        Map<String, Set<String>> notCounted = new HashMap<>();
        doc.sections().forEach(s -> notCounted.put(s.code(), Scorer.notCounted(s, answers)));
        for (Item i : existing) {
            AnswerKeyDoc.Item k = byKey.get(i.getQuestionKey());
            if (k == null) continue;
            BigDecimal before = i.getAwarded();
            i.setMaxMarks(k.marks());
            i.setNegMarks(k.negativeMarks() == null ? BigDecimal.ZERO : k.negativeMarks());
            i.setKeyVersion(key.getVersionNo());
            boolean bonus = k.key() != null && k.key().path("bonus").asBoolean(false);
            if ("AUTO".equals(i.getMode()) || bonus) {
                apply(i, k, answers.get(i.getQuestionKey()), notCounted.getOrDefault(i.getSectionCode(), Set.of()).contains(i.getQuestionKey()));
            }
            if (before != null && i.getAwarded() != null && before.compareTo(i.getAwarded()) != 0) {
                record(sheet, i, before, i.getAwarded(), "RECALCULATION", reason == null ? "answer key version " + key.getVersionNo() : reason);
            }
            items.save(i);
        }
    }

    private static void apply(Item i, AnswerKeyDoc.Item k, JsonNode a, boolean notCounted) {
        if (notCounted) {
            i.setOutcome(Scorer.NOT_COUNTED);
            i.setAwarded(BigDecimal.ZERO);
        } else if ("MANUAL".equals(i.getMode()) && !(k.key() != null && k.key().path("bonus").asBoolean(false))) {
            if (!Scorer.answered(a)) {
                i.setOutcome(Scorer.UNANSWERED);
                i.setAwarded(BigDecimal.ZERO);
            } else if (!Scorer.MARKED.equals(i.getOutcome())) {
                i.setOutcome(Scorer.PENDING);
                i.setAwarded(null);
            }
        } else {
            Scorer.Outcome o = Scorer.score(k, a);
            i.setOutcome(o.outcome());
            i.setAwarded(o.awarded());
        }
    }

    /** Totals the sheet from its question records. */
    @Transactional
    public void rescore(AnswerSheet sheet, AnswerKeyDoc doc) {
        List<Item> all = items.findBySheetIdOrderByIdAsc(sheet.getId());
        BigDecimal raw = BigDecimal.ZERO, obj = BigDecimal.ZERO, man = BigDecimal.ZERO;
        int wrong = 0, answered = 0;
        boolean pending = false;
        Map<String, BigDecimal[]> sec = new TreeMap<>();
        for (Item i : all) {
            BigDecimal a = i.getAwarded() == null ? BigDecimal.ZERO : i.getAwarded();
            if (Scorer.PENDING.equals(i.getOutcome())) pending = true;
            if (Scorer.WRONG.equals(i.getOutcome())) wrong++;
            if (i.getAnswerJson() != null) answered++;
            raw = raw.add(a);
            if ("AUTO".equals(i.getMode())) obj = obj.add(a);
            else man = man.add(a);
            sec.computeIfAbsent(i.getSectionCode(), x -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO})[0] =
                    sec.get(i.getSectionCode())[0].add(a);
        }
        if (doc != null) {
            for (AnswerKeyDoc.Section s : doc.sections()) {
                List<BigDecimal> m = s.items().stream().map(AnswerKeyDoc.Item::marks).sorted(Comparator.reverseOrder()).toList();
                int n = s.attempt() == null ? m.size() : Math.min(s.attempt(), m.size());
                BigDecimal max = m.subList(0, n).stream().reduce(BigDecimal.ZERO, BigDecimal::add);
                sec.computeIfAbsent(s.code(), x -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO})[1] = max;
            }
            sheet.setMaxTotal(doc.maxTotal());
        }
        if (sheet.getMaxTotal() != null && raw.compareTo(sheet.getMaxTotal()) > 0) {
            throw new IllegalStateException("Sheet " + sheet.getSheetRef() + " exceeds the maximum marks");
        }
        ObjectNode sj = EvalSupport.JSON.createObjectNode();
        sec.forEach((k, v) -> sj.putObject(k).put("marks", v[0]).put("max", v[1]));
        sheet.setSectionJson(sj.toString());
        sheet.setRawTotal(raw);
        sheet.setObjectiveTotal(obj);
        sheet.setManualTotal(man);
        sheet.setWrongCount(wrong);
        sheet.setAnswered(answered);
        String next = pending ? AWAITING_EVALUATION : EVALUATED;
        if (!next.equals(sheet.getStatus()) || EVALUATED.equals(next)) sheet.setEvaluatedAt(Instant.now());
        sheet.setStatus(next);
        sheets.save(sheet);
    }

    public void rescore(AnswerSheet sheet) {
        AnswerKeyDoc doc = sheet.getKeyId() == null ? null
                : keys.findById(sheet.getKeyId()).map(k -> AnswerKeyDoc.parse(support.read(k.getKeyJson()))).orElse(null);
        rescore(sheet, doc);
    }

    public void record(AnswerSheet sheet, Item i, BigDecimal before, BigDecimal after, String kind, String reason) {
        MarkHistory h = new MarkHistory();
        h.setSheetId(sheet.getId());
        h.setItemId(i.getId());
        h.setOldMarks(before);
        h.setNewMarks(after);
        h.setKind(kind);
        h.setReason(reason);
        h.setActor(support.actor());
        h.setAt(Instant.now());
        history.save(h);
    }

    public Map<String, JsonNode> answers(AnswerSheet sheet) {
        Map<String, JsonNode> m = new HashMap<>();
        for (JsonNode a : support.read(sheet.getSnapshotJson()).path("answers")) m.put(a.path("questionKey").asText(), a.get("answer"));
        return m;
    }
}
