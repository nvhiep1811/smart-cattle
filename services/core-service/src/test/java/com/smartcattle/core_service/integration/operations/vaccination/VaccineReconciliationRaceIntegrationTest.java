package com.smartcattle.core_service.integration.operations.vaccination;

import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class VaccineReconciliationRaceIntegrationTest extends VaccineLedgerFixture {
    @Test void concurrentLastDoseOneWinner() throws Exception {
        Actor owner = owner(); UUID session = opened(owner, null), lot = lot(owner, "DOSE");
        move(owner, session, lot, "ISSUE", "1");
        UUID first = record(owner, session), second = record(owner, session); long version = version(owner, session);
        CountDownLatch start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var a = threads.submit(() -> {start.await(10, TimeUnit.SECONDS); return mvc.perform(as(post(path(session, "allocations")), owner)
                    .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
                    .content(json.writeValueAsString(allocation(first, lot, "1", version)))).andReturn().getResponse().getStatus();});
            var b = threads.submit(() -> {start.await(10, TimeUnit.SECONDS); return mvc.perform(as(post(path(session, "allocations")), owner)
                    .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
                    .content(json.writeValueAsString(allocation(second, lot, "1", version)))).andReturn().getResponse().getStatus();});
            start.countDown();
            assertThat(List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(line(owner, session, lot).path("used").decimalValue()).isEqualByComparingTo("1");
        UUID loser = jdbc.queryForObject("SELECT r.id FROM vaccination_records r WHERE r.execution_session_id=? AND NOT EXISTS "
                + "(SELECT 1 FROM vaccine_record_allocations a WHERE a.record_id=r.id)", UUID.class, session);
        write(owner, path(session, "allocations"), allocation(loser, lot, "1", version(owner, session)), 409);
    }
}
