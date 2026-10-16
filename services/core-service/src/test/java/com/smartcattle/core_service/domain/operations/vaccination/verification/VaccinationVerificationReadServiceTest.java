package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.RecordVerification;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.VerificationStatus;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VaccinationVerificationReadServiceTest {
    @Test void immutableRecordIdsDoNotThrowDuringNullValidation() {
        UUID farm=UUID.randomUUID(),id=UUID.randomUUID();
        var guard=mock(CattleCommandGuard.class);var jdbc=mock(JdbcTemplate.class);
        var access=mock(VaccinationSessionAccess.class);var sessions=mock(VaccinationExecutionRepository.class);
        var projection=new RecordVerification(id,null,VerificationStatus.NOT_REQUIRED);
        when(guard.authorize(farm,false)).thenReturn(UUID.randomUUID());when(access.owner()).thenReturn(true);
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<RecordVerification>>any(), any(Object[].class)))
                .thenReturn(List.of(projection));
        assertThat(new VaccinationVerificationReadService(guard,new VaccinationVerificationQueryRepository(jdbc),access,sessions).forRecords(farm,List.of(id))).containsEntry(id,projection);
    }
}
