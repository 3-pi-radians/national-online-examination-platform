package org.noep.sa1.application;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Year;

/** Database sequences guarantee unique, gap-tolerant application and receipt numbers. */
@Component
@RequiredArgsConstructor
public class NumberSequences {

    private final JdbcTemplate jdbc;

    /** e.g. NOEP-2026-CUETUG27-1000007 (different format from the NEID). */
    public String nextApplicationNumber(String examCode) {
        Long n = jdbc.queryForObject("select nextval('application_number_seq')", Long.class);
        return "NOEP-" + Year.now() + "-" + examCode.replace("-", "") + "-" + n;
    }

    public String nextReceiptNumber() {
        Long n = jdbc.queryForObject("select nextval('receipt_number_seq')", Long.class);
        return "RCPT-" + Year.now() + "-" + n;
    }
}
