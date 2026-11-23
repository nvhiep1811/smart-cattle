package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.support.service.SupportTicketAdminService;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CreateRequest;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.AdminFilter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
class SupportTicketTransactionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired SupportTicketAdminService adminService;
    @MockitoSpyBean SupportTicketRepository repository;
    private UUID farm;
    private User creator;
    private String token;
    private String key;

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        key = UUID.randomUUID().toString();
        String name = "support_tx_" + UUID.randomUUID();
        creator = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").build());
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farm, "Support transaction test");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), farm, creator.getId());
        token = "Bearer " + tokens.generateToken(creator);
    }

    @AfterEach void cleanup() {
        if (farm != null) {
            jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM support_ticket_audit_logs WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM support_tickets WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (creator != null) users.deleteById(creator.getId());
    }

    private MvcResult submit() throws Exception {
        return mvc.perform(post("/support-tickets").header("Authorization", token).header("X-Farm-Id", farm)
                .header("Idempotency-Key", key).contentType("application/json")
                .with(r -> { r.setRemoteAddr("2001:db8:1::" + farm.toString().substring(0, 4)); return r; })
                .content("{\"title\":\"Test\",\"content\":\"Support required\",\"category\":\"OTHER\",\"priority\":\"LOW\"}"))
                .andReturn();
    }

    @Test void databaseAuditFailureRollsBackTicketAndReceipt() throws Exception {
        // Keep real ticket/audit SQL, then inject a real duplicate-audit violation before receipt creation.
        doAnswer(invocation -> {
            Detail created = (Detail) invocation.callRealMethod();
            jdbc.update("INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action) VALUES (?,?,?,?,'CREATE')",
                    UUID.randomUUID(), created.id(), farm, creator.getId());
            return created;
        }).when(repository).create(eq(farm), eq(creator.getId()), any(CreateRequest.class));
        assertThat(submit().getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void concurrentRetryCommitsOneTicketAndOneAudit() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return submit(); });
            var second = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return submit(); });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            MvcResult one = first.get(30, TimeUnit.SECONDS);
            MvcResult two = second.get(30, TimeUnit.SECONDS);
            assertThat(List.of(one.getResponse().getStatus(), two.getResponse().getStatus())).containsExactly(201, 201);
            assertThat(json.readTree(one.getResponse().getContentAsString()).path("data"))
                    .isEqualTo(json.readTree(two.getResponse().getContentAsString()).path("data"));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @WithMockUser(roles = "FARM_OWNER")
    void directServiceCannotBypassAdminAuthorization() {
        assertThatThrownBy(() -> adminService.list(
                new AdminFilter(null, null, null, null, null, null), 0, 20))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> adminService.get(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> adminService.stats(null, null, null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> adminService.events(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
    }
}
