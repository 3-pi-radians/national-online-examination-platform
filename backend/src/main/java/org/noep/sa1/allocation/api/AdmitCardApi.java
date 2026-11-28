package org.noep.sa1.allocation.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Published SA1 contract "sa1.admit-card.v1": seat allocations and admit cards for exam delivery (SA3).
 * Consumers never read SA1 tables directly.
 */
public interface AdmitCardApi {

    String CONTRACT_VERSION = "sa1.admit-card.v1";

    /** One candidate's seat for one examination shift, as printed on the admit card. */
    record SeatAllocation(String allocationRef, String admitCardNo, boolean cardValid, String applicationNumber, Long candidateId,
                          String neid, String candidateName, String examCode, String examName, String centreCode, String centreName,
                          String centreCity, String labCode, String seatLabel, String shiftCode, Instant shiftStartsAt,
                          int durationMinutes) {}

    record Centre(String centreCode, String name, String city, String status) {}

    /** Resolves the signed token from an admit-card QR code (or a full verification URL). Empty if forged or unknown. */
    Optional<SeatAllocation> byQrToken(String tokenOrUrl);

    /** Resolves the admit card number printed on the card. */
    Optional<SeatAllocation> byAdmitCardNo(String cardNo);

    /** Active allocations at a centre (optionally one examination) – the centre's expected-candidate roster. */
    List<SeatAllocation> roster(String centreCode, String examCode);

    /** Active allocations of one candidate. */
    List<SeatAllocation> forCandidate(Long candidateId);

    List<Centre> centres();
}
