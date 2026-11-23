package com.smartcattle.core_service.domain.business_tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationsGivenRepository;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationsGivenRepository.TaskShot;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** "Bò SC-26001 tiêm vắc xin gì gần nhất?": a Tiêm phòng task the owner accepted answers it, named by its vaccine. */
class VaccinationTaskShotsReadToolTest {
    private final UUID farm = UUID.randomUUID(), cow = UUID.randomUUID(), record = UUID.randomUUID(), dose = UUID.randomUUID();
    private final VaccinationService vaccination = mock(VaccinationService.class);
    private final VaccinationsGivenRepository shots = mock(VaccinationsGivenRepository.class);
    private final OperationsReadTools tools = new OperationsReadTools(null, null, vaccination, null, null, null, null, null);

    @Test
    void anAcceptedVaccinationTaskIsTheLatestShotWithItsVaccineAndSource() {
        tools.useTaskShots(shots);
        Instant created = Instant.parse("2026-06-10T01:00:00Z");
        when(vaccination.activeRecords(farm, cow, 0, 10)).thenReturn(PageResponse.of(List.of(new VaccinationRecord(record, farm,
                cow, null, null, "Tụ huyết trùng", "2 ml", LocalDateTime.of(2026, 6, 10, 8, 0), null, null, null, UUID.randomUUID(),
                created, null, "ACTIVE", 1, created)), 0, 10, 1));
        when(shots.taskShots(farm, cow, 10)).thenReturn(List.of(
                new TaskShot(dose, cow, "Vắc xin LMLM", LocalDateTime.of(2026, 11, 15, 9, 0), UUID.randomUUID())));
        when(shots.countTaskShots(farm, cow)).thenReturn(1L);

        var result = tools.execute(farm, new ReadArguments("vaccination.record.list", cow.toString(), null, null, null, null, null));

        @SuppressWarnings("unchecked")
        var page = (PageResponse<Map<String, Object>>) result.data();
        assertThat(page.items()).extracting(m -> m.get("vaccineName")).containsExactly("Vắc xin LMLM", "Tụ huyết trùng");
        assertThat(page.items().getFirst()).containsEntry("recordStatus", "ACCEPTED_TASK")
                .containsEntry("vaccinatedAt", LocalDateTime.of(2026, 11, 15, 9, 0));
        assertThat(page.page().totalElements()).isEqualTo(2);
        assertThat(result.sources()).containsExactly(new SourceRef("MEDICATION_DOSE", dose),
                new SourceRef("VACCINATION_RECORD", record));
    }
}
