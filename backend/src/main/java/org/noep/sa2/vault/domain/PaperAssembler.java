package org.noep.sa2.vault.domain;

import org.noep.sa2.vault.data.Difficulty;
import org.noep.sa2.vault.data.QuestionType;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Blueprint-driven assembly of paper sets from APPROVED question versions. Topic quotas are filled first,
 * then difficulty quotas, preferring the least-used questions; a question is never repeated within a set,
 * nor across sets unless the blueprint allows it. If the bank cannot satisfy the blueprint, every shortfall
 * is reported and nothing is generated.
 */
public final class PaperAssembler {
    private PaperAssembler() {}

    public record Candidate(Long versionId, Long questionId, String subjectCode, String topic, QuestionType type,
                            Difficulty difficulty, int usageCount) {}

    public record AssembledSection(BlueprintSpec.Section spec, List<Candidate> questions) {}

    public record AssembledSet(String label, List<AssembledSection> sections) {}

    public static class AssemblyException extends RuntimeException {
        private final List<String> problems;

        public AssemblyException(List<String> problems) {
            super("The question bank cannot satisfy the blueprint");
            this.problems = problems;
        }

        public List<String> problems() {
            return problems;
        }
    }

    public static List<AssembledSet> assemble(BlueprintSpec spec, List<Candidate> pool, long seed) {
        List<String> problems = new ArrayList<>();
        List<AssembledSet> sets = new ArrayList<>();
        Set<Long> usedAcrossSets = new HashSet<>();
        for (int si = 0; si < spec.sets(); si++) {
            String label = BlueprintSpec.setLabel(si);
            Random random = new Random(seed * 31 + si);
            Set<Long> usedInSet = new HashSet<>();
            List<AssembledSection> sections = new ArrayList<>();
            for (BlueprintSpec.Section sec : spec.sections()) {
                List<Candidate> eligible = pool.stream()
                        .filter(c -> c.subjectCode().equals(sec.subjectCode()) && sec.questionTypes().contains(c.type()))
                        .filter(c -> !usedInSet.contains(c.questionId()))
                        .filter(c -> spec.allowRepeatAcrossSets() || !usedAcrossSets.contains(c.questionId()))
                        .collect(Collectors.toCollection(ArrayList::new));
                Collections.shuffle(eligible, random);
                eligible.sort(Comparator.comparingInt(Candidate::usageCount)); // stable: least used first, random among equals

                Map<Difficulty, Integer> diffLeft = new EnumMap<>(Difficulty.class);
                if (sec.difficulty() != null) diffLeft.putAll(sec.difficulty());
                boolean diffConstrained = !diffLeft.isEmpty();
                Map<String, Integer> topics = sec.topics() == null ? Map.of() : sec.topics();
                List<Candidate> chosen = new ArrayList<>();
                String where = "Set " + label + ", section " + sec.code() + " (" + sec.subjectCode() + ", " + sec.questionTypes() + ")";

                for (Map.Entry<String, Integer> t : topics.entrySet()) {
                    int need = t.getValue();
                    for (Candidate c : eligible) {
                        if (need == 0) break;
                        if (!c.topic().equalsIgnoreCase(t.getKey()) || chosen.contains(c)) continue;
                        if (diffConstrained && diffLeft.getOrDefault(c.difficulty(), 0) <= 0) continue;
                        chosen.add(c);
                        need--;
                        if (diffConstrained) diffLeft.merge(c.difficulty(), -1, Integer::sum);
                    }
                    if (need > 0) problems.add(where + ": needs " + t.getValue() + " question(s) on topic '" + t.getKey()
                            + "', only " + (t.getValue() - need) + " eligible");
                }
                Set<String> quotaTopics = topics.keySet().stream().map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
                if (diffConstrained) {
                    for (Map.Entry<Difficulty, Integer> d : diffLeft.entrySet()) {
                        int need = d.getValue();
                        for (Candidate c : eligible) {
                            if (need <= 0) break;
                            if (c.difficulty() != d.getKey() || chosen.contains(c) || quotaTopics.contains(c.topic().toLowerCase(Locale.ROOT))) continue;
                            chosen.add(c);
                            need--;
                        }
                        if (need > 0) problems.add(where + ": needs " + d.getValue() + " more " + d.getKey()
                                + " question(s), only " + (d.getValue() - need) + " eligible");
                    }
                } else {
                    for (Candidate c : eligible) {
                        if (chosen.size() >= sec.count()) break;
                        if (chosen.contains(c) || quotaTopics.contains(c.topic().toLowerCase(Locale.ROOT))) continue;
                        chosen.add(c);
                    }
                    if (chosen.size() < sec.count()) problems.add(where + ": needs " + sec.count() + " questions, only "
                            + chosen.size() + " eligible");
                }
                Collections.shuffle(chosen, random);
                chosen.forEach(c -> usedInSet.add(c.questionId()));
                sections.add(new AssembledSection(sec, chosen));
            }
            usedAcrossSets.addAll(usedInSet);
            sets.add(new AssembledSet(label, sections));
        }
        if (!problems.isEmpty()) throw new AssemblyException(problems);
        return sets;
    }
}
