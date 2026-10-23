package com.smartcattle.core_service.integration.operations.work;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** The persisted receipt hash uses Jackson2; adding an absent nullable field must not change old request bytes. */
class WorkTimeReceiptCompatibilityTest {
    @Test void oldTypedRequestDoesNotAcquireNullFieldInReceiptHashInput() {
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
        var request = new CreateRequest("Inspect", null, LocalDateTime.of(2090,1,2,10,0),
                LocalDateTime.of(2090,1,2,12,0), Priority.NORMAL, UUID.randomUUID());
        assertThat(json.valueToTree(request).has("busyUntil")).isFalse();
        assertThat(json.valueToTree(new PatchRequest(0,null,null,false,null,null,null,null)).has("busyUntil")).isFalse();
    }
}
