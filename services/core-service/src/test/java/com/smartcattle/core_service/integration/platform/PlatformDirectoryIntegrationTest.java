package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The console's directory reads: an account's farm counts and farms, a farm's owner, members and plan, the platform
 * overview and the subscription order list. Read-only; SUPER_ADMIN only.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=platform_directory_verify",
        "spring.jpa.properties.hibernate.default_schema=platform_directory_verify",
        "spring.datasource.hikari.schema=platform_directory_verify", "spring.data.redis.database=15"})
@AutoConfigureMockMvc
@Transactional
class PlatformDirectoryIntegrationTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    private final ObjectMapper json = new ObjectMapper();

    private User account(boolean admin) {
        String name = "dir_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unchanged-hash").displayName("Directory fixture " + name.substring(4, 10))
                .platformRole(admin ? PlatformRole.SUPER_ADMIN : null).enabled(true).build());
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, User actor) {
        return request.header("Authorization", "Bearer " + jwt.generateToken(actor))
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; });
    }

    private UUID farm(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status,country_code) VALUES (?,?,'ACTIVE','VN')", id, name);
        return id;
    }

    private void member(UUID farm, User user, String role) {
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,?,'ACTIVE')",
                UUID.randomUUID(), farm, user.getId(), role);
    }

    private UUID paidPlan(long price) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (?,?,?,?,'VND',12,'ACTIVE', jsonb_build_object(
                    'baseFeeVnd', ?::bigint, 'perCowVnd', 0, 'freeCows', 0, 'stepCows', 50,
                    'staffBase', 3, 'staffPerStep', 0, 'farms', 3, 'scanOn', false,
                    'scanBase', 0, 'scanPerCow', 0, 'botOn', false, 'botBase', 0, 'botPerCow', 0,
                    'fcrReport', false, 'lotProfit', false), 1)
                """, id, "DIR_" + id.toString().substring(0, 8), "Gói thư mục", price, price);
        return id;
    }

    private void subscribe(User owner, UUID plan) {
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,
                                             expires_at,policy_snapshot,policy_revision)
                SELECT ?,?,id,50,price,CURRENT_TIMESTAMP-INTERVAL '1 day',CURRENT_TIMESTAMP+INTERVAL '60 days',
                       '{"schemaVersion":3,"capabilities":[],"limits":{"activeCattle":50,"workerSeats":3,
                         "aiAgentMonthly":0,"aiVisionMonthly":0,"farms":3}}'::jsonb,formula_revision
                FROM service_plans WHERE id=?
                """, UUID.randomUUID(), owner.getId(), plan);
    }

    private UUID order(User actor, UUID farm, String offer, Instant createdAt) {
        UUID order = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at)
                VALUES (?,?,?,?,(SELECT id FROM service_plans WHERE is_default),0,'PURCHASE',?::jsonb,'EXPIRED',?,?)
                """, order, farm, actor.getId(), order.toString(), offer, Timestamp.from(createdAt),
                Timestamp.from(createdAt.plusSeconds(3600)));
        return order;
    }

    private void applied(User actor, UUID farm, long amount, Instant at) {
        UUID order = order(actor, farm, "{}", Instant.parse("2039-01-01T00:00:00Z")), event = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_payment_events(id,provider_channel,event_hash,provider_order_code,
                    payment_link_id,provider_reference,amount,currency,provider_code,provider_success,received_at,state)
                VALUES (?,'directory-test',?,1,?,?,?,'VND','00',true,'2039-01-01','APPLIED')
                """, event, event.toString().replace("-", "").repeat(2), event.toString(), event.toString(), amount);
        jdbc.update("""
                INSERT INTO subscription_payment_settlements(id,subscription_order_id,payment_event_id,farm_id,
                    status,expected_amount,paid_amount,currency,created_at,applied_at,country_code_at_apply)
                VALUES (?,?,?,?,'APPLIED',?,?,'VND','2039-01-01',?,'VN')
                """, UUID.randomUUID(), order, event, farm, amount, amount, Timestamp.from(at));
    }

    private JsonNode data(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test void accountsCarryFarmCountsAndListTheirFarmsWithRoleStateAndPlan() throws Exception {
        User admin = account(true);
        User owner = account(false);
        User worker = account(false);
        UUID farm = farm("Trại thư mục");
        member(farm, owner, "FARM_OWNER");
        member(farm, worker, "FIELD_WORKER");
        subscribe(owner, paidPlan(900000));

        mvc.perform(as(get("/admin/users").param("query", owner.getUsername()), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].ownedFarms").value(1))
                .andExpect(jsonPath("$.data.items[0].workerFarms").value(0));
        mvc.perform(as(get("/admin/users/{id}", worker.getId()), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownedFarms").value(0))
                .andExpect(jsonPath("$.data.workerFarms").value(1));
        mvc.perform(as(get("/admin/users/{id}/farms", owner.getId()), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].farmId").value(farm.toString()))
                .andExpect(jsonPath("$.data[0].farmName").value("Trại thư mục"))
                .andExpect(jsonPath("$.data[0].role").value("FARM_OWNER"))
                .andExpect(jsonPath("$.data[0].membershipStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].farmStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].planName").value("Gói thư mục"))
                .andExpect(jsonPath("$.data[0].planPaid").value(true))
                .andExpect(jsonPath("$.data[0].subscriptionExpiresAt").isNotEmpty());
        mvc.perform(as(get("/admin/users/{id}/farms", worker.getId()), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].role").value("FIELD_WORKER"));
        mvc.perform(as(get("/admin/users/{id}/farms", UUID.randomUUID()), admin)).andExpect(status().isNotFound());
        mvc.perform(as(get("/admin/users/{id}/farms", owner.getId()), worker)).andExpect(status().isForbidden());
    }

    @Test void farmReadCarriesOwnerMemberCountAndCurrentPlan() throws Exception {
        User admin = account(true);
        User owner = account(false);
        User worker = account(false);
        UUID farm = farm("Trại có chủ");
        member(farm, owner, "FARM_OWNER");
        member(farm, worker, "FIELD_WORKER");
        subscribe(owner, paidPlan(300000));
        UUID orphan = farm("Trại chưa có chủ");

        mvc.perform(as(get("/admin/farms/{id}", farm), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerId").value(owner.getId().toString()))
                .andExpect(jsonPath("$.data.ownerName").value(owner.getDisplayName()))
                .andExpect(jsonPath("$.data.ownerEmail").value(owner.getEmail()))
                .andExpect(jsonPath("$.data.memberCount").value(2))
                .andExpect(jsonPath("$.data.planName").value("Gói thư mục"))
                .andExpect(jsonPath("$.data.planPaid").value(true));
        mvc.perform(as(get("/admin/farms/{id}", orphan), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerId").isEmpty())
                .andExpect(jsonPath("$.data.memberCount").value(0))
                .andExpect(jsonPath("$.data.planName").isEmpty())
                .andExpect(jsonPath("$.data.planPaid").value(false));
        mvc.perform(as(get("/admin/farms").param("query", "Trại có chủ"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].ownerEmail").value(owner.getEmail()));
    }

    @Test void overviewCountsFarmsAccountsPayingFarmsAndMonthlyRevenue() throws Exception {
        User admin = account(true);
        YearMonth month = YearMonth.now(VN);
        String from = month.minusMonths(1).atDay(1).toString(), to = month.plusMonths(1).atDay(1).toString();
        JsonNode before = data(as(get("/admin/stats/overview").param("from", from).param("to", to), admin));

        User owner = account(false);
        UUID farm = farm("Trại trả phí");
        UUID secondFarm = farm("Trại thứ hai cùng tài khoản");
        member(farm, owner, "FARM_OWNER");
        member(secondFarm, owner, "FARM_OWNER");
        subscribe(owner, paidPlan(900000));
        applied(owner, farm, 900000, month.atDay(1).atStartOfDay(VN).toInstant().plusSeconds(3600));
        applied(owner, farm, 5000, month.minusMonths(3).atDay(2).atStartOfDay(VN).toInstant());

        JsonNode after = data(as(get("/admin/stats/overview").param("from", from).param("to", to), admin));
        assertThat(after.path("from").asText()).isEqualTo(from);
        assertThat(after.path("totalFarms").asLong() - before.path("totalFarms").asLong()).isEqualTo(2);
        assertThat(after.path("newFarms").asLong() - before.path("newFarms").asLong()).isEqualTo(2);
        assertThat(after.path("totalAccounts").asLong() - before.path("totalAccounts").asLong()).isEqualTo(1);
        assertThat(after.path("customerAccounts").asLong() - before.path("customerAccounts").asLong()).isEqualTo(1);
        assertThat(after.path("customerOwnerAccounts").asLong()
                + after.path("customerWorkerAccounts").asLong()
                + after.path("unassignedAccounts").asLong()).isEqualTo(after.path("customerAccounts").asLong());
        assertThat(after.path("ownerAccounts").asLong() - before.path("ownerAccounts").asLong()).isEqualTo(1);
        assertThat(after.path("payingFarms").asLong() - before.path("payingFarms").asLong()).isEqualTo(2);
        assertThat(after.path("freeFarms").asLong()).isEqualTo(before.path("freeFarms").asLong());
        assertThat(after.path("mrrVnd").asLong() - before.path("mrrVnd").asLong()).isEqualTo(75000);
        assertThat(after.path("revenueVnd").asLong() - before.path("revenueVnd").asLong()).isEqualTo(900000);
        assertThat(after.path("ytdPaidCount").asLong() - before.path("ytdPaidCount").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(after.path("revenueByMonth").size()).isEqualTo(2);
        JsonNode current = after.path("revenueByMonth").get(1);
        assertThat(current.path("month").asText()).isEqualTo(month.toString());
        assertThat(current.path("amountVnd").asLong() - before.path("revenueByMonth").get(1).path("amountVnd").asLong())
                .isEqualTo(900000);
        assertThat(current.path("paidCount").asLong() - before.path("revenueByMonth").get(1).path("paidCount").asLong())
                .isEqualTo(1);
        boolean listed = false;
        for (JsonNode plan : after.path("farmsByPlan")) {
            if (plan.path("planName").asText().equals("Gói thư mục") && plan.path("paid").asBoolean()) listed = true;
        }
        assertThat(listed).isTrue();

        mvc.perform(as(get("/admin/stats/overview"), admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revenueByMonth.length()").value(6));
        mvc.perform(as(get("/admin/stats/overview").param("from", to).param("to", from), admin))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get("/admin/stats/overview").param("from", "2026-01-01").param("to", "2027-06-01"), admin))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get("/admin/stats/overview").param("from", "nope").param("to", to), admin))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get("/admin/stats/overview"), owner)).andExpect(status().isForbidden());
        assertThat(LocalDate.parse(after.path("to").asText())).isEqualTo(LocalDate.parse(to));
    }

    @Test void paymentsListOrdersNewestFirstWithFarmPlanAmountAndState() throws Exception {
        User admin = account(true);
        User owner = account(false);
        UUID farm = farm("Trại đặt gói");
        member(farm, owner, "FARM_OWNER");
        UUID order = order(owner, farm, "{\"name\":\"Gói Pro\",\"price\":120000.00}", Instant.parse("2040-02-01T00:00:00Z"));

        mvc.perform(as(get("/admin/payments").param("page", "0").param("size", "5"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(order.toString()))
                .andExpect(jsonPath("$.data.items[0].farmName").value("Trại đặt gói"))
                .andExpect(jsonPath("$.data.items[0].planName").value("Gói Pro"))
                .andExpect(jsonPath("$.data.items[0].amountVnd").value(120000))
                .andExpect(jsonPath("$.data.items[0].state").value("EXPIRED"))
                .andExpect(jsonPath("$.data.items[0].operation").value("PURCHASE"))
                .andExpect(jsonPath("$.data.items[0].offer").doesNotExist())
                .andExpect(jsonPath("$.data.page.size").value(5));
        mvc.perform(as(get("/admin/payments").param("size", "500"), admin)).andExpect(status().isBadRequest());
        mvc.perform(as(get("/admin/payments"), owner)).andExpect(status().isForbidden());
    }
}
