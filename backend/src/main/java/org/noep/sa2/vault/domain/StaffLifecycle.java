package org.noep.sa2.vault.domain;

import org.noep.sa2.vault.data.StaffStatus;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.noep.sa2.vault.data.StaffStatus.*;

/** Applied → Under review → Approved / Rejected → Suspended / Revoked (suspension can be lifted; revocation is final). */
public final class StaffLifecycle {
    private static final Map<StaffStatus, Set<StaffStatus>> NEXT = new EnumMap<>(StaffStatus.class);

    static {
        NEXT.put(APPLIED, EnumSet.of(UNDER_REVIEW, REJECTED));
        NEXT.put(UNDER_REVIEW, EnumSet.of(APPROVED, REJECTED));
        NEXT.put(APPROVED, EnumSet.of(SUSPENDED, REVOKED));
        NEXT.put(SUSPENDED, EnumSet.of(APPROVED, REVOKED));
        NEXT.put(REJECTED, EnumSet.noneOf(StaffStatus.class));
        NEXT.put(REVOKED, EnumSet.noneOf(StaffStatus.class));
    }

    private StaffLifecycle() {}

    public static boolean allowed(StaffStatus from, StaffStatus to) {
        return NEXT.getOrDefault(from, Set.of()).contains(to);
    }
}
