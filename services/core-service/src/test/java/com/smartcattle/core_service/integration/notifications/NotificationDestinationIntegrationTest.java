package com.smartcattle.core_service.integration.notifications;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.notifications.api.WorkNotifications;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationDestinationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkNotifications work;
    @Autowired PlatformTransactionManager transactions;
    private UUID user, farm, member, task, event;

    @BeforeEach void fixture() {
        user = UUID.randomUUID(); farm = UUID.randomUUID(); member = UUID.randomUUID(); task = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,password,authentication_generation) VALUES (?,?,'fixture-only',5)", user, "tap_" + user);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Push tap fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", member, user, farm);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?,?,'{WORK}','{PUSH}',false,'Asia/Ho_Chi_Minh')", UUID.randomUUID(), member);
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority)
                VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'Private user-authored task','NORMAL')
                """, task, farm, member, user);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, task));
        event = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=?", UUID.class, farm);
    }

    @Test void pushOnlyTapResolvesCanonicalEventWithoutInboxOrFarmHeader() throws Exception {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?", Integer.class, farm)).isZero();
        var response = mvc.perform(as(get(path()), user, 5)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var data = json.readTree(response).path("data");
        assertThat(data.path("eventId").asText()).isEqualTo(event.toString());
        assertThat(data.path("farmId").asText()).isEqualTo(farm.toString());
        assertThat(data.path("resourceId").asText()).isEqualTo(task.toString());
        assertThat(data.path("destination").asText()).isEqualTo("WORK_TASK");
        assertThat(response).doesNotContain("Private user-authored task", "eventParams", "recipient", "redirect", "https:");
    }

    @Test void farmLocalSignoutSuppressesOldLoginButDoesNotChangeAccount() throws Exception {
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=4 WHERE id=?", member);
        mvc.perform(as(get(path()), user, 3)).andExpect(status().isNotFound());
        // The original occurrence predates revocation; even a new login must not revive it.
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
    }

    @Test void aNewOccurrenceAfterSignoutRequiresANewerLoginNotJustANewerEvent() throws Exception {
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=4 WHERE id=?", member);
        jdbc.update("UPDATE work_tasks SET version=version+1 WHERE id=?", task);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, task));
        event = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=? ORDER BY created_at DESC LIMIT 1", UUID.class, farm);
        mvc.perform(as(get(path()), user, 3)).andExpect(status().isNotFound());
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isOk());
    }

    @Test void anotherAccountCannotResolveOrDistinguishTheEvent() throws Exception {
        UUID another = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,password,authentication_generation) VALUES (?,?,'fixture-only',5)", another, "tap_" + another);
        var response = mvc.perform(as(get(path()), another, 5)).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(farm.toString(), task.toString(), user.toString());
    }

    @Test void legacyGenerationZeroCutoffIsNotConfusedWithNoCutoff() throws Exception {
        mvc.perform(as(get(path()), user, 0)).andExpect(status().isOk());
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=0 WHERE id=?", member);
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
        jdbc.update("UPDATE work_tasks SET version=version+1 WHERE id=?", task);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, task));
        event = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=? ORDER BY created_at DESC LIMIT 1", UUID.class, farm);
        mvc.perform(as(get(path()), user, 0)).andExpect(status().isNotFound());
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isOk());
    }

    @Test void changedResourceOrMembershipVersionCannotReuseAnOldOccurrence() throws Exception {
        jdbc.update("UPDATE work_tasks SET version=version+1 WHERE id=?", task);
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
        jdbc.update("UPDATE work_tasks SET version=version-1 WHERE id=?", task);
        jdbc.update("UPDATE farm_memberships SET version=version+1 WHERE id=?", member);
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
    }

    @Test void disabledMembershipDoesNotSuppressAnotherFarmOfTheSameWorker() throws Exception {
        UUID otherFarm = UUID.randomUUID(), otherMember = UUID.randomUUID(), otherTask = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other push fixture')", otherFarm);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", otherMember, user, otherFarm);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?,?,'{WORK}','{PUSH}',false,'Asia/Ho_Chi_Minh')", UUID.randomUUID(), otherMember);
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority)
                VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'Other private task','NORMAL')
                """, otherTask, otherFarm, otherMember, user);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(otherFarm, otherTask));
        UUID otherEvent = jdbc.queryForObject("SELECT id FROM notification_events WHERE farm_id=?", UUID.class, otherFarm);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", member);
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
        event = otherEvent;
        var data = json.readTree(mvc.perform(as(get(path()), user, 5)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(data.path("farmId").asText()).isEqualTo(otherFarm.toString());
    }

    @Test void suspendedFarmIsNotAResolvableDestination() throws Exception {
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
    }

    @Test void revokedGlobalSessionAndAnonymousRequestsCannotResolve() throws Exception {
        mvc.perform(get(path())).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", user);
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
    }

    @Test void expiredButOtherwiseCurrentOccurrenceIsNotResolvable() throws Exception {
        UUID expiredTask = UUID.randomUUID(); event = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority)
                VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'Expired fixture','NORMAL')
                """, expiredTask, farm, member, user);
        jdbc.update("""
                INSERT INTO notification_events(id,farm_id,recipient_user_id,recipient_membership_id,recipient_membership_version,
                    recipient_token_version,recipient_authentication_cutoff,recipient_had_authentication_cutoff,type,event_code,
                    related_resource_type,related_resource_id,occurrence_revision,event_params,created_at,expires_at)
                VALUES (?,?,?,?,0,0,0,false,'WORK','WORK_ASSIGNED','WORK_TASK',?,'0','{}',now()-interval '2 hours',now()-interval '1 hour')
                """, event, farm, user, member, expiredTask);
        mvc.perform(as(get(path()), user, 5)).andExpect(status().isNotFound());
    }

    @Test void revocationCommittedWhileWaitingForFarmLockIsRechecked() throws Exception {
        AtomicReference<Future<Integer>> pending = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=4 WHERE id=?", member);
                pending.set(executor.submit(() -> mvc.perform(as(get(path()), user, 5)).andReturn().getResponse().getStatus()));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10); boolean blocked = false;
                while (System.nanoTime() < deadline && !pending.get().isDone()) {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker));
                    if (blocked) break;
                    try { Thread.sleep(20); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                }
                assertThat(blocked).as("destination must wait for the real farm revocation lock").isTrue();
            });
            assertThat(pending.get().get(15, TimeUnit.SECONDS)).isEqualTo(404);
        }
    }

    @Test void resolvesCompanionInboxIdWhenInAppExistsAndAllowsMarkingItRead() throws Exception {
        var pushOnly = json.readTree(mvc.perform(as(get(path()), user, 5))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(pushOnly.path("inboxNotificationId").isNull()).isTrue();

        UUID inAppTask = UUID.randomUUID();
        jdbc.update("UPDATE notification_preferences SET channels='{IN_APP,PUSH}' WHERE farm_membership_id=?", member);
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,due_at,assigned_membership_id,status,created_by,title,priority)
                VALUES (?,?,'2090-01-01 08:00','2090-01-01 09:00',?,'PLANNED',?,'In-app companion task','NORMAL')
                """, inAppTask, farm, member, user);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> work.assigned(farm, inAppTask));
        UUID inAppEvent = jdbc.queryForObject(
                "SELECT id FROM notification_events WHERE farm_id=? AND related_resource_id=?", UUID.class, farm, inAppTask);
        UUID expectedInboxId = jdbc.queryForObject(
                "SELECT id FROM notifications WHERE source_event_id=?", UUID.class, inAppEvent);

        mvc.perform(as(get("/notifications/events/" + inAppEvent + "/destination"), UUID.randomUUID(), 5))
                .andExpect(status().isNotFound());

        var data = json.readTree(mvc.perform(as(get("/notifications/events/" + inAppEvent + "/destination"), user, 5))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(data.path("inboxNotificationId").asText()).isEqualTo(expectedInboxId.toString());

        var marked = json.readTree(mvc.perform(as(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                                "/notifications/" + expectedInboxId + "/read"), user, 5)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(marked.path("readAt").asText()).isNotBlank();
        var unread = json.readTree(mvc.perform(as(get("/notifications?unreadOnly=true"), user, 5).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(unread.path("page").path("totalElements").asInt()).isZero();
    }

    private String path() { return "/notifications/events/" + event + "/destination"; }
    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, UUID actor, long generation) {
        var auth = UsernamePasswordAuthenticationToken.authenticated(User.builder().id(actor).tokenVersion(0).build(), null, List.of());
        auth.setDetails(new AuthenticationOrigin(actor, 0, generation));
        return request.with(authentication(auth)).with(r -> { r.setRemoteAddr("198.19." + ((actor.hashCode() >>> 8) & 255) + "." + (actor.hashCode() & 255)); return r; });
    }
}
