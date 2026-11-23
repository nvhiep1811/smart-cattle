package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchStatus;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import com.smartcattle.core_service.domain.sync.journal.SyncCoreProjectionMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SyncCoreProjectionSerializationIntegrationTest {
    @Autowired JsonMapper json;
    @Autowired SyncCoreProjectionMapper mapper;
    private final UUID id = UUID.randomUUID();
    private final UUID farm = UUID.randomUUID();
    private final Instant audit = Instant.parse("2026-09-20T00:00:00Z");

    private JsonNode wire(Object projection) {
        return json.readTree(json.writeValueAsString(projection));
    }

    private Set<String> names(JsonNode node) {
        Set<String> result = new HashSet<>();
        node.properties().forEach(entry -> result.add(entry.getKey()));
        return result;
    }

    @Test void cattleWireAllowlistExcludesPurchasePriceAndPreservesNullsAndDates() {
        var source = new CattleResponse(id, farm, "C01", "Angus", Sex.MALE, null, 12,
                Status.SOLD, null, null, "note", "intake", LocalDate.of(2026, 9, 1),
                new BigDecimal("987654321.00"), new BigDecimal("201.250"), "normal", audit, audit, null);
        var node = wire(mapper.cattle(source));
        assertThat(names(node)).isEqualTo(Set.of("id", "farmId", "code", "breed", "sex", "birthDate",
                "estimatedAgeMonths", "status", "barnId", "productionBatchId", "note", "source",
                "entryDate", "initialWeightKg", "initialHealthStatus", "createdAt", "updatedAt"));
        assertThat(node.toString()).doesNotContain("987654321");
        assertThat(node.get("birthDate").isNull()).isTrue();
        assertThat(node.get("barnId").isNull()).isTrue();
        assertThat(node.get("productionBatchId").isNull()).isTrue();
        assertThat(node.get("entryDate").asString()).isEqualTo("2026-09-01");
        assertThat(node.get("createdAt").asString()).isEqualTo("2026-09-20T00:00:00Z");
        assertThat(node.get("status").asString()).isEqualTo("SOLD");
        assertThat(node.get("farmId").asString()).isEqualTo(farm.toString());
        assertThat(node.get("initialWeightKg").isNumber()).isTrue();
        assertThat(node.get("initialWeightKg").decimalValue()).isEqualByComparingTo("201.250");
    }

    @Test void barnWireExcludesDerivedOccupancy() {
        var node = wire(mapper.barn(new BarnResponse(id, farm, "B1", 0, BarnStatus.INACTIVE,
                null, 999, audit, audit)));
        assertThat(names(node)).isEqualTo(Set.of("id", "farmId", "name", "capacity", "status",
                "description", "createdAt", "updatedAt"));
        assertThat(node.get("capacity").asInt()).isZero();
        assertThat(node.get("description").isNull()).isTrue();
        assertThat(node.get("status").asString()).isEqualTo("INACTIVE");
    }

    @Test void batchWirePreservesOpenEndedDate() {
        var node = wire(mapper.batch(new BatchResponse(id, farm, "Batch1", LocalDate.of(2026, 9, 1),
                null, BatchStatus.ACTIVE, null, audit, audit)));
        assertThat(names(node)).isEqualTo(Set.of("id", "farmId", "name", "startDate", "expectedEndDate",
                "status", "note", "createdAt", "updatedAt"));
        assertThat(node.get("expectedEndDate").isNull()).isTrue();
        assertThat(node.get("note").isNull()).isTrue();
        assertThat(node.get("startDate").asString()).isEqualTo("2026-09-01");
    }

    @Test void growthWireExcludesDerivedAdgAndPreservesBusinessTime() {
        var node = wire(mapper.growth(new GrowthResponse(id, farm, LocalDateTime.of(2026, 9, 2, 8, 30),
                new BigDecimal("212.340"), new BigDecimal("1.234567"), null, audit)));
        assertThat(names(node)).isEqualTo(Set.of("id", "cattleId", "measuredAt", "weightKg", "note", "createdAt"));
        assertThat(LocalDateTime.parse(node.get("measuredAt").asString()))
                .isEqualTo(LocalDateTime.of(2026, 9, 2, 8, 30));
        assertThat(node.get("weightKg").decimalValue()).isEqualByComparingTo("212.340");
        assertThat(node.get("note").isNull()).isTrue();
    }
}
