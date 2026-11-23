package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

abstract class VaccineLedgerFixture extends VaccinationVerificationFixture {
    UUID lot(Actor owner, String unit) throws Exception {
        return lot(owner, unit, "VACCINE-A");
    }
    UUID lot(Actor owner, String unit, String product) throws Exception {
        return UUID.fromString(write(owner, "/vaccine-lots", Map.of("productCode", product,
                "lotNumber", "LOT-" + UUID.randomUUID(), "expiryDate", "2027-01-01", "unit", unit,
                "labelDoseReference", "One defined dose"), 201).path("id").asText());
    }
    UUID opened(Actor owner, Actor assignee) throws Exception {
        var created = write(owner, "/vaccination-execution-sessions", session(null, assignee == null ? null : membership(assignee)), 201);
        return UUID.fromString(open(owner, created).path("id").asText());
    }
    String path(UUID session, String action) {return "/vaccination-execution-sessions/" + session + "/" + action;}
    long version(Actor actor, UUID session) throws Exception {return read(actor, path(session, "").replaceAll("/$", "")).path("version").asLong();}
    Map<String, Object> movement(UUID lot, String kind, String quantity, long version) {
        return new HashMap<>(Map.of("lotId", lot, "kind", kind, "quantity", new BigDecimal(quantity),
                "occurredAt", "2026-10-01T10:00:00", "expectedVersion", version, "reason", "Fixture declaration"));
    }
    JsonNode move(Actor actor, UUID session, UUID lot, String kind, String quantity) throws Exception {
        return write(actor, path(session, "movements"), movement(lot, kind, quantity, version(actor, session)), 200);
    }
    UUID record(Actor actor, UUID session) throws Exception {
        var body = actual(cattle(actor));
        body.put("executionSessionId", session);
        return UUID.fromString(write(actor, "/vaccination-records", body, 201).path("id").asText());
    }
    JsonNode line(Actor actor, UUID session, UUID lot) throws Exception {
        for (JsonNode row : read(actor, path(session, "reconciliation")))
            if (row.path("lotId").asText().equals(lot.toString())) return row;
        throw new AssertionError("Missing reconciliation lot");
    }
    UUID lastMovement(UUID session) {
        return jdbc.queryForObject("SELECT id FROM vaccine_material_movements WHERE session_id=? ORDER BY session_version DESC LIMIT 1", UUID.class, session);
    }
    Map<String, Object> allocation(UUID record, UUID lot, String quantity, long version) {
        return Map.of("recordId", record, "allocations", List.of(Map.of("lotId", lot, "quantity", new BigDecimal(quantity))),
                "expectedVersion", version, "reason", "Fixture dose declaration");
    }
    JsonNode allocate(Actor actor, UUID session, UUID record, UUID lot, String quantity) throws Exception {
        return write(actor, path(session, "allocations"), allocation(record, lot, quantity, version(actor, session)), 200);
    }
}
