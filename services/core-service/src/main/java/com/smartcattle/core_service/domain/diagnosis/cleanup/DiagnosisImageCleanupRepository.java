package com.smartcattle.core_service.domain.diagnosis.cleanup;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageCleanupTask;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class DiagnosisImageCleanupRepository {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void enqueue(String objectKey, Instant now) {
        insert(objectKey, now);
    }

    /** Joins the diagnosis-save transaction so a committed record always has a durable temp-delete task. */
    @Transactional
    public void enqueueAfterSuccessfulSave(String objectKey, Instant now) {
        insert(objectKey, now);
    }

    private void insert(String objectKey, Instant now) {
        jdbc.update("""
            INSERT INTO diagnosis_image_cleanup_tasks(object_key, created_at, next_attempt_at, attempt_count)
            VALUES (?, ?, ?, 0)
            ON CONFLICT (object_key) DO NOTHING
            """, objectKey, timestamp(now), timestamp(now));
    }

    public List<DiagnosisImageCleanupTask> findDue(Instant now, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("Cleanup task limit must be positive");
        }
        return jdbc.query("""
            SELECT object_key, attempt_count
            FROM diagnosis_image_cleanup_tasks
            WHERE next_attempt_at <= ?
            ORDER BY next_attempt_at, created_at
            LIMIT ?
            """, (row, index) -> new DiagnosisImageCleanupTask(
                row.getString("object_key"), row.getInt("attempt_count")), timestamp(now), limit);
    }

    public int defer(String objectKey, Instant nextAttemptAt) {
        return jdbc.update("""
            UPDATE diagnosis_image_cleanup_tasks
            SET attempt_count = attempt_count + 1, next_attempt_at = ?
            WHERE object_key = ?
            """, timestamp(nextAttemptAt), objectKey);
    }

    public int delete(String objectKey) {
        return jdbc.update("DELETE FROM diagnosis_image_cleanup_tasks WHERE object_key = ?", objectKey);
    }

    private static Timestamp timestamp(Instant value) {
        return Timestamp.from(value);
    }
}
