package org.noep.sa1.allocation;

import java.time.Instant;
import java.util.*;

/**
 * Deterministic candidate-to-centre allocation (pure logic, no database).
 *
 * <ol>
 *   <li>Candidates are processed by application submission time, then application id.</li>
 *   <li>Preferred cities are tried in the candidate's order.</li>
 *   <li>Within a city, the centre with the most free seats (across shifts) is chosen – this spreads
 *       candidates over the city's centres; ties go to the lower centre code.</li>
 *   <li>In that centre: the earliest shift with a free seat, the first lab (by code) with a free seat,
 *       and the lowest free seat number.</li>
 *   <li>If no preferred city has a seat: optional nearest-city fallback (straight-line distance from the first
 *       preference), otherwise the candidate is left pending with a reason.</li>
 * </ol>
 * Capacity can never be exceeded: every seat is a bit in a per-lab, per-shift bitmap.
 */
public final class AllocationEngine {
    private AllocationEngine() {}

    public record Candidate(Long applicationId, Instant submittedAt, List<String> cities) {}

    public record Shift(Long id, Instant startsAt) {}

    public record Lab(Long id, String code, int seats) {}

    public record Centre(Long id, String code, String city, List<Lab> labs) {}

    public record Result(Long applicationId, String outcome, Integer preferenceRank, String city, Long centreId, Long labId,
                         Long shiftId, Integer seatNo, Integer distanceKm, String reasonCode, String reason) {}

    public static final String ALLOCATED = "ALLOCATED", FALLBACK = "FALLBACK", PENDING = "PENDING";

    public static List<Result> allocate(List<Candidate> candidates, List<Shift> shifts, List<Centre> centres,
                                        Set<String> takenSeats, boolean useFallback) {
        List<Shift> orderedShifts = shifts.stream().sorted(Comparator.comparing(Shift::startsAt).thenComparing(Shift::id)).toList();
        List<Centre> orderedCentres = centres.stream().sorted(Comparator.comparing(Centre::code)).toList();
        Map<String, BitSet> used = new HashMap<>();          // lab:shift -> taken seat numbers
        for (String k : takenSeats) {
            String[] p = k.split(":");
            used.computeIfAbsent(p[0] + ":" + p[1], x -> new BitSet()).set(Integer.parseInt(p[2]));
        }
        List<Result> out = new ArrayList<>();
        List<Candidate> ordered = candidates.stream()
                .sorted(Comparator.comparing(Candidate::submittedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Candidate::applicationId)).toList();
        for (Candidate c : ordered) {
            List<String> prefs = c.cities() == null ? List.of() : c.cities();
            if (prefs.isEmpty()) {
                out.add(pending(c, "NO_PREFERENCES", "The application has no examination city preferences"));
                continue;
            }
            if (orderedShifts.isEmpty()) {
                out.add(pending(c, "NO_SHIFTS", "The examination has no shifts scheduled"));
                continue;
            }
            if (orderedCentres.isEmpty()) {
                out.add(pending(c, "NO_ACTIVE_CENTRE", "No active examination centre is available for this examination"));
                continue;
            }
            Result r = null;
            for (int i = 0; i < prefs.size() && r == null; i++) {
                Centre centre = bestCentre(orderedCentres, prefs.get(i), orderedShifts, used);
                if (centre != null) r = place(c, centre, orderedShifts, used, ALLOCATED, i + 1, null);
            }
            if (r == null && useFallback) {
                String origin = prefs.get(0);
                Set<String> preferred = new HashSet<>();
                prefs.forEach(p -> preferred.add(p.toLowerCase(Locale.ROOT)));
                Centre nearest = null;
                int nearestKm = Integer.MAX_VALUE;
                for (Centre ce : orderedCentres) {
                    if (preferred.contains(ce.city().toLowerCase(Locale.ROOT)) || free(ce, orderedShifts, used) == 0) continue;
                    Optional<Integer> km = CityCoordinates.distanceKm(origin, ce.city());
                    if (km.isPresent() && (km.get() < nearestKm || (km.get() == nearestKm && nearest != null
                            && free(ce, orderedShifts, used) > free(nearest, orderedShifts, used)))) {
                        nearest = ce;
                        nearestKm = km.get();
                    }
                }
                if (nearest != null) {
                    r = place(c, nearest, orderedShifts, used, FALLBACK, null, nearestKm);
                    r = new Result(r.applicationId(), r.outcome(), null, r.city(), r.centreId(), r.labId(), r.shiftId(), r.seatNo(), nearestKm,
                            null, (anyCentreIn(orderedCentres, prefs) ? "Preferred cities full" : "No active centre in preferred cities")
                            + "; nearest city " + nearest.city() + " (" + nearestKm + " km straight-line from " + origin + ")");
                }
            }
            if (r == null) {
                r = anyCentreIn(orderedCentres, prefs)
                        ? pending(c, "PREFERRED_CITIES_FULL", "All preferred cities are full" + (useFallback ? " and no nearby city has a free seat" : ""))
                        : pending(c, "NO_CENTRE_IN_PREFERRED_CITIES", "No active centre in any preferred city"
                        + (useFallback ? " and no nearby city has a free seat" : ""));
            }
            out.add(r);
        }
        return out;
    }

    private static boolean anyCentreIn(List<Centre> centres, List<String> cities) {
        return centres.stream().anyMatch(ce -> cities.stream().anyMatch(p -> p.equalsIgnoreCase(ce.city())));
    }

    private static Centre bestCentre(List<Centre> centres, String city, List<Shift> shifts, Map<String, BitSet> used) {
        Centre best = null;
        int bestFree = 0;
        for (Centre ce : centres) {
            if (!ce.city().equalsIgnoreCase(city)) continue;
            int f = free(ce, shifts, used);
            if (f > bestFree) {
                best = ce;
                bestFree = f;
            }
        }
        return best;
    }

    private static int free(Centre ce, List<Shift> shifts, Map<String, BitSet> used) {
        int f = 0;
        for (Shift s : shifts) {
            for (Lab l : ce.labs()) {
                BitSet b = used.get(l.id() + ":" + s.id());
                int taken = b == null ? 0 : b.get(1, l.seats() + 1).cardinality();
                f += l.seats() - taken;
            }
        }
        return f;
    }

    private static Result place(Candidate c, Centre ce, List<Shift> shifts, Map<String, BitSet> used, String outcome,
                                Integer rank, Integer km) {
        List<Lab> labs = ce.labs().stream().sorted(Comparator.comparing(Lab::code)).toList();
        for (Shift s : shifts) {
            for (Lab l : labs) {
                BitSet b = used.computeIfAbsent(l.id() + ":" + s.id(), x -> new BitSet());
                int seat = b.nextClearBit(1);
                if (seat <= l.seats()) {
                    b.set(seat);
                    return new Result(c.applicationId(), outcome, rank, ce.city(), ce.id(), l.id(), s.id(), seat, km, null,
                            outcome.equals(FALLBACK) ? "Preferred cities full; nearest city " + ce.city() + " (" + km + " km straight-line)"
                                    : "Preference " + rank + ": " + ce.city());
                }
            }
        }
        return null;
    }

    private static Result pending(Candidate c, String code, String reason) {
        return new Result(c.applicationId(), PENDING, null, null, null, null, null, null, null, code, reason);
    }

    public static String seatKey(Long labId, Long shiftId, int seatNo) {
        return labId + ":" + shiftId + ":" + seatNo;
    }
}
