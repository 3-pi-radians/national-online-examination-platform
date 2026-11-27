package org.noep.sa2.vault.domain;

import org.noep.sa2.vault.data.PaperStatus;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static org.noep.sa2.vault.data.PaperStatus.*;

/**
 * Paper version lifecycle: Draft → Submitted → Under review → Approved → Frozen → Encrypted → Scheduled →
 * Released (Rejected → Draft for revision). Content is editable only in DRAFT; from FROZEN on it is immutable
 * and any change requires a new version.
 */
public final class PaperWorkflow {
    private static final Map<PaperStatus, Set<PaperStatus>> NEXT = new EnumMap<>(PaperStatus.class);

    static {
        NEXT.put(DRAFT, EnumSet.of(SUBMITTED, SUPERSEDED));
        NEXT.put(SUBMITTED, EnumSet.of(UNDER_REVIEW, SUPERSEDED));
        NEXT.put(UNDER_REVIEW, EnumSet.of(APPROVED, REJECTED, SUPERSEDED));
        NEXT.put(REJECTED, EnumSet.of(DRAFT, SUPERSEDED));
        NEXT.put(APPROVED, EnumSet.of(FROZEN, SUPERSEDED));
        NEXT.put(FROZEN, EnumSet.of(ENCRYPTED, SUPERSEDED));
        NEXT.put(ENCRYPTED, EnumSet.of(SCHEDULED, SUPERSEDED));
        NEXT.put(SCHEDULED, EnumSet.of(RELEASED, ENCRYPTED, SUPERSEDED));
        NEXT.put(RELEASED, EnumSet.noneOf(PaperStatus.class));
        NEXT.put(SUPERSEDED, EnumSet.noneOf(PaperStatus.class));
    }

    private PaperWorkflow() {}

    public static boolean allowed(PaperStatus from, PaperStatus to) {
        return NEXT.getOrDefault(from, Set.of()).contains(to);
    }

    public static boolean contentEditable(PaperStatus s) {
        return s == DRAFT;
    }

    public static boolean immutable(PaperStatus s) {
        return EnumSet.of(FROZEN, ENCRYPTED, SCHEDULED, RELEASED).contains(s);
    }
}
