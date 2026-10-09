package com.smartcattle.core_service.common.observability;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Fixed SQL aggregates; no untrusted query or label enters this repository. */
@Repository
@RequiredArgsConstructor
public class OperationsHealthRepository {
    private final JdbcTemplate jdbc;

    public OperationsHealthDto snapshot(Instant now, boolean emailEnabled, boolean attachmentsEnabled) {
        var queues = new ArrayList<OperationsHealthDto.Queue>();
        queues.add(queue("EMAIL", emailEnabled, """
                SELECT count(*) FILTER (WHERE status IN ('PENDING','SENDING')) AS pending,
                    count(*) FILTER (WHERE (status='PENDING' AND next_attempt_at<=CURRENT_TIMESTAMP)
                        OR (status='SENDING' AND leased_until<=CURRENT_TIMESTAMP)) AS due,
                    count(*) FILTER (WHERE status='DEAD' OR (status='PENDING' AND attempts>0)
                        OR (status='SENDING' AND attempts>1)) AS failed,
                    min(created_at) FILTER (WHERE status IN ('PENDING','SENDING')) AS oldest
                FROM email_outbox WHERE status IN ('PENDING','SENDING','DEAD')
                """, now));
        queues.add(queue("DIAGNOSIS_ORPHAN_CLEANUP", true, """
                SELECT count(*) AS pending,count(*) FILTER (WHERE next_attempt_at<=CURRENT_TIMESTAMP) AS due,
                    count(*) FILTER (WHERE attempt_count>0) AS failed,min(created_at) AS oldest
                FROM diagnosis_image_cleanup_tasks
                """, now));
        queues.add(queue("DIAGNOSIS_PREVIEW_CLEANUP", true, """
                SELECT count(*) AS pending,count(*) FILTER (WHERE
                    (p.state IN ('PENDING_SAVE','EXPIRED') AND p.next_cleanup_at<=CURRENT_TIMESTAMP
                        AND (p.storage_state='CLEANUP_PENDING'
                            OR (p.storage_state='UPLOADING' AND p.storage_lease_expires_at<=CURRENT_TIMESTAMP)
                            OR (p.storage_state='READY' AND p.expires_at<=CURRENT_TIMESTAMP)))
                    OR (p.state='SAVING' AND p.storage_state='READY'
                        AND p.lease_expires_at<=CURRENT_TIMESTAMP-INTERVAL '3 minutes')) AS due,
                    count(*) FILTER (WHERE p.cleanup_attempt_count>0) AS failed,min(p.created_at) AS oldest
                FROM diagnosis_previews p WHERE
                    ((p.state IN ('PENDING_SAVE','EXPIRED')
                        AND p.storage_state IN ('UPLOADING','READY','CLEANUP_PENDING'))
                    OR (p.state='SAVING' AND p.storage_state='READY'))
                    AND NOT EXISTS (SELECT 1 FROM diagnosis_records r WHERE r.farm_id=p.farm_id AND r.preview_id=p.id)
                """, now));
        queues.add(queue("ATTACHMENTS", attachmentsEnabled, """
                SELECT count(*) AS pending,count(*) FILTER (WHERE next_io_at<=CURRENT_TIMESTAMP
                    AND (io_lease_until IS NULL OR io_lease_until<=CURRENT_TIMESTAMP)
                    AND (((state IN ('UPLOADING','DELETE_PENDING','REJECTED','EXPIRED','CANCELLED')
                            OR expires_at<=CURRENT_TIMESTAMP)
                        AND NOT EXISTS (SELECT 1 FROM attachment_upload_attempts a
                            WHERE a.attachment_id=attachments.id AND a.writer_closed_at IS NULL
                                AND a.lease_until+INTERVAL '5 minutes'>CURRENT_TIMESTAMP))
                        OR (state='QUARANTINED' AND expires_at>CURRENT_TIMESTAMP
                            AND EXISTS (SELECT 1 FROM attachment_upload_attempts a
                            WHERE a.attachment_id=attachments.id AND a.status='STORED')))) AS due,
                    count(*) FILTER (WHERE io_failures>0) AS failed,min(created_at) AS oldest
                FROM attachments WHERE state NOT IN ('BOUND','DELETED')
                """, now));
        return new OperationsHealthDto(now, List.copyOf(queues));
    }

    private OperationsHealthDto.Queue queue(String name, boolean enabled, String sql, Instant now) {
        Timestamp lastSuccess = jdbc.query("SELECT last_success_at FROM operational_job_progress WHERE job=?",
                (rs, row) -> rs.getTimestamp(1), name).stream().findFirst().orElse(null);
        return jdbc.queryForObject(sql, (rs, row) -> {
            Timestamp oldest = rs.getTimestamp("oldest");
            return new OperationsHealthDto.Queue(name, enabled, rs.getLong("pending"), rs.getLong("due"),
                    rs.getLong("failed"), oldest == null ? null : Math.max(0, now.getEpochSecond()-oldest.toInstant().getEpochSecond()),
                    lastSuccess == null ? null : lastSuccess.toInstant());
        });
    }
}
