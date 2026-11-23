package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.RecordVerification;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.VerificationStatus;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OperationsRemainingSqlExtractionVaccinationTest {
    private final UUID farm=UUID.randomUUID(),session=UUID.randomUUID(),record=UUID.randomUUID();

    @Test void evidenceRecordMembershipAndVersionWriteRetainFarmSessionParameters() {
        var jdbc=mock(JdbcTemplate.class);var repository=new VaccinationEvidenceRepository(jdbc);
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),any(Object[].class))).thenReturn(true);
        assertThat(repository.linkedRecordExists(farm,session,record)).isTrue();
        repository.advanceSessionVersion(farm,session);
        var order=inOrder(jdbc);
        order.verify(jdbc).queryForObject("SELECT EXISTS(SELECT 1 FROM vaccination_execution_record_links WHERE farm_id=? AND session_id=? AND record_id=?)",
                Boolean.class,farm,session,record);
        order.verify(jdbc).update("UPDATE vaccination_execution_sessions SET version=version+1,updated_at=clock_timestamp() WHERE farm_id=? AND id=?",farm,session);
    }

    @Test void verificationQueryKeepsCasePriorityLatestCohortAndInputVersionAndParameterOrder() throws Exception {
        var jdbc=mock(JdbcTemplate.class);UUID second=UUID.randomUUID();
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArgument(0,String.class)).isEqualTo("""
                SELECT r.id,r.execution_session_id,CASE WHEN r.record_status='VOIDED' THEN 'DISPUTED'
                WHEN s.status='CANCELLED' THEN 'PENDING_REVIEW'
                WHEN c.record_id IS NOT NULL AND c.review_required=false THEN 'NOT_REQUIRED'
                WHEN d.outcome='CONFIRMED' THEN 'VERIFIED' WHEN d.outcome='DISPUTED' THEN 'DISPUTED'
                WHEN r.execution_session_id IS NOT NULL THEN 'PENDING_REVIEW'
                WHEN r.created_at<a.activated_at THEN 'LEGACY_UNVERIFIED' ELSE 'NOT_REQUIRED' END AS verification_status
                FROM vaccination_records r CROSS JOIN vaccination_verification_activation a
                LEFT JOIN vaccination_execution_sessions s ON s.farm_id=r.farm_id AND s.id=r.execution_session_id
                LEFT JOIN vaccination_review_cohort_records c ON c.farm_id=r.farm_id AND c.record_id=r.id
                  AND c.session_id=r.execution_session_id AND c.cohort_version=(SELECT max(v.cohort_version)
                    FROM vaccination_review_cohorts v WHERE v.farm_id=r.farm_id AND v.session_id=r.execution_session_id)
                LEFT JOIN LATERAL(SELECT v.outcome FROM vaccination_review_decisions v WHERE v.farm_id=c.farm_id AND v.session_id=c.session_id
                  AND v.record_id=c.record_id AND v.review_input_version=c.review_input_version ORDER BY v.session_version DESC LIMIT 1) d ON true
                WHERE r.farm_id=? AND r.id IN (
                """+"?,?)");
            assertThat(List.of(call.getArguments()).subList(2,5)).containsExactly(farm,record,second);
            var row=mock(ResultSet.class);when(row.getObject("id",UUID.class)).thenReturn(record);
            when(row.getObject("execution_session_id",UUID.class)).thenReturn(session);
            when(row.getString("verification_status")).thenReturn("DISPUTED");
            return List.of(call.getArgument(1,RowMapper.class).mapRow(row,0));
        });
        assertThat(new VaccinationVerificationQueryRepository(jdbc).forRecords(farm,List.of(record,second)))
                .containsExactly(new RecordVerification(record,session,VerificationStatus.DISPUTED));
    }

    @Test void serviceDeduplicatesRequestButRestoresFirstRequestOrderAfterQuery() {
        var guard=mock(FarmCommandGuard.class);var repository=mock(VaccinationVerificationQueryRepository.class);
        var access=mock(VaccinationSessionAccess.class);var sessions=mock(VaccinationExecutionRepository.class);
        UUID second=UUID.randomUUID();var firstRow=new RecordVerification(record,null,VerificationStatus.NOT_REQUIRED);
        var secondRow=new RecordVerification(second,null,VerificationStatus.LEGACY_UNVERIFIED);
        when(access.owner()).thenReturn(true);
        when(repository.forRecords(farm,List.of(record,second))).thenReturn(List.of(secondRow,firstRow));
        var result=new VaccinationVerificationReadService(guard,repository,access,sessions).forRecords(farm,List.of(record,second,record));
        assertThat(result.keySet()).containsExactly(record,second);
        assertThat(result.values()).containsExactly(firstRow,secondRow);
        verifyNoInteractions(sessions);
    }

    @Test void missingRecordFailsBeforeSessionAuthorization() {
        var guard=mock(FarmCommandGuard.class);var repository=mock(VaccinationVerificationQueryRepository.class);
        var access=mock(VaccinationSessionAccess.class);var sessions=mock(VaccinationExecutionRepository.class);
        when(repository.forRecords(farm,List.of(record))).thenReturn(List.of());
        assertThatThrownBy(()->new VaccinationVerificationReadService(guard,repository,access,sessions).forRecords(farm,List.of(record)))
                .isInstanceOf(OperationsNotFoundException.class);
        verifyNoInteractions(access,sessions);
    }
}
