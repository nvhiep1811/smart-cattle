package com.smartcattle.core_service.integration.operations.clinical;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import java.util.Map;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ClinicalRecordLifecycleIntegrationTest {
    private static final String SCHEMA = "clinical_lifecycle_it_" + UUID.randomUUID().toString().replace("-", "");
    @DynamicPropertySource static void isolatedSchema(DynamicPropertyRegistry registry) {
        DedicatedTestDatabase.requireConfiguredTarget();
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
    }
    @AfterAll static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) {
        assertThat(SCHEMA).matches("clinical_lifecycle_it_[a-f0-9]{32}");
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(SCHEMA);
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;
    @MockitoBean OperationsClock clock;
    @BeforeEach void businessTime() { when(clock.now()).thenReturn(LocalDateTime.of(2026,10,23,12,0)); }
    record Actor(UUID farm, UUID user, String token) { }

    @Test void unknownClinicalSubresourceReturnsNotFoundWithoutWeakeningAuthentication() throws Exception {
        Actor actor = owner();
        String path = "/health-records/" + UUID.randomUUID() + "/unsupported-operation";
        mvc.perform(get(path).header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test void completingOpenTreatmentPreservesIdentityFrozenCostAndHistoryWithoutChargingAgain() throws Exception {
        Actor actor = owner();
        String cattle = cattle(actor);
        String medication = write(actor, "/medications", Map.of("name", "Fixture medicine", "dosageForm", "Liquid",
                "unit", "ml", "basicInstructions", "Fixture only", "withdrawalPeriodDays", 0, "referencePrice", 10), 201).path("id").asText();
        JsonNode before = write(actor, "/treatment-records", Map.of("cattleId", cattle, "medicationId", medication,
                "quantityUsed", 2, "conditionDescription", "Observed", "dosage", "Recorded dose",
                "startedAt", "2026-10-20T09:00:00"), 201);
        String id = before.path("id").asText();
        String key = UUID.randomUUID().toString();
        Map<String,Object> completion = Map.of("expectedVersion", 0, "reason", "Follow-up result received",
                "endedAt", "2026-10-20T11:00:00", "result", "Completed observation");
        JsonNode after = call(actor, post("/treatment-records/" + id + "/complete").header("Idempotency-Key", key), completion, 200);
        assertThat(after.path("id").asText()).isEqualTo(id);
        assertThat(after.path("endedAt").asText()).isEqualTo("2026-10-20T11:00:00");
        assertThat(after.path("result").asText()).isEqualTo("Completed observation");
        assertThat(after.path("recordVersion").asLong()).isEqualTo(1);
        assertThat(after.path("costAmount").decimalValue()).isEqualByComparingTo("20");
        assertThat(call(actor, post("/treatment-records/" + id + "/complete").header("Idempotency-Key", key), completion, 200)).isEqualTo(after);
        JsonNode expenses = call(actor, get("/expense-records?size=50"), null, 200).path("items");
        assertThat(expenses.findValuesAsText("sourceId").stream().filter(id::equals)).hasSize(1);
        JsonNode changes = call(actor, get("/treatment-records/" + id + "/corrections"), null, 200).path("items");
        assertThat(changes).hasSize(1);
        assertThat(changes.get(0).path("before").path("endedAt").isNull()).isTrue();
        assertThat(changes.get(0).path("after").path("recordVersion").asLong()).isEqualTo(1);
    }

    @Test void correctingThenVoidingHealthKeepsOriginalAndChangesHealthReport() throws Exception {
        Actor actor = owner();
        String cattle = cattle(actor);
        String id = write(actor, "/health-records", Map.of("cattleId", cattle, "observedAt", "2026-10-20T09:00:00",
                "symptoms", "Original symptom", "severity", "SEVERE"), 201).path("id").asText();
        JsonNode corrected = write(actor, "/health-records/" + id + "/corrections", Map.of("expectedVersion", 0,
                "reason", "Mistyped observation", "values", Map.of("symptoms", "Corrected symptom", "severity", "MILD")), 200);
        assertThat(corrected.path("recordVersion").asLong()).isEqualTo(1);
        assertThat(corrected.path("severity").asText()).isEqualTo("MILD");
        JsonNode history = call(actor, get("/health-records/" + id + "/corrections"), null, 200).path("items");
        assertThat(history).hasSize(1);
        assertThat(history.get(0).at("/before/symptoms").asText()).isEqualTo("Original symptom");
        assertThat(history.get(0).at("/after/symptoms").asText()).isEqualTo("Corrected symptom");
        write(actor, "/health-records/" + id + "/void", Map.of("expectedVersion", 1, "reason", "Observation entered in error"), 200);
        JsonNode detail = call(actor, get("/health-records/" + id), null, 200);
        assertThat(detail.path("recordStatus").asText()).isEqualTo("VOIDED");
        JsonNode report = call(actor, get("/reports/health?from=2026-10-20&to=2026-10-21"), null, 200);
        assertThat(report.path("observations").path("items")).isEmpty();
        assertThat(call(actor, get("/health-records/" + id + "/corrections"), null, 200).path("items")).hasSize(2);
    }

    @Test void treatmentCorrectionUpdatesOneSourceExpenseAndVoidRemovesItFromTotals() throws Exception {
        Actor actor = owner();
        String cattle = cattle(actor);
        String medication = write(actor, "/medications", Map.of("name", "Fixture medicine", "dosageForm", "Liquid",
                "unit", "ml", "basicInstructions", "Fixture only", "withdrawalPeriodDays", 0, "referencePrice", 10), 201).path("id").asText();
        String id = write(actor, "/treatment-records", Map.of("cattleId", cattle, "medicationId", medication,
                "quantityUsed", 2, "conditionDescription", "Observed", "dosage", "Recorded dose",
                "startedAt", "2026-10-20T09:00:00"), 201).path("id").asText();
        JsonNode corrected = write(actor, "/treatment-records/" + id + "/corrections", Map.of("expectedVersion", 0,
                "reason", "Quantity entry corrected", "values", Map.of("conditionDescription", "Observed", "dosage", "Recorded dose",
                        "quantityUsed", 3, "unitPrice", 7)), 200);
        assertThat(corrected.path("costAmount").decimalValue()).isEqualByComparingTo("21");
        JsonNode expenses = call(actor, get("/expense-records?size=50"), null, 200).path("items");
        var matching = new ArrayList<JsonNode>();
        expenses.forEach(row -> {if (row.path("sourceId").asText().equals(id)) matching.add(row);});
        assertThat(matching).hasSize(1);
        assertThat(matching.getFirst().path("amount").decimalValue()).isEqualByComparingTo("21");
        assertThat(call(actor,get("/reports/summary?from=2026-10-20&to=2026-10-21"),null,200)
                .path("expenses").decimalValue()).isEqualByComparingTo("21");
        write(actor, "/treatment-records/" + id + "/void", Map.of("expectedVersion", 1, "reason", "Duplicate clinical entry"), 200);
        JsonNode expense = call(actor, get("/expense-records/" + matching.getFirst().path("id").asText()), null, 200);
        assertThat(expense.path("status").asText()).isEqualTo("VOID");
        assertThat(call(actor,get("/reports/summary?from=2026-10-20&to=2026-10-21"),null,200)
                .path("expenses").decimalValue()).isEqualByComparingTo("0");
        assertThat(call(actor,get("/reports/health?from=2026-10-20&to=2026-10-21"),null,200)
                .path("treatmentCount").asLong()).isZero();
        assertThat(call(actor, get("/treatment-records/" + id), null, 200).path("recordStatus").asText()).isEqualTo("VOIDED");
    }

    @Test void careAndVaccinationVoidsRemainReadableAsHistory() throws Exception {
        Actor actor = owner();
        String cattle = cattle(actor);
        String care = write(actor, "/care-records", Map.of("cattleId", cattle, "performedAt", "2026-10-20T09:00:00",
                "content", "Observed care", "result", "Recorded"), 201).path("id").asText();
        String vaccination = write(actor, "/vaccination-records", Map.of("cattleId", cattle, "vaccinatedAt", "2026-10-20T10:00:00",
                "vaccineName", "Fixture vaccine", "dosage", "Recorded dose"), 201).path("id").asText();
        for (String route : new String[]{"/care-records/" + care, "/vaccination-records/" + vaccination}) {
            write(actor, route + "/void", Map.of("expectedVersion", 0, "reason", "Entered in error"), 200);
            JsonNode current = call(actor, get(route), null, 200);
            assertThat(current.path("recordStatus").asText()).isEqualTo("VOIDED");
            assertThat(current.path("recordVersion").asLong()).isEqualTo(1);
            assertThat(call(actor, get(route + "/corrections"), null, 200).path("items")).hasSize(1);
        }
        assertThat(call(actor,get("/reports/health?from=2026-10-20&to=2026-10-21"),null,200)
                .path("vaccinationCount").asLong()).isZero();
    }

    @Test void currentOwnerIsRequiredBeforeAnyReplayOrHistoricalRead() throws Exception {
        Actor owner = owner(), other = owner();
        String id = write(owner,"/health-records",Map.of("cattleId",cattle(owner),"observedAt","2026-10-20T09:00:00",
                "symptoms","Original","severity","MILD"),201).path("id").asText();
        String route="/health-records/"+id+"/corrections",key=UUID.randomUUID().toString();
        Map<String,Object> body=Map.of("expectedVersion",0,"reason","Observation corrected","values",Map.of("symptoms","New","severity","MILD"));
        call(owner,post(route).header("Idempotency-Key",key),body,200);
        call(other,get(route),null,404);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",UUID.randomUUID(),owner.farm(),other.user());
        Actor worker = new Actor(owner.farm(),other.user(),other.token());
        call(worker,get(route),null,403);
        call(worker,post(route).header("Idempotency-Key",key),body,403);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",owner.farm(),owner.user());
        entities.clear();
        call(owner,post(route).header("Idempotency-Key",key),body,403);
        call(owner,get(route),null,403);
    }

    @Test void voidReplayIsStableAndCannotBeUsedToUndoTheVoid() throws Exception {
        Actor actor=owner();
        String id=write(actor,"/care-records",Map.of("cattleId",cattle(actor),"performedAt","2026-10-20T09:00:00",
                "content","Care","result","Recorded"),201).path("id").asText();
        String route="/care-records/"+id,key=UUID.randomUUID().toString();
        Map<String,Object> body=Map.of("expectedVersion",0,"reason","Entered twice");
        JsonNode first=call(actor,post(route+"/void").header("Idempotency-Key",key),body,200);
        assertThat(call(actor,post(route+"/void").header("Idempotency-Key",key),body,200)).isEqualTo(first);
        call(actor,post(route+"/void").header("Idempotency-Key",key),Map.of("expectedVersion",0,"reason","Different intent"),409);
        write(actor,route+"/corrections",Map.of("expectedVersion",1,"reason","Try to restore",
                "values",Map.of("content","Care","result","Not void")),409);
        assertThat(call(actor,get(route+"/corrections"),null,200).path("items")).hasSize(1);
        assertThat(call(actor,get(route),null,200).path("recordStatus").asText()).isEqualTo("VOIDED");
    }

    @Test void malformedVersionsAndNoOpCannotCreateHistory() throws Exception {
        Actor actor=owner();
        String id=write(actor,"/health-records",Map.of("cattleId",cattle(actor),"observedAt","2026-10-20T09:00:00",
                "symptoms","Original","severity","MILD"),201).path("id").asText();
        String route="/health-records/"+id+"/corrections";
        write(actor,route,Map.of("expectedVersion",0,"reason","No actual change","values",Map.of("symptoms","Original","severity","MILD")),409);
        for(Object version:List.of(-1,0.5,"0"))
            write(actor,route,Map.of("expectedVersion",version,"reason","Invalid version","values",Map.of("symptoms","New","severity","MILD")),400);
        write(actor,route,Map.of("expectedVersion",0,"reason","Invalid\0reason","values",Map.of("symptoms","New","severity","MILD")),400);
        assertThat(call(actor,get(route),null,200).path("items")).isEmpty();
        assertThat(call(actor,get("/health-records/"+id),null,200).path("symptoms").asText()).isEqualTo("Original");
    }

    @Test void voidCareReopensOnlyTheWorkRequiringReplanAndAllowsAnExplicitReplacement() throws Exception {
        Actor actor=owner();
        String cattle=cattle(actor);
        UUID member=jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",UUID.class,actor.farm(),actor.user());
        String schedule=write(actor,"/care-schedules",Map.of("cattleId",cattle,"taskContent","Inspect","scheduledAt","2026-10-23T13:00:00",
                "priority","NORMAL","durationMinutes",30,"assignedMembershipId",member),201).path("id").asText();
        when(clock.now()).thenReturn(LocalDateTime.of(2026,10,23,14,0));
        Map<String,Object> actual=Map.of("cattleId",cattle,"scheduleId",schedule,"performedAt","2026-10-23T13:15:00","content","Inspect","result","Recorded");
        String first=write(actor,"/care-records",actual,201).path("id").asText();
        write(actor,"/care-records/"+first+"/void",Map.of("expectedVersion",0,"reason","Wrong completion"),200);
        JsonNode source=call(actor,get("/care-schedules/"+schedule),null,200);
        assertThat(source.path("status").asText()).isEqualTo("PLANNED");
        JsonNode tasks=call(actor,get("/work-tasks?size=50"),null,200).path("items");
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).path("status").asText()).isEqualTo("PLANNED");
        assertThat(tasks.get(0).path("timingState").asText()).isEqualTo("REPLAN_REQUIRED");
        String replacement=write(actor,"/care-records",actual,201).path("id").asText();
        assertThat(replacement).isNotEqualTo(first);
        assertThat(call(actor,get("/care-records/"+first),null,200).path("recordStatus").asText()).isEqualTo("VOIDED");
        assertThat(call(actor,get("/care-schedules/"+schedule),null,200).path("status").asText()).isEqualTo("COMPLETED");
    }

    @Test void voidOneOfTwoCompletedVaccinationsReopensAggregateWorkWithoutInvalidProgress() throws Exception {
        Actor actor=owner(); String firstCattle=cattle(actor),secondCattle=cattle(actor);
        UUID member=jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",UUID.class,actor.farm(),actor.user());
        Map<String,Object> request=Map.of("targetScope","CATTLE","cattleIds",List.of(firstCattle,secondCattle),
                "vaccineName","Fixture vaccine","preventedDisease","LSD","plannedDosage","1 dose",
                "scheduledDate","2026-10-23","scheduledTime","13:00:00","durationMinutes",30,"assignedMembershipId",member);
        String schedule=write(actor,"/vaccination-schedules",request,201).path("id").asText();
        JsonNode targets=call(actor,get("/vaccination-schedules/"+schedule+"/targets"),null,200).path("items");
        when(clock.now()).thenReturn(LocalDateTime.of(2026,10,23,14,0));
        var actuals=new ArrayList<String>();
        for(JsonNode target:targets) {
            actuals.add(write(actor,"/vaccination-records",Map.of("cattleId",target.path("cattleId").asText(),
                    "scheduleId",schedule,"targetId",target.path("id").asText(),"vaccineName","Fixture vaccine","dosage","1 dose",
                    "vaccinatedAt","2026-10-23T13:15:00"),201).path("id").asText());
        }
        assertThat(actuals).hasSize(2);
        assertThat(call(actor,get("/vaccination-schedules/"+schedule),null,200).path("status").asText()).isEqualTo("COMPLETED");
        JsonNode done=call(actor,get("/work-tasks?size=50"),null,200).path("items");
        assertThat(done).hasSize(1);
        assertThat(done.get(0).path("progressPercent").asInt()).isEqualTo(100);
        write(actor,"/vaccination-records/"+actuals.getFirst()+"/void",Map.of("expectedVersion",0,"reason","Wrong target completion"),200);
        assertThat(call(actor,get("/vaccination-schedules/"+schedule),null,200).path("status").asText()).isEqualTo("IN_PROGRESS");
        JsonNode task=call(actor,get("/work-tasks/"+done.get(0).path("id").asText()),null,200);
        assertThat(task.path("status").asText()).isEqualTo("PLANNED");
        assertThat(task.path("progressPercent").asInt()).isZero();
        assertThat(task.path("timingState").asText()).isEqualTo("REPLAN_REQUIRED");
        assertThat(call(actor,get("/vaccination-records/"+actuals.getFirst()+"/corrections"),null,200).path("items")).hasSize(1);
        assertThat(call(actor,get("/vaccination-records/"+actuals.getLast()),null,200).path("recordStatus").asText()).isEqualTo("ACTIVE");
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void auditFailureRollsBackProjectionHistoryAndReceipt() throws Exception {
        Actor actor=owner();
        String id=write(actor,"/health-records",Map.of("cattleId",cattle(actor),"observedAt","2026-10-20T09:00:00",
                "symptoms","Original","severity","MILD"),201).path("id").asText();
        jdbc.execute("ALTER TABLE operations_audit_logs ADD CONSTRAINT clinical_audit_failure CHECK(action<>'CORRECT') NOT VALID");
        try {
            write(actor,"/health-records/"+id+"/corrections",Map.of("expectedVersion",0,"reason","Correction fails atomically",
                    "values",Map.of("symptoms","Changed","severity","SEVERE")),409);
        } finally { jdbc.execute("ALTER TABLE operations_audit_logs DROP CONSTRAINT clinical_audit_failure"); }
        JsonNode current=call(actor,get("/health-records/"+id),null,200);
        assertThat(current.path("recordVersion").asLong()).isZero();
        assertThat(current.path("symptoms").asText()).isEqualTo("Original");
        assertThat(call(actor,get("/health-records/"+id+"/corrections"),null,200).path("items")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND route=?",
                Long.class,actor.farm(),"/health-records/"+id+"/corrections")).isZero();
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void expenseAuditFailureRollsBackClinicalChangeAndSourceExpenseTogether() throws Exception {
        Actor actor=owner();
        String medication=write(actor,"/medications",Map.of("name","Fixture medicine","dosageForm","Liquid","unit","ml",
                "basicInstructions","Fixture only","withdrawalPeriodDays",0,"referencePrice",10),201).path("id").asText();
        String id=write(actor,"/treatment-records",Map.of("cattleId",cattle(actor),"medicationId",medication,
                "quantityUsed",2,"conditionDescription","Observed","dosage","Recorded","startedAt","2026-10-20T09:00:00"),201).path("id").asText();
        jdbc.execute("ALTER TABLE operations_audit_logs ADD CONSTRAINT clinical_expense_audit_failure CHECK(source_type<>'EXPENSE' OR action<>'UPDATE') NOT VALID");
        try {
            write(actor,"/treatment-records/"+id+"/corrections",Map.of("expectedVersion",0,"reason","Atomic cost correction",
                    "values",Map.of("conditionDescription","Changed","dosage","Recorded","quantityUsed",3,"unitPrice",7)),409);
        } finally { jdbc.execute("ALTER TABLE operations_audit_logs DROP CONSTRAINT clinical_expense_audit_failure"); }
        JsonNode current=call(actor,get("/treatment-records/"+id),null,200);
        assertThat(current.path("recordVersion").asLong()).isZero();
        assertThat(current.path("costAmount").decimalValue()).isEqualByComparingTo("20");
        assertThat(jdbc.queryForObject("SELECT amount FROM expense_records WHERE farm_id=? AND source_type='TREATMENT' AND source_id=?",
                BigDecimal.class,actor.farm(),UUID.fromString(id))).isEqualByComparingTo("20");
        assertThat(call(actor,get("/treatment-records/"+id+"/corrections"),null,200).path("items")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND route=?",
                Long.class,actor.farm(),"/treatment-records/"+id+"/corrections")).isZero();
    }

    @Test void observationCannotBeVoidedUntilLinkedTreatmentsAreExplicitlyVoidedAndCannotGainNewOnes() throws Exception {
        Actor actor=owner(); String cattle=cattle(actor);
        String health=write(actor,"/health-records",Map.of("cattleId",cattle,"observedAt","2026-10-20T09:00:00",
                "symptoms","Observed","severity","MILD"),201).path("id").asText();
        Map<String,Object> treatment=Map.of("cattleId",cattle,"healthRecordId",health,"conditionDescription","Observed",
                "dosage","Recorded","startedAt","2026-10-20T10:00:00");
        String id=write(actor,"/treatment-records",treatment,201).path("id").asText();
        write(actor,"/health-records/"+health+"/void",Map.of("expectedVersion",0,"reason","Incorrect observation"),409);
        write(actor,"/treatment-records/"+id+"/void",Map.of("expectedVersion",0,"reason","Incorrect treatment"),200);
        write(actor,"/health-records/"+health+"/void",Map.of("expectedVersion",0,"reason","Incorrect observation"),200);
        write(actor,"/treatment-records",treatment,409);
    }

    @Test void historicalCorrectionAndVoidNeverReviveExitedCattle() throws Exception {
        Actor actor=owner(); String cattle=cattle(actor);
        String id=write(actor,"/treatment-records",Map.of("cattleId",cattle,"conditionDescription","Observed","dosage","Recorded",
                "startedAt","2026-10-20T09:00:00","endedAt","2026-10-20T11:00:00","result","Original"),201).path("id").asText();
        write(actor,"/cattle-exits",Map.of("cattleId",cattle,"exitType","DEATH","exitedAt","2026-10-22T10:00:00","reason","Recorded exit"),201);
        write(actor,"/treatment-records/"+id+"/corrections",Map.of("expectedVersion",0,"reason","Historical typo",
                "values",Map.of("conditionDescription","Corrected","dosage","Recorded","endedAt","2026-10-20T11:00:00","result","Corrected")),200);
        write(actor,"/treatment-records/"+id+"/void",Map.of("expectedVersion",1,"reason","Mistaken historical entry"),200);
        assertThat(call(actor,get("/cattle/"+cattle),null,200).path("status").asText()).isEqualTo("EXITED");
    }

    @Test void completionRejectsInvalidTimesStaleVersionsAndASecondCompletion() throws Exception {
        Actor actor=owner();
        String id=write(actor,"/treatment-records",Map.of("cattleId",cattle(actor),"conditionDescription","Observed","dosage","Recorded",
                "startedAt","2026-10-20T09:00:00"),201).path("id").asText();
        for(String end:List.of("2026-10-20T08:59:59","2026-10-23T12:00:01"))
            write(actor,"/treatment-records/"+id+"/complete",Map.of("expectedVersion",0,"reason","Follow-up","endedAt",end,"result","Recorded"),400);
        write(actor,"/treatment-records/"+id+"/complete",Map.of("expectedVersion",1,"reason","Stale","endedAt","2026-10-20T10:00:00","result","Recorded"),409);
        write(actor,"/treatment-records/"+id+"/complete",Map.of("expectedVersion",0,"reason","Follow-up","endedAt","2026-10-20T10:00:00","result","Recorded"),200);
        write(actor,"/treatment-records/"+id+"/complete",Map.of("expectedVersion",1,"reason","Duplicate","endedAt","2026-10-20T11:00:00","result","Recorded"),409);
        assertThat(call(actor,get("/treatment-records/"+id+"/corrections"),null,200).path("items")).hasSize(1);
    }

    @Test void treatmentAllowsDosageCorrectionWithoutResupplyingUnitPriceAndAllowsSubsequentRepricing() throws Exception {
        Actor actor = owner();
        String cattle = cattle(actor);
        String medication = write(actor, "/medications", Map.of("name", "Clinical medicine", "dosageForm", "Liquid",
                "unit", "ml", "basicInstructions", "Fixture only", "withdrawalPeriodDays", 0, "referencePrice", 5), 201).path("id").asText();
        String id = write(actor, "/treatment-records", Map.of("cattleId", cattle, "medicationId", medication,
                "quantityUsed", 2, "conditionDescription", "Observed", "dosage", "Initial dose",
                "startedAt", "2026-10-20T09:00:00"), 201).path("id").asText();
        JsonNode preservedPrice = write(actor, "/treatment-records/" + id + "/corrections", Map.of("expectedVersion", 0,
                "reason", "Clarify dosage without re-entering price", "values", Map.of("conditionDescription", "Observed",
                        "dosage", "Updated dose", "quantityUsed", 3)), 200);
        assertThat(preservedPrice.path("unitPrice").decimalValue()).isEqualByComparingTo("5");
        assertThat(preservedPrice.path("costAmount").decimalValue()).isEqualByComparingTo("15");
        JsonNode repriced = write(actor, "/treatment-records/" + id + "/corrections", Map.of("expectedVersion", 1,
                "reason", "Supplier invoice received", "values", Map.of("conditionDescription", "Observed",
                        "dosage", "Updated dose", "quantityUsed", 3, "unitPrice", 7)), 200);
        assertThat(repriced.path("unitPrice").decimalValue()).isEqualByComparingTo("7");
        assertThat(repriced.path("costAmount").decimalValue()).isEqualByComparingTo("21");
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void syncKeepsOldSnapshotButPublishesVoidAndNewBootstrapWithoutPrivateHistory() throws Exception {
        Actor actor=owner();
        String id=write(actor,"/care-records",Map.of("cattleId",cattle(actor),"performedAt","2026-10-20T09:00:00",
                "content","Care","result","Recorded"),201).path("id").asText();
        UUID member=jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",UUID.class,actor.farm(),actor.user());
        UUID device=UUID.randomUUID();
        jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','fixture')",
                device,actor.user(),member,UUID.randomUUID());
        String snapshot=call(actor,post("/sync/bootstrap"),Map.of("deviceId",device),200).path("snapshotCursor").asText();
        JsonNode frozen=call(actor,get("/sync/bootstrap").param("deviceId",device.toString()).param("cursor",snapshot),null,200);
        assertThat(findItem(frozen,id).path("recordStatus").asText()).isEqualTo("ACTIVE");
        write(actor,"/care-records/"+id+"/void",Map.of("expectedVersion",0,"reason","Private owner reason"),200);
        assertThat(call(actor,get("/sync/bootstrap").param("deviceId",device.toString()).param("cursor",snapshot),null,200).path("items")).isEqualTo(frozen.path("items"));
        JsonNode changes=call(actor,get("/sync/changes").param("deviceId",device.toString()).param("cursor",frozen.path("changesCursor").asText()),null,200);
        JsonNode changed=findItem(changes,id);
        assertThat(changed.path("recordStatus").asText()).isEqualTo("VOIDED");
        assertThat(changed.path("recordVersion").asLong()).isEqualTo(1);
        assertThat(changed.toString()).doesNotContain("Private owner reason","before_snapshot","actorId","unitPrice","costAmount");
        String fresh=call(actor,post("/sync/bootstrap"),Map.of("deviceId",device),200).path("snapshotCursor").asText();
        assertThat(findItem(call(actor,get("/sync/bootstrap").param("deviceId",device.toString()).param("cursor",fresh),null,200),id)
                .path("recordStatus").asText()).isEqualTo("VOIDED");
    }

    private JsonNode findItem(JsonNode page,String id) {
        for(JsonNode item:page.path("items"))if(item.path("entityId").asText().equals(id))return item.path("data");
        throw new AssertionError("Missing owned fixture item "+id);
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void simultaneousCompletionAndVoidCommitOneVersionAndOneHistoryEntry() throws Exception {
        Actor actor=owner();
        String id=write(actor,"/treatment-records",Map.of("cattleId",cattle(actor),"conditionDescription","Observed","dosage","Recorded",
                "startedAt","2026-10-20T09:00:00"),201).path("id").asText();
        var executor=Executors.newFixedThreadPool(2);
        CountDownLatch ready=new CountDownLatch(2),go=new CountDownLatch(1);
        try {
            var complete=executor.submit(()->{
                ready.countDown(); if(!go.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Start timeout");
                return rawStatus(actor,"/treatment-records/"+id+"/complete",Map.of("expectedVersion",0,"reason","Clinical follow-up",
                        "endedAt","2026-10-20T11:00:00","result","Complete"));
            });
            var voided=executor.submit(()->{
                ready.countDown(); if(!go.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Start timeout");
                return rawStatus(actor,"/treatment-records/"+id+"/void",Map.of("expectedVersion",0,"reason","Entry made in error"));
            });
            assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(List.of(complete.get(25,TimeUnit.SECONDS),voided.get(25,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
            assertThat(call(actor,get("/treatment-records/"+id),null,200).path("recordVersion").asLong()).isEqualTo(1);
            assertThat(call(actor,get("/treatment-records/"+id+"/corrections"),null,200).path("items")).hasSize(1);
        } finally {
            go.countDown(); executor.shutdownNow(); assertThat(executor.awaitTermination(5,TimeUnit.SECONDS)).isTrue();
        }
    }

    private int rawStatus(Actor actor,String route,Object body) throws Exception {
        return mvc.perform(post(route).header("Authorization","Bearer "+actor.token()).header("X-Farm-Id",actor.farm())
                .header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(body)))
                .andReturn().getResponse().getStatus();
    }

    private Actor owner() throws Exception {
        String name = "clinical_" + UUID.randomUUID().toString().replace("-", "");
        var response = mvc.perform(post("/test/farms").with(r -> {r.setRemoteAddr(name); return r;})
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                        "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()), data.path("token").asText());
    }
    private String cattle(Actor actor) throws Exception {
        return write(actor, "/cattle", Map.of("code", "C" + UUID.randomUUID(), "breed", "Brahman", "sex", "MALE",
                "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText();
    }
    private JsonNode write(Actor actor, String route, Object body, int expected) throws Exception {
        return call(actor, post(route).header("Idempotency-Key", UUID.randomUUID()), body, expected);
    }
    private JsonNode call(Actor actor, MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        request.header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", actor.farm());
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString()).path("data");
    }
}
