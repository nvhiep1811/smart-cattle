package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class VaccinationClinicalChangeIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired ApplicationContext context;
    @Autowired PlatformTransactionManager transactions;
    @Autowired VaccinationReviewRepository reviewRecords;

    record Prepared(Actor owner, Actor reviewer, UUID session, UUID lot, List<UUID> records) { }

    @Test void ownerClinicalEndpointsInvalidateVerificationAndPersistHistoryAtomically() throws Exception {
        Prepared p = prepared(1, 100, true);
        UUID record = p.records().getFirst();
        String route = "/vaccination-records/" + record;
        long originalSessionVersion = version(p);
        Map<String,Object> request = Map.of("expectedVersion", 0, "reason", "Wrong dosage text",
                "values", Map.of("dosage", "Corrected dosage"));
        write(p.reviewer(), route + "/corrections", request, 403);
        JsonNode corrected = write(p.owner(), route + "/corrections", request, 200);
        assertThat(corrected.path("recordVersion").asLong()).isEqualTo(1);
        assertThat(corrected.path("executionSessionId").asString()).isEqualTo(p.session().toString());
        assertThat(sessionStatus(p)).isEqualTo("DISPUTED");
        assertThat(version(p)).isEqualTo(originalSessionVersion + 1);
        assertThat(verification(p.owner(), record)).isEqualTo("PENDING_REVIEW");
        JsonNode history = read(p.owner(), route + "/corrections").path("items");
        assertThat(history).hasSize(1);
        assertThat(history.get(0).at("/before/dosage").asString()).isEqualTo("1 dose");
        assertThat(history.get(0).at("/after/dosage").asString()).isEqualTo("Corrected dosage");
        write(p.owner(), route + "/void", Map.of("expectedVersion", 1, "reason", "Actual entered by mistake"), 200);
        assertThat(read(p.owner(), route).path("recordStatus").asString()).isEqualTo("VOIDED");
        assertThat(verification(p.owner(), record)).isEqualTo("DISPUTED");
        assertThat(currentIds(p)).isEmpty();
        assertThat(read(p.owner(), route + "/corrections").path("items")).hasSize(2);
        resolve(p, "ACCEPT", 409);
    }

    @Test void correctionInvalidatesOnlyChangedReviewAndPreservesAcceptedHistory() throws Exception {
        Prepared p = prepared(2, 100, true);
        UUID changed = p.records().getFirst(), unchanged = p.records().getLast();
        List<Map<String,Object>> oldCohort = cohorts(p);
        List<Map<String,Object>> oldReviews = reviews(p);
        long sessionVersion = version(p), unchangedInput = inputVersion(p, unchanged);
        change(p.owner(), changed, false);
        assertThat(sessionStatus(p)).isEqualTo("DISPUTED");
        assertThat(version(p)).isEqualTo(sessionVersion + 1);
        assertThat(inputVersion(p, changed)).isEqualTo(sessionVersion + 1);
        assertThat(inputVersion(p, unchanged)).isEqualTo(unchangedInput);
        assertThat(verification(p.owner(), changed)).isEqualTo("PENDING_REVIEW");
        assertThat(verification(p.owner(), unchanged)).isEqualTo("VERIFIED");
        assertThat(cohorts(p)).containsAll(oldCohort);
        assertThat(reviews(p)).containsExactlyElementsOf(oldReviews);
        assertThat(jdbc.queryForObject("SELECT event_type FROM vaccination_execution_events WHERE session_id=? AND session_version=?",
                String.class, p.session(), sessionVersion + 1)).isEqualTo("CLINICAL_CORRECTION");
        assertThat(jdbc.queryForObject("SELECT kind FROM vaccination_session_resolutions WHERE session_id=? AND session_version=?",
                String.class, p.session(), sessionVersion + 1)).isEqualTo("AMEND");
        resolve(p, "ACCEPT", 409);
        write(p.owner(), path(p, "reviews"), review(changed, version(p)), 403);
        write(p.reviewer(), path(p, "reviews"), review(changed, version(p)), 200);
        resolve(p, "ACCEPT", 200);
    }

    @Test void correctedUnsampledRecordBecomesRequiredAndCannotReuseNotRequired() throws Exception {
        Prepared p = prepared(2, 1, true);
        UUID unsampled = jdbc.queryForObject("""
                SELECT record_id FROM vaccination_review_cohort_records WHERE session_id=? AND review_required=false
                ORDER BY cohort_version DESC LIMIT 1
                """, UUID.class, p.session());
        assertThat(verification(p.owner(), unsampled)).isEqualTo("NOT_REQUIRED");
        change(p.owner(), unsampled, false);
        assertThat(verification(p.owner(), unsampled)).isEqualTo("PENDING_REVIEW");
        assertThat(jdbc.queryForObject("""
                SELECT review_required FROM vaccination_review_cohort_records WHERE session_id=? AND record_id=?
                ORDER BY cohort_version DESC LIMIT 1
                """, Boolean.class, p.session(), unsampled)).isTrue();
        resolve(p, "ACCEPT", 409);
    }

    @Test void voidReversesOnlyLiveAllocationsAndNeedsHumanMaterialDisposition() throws Exception {
        Prepared p = prepared(2, 100, true);
        UUID changed = p.records().getFirst(), unchanged = p.records().getLast();
        List<Map<String,Object>> oldCohort = cohorts(p), oldReviews = reviews(p);
        List<Map<String,Object>> oldMovements = jdbc.queryForList("SELECT * FROM vaccine_material_movements WHERE session_id=?", p.session());
        change(p.owner(), changed, true);
        assertThat(sessionStatus(p)).isEqualTo("DISPUTED");
        assertThat(verification(p.owner(), changed)).isEqualTo("DISPUTED");
        assertThat(verification(p.owner(), unchanged)).isEqualTo("VERIFIED");
        assertThat(currentIds(p)).containsExactly(unchanged);
        assertThat(jdbc.queryForObject("SELECT sum(quantity*direction) FROM vaccine_record_allocations WHERE record_id=?",
                Long.class, changed)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE record_id=?", Integer.class, changed)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE record_id=?", Integer.class, unchanged)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT * FROM vaccine_material_movements WHERE session_id=?", p.session())).isEqualTo(oldMovements);
        assertThat(cohorts(p)).containsAll(oldCohort);
        assertThat(reviews(p)).containsExactlyElementsOf(oldReviews);
        assertThat(read(p.owner(), path(p, "reconciliation")).get(0).path("difference").decimalValue()).isEqualByComparingTo("1");
        resolve(p, "ACCEPT", 409);
        disposeByAmendment(p);
        resolve(p, "ACCEPT", 409);
        confirmAll(p);
        resolve(p, "ACCEPT", 200);
        assertThat(currentIds(p)).containsExactly(unchanged);
    }

    @Test void voidingOnlyRecordLeavesEmptyCohortAcceptRejectedAndCancelRequiresExplicitReconciliation() throws Exception {
        Prepared p = prepared(1, 100, true);
        change(p.owner(), p.records().getFirst(), true);
        assertThat(currentIds(p)).isEmpty();
        assertThat(sessionStatus(p)).isEqualTo("DISPUTED");
        resolve(p, "ACCEPT", 409);
        resolve(p, "CANCEL", 409);
        disposeByAmendment(p);
        confirmAll(p);
        resolve(p, "ACCEPT", 409);
        resolve(p, "CANCEL", 200);
        assertThat(verification(p.owner(), p.records().getFirst())).isEqualTo("DISPUTED");
    }

    @Test void openSessionExcludesVoidedActualFromSubmissionAndAllocation() throws Exception {
        Prepared p = prepared(1, 100, false);
        change(p.owner(), p.records().getFirst(), true);
        assertThat(sessionStatus(p)).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohorts WHERE session_id=?", Integer.class, p.session())).isZero();
        assertThat(reviewRecords.currentRecords(p.owner().farm(), p.session())).isEmpty();
        write(p.owner(), path(p, "submissions"), Map.of("expectedVersion", version(p)), 409);
        write(p.owner(), path(p, "allocations"), Map.of("recordId", p.records().getFirst(), "expectedVersion", version(p),
                "allocations", List.of(Map.of("lotId", p.lot(), "quantity", 1)), "reason", "Cannot reallocate voided actual"), 404);
        assertThat(verification(p.owner(), p.records().getFirst())).isEqualTo("DISPUTED");
    }

    @Test void clinicalCorrectionReopensCancelledFrozenSessionWithoutReusingPriorReview() throws Exception {
        Prepared p = prepared(1, 100, true);
        resolve(p, "CANCEL", 200);
        change(p.owner(), p.records().getFirst(), false);
        assertThat(sessionStatus(p)).isEqualTo("DISPUTED");
        assertThat(verification(p.owner(), p.records().getFirst())).isEqualTo("PENDING_REVIEW");
        resolve(p, "ACCEPT", 409);
        write(p.reviewer(), path(p, "reviews"), review(p.records().getFirst(), version(p)), 200);
        resolve(p, "ACCEPT", 200);
    }

    @Test void correctionReopensCancelledUnfrozenSessionForExplicitSubmission() throws Exception {
        Prepared p = prepared(2, 1, false);
        designate(p);
        confirmAll(p);
        resolve(p, "CANCEL", 200);
        change(p.owner(), p.records().getFirst(), false);
        change(p.owner(), p.records().getLast(), false);
        assertThat(sessionStatus(p)).isEqualTo("OPEN");
        write(p.owner(), path(p, "submissions"), Map.of("expectedVersion", version(p)), 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohort_records WHERE session_id=? AND review_required=true",
                Integer.class, p.session())).isEqualTo(2);
        assertThat(verification(p.owner(), p.records().getFirst())).isEqualTo("PENDING_REVIEW");
        resolve(p, "ACCEPT", 409);
    }

    @Test void voidedLateActualCannotBeReintroducedByAmendment() throws Exception {
        Prepared p = prepared(1, 100, true);
        UUID late = actual(p.owner(), p.session());
        change(p.owner(), late, true);
        write(p.owner(), path(p, "amendments"), Map.of("expectedVersion", version(p), "reason", "Cannot admit a voided late actual",
                "lateRecordIds", List.of(late), "extendedReviewRecordIds", List.of(),
                "allocationChanges", List.of(Map.of("recordId", late, "expectedVersion", version(p),
                        "allocations", List.of(Map.of("lotId", p.lot(), "quantity", 1)), "reason", "Attempted allocation")),
                "movementChanges", List.of(movement(p, "ISSUE", 1))), 404);
        assertThat(currentIds(p)).containsExactly(p.records().getFirst());
    }

    @Test void hookRequiresCurrentOwnerMatchingActorAndMandatoryTransaction() throws Exception {
        Prepared p = prepared(1, 100, true);
        long before = version(p);
        assertThatThrownBy(() -> asActor(p.owner(), () -> invoke(p.owner().farm(), p.records().getFirst(), p.owner().user(), false)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> change(p.reviewer(), p.records().getFirst(), false)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> asActor(p.owner(), () -> new TransactionTemplate(transactions).executeWithoutResult(tx ->
                invoke(p.owner().farm(), p.records().getFirst(), p.reviewer().user(), false)))).isInstanceOf(AppException.class);
        Actor other = actor("FARM_OWNER");
        assertThatThrownBy(() -> change(other, p.records().getFirst(), false)).isInstanceOf(RuntimeException.class);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", p.owner().membership());
        assertThatThrownBy(() -> change(p.owner(), p.records().getFirst(), false)).isInstanceOf(AppException.class);
        assertThat(version(p)).isEqualTo(before);
    }

    @Test void hookAndProjectionRollbackTogetherAndSessionlessRecordIsNoop() throws Exception {
        Prepared p = prepared(1, 100, true);
        UUID record = p.records().getFirst();
        long before = version(p);
        assertThatThrownBy(() -> asActor(p.owner(), () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            projectAndInvoke(p.owner(), record, true);
            throw new IllegalStateException("Synthetic caller rollback");
        }))).isInstanceOf(IllegalStateException.class);
        assertThat(version(p)).isEqualTo(before);
        assertThat(verification(p.owner(), record)).isEqualTo("VERIFIED");
        UUID unlinked = actual(p.owner(), null);
        change(p.owner(), unlinked, true);
        assertThat(version(p)).isEqualTo(before);
        assertThat(verification(p.owner(), unlinked)).isEqualTo("DISPUTED");
    }

    private Prepared prepared(int count, int percent, boolean accepted) throws Exception {
        Actor owner = actor("FARM_OWNER"), reviewer = actor("FIELD_WORKER");
        UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", membership, owner.farm(), reviewer.user());
        reviewer = new Actor(reviewer.user(), owner.farm(), membership, reviewer.bearer());
        UUID session = UUID.fromString(write(owner, "/vaccination-execution-sessions", Map.of("productCode", "VACCINE-A",
                "vaccineName", "Vaccine A", "doseDefinition", "1 dose", "policy", Map.of("mode", "BASIC", "samplePercent", percent)), 201).path("id").asString());
        write(owner, "/vaccination-execution-sessions/" + session + "/open", Map.of("expectedVersion", 1), 200);
        UUID lot = UUID.fromString(write(owner, "/vaccine-lots", Map.of("productCode", "VACCINE-A", "lotNumber", UUID.randomUUID().toString(),
                "expiryDate", "2027-01-01", "unit", "DOSE", "labelDoseReference", "1 dose"), 201).path("id").asString());
        Prepared p = new Prepared(owner, reviewer, session, lot, new ArrayList<>());
        write(owner, path(p, "movements"), movement(p, "ISSUE", count), 200);
        for (int index = 0; index < count; index++) {
            UUID id = actual(owner, session);
            p.records().add(id);
            write(owner, path(p, "allocations"), Map.of("recordId", id, "expectedVersion", version(p),
                    "allocations", List.of(Map.of("lotId", lot, "quantity", 1))), 200);
        }
        if (accepted) {
            designate(p);
            write(owner, path(p, "submissions"), Map.of("expectedVersion", version(p)), 200);
            for (UUID id : jdbc.queryForList("SELECT record_id FROM vaccination_review_cohort_records WHERE session_id=? AND review_required=true", UUID.class, session)) {
                write(reviewer, path(p, "reviews"), review(id, version(p)), 200);
            }
            confirmAll(p);
            resolve(p, "ACCEPT", 200);
        }
        return p;
    }

    private UUID actual(Actor actor, UUID session) throws Exception {
        UUID cattle = UUID.fromString(write(actor, "/cattle", Map.of("code", "CC" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asString());
        var body = new HashMap<String,Object>(Map.of("cattleId", cattle, "vaccineName", "Vaccine A", "dosage", "1 dose", "vaccinatedAt", "2026-01-02T10:00:00"));
        if (session != null) body.put("executionSessionId", session);
        return UUID.fromString(write(actor, "/vaccination-records", body, 201).path("id").asString());
    }
    private void designate(Prepared p) throws Exception {
        write(p.owner(), path(p, "reviewers"), Map.of("membershipId", p.reviewer().membership(), "expectedVersion", version(p), "reason", "Independent visit"), 200);
    }
    private void confirmAll(Prepared p) throws Exception {
        for (var movement : jdbc.queryForList("SELECT id FROM vaccine_material_movements m WHERE session_id=? AND NOT EXISTS(SELECT 1 FROM vaccine_material_confirmations c WHERE c.movement_id=m.id)", UUID.class, p.session())) {
            write(p.reviewer(), path(p, "movements/" + movement + "/confirm"), Map.of("expectedVersion", version(p), "reason", "Stock counted independently"), 200);
        }
    }
    private void disposeByAmendment(Prepared p) throws Exception {
        write(p.owner(), path(p, "amendments"), Map.of("expectedVersion", version(p), "reason", "Human reports actual unused dose disposition",
                "lateRecordIds", List.of(), "extendedReviewRecordIds", List.of(), "allocationChanges", List.of(),
                "movementChanges", List.of(movement(p, "RETURN_USABLE", 1))), 200);
    }
    private Map<String,Object> movement(Prepared p, String kind, int quantity) {
        return Map.of("lotId", p.lot(), "kind", kind, "quantity", quantity, "occurredAt", "2026-10-01T10:00:00", "expectedVersion", version(p), "reason", "Human stock declaration");
    }
    private Map<String,Object> review(UUID record, long version) {
        return Map.of("recordId", record, "outcome", "CONFIRMED", "observedAt", "2026-10-01T11:00:00", "method", "ON_SITE", "note", "Independent review", "expectedVersion", version);
    }
    private void resolve(Prepared p, String kind, int status) throws Exception {
        write(p.owner(), path(p, "resolutions"), Map.of("expectedVersion", version(p), "kind", kind, "reason", "Owner decision"), status);
    }
    private String path(Prepared p, String action) { return "/vaccination-execution-sessions/" + p.session() + "/" + action; }
    private long version(Prepared p) { return jdbc.queryForObject("SELECT version FROM vaccination_execution_sessions WHERE id=?", Long.class, p.session()); }
    private String sessionStatus(Prepared p) { return jdbc.queryForObject("SELECT status FROM vaccination_execution_sessions WHERE id=?", String.class, p.session()); }
    private long inputVersion(Prepared p, UUID id) {
        return jdbc.queryForObject("SELECT review_input_version FROM vaccination_review_cohort_records WHERE session_id=? AND record_id=? ORDER BY cohort_version DESC LIMIT 1", Long.class, p.session(), id);
    }
    private List<UUID> currentIds(Prepared p) {
        return jdbc.queryForList("SELECT record_id FROM vaccination_review_cohort_records WHERE session_id=? AND cohort_version=(SELECT max(cohort_version) FROM vaccination_review_cohorts WHERE session_id=?) ORDER BY record_id", UUID.class, p.session(), p.session());
    }
    private List<Map<String,Object>> cohorts(Prepared p) { return jdbc.queryForList("SELECT * FROM vaccination_review_cohort_records WHERE session_id=? ORDER BY cohort_version,record_id", p.session()); }
    private List<Map<String,Object>> reviews(Prepared p) { return jdbc.queryForList("SELECT * FROM vaccination_review_decisions WHERE session_id=? ORDER BY session_version", p.session()); }
    private String verification(Actor actor, UUID record) throws Exception {
        return data(mvc.perform(get("/vaccination-records/verification").param("recordIds", record.toString())
                .with(request -> { request.setRemoteAddr("clinical_" + actor.user()); return request; })
                .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())).andExpect(status().isOk())).path(record.toString()).path("status").asString();
    }
    private JsonNode read(Actor actor, String path) throws Exception {
        return data(mvc.perform(get(path).with(request -> { request.setRemoteAddr("clinical_" + actor.user()); return request; })
                .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())).andExpect(status().isOk()));
    }
    private JsonNode write(Actor actor, String path, Object body, int expected) throws Exception {
        return data(mvc.perform(post(path).header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                .with(request -> { request.setRemoteAddr("clinical_" + actor.user()); return request; })
                .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)));
    }
    private void change(Actor actor, UUID record, boolean voided) {
        asActor(actor, () -> new TransactionTemplate(transactions).executeWithoutResult(tx -> projectAndInvoke(actor, record, voided)));
    }
    private void projectAndInvoke(Actor actor, UUID record, boolean voided) {
        // Resolve first: a missing hook is a behavioral RED, not a missing Java import/compile error.
        hook();
        jdbc.update("UPDATE vaccination_records SET record_status=?,record_version=record_version+1 WHERE farm_id=? AND id=?",
                voided ? "VOIDED" : "ACTIVE", actor.farm(), record);
        invoke(actor.farm(), record, actor.user(), voided);
    }
    private Object hook() {
        if (!context.containsBean("vaccinationClinicalChangeService")) throw new AssertionError("Clinical changes must invalidate existing verification; hook is missing");
        return context.getBean("vaccinationClinicalChangeService");
    }
    private void invoke(UUID farm, UUID record, UUID actor, boolean voided) {
        try {
            Object hook = hook();
            hook.getClass().getMethod("changed", UUID.class, UUID.class, UUID.class, String.class, boolean.class)
                    .invoke(hook, farm, record, actor, "Owner-approved clinical correction", voided);
        } catch (InvocationTargetException error) {
            if (error.getCause() instanceof RuntimeException runtime) throw runtime;
            if (error.getCause() instanceof Error fatal) throw fatal;
            throw new AssertionError(error.getCause());
        } catch (ReflectiveOperationException error) { throw new AssertionError("Clinical change hook contract is missing", error); }
    }
    private void asActor(Actor actor, Runnable action) {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        var previous = SecurityContextHolder.getContext();
        var previousRequest = RequestContextHolder.getRequestAttributes();
        try {
            RequestContextHolder.setRequestAttributes(attributes);
            var security = SecurityContextHolder.createEmptyContext();
            security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(users.findById(actor.user()).orElseThrow(), null, List.of()));
            SecurityContextHolder.setContext(security);
            action.run();
        } finally {
            SecurityContextHolder.setContext(previous);
            RequestContextHolder.setRequestAttributes(previousRequest);
            attributes.requestCompleted();
        }
    }
}
