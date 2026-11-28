package org.noep.sa1.allocation;

import org.junit.jupiter.api.Test;
import org.noep.sa1.allocation.AllocationEngine.*;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Pure unit tests of the allocation rules (no Spring, no database). */
class AllocationEngineTest {

    static final Instant T0 = Instant.parse("2027-02-01T03:30:00Z");
    static final Shift S1 = new Shift(1L, T0), S2 = new Shift(2L, T0.plusSeconds(6 * 3600));

    static Candidate cand(long id, String... cities) {
        return new Candidate(id, T0.minusSeconds(100_000 - id), List.of(cities));
    }

    static Centre centre(long id, String code, String city, int... seats) {
        List<Lab> labs = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) labs.add(new Lab(id * 10 + i, "LAB-" + (char) ('A' + i), seats[i]));
        return new Centre(id, code, city, labs);
    }

    static List<Result> run(List<Candidate> c, List<Centre> centres, boolean fallback) {
        return AllocationEngine.allocate(c, List.of(S1), centres, Set.of(), fallback);
    }

    @Test void firstPreferenceWhenAvailable() {
        Result r = run(List.of(cand(1, "Delhi", "Mumbai")), List.of(centre(1, "D1", "Delhi", 5), centre(2, "M1", "Mumbai", 5)), false).get(0);
        assertThat(r.outcome()).isEqualTo("ALLOCATED");
        assertThat(r.preferenceRank()).isEqualTo(1);
        assertThat(r.city()).isEqualTo("Delhi");
    }

    @Test void secondPreferenceWhenFirstFull() {
        List<Result> rs = run(List.of(cand(1, "Delhi"), cand(2, "Delhi", "Mumbai")),
                List.of(centre(1, "D1", "Delhi", 1), centre(2, "M1", "Mumbai", 5)), false);
        assertThat(rs.get(1).city()).isEqualTo("Mumbai");
        assertThat(rs.get(1).preferenceRank()).isEqualTo(2);
    }

    @Test void thirdPreferenceWhenFirstTwoFull() {
        List<Result> rs = run(List.of(cand(1, "Delhi", "Mumbai"), cand(2, "Mumbai"), cand(3, "Delhi", "Mumbai", "Pune")),
                List.of(centre(1, "D1", "Delhi", 1), centre(2, "M1", "Mumbai", 1), centre(3, "P1", "Pune", 1)), false);
        assertThat(rs.get(2).city()).isEqualTo("Pune");
        assertThat(rs.get(2).preferenceRank()).isEqualTo(3);
    }

    @Test void allPreferencesFullWithoutFallbackIsPending() {
        Result r = run(List.of(cand(1, "Delhi"), cand(2, "Delhi")), List.of(centre(1, "D1", "Delhi", 1), centre(2, "M1", "Mumbai", 5)), false).get(1);
        assertThat(r.outcome()).isEqualTo("PENDING");
        assertThat(r.reasonCode()).isEqualTo("PREFERRED_CITIES_FULL");
    }

    @Test void fallbackChoosesNearestCity() {
        // Delhi full; Kanpur (~400 km) is nearer than Mumbai (~1150 km)
        List<Result> rs = run(List.of(cand(1, "Delhi"), cand(2, "Delhi")),
                List.of(centre(1, "D1", "Delhi", 1), centre(2, "M1", "Mumbai", 5), centre(3, "K1", "Kanpur", 5)), true);
        assertThat(rs.get(1).outcome()).isEqualTo("FALLBACK");
        assertThat(rs.get(1).city()).isEqualTo("Kanpur");
        assertThat(rs.get(1).preferenceRank()).isNull();
        assertThat(rs.get(1).distanceKm()).isBetween(350, 450);
    }

    @Test void fallbackWithNoFreeSeatAnywhereIsPending() {
        Result r = run(List.of(cand(1, "Delhi"), cand(2, "Delhi")), List.of(centre(1, "D1", "Delhi", 1)), true).get(1);
        assertThat(r.outcome()).isEqualTo("PENDING");
    }

    @Test void unknownCityIsNeverAFallbackTarget() {
        Result r = run(List.of(cand(1, "Delhi"), cand(2, "Delhi")), List.of(centre(1, "D1", "Delhi", 1), centre(2, "X1", "Atlantis", 9)), true).get(1);
        assertThat(r.outcome()).isEqualTo("PENDING");
    }

    @Test void noCentreInPreferredCities() {
        Result r = run(List.of(cand(1, "Patna")), List.of(centre(1, "D1", "Delhi", 5)), false).get(0);
        assertThat(r.reasonCode()).isEqualTo("NO_CENTRE_IN_PREFERRED_CITIES");
    }

    @Test void noPreferences() {
        assertThat(run(List.of(cand(1)), List.of(centre(1, "D1", "Delhi", 5)), true).get(0).reasonCode()).isEqualTo("NO_PREFERENCES");
    }

    @Test void noActiveCentres() {
        assertThat(run(List.of(cand(1, "Delhi")), List.of(), true).get(0).reasonCode()).isEqualTo("NO_ACTIVE_CENTRE");
    }

    @Test void noShifts() {
        Result r = AllocationEngine.allocate(List.of(cand(1, "Delhi")), List.of(), List.of(centre(1, "D1", "Delhi", 5)), Set.of(), true).get(0);
        assertThat(r.reasonCode()).isEqualTo("NO_SHIFTS");
    }

    @Test void capacityIsNeverExceeded() {
        List<Candidate> many = new ArrayList<>();
        for (long i = 1; i <= 50; i++) many.add(cand(i, "Delhi"));
        List<Result> rs = run(many, List.of(centre(1, "D1", "Delhi", 7, 3)), false);
        assertThat(rs.stream().filter(r -> r.outcome().equals("ALLOCATED")).count()).isEqualTo(10);
        assertThat(rs.stream().filter(r -> r.outcome().equals("PENDING")).count()).isEqualTo(40);
    }

    @Test void noSeatIsAssignedTwice() {
        List<Candidate> many = new ArrayList<>();
        for (long i = 1; i <= 30; i++) many.add(cand(i, "Delhi"));
        List<Result> rs = AllocationEngine.allocate(many, List.of(S1, S2), List.of(centre(1, "D1", "Delhi", 8, 7)), Set.of(), false);
        Set<String> seats = new HashSet<>();
        rs.stream().filter(r -> r.seatNo() != null).forEach(r -> assertThat(seats.add(AllocationEngine.seatKey(r.labId(), r.shiftId(), r.seatNo()))).isTrue());
        assertThat(seats).hasSize(30);
    }

    @Test void earlierShiftFillsFirst() {
        List<Result> rs = AllocationEngine.allocate(List.of(cand(1, "Delhi"), cand(2, "Delhi"), cand(3, "Delhi")), List.of(S2, S1),
                List.of(centre(1, "D1", "Delhi", 2)), Set.of(), false);
        assertThat(rs.get(0).shiftId()).isEqualTo(1L);
        assertThat(rs.get(1).shiftId()).isEqualTo(1L);
        assertThat(rs.get(2).shiftId()).isEqualTo(2L);
    }

    @Test void spreadsAcrossCentresOfACity() {
        List<Result> rs = run(List.of(cand(1, "Delhi"), cand(2, "Delhi"), cand(3, "Delhi"), cand(4, "Delhi")),
                List.of(centre(1, "D1", "Delhi", 4), centre(2, "D2", "Delhi", 4)), false);
        assertThat(rs.stream().filter(r -> r.centreId() == 1L).count()).isEqualTo(2);
        assertThat(rs.stream().filter(r -> r.centreId() == 2L).count()).isEqualTo(2);
    }

    @Test void earlierSubmissionGetsPriority() {
        Candidate late = new Candidate(1L, T0, List.of("Delhi"));
        Candidate early = new Candidate(2L, T0.minusSeconds(3600), List.of("Delhi"));
        List<Result> rs = run(List.of(late, early), List.of(centre(1, "D1", "Delhi", 1)), false);
        assertThat(rs.stream().filter(r -> r.outcome().equals("ALLOCATED")).findFirst().orElseThrow().applicationId()).isEqualTo(2L);
    }

    @Test void deterministicRegardlessOfInputOrder() {
        List<Candidate> cs = new ArrayList<>();
        for (long i = 1; i <= 20; i++) cs.add(cand(i, i % 2 == 0 ? "Delhi" : "Mumbai", "Pune"));
        List<Centre> centres = List.of(centre(1, "D1", "Delhi", 4), centre(2, "M1", "Mumbai", 3), centre(3, "P1", "Pune", 5));
        List<Result> a = run(cs, centres, true);
        List<Candidate> shuffled = new ArrayList<>(cs);
        Collections.shuffle(shuffled, new Random(7));
        List<Centre> rev = new ArrayList<>(centres);
        Collections.reverse(rev);
        assertThat(run(shuffled, rev, true)).isEqualTo(a);
    }

    @Test void alreadyTakenSeatsAreSkipped() {
        Centre d = centre(1, "D1", "Delhi", 3);
        Set<String> taken = Set.of(AllocationEngine.seatKey(10L, 1L, 1), AllocationEngine.seatKey(10L, 1L, 2));
        List<Result> rs = AllocationEngine.allocate(List.of(cand(1, "Delhi"), cand(2, "Delhi")), List.of(S1), List.of(d), taken, false);
        assertThat(rs.get(0).seatNo()).isEqualTo(3);
        assertThat(rs.get(1).outcome()).isEqualTo("PENDING");
    }

    @Test void citiesMatchCaseInsensitively() {
        assertThat(run(List.of(cand(1, "delhi")), List.of(centre(1, "D1", "Delhi", 1)), false).get(0).outcome()).isEqualTo("ALLOCATED");
    }

    @Test void largeBatchCompletesQuickly() {
        List<Candidate> cs = new ArrayList<>();
        String[] cities = {"Delhi", "Mumbai", "Chennai", "Kolkata", "Bengaluru"};
        for (long i = 1; i <= 20_000; i++) cs.add(cand(i, cities[(int) (i % 5)], cities[(int) ((i + 1) % 5)]));
        List<Centre> centres = new ArrayList<>();
        for (int i = 0; i < 25; i++) centres.add(centre(i + 1, "C" + i, cities[i % 5], 100, 100));
        long t = System.currentTimeMillis();
        List<Result> rs = AllocationEngine.allocate(cs, List.of(S1, S2), centres, Set.of(), true);
        assertThat(System.currentTimeMillis() - t).isLessThan(10_000);
        assertThat(rs.stream().filter(r -> !r.outcome().equals("PENDING")).count()).isEqualTo(10_000);
    }

    @Test void haversineDistances() {
        assertThat(CityCoordinates.distanceKm("Delhi", "Mumbai").orElseThrow()).isBetween(1100, 1200);
        assertThat(CityCoordinates.distanceKm("Delhi", "Nowhere")).isEmpty();
    }
}
