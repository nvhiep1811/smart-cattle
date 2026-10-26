package com.smartcattle.core_service.integration.operations.vaccination;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class VaccineReconciliationIntegrationTest extends VaccineLedgerFixture {
    @Test void thirtyDosesEighteenUsedTwelveReturnedBalances() throws Exception {
        Actor owner = owner(); UUID session = opened(owner, null), lot = lot(owner, "DOSE");
        move(owner, session, lot, "ISSUE", "30");
        allocate(owner, session, record(owner, session), lot, "18");
        move(owner, session, lot, "RETURN_USABLE", "12");
        var row = line(owner, session, lot);
        assertThat(row.path("issued").decimalValue()).isEqualByComparingTo("30");
        assertThat(row.path("used").decimalValue()).isEqualByComparingTo("18");
        assertThat(row.path("returned").decimalValue()).isEqualByComparingTo("12");
        assertThat(row.path("difference").decimalValue()).isZero();
    }
    @Test void decimalMlExactNotFloat() throws Exception {
        Actor owner = owner(); UUID session = opened(owner, null), lot = lot(owner, "ML");
        move(owner, session, lot, "ISSUE", "0.3");
        allocate(owner, session, record(owner, session), lot, "0.1");
        allocate(owner, session, record(owner, session), lot, "0.2");
        assertThat(line(owner, session, lot).path("difference").decimalValue()).isZero();
        for (String invalid : List.of("0", "-1", "0.0000001", "1000000000000"))
            write(owner, path(session, "movements"), movement(lot, "ISSUE", invalid, version(owner, session)), 400);
    }
    @Test void crossLotUnitProductDenied() throws Exception {
        Actor owner = owner(), foreign = owner(); UUID session = opened(owner, null);
        UUID valid = lot(owner, "DOSE"), ml = lot(owner, "ML"), wrong = lot(owner, "DOSE", "OTHER"), outside = lot(foreign, "DOSE");
        move(owner, session, valid, "ISSUE", "1");
        write(owner, path(session, "movements"), movement(wrong, "ISSUE", "1", version(owner, session)), 400);
        write(owner, path(session, "movements"), movement(outside, "ISSUE", "1", version(owner, session)), 404);
        move(owner, session, ml, "ISSUE", "2");
        UUID record = record(owner, session);
        write(owner, path(session, "allocations"), Map.of("recordId", record, "allocations", List.of(
                Map.of("lotId", valid, "quantity", 1), Map.of("lotId", ml, "quantity", 1)),
                "expectedVersion", version(owner, session), "reason", "Mixed unit fixture"), 400);
        write(owner, path(session, "allocations"), allocation(record, outside, "1", version(owner, session)), 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE session_id=?", Integer.class, session)).isZero();
    }
    @Test void usedDerivedFromAllocations() throws Exception {
        Actor owner = owner(); UUID session = opened(owner, null), lot = lot(owner, "DOSE"), record = record(owner, session);
        move(owner, session, lot, "ISSUE", "3");
        allocate(owner, session, record, lot, "2");
        allocate(owner, session, record, lot, "1");
        assertThat(line(owner, session, lot).path("used").decimalValue()).isEqualByComparingTo("1");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE session_id=?", Integer.class, session)).isEqualTo(3);
        var request = allocation(record, lot, "1", version(owner, session)); String key = UUID.randomUUID().toString();
        call(as(post(path(session, "allocations")), owner).header("Idempotency-Key", key), request, 200);
        long count = jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE session_id=?", Long.class, session);
        call(as(post(path(session, "allocations")), owner).header("Idempotency-Key", key), request, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE session_id=?", Long.class, session)).isEqualTo(count);
    }
    @Test void workerCannotSelfConfirmWaste() throws Exception {
        Actor owner = owner(), worker = worker(owner); UUID session = opened(owner, worker), lot = lot(owner, "DOSE");
        write(worker, path(session, "movements"), movement(lot, "ISSUE", "2", version(worker, session)), 403);
        move(owner, session, lot, "ISSUE", "2");
        move(worker, session, lot, "WASTE", "1"); UUID waste = lastMovement(session);
        write(worker, path(session, "movements/" + waste + "/confirm"), Map.of("expectedVersion", version(worker, session), "reason", "Self confirmation"), 403);
        write(owner, path(session, "movements/" + waste + "/confirm"), Map.of("expectedVersion", version(owner, session), "reason", "Independent check"), 200);
        move(owner, session, lot, "DISCARD", "1"); UUID own = lastMovement(session);
        write(owner, path(session, "movements/" + own + "/confirm"), Map.of("expectedVersion", version(owner, session), "reason", "Self confirmation"), 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_material_confirmations WHERE session_id=?", Integer.class, session)).isEqualTo(1);
    }
    @Test void compensationIsAppendOnlyAndCannotDoubleReverse() throws Exception {
        Actor owner = owner(); UUID session = opened(owner, null), lot = lot(owner, "DOSE");
        move(owner, session, lot, "ISSUE", "3"); UUID issued = lastMovement(session);
        var correction = movement(lot, "COMPENSATION", "1", version(owner, session)); correction.put("compensatesId", issued);
        write(owner, path(session, "movements"), correction, 200);
        correction.put("expectedVersion", version(owner, session)); correction.put("quantity", 3);
        write(owner, path(session, "movements"), correction, 409);
        assertThat(line(owner, session, lot).path("issued").decimalValue()).isEqualByComparingTo("2");
        assertThat(jdbc.queryForObject("SELECT quantity FROM vaccine_material_movements WHERE id=?", BigDecimal.class, issued)).isEqualByComparingTo("3");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_material_movements WHERE session_id=?", Integer.class, session)).isEqualTo(2);
    }
    @Test void snapshotCannotBeChangedByLotEdit() throws Exception {
        Actor owner = owner(); UUID session = opened(owner, null), lot = lot(owner, "DOSE");
        move(owner, session, lot, "ISSUE", "3");
        jdbc.update("UPDATE vaccine_lots SET unit='ML',label_dose_reference='Tampered fixture',expiry_date='2028-01-01' WHERE id=?", lot);
        move(owner, session, lot, "ISSUE", "1");
        var snapshot = jdbc.queryForMap("SELECT unit,label_dose_reference,expiry_date FROM vaccine_session_lots WHERE session_id=? AND lot_id=?", session, lot);
        assertThat(snapshot.get("unit")).isEqualTo("DOSE");
        assertThat(snapshot.get("label_dose_reference")).isEqualTo("One defined dose");
        assertThat(snapshot.get("expiry_date").toString()).isEqualTo("2027-01-01");
        assertThat(line(owner, session, lot).path("unit").asText()).isEqualTo("DOSE");
    }
}
