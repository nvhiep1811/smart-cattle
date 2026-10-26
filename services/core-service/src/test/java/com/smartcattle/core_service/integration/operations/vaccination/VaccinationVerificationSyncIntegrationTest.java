package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader.Projection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

class VaccinationVerificationSyncIntegrationTest extends VaccineLedgerFixture {
    @Autowired SyncSnapshotProjectionReader snapshots;
    private Actor deviceActor;

    @AfterEach void removeSyncDevice() {
        if (deviceActor == null) return;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("DELETE FROM sync_push_receipts WHERE farm_id=?", deviceActor.farm());
            jdbc.update("DELETE FROM sync_devices WHERE user_id=?", deviceActor.user());
        });
    }

    @Test void offlineActualReplayHasOneRecordAndSafeProducerAndBootstrapLink() throws Exception {
        var owner = owner(); var worker = worker(owner); deviceActor = worker;
        UUID session = opened(owner, worker);
        UUID device = UUID.fromString(write(worker, "/sync/devices", Map.of("installationId", UUID.randomUUID(),
                "platform", "ANDROID", "appVersion", "1.0"), 200).path("id").asText());
        var payload = actual(cattle(owner)); payload.put("executionSessionId", session);
        UUID operationId = UUID.randomUUID();
        var request = Map.of("deviceId", device, "operations", List.of(Map.of("operationId", operationId,
                "type", "VACCINATION_RECORD_CREATE", "payload", payload)));
        var applied = write(worker, "/sync/push", request, 200).path("results").get(0);
        var replay = write(worker, "/sync/push", request, 200).path("results").get(0);
        assertThat(applied.path("status").asText()).isEqualTo("APPLIED");
        assertThat(replay.path("status").asText()).isEqualTo("REPLAYED");
        assertThat(replay.path("resourceId")).isEqualTo(applied.path("resourceId"));
        UUID record = UUID.fromString(applied.path("resourceId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?", Integer.class, owner.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_execution_record_links WHERE session_id=?", Integer.class, session)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE session_id=?", Integer.class, session)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_type='VACCINATION_SESSION'", Integer.class, owner.farm())).isZero();
        String producer = jdbc.queryForObject("SELECT payload::text FROM sync_change_logs WHERE farm_id=? AND entity_type='VACCINATION_RECORD' AND entity_id=?",
                String.class, owner.farm(), record);
        assertThat(json.readTree(producer).path("executionSessionId").asText()).isEqualTo(session.toString());
        var binding = new Binding(owner.farm(), worker.user(), membership(worker), device, "FIELD_WORKER", 1);
        var page = new TransactionTemplate(transactions).execute(tx -> snapshots.read(Projection.VACCINATION_RECORD, binding, 0, 50));
        assertThat(page).hasSize(1);
        assertThat(page.get(0).data().path("executionSessionId").asString()).isEqualTo(session.toString());
        assertThat(producer + page.get(0).data()).doesNotContain("samples", "reviewRequired", "reviewInputVersion",
                "latitude", "longitude", "downloadPath", "attachmentIds", "verificationStatus");
    }

    @Test void delayedOfflineRecordRemainsLateWithoutChangingFrozenSamples() throws Exception {
        var owner = owner(); var worker = worker(owner); deviceActor = worker;
        UUID session = opened(owner, worker); UUID lot = lot(owner, "DOSE");
        move(owner, session, lot, "ISSUE", "1");
        var firstBody = actual(cattle(owner)); firstBody.put("executionSessionId", session);
        UUID first = UUID.fromString(write(worker, "/vaccination-records", firstBody, 201).path("id").asText());
        allocate(worker, session, first, lot, "1");
        write(owner, path(session, "submissions"), Map.of("expectedVersion", version(owner, session)), 200);
        String frozen = jdbc.queryForObject("SELECT string_agg(id::text,',' ORDER BY id) FROM vaccination_review_samples WHERE session_id=?", String.class, session);
        UUID device = UUID.fromString(write(worker, "/sync/devices", Map.of("installationId", UUID.randomUUID(),
                "platform", "ANDROID", "appVersion", "1.0"), 200).path("id").asText());
        var payload = actual(cattle(owner)); payload.put("executionSessionId", session);
        var request = Map.of("deviceId", device, "operations", List.of(Map.of("operationId", UUID.randomUUID(),
                "type", "VACCINATION_RECORD_CREATE", "payload", payload)));
        var result = write(worker, "/sync/push", request, 200).path("results").get(0);
        assertThat(result.path("status").asText()).isEqualTo("APPLIED");
        UUID late = UUID.fromString(result.path("resourceId").asText());
        assertThat(jdbc.queryForObject("SELECT association_kind FROM vaccination_execution_record_links WHERE record_id=?", String.class, late)).isEqualTo("LATE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohort_records WHERE record_id=?", Integer.class, late)).isZero();
        assertThat(jdbc.queryForObject("SELECT string_agg(id::text,',' ORDER BY id) FROM vaccination_review_samples WHERE session_id=?", String.class, session)).isEqualTo(frozen);
        assertThat(verification(owner, late).path("status").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(write(worker, "/sync/push", request, 200).path("results").get(0).path("status").asText()).isEqualTo("REPLAYED");
    }
}
