package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.business_tool.read.FarmReportReadTools;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRecord;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** Tests producer mapping, not authorization (covered at the real REST/dispatcher boundaries). */
@ExtendWith(MockitoExtension.class)
class ClinicalReadProjectionTest {
    @Mock CareService care;
    @Mock HealthService health;
    @Mock VaccinationService vaccination;
    @InjectMocks OperationsReadTools operations;
    @InjectMocks FarmReportReadTools reports;

    @Test void existingToolReadersPreserveClinicalStateAndVersion() {
        UUID farm=UUID.randomUUID(), id=UUID.randomUUID(); Instant at=Instant.EPOCH;
        when(care.getRecord(farm,id)).thenReturn(new CareRecord(id,farm,null,null,null,null,"Care","Recorded",null,null,at,"VOIDED",2,at));
        when(health.getHealthRecord(farm,id)).thenReturn(new HealthRecord(id,farm,null,null,"Observed",null,Severity.MILD,null,null,null,at,"VOIDED",2,at));
        when(vaccination.getRecord(farm,id)).thenReturn(new VaccinationRecord(id,farm,null,null,null,"Fixture","1 dose",null,null,null,null,null,at,null,"VOIDED",2,at));
        for (String tool:List.of("care.record.get","health.record.get","vaccination.record.get")) {
            var query=new ReadArguments(tool,id.toString(),null,null,null,null,null);
            Result result=tool.startsWith("health")?reports.execute(farm,query):operations.execute(farm,query);
            assertThat(result.data()).isInstanceOf(Map.class);
            Map<?,?> data=(Map<?,?>)result.data();
            assertThat(data.get("recordStatus")).as(tool).isEqualTo("VOIDED");
            assertThat(data.get("recordVersion")).as(tool).isEqualTo(2L);
            assertThat(data.get("updatedAt")).as(tool).isEqualTo(at);
        }
    }
}
