package org.noep.sa1.allocation;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Serialises every allocation change for one examination (preview confirmation, manual assignment,
 * reassignment, cancellation): the caller's transaction holds a row lock on allocation_exam_lock.
 * Unique keys in the schema remain the last line of defence against double booking.
 */
@Component
public class ExamLockRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate separate;

    public ExamLockRepository(JdbcTemplate jdbc, PlatformTransactionManager tx) {
        this.jdbc = jdbc;
        this.separate = new TransactionTemplate(tx);
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Must be called inside a transaction; blocks until the lock for this exam is free. */
    public void lock(Long examId) {
        Integer n = jdbc.queryForObject("select count(*) from allocation_exam_lock where exam_id = ?", Integer.class, examId);
        if (n == null || n == 0) {
            try {
                // created in its own short transaction so a concurrent creator cannot abort the caller's transaction
                separate.executeWithoutResult(s -> jdbc.update("insert into allocation_exam_lock (exam_id) values (?)", examId));
            } catch (DataIntegrityViolationException ignored) {
                // created concurrently by another transaction
            }
        }
        jdbc.queryForObject("select exam_id from allocation_exam_lock where exam_id = ? for update", Long.class, examId);
    }
}
