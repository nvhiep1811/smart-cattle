package com.smartcattle.core_service.contract;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

class WorkTimeOpenApiContractTest {
    private final Path docs=Path.of("../../docs/api");
    @Test void newPlanningRoutesResolveFromCoreAndDocumentOwnerAndErrors() throws Exception {
        Map<?,?> core=new Yaml().load(Files.readString(docs.resolve("openapi-core-v1.yaml")));
        var paths=(Map<?,?>)core.get("paths");
        var operations=JsonMapper.builder().build().readTree(Files.readString(docs.resolve("openapi-operations-v1.json")));
        for(String route:List.of("/work-tasks/availability","/work-tasks/execution-rounds","/work-tasks/execution-rounds/{id}","/work-tasks/execution-rounds/{id}/split","/work-tasks/time-plans/{sourceType}/{sourceId}")) {
            assertThat(paths.containsKey(route)).as(route).isTrue();
            assertThat(operations.path("paths").has(route)).as(route).isTrue();
            String contract=operations.path("paths").get(route).toString();
            assertThat(contract).contains("Owner","400","403");
            if(!route.endsWith("availability")&&!route.endsWith("{id}"))assertThat(contract).contains("409","components/parameters/IdempotencyKey");
        }
        assertThat(((Map<?,?>)((Map<?,?>)((Map<?,?>)core.get("components")).get("parameters")).get("IdempotencyKey")).get("name")).isEqualTo("Idempotency-Key");
    }
    @Test void explicitTimingAndLegacyNullableFactsAreInOperationsContract() throws Exception {
        var s=JsonMapper.builder().build().readTree(Files.readString(docs.resolve("openapi-operations-v1.json"))).path("components").path("schemas");
        assertThat(s.path("WorkTaskCreateRequest").path("required").toString()).contains("busyUntil");
        for(String name:List.of("FeedScheduleRequest","CareScheduleRequest"))assertThat(s.path(name).path("required").toString()).contains("durationMinutes");
        for(String name:List.of("FeedSchedulePatch","CareSchedulePatch"))assertThat(s.path(name).path("properties").has("expectedTimePlanVersion")).isTrue();
        for(String name:List.of("timeSlotId","timingState","plannedStartsAt","plannedEndsAt","timePlanVersion","executionRoundId","executionOverrun","deadlineOverdue","evaluatedAt"))
            assertThat(s.path("WorkTask").path("properties").has(name)).as(name).isTrue();
        assertThat(s.path("AvailabilityQuery").path("properties").path("size").path("maximum").asInt()).isEqualTo(100);
        assertThat(s.path("MemberAvailability").path("properties").path("busy").path("maxItems").asInt()).isEqualTo(50);
        assertThat(s.path("RoundRequest").path("properties").has("allowParallel")).isFalse();
    }
    @Test void agentNewInputsAndReadableLegacyChangesAreDistinct() throws Exception {
        Map<?,?> root=new Yaml().load(Files.readString(docs.resolve("openapi-agent-v1.yaml")));
        var schemas=(Map<?,?>)((Map<?,?>)root.get("components")).get("schemas");
        var request=(Map<?,?>)schemas.get("CareScheduleProposalRequest");
        assertThat(((List<?>)request.get("required")).contains("durationMinutes")).isTrue();
        for(String name:List.of("CareScheduleProposalChanges","FeedingScheduleProposalChanges","VaccinationScheduleProposalChanges")) {
            var changes=(Map<?,?>)schemas.get(name);
            assertThat(((Map<?,?>)changes.get("properties")).containsKey("durationMinutes")).isTrue();
            assertThat(((List<?>)changes.get("required")).contains("durationMinutes")).isFalse();
        }
    }
    @Test void handoffExplainsIndependentDeadlineAndAdvisoryPreflight() throws Exception {
        String handoff=Files.readString(docs.resolve("work-assignment-occupancy-handoff.md"));
        assertThat(handoff).contains("busyUntil","dueAt","REPLAN_REQUIRED","UNVERIFIED","409","15432","16379","FE/mobile");
        assertThat(handoff.toLowerCase()).contains("không đoán");
    }
}
