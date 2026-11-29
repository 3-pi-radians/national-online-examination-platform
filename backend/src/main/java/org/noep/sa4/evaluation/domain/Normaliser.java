package org.noep.sa4.evaluation.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Normalisation across shifts (pure, reproducible). The method is chosen per examination:
 * <ul>
 *   <li>NONE – normalised = raw.</li>
 *   <li>PERCENTILE – within each shift, 100 × (candidates scoring ≤ x) ÷ (candidates in the shift).</li>
 *   <li>Z_SCORE – rescales each shift to the overall mean and standard deviation:
 *       overallMean + (x − shiftMean) ÷ shiftSd × overallSd (a shift with zero spread keeps raw marks).</li>
 * </ul>
 */
public final class Normaliser {
    private Normaliser() {}

    public static final List<String> METHODS = List.of("NONE", "PERCENTILE", "Z_SCORE");

    public record Input(Long id, String shift, BigDecimal raw) {}

    public static Map<Long, BigDecimal> normalise(String method, List<Input> in) {
        Map<Long, BigDecimal> out = new HashMap<>();
        if (in.isEmpty()) return out;
        switch (method) {
            case "NONE" -> in.forEach(i -> out.put(i.id(), scale(i.raw())));
            case "PERCENTILE" -> {
                Map<String, List<Input>> byShift = group(in);
                for (List<Input> g : byShift.values()) {
                    for (Input i : g) {
                        long atOrBelow = g.stream().filter(o -> o.raw().compareTo(i.raw()) <= 0).count();
                        out.put(i.id(), scale(BigDecimal.valueOf(100.0 * atOrBelow / g.size())));
                    }
                }
            }
            case "Z_SCORE" -> {
                double[] all = in.stream().mapToDouble(i -> i.raw().doubleValue()).toArray();
                double mean = mean(all), sd = sd(all, mean);
                for (List<Input> g : group(in).values()) {
                    double[] xs = g.stream().mapToDouble(i -> i.raw().doubleValue()).toArray();
                    double m = mean(xs), s = sd(xs, m);
                    for (Input i : g) {
                        double v = s == 0 ? i.raw().doubleValue() : mean + (i.raw().doubleValue() - m) / s * sd;
                        out.put(i.id(), scale(BigDecimal.valueOf(v)));
                    }
                }
            }
            default -> throw new IllegalArgumentException("Unknown normalisation method " + method);
        }
        return out;
    }

    private static Map<String, List<Input>> group(List<Input> in) {
        Map<String, List<Input>> m = new TreeMap<>();
        in.forEach(i -> m.computeIfAbsent(i.shift() == null ? "-" : i.shift(), k -> new ArrayList<>()).add(i));
        return m;
    }

    private static double mean(double[] xs) {
        return Arrays.stream(xs).average().orElse(0);
    }

    private static double sd(double[] xs, double mean) {
        if (xs.length < 2) return 0;
        double s = 0;
        for (double x : xs) s += (x - mean) * (x - mean);
        return Math.sqrt(s / xs.length);
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(4, RoundingMode.HALF_UP);
    }
}
