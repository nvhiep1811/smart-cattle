package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ClinicalVaccinationRepository {
    private final JdbcTemplate jdbc;

    record Actual(UUID sessionId, String status, long version) { }

    Actual require(UUID farm, UUID record) {
        return jdbc.query("""
                SELECT execution_session_id,record_status,record_version FROM vaccination_records
                WHERE farm_id=? AND id=?
                """, (row, number) -> new Actual(row.getObject("execution_session_id", UUID.class),
                row.getString("record_status"), row.getLong("record_version")), farm, record)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
}
