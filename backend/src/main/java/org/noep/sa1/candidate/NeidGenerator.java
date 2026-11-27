package org.noep.sa1.candidate;

import lombok.RequiredArgsConstructor;
import org.noep.common.util.Refs;
import org.springframework.stereotype.Component;

/**
 * Permanent National Examination ID: "N" + 10 random digits + Luhn check digit (e.g. N48271930556).
 * Random (not derived from personal data), validated by a check digit, unique (checked here and
 * enforced by a unique constraint).
 */
@Component
@RequiredArgsConstructor
public class NeidGenerator {

    private final CandidateRepository candidates;

    public String next() {
        for (int i = 0; i < 20; i++) {
            String body = Refs.digits(10);
            String neid = "N" + body + Refs.luhnCheckDigit(body);
            if (!candidates.existsByNeid(neid)) {
                return neid;
            }
        }
        throw new IllegalStateException("Could not allocate a unique NEID");
    }

    public static boolean isWellFormed(String neid) {
        return neid != null && neid.matches("N\\d{11}") && Refs.luhnValid(neid.substring(1));
    }
}
