package org.noep.sa1.allocation;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Locally maintained city coordinates (no external map API). Distances are straight-line (great-circle,
 * haversine) kilometres – not road distance – and are used only for the nearest-city fallback.
 */
public final class CityCoordinates {
    private CityCoordinates() {}

    private static final Map<String, double[]> CITIES = Map.ofEntries(
            Map.entry("delhi", new double[]{28.6139, 77.2090}), Map.entry("mumbai", new double[]{19.0760, 72.8777}),
            Map.entry("chennai", new double[]{13.0827, 80.2707}), Map.entry("kolkata", new double[]{22.5726, 88.3639}),
            Map.entry("bengaluru", new double[]{12.9716, 77.5946}), Map.entry("hyderabad", new double[]{17.3850, 78.4867}),
            Map.entry("lucknow", new double[]{26.8467, 80.9462}), Map.entry("jaipur", new double[]{26.9124, 75.7873}),
            Map.entry("guwahati", new double[]{26.1445, 91.7362}), Map.entry("bhopal", new double[]{23.2599, 77.4126}),
            Map.entry("kanpur", new double[]{26.4499, 80.3319}), Map.entry("roorkee", new double[]{29.8543, 77.8880}),
            Map.entry("pune", new double[]{18.5204, 73.8567}), Map.entry("patna", new double[]{25.5941, 85.1376}),
            Map.entry("bhubaneswar", new double[]{20.2961, 85.8245}), Map.entry("mysuru", new double[]{12.2958, 76.6394}),
            Map.entry("ahmedabad", new double[]{23.0225, 72.5714}), Map.entry("chandigarh", new double[]{30.7333, 76.7794}),
            Map.entry("kochi", new double[]{9.9312, 76.2673}), Map.entry("nagpur", new double[]{21.1458, 79.0882}),
            Map.entry("indore", new double[]{22.7196, 75.8577}), Map.entry("visakhapatnam", new double[]{17.6868, 83.2185}),
            Map.entry("thiruvananthapuram", new double[]{8.5241, 76.9366}), Map.entry("coimbatore", new double[]{11.0168, 76.9558}),
            Map.entry("dehradun", new double[]{30.3165, 78.0322}), Map.entry("varanasi", new double[]{25.3176, 82.9739}),
            Map.entry("ranchi", new double[]{23.3441, 85.3096}), Map.entry("raipur", new double[]{21.2514, 81.6296}));

    public static boolean known(String city) {
        return CITIES.containsKey(key(city));
    }

    /** Straight-line distance in km, if both cities are known. */
    public static Optional<Integer> distanceKm(String a, String b) {
        double[] p = CITIES.get(key(a)), q = CITIES.get(key(b));
        if (p == null || q == null) return Optional.empty();
        double dLat = Math.toRadians(q[0] - p[0]), dLon = Math.toRadians(q[1] - p[1]);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(p[0])) * Math.cos(Math.toRadians(q[0])) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return Optional.of((int) Math.round(2 * 6371.0 * Math.asin(Math.sqrt(h))));
    }

    private static String key(String city) {
        return city == null ? "" : city.trim().toLowerCase(Locale.ROOT);
    }
}
