package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.activity.PlatformTime;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRecorder;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRetention;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Super Admin user-management backend: account activity (recorded per business day, channel and hour, written in
 * batches), platform use, the farm network read in layers and replayed as of a past day from the membership history,
 * the trigger-written directory log, accent-insensitive account search and the idle filter. SUPER_ADMIN only.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=platform_activity_verify",
        "spring.jpa.properties.hibernate.default_schema=platform_activity_verify",
        "spring.datasource.hikari.schema=platform_activity_verify", "spring.data.redis.database=15",
        "app.activity.flush-delay=PT1H"})
@AutoConfigureMockMvc
@Transactional
class PlatformActivityIntegrationTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserActivityRecorder recorder;
    @Autowired UserActivityRetention retention;
    private final ObjectMapper json = new ObjectMapper();

    private User account(boolean admin) {
        return account(admin, null);
    }

    private User account(boolean admin, String displayName) {
        String name = "act_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unchanged-hash")
                .displayName(displayName != null ? displayName : "Hoạt động " + name.substring(4, 10))
                .platformRole(admin ? PlatformRole.SUPER_ADMIN : null).enabled(true).build());
    }

    private void origin(User user, String source) {
        jdbc.update("INSERT INTO account_provisioning_origins(user_id,source) VALUES (?,?)", user.getId(), source);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, User actor) {
        return request.header("Authorization", "Bearer " + jwt.generateToken(actor))
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; });
    }

    private UUID farm(String name, String province) {
        return farm(name, province, "VN", null);
    }

    private UUID farm(String name, String province, String country, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status,country_code,province_code,created_at) "
                        + "VALUES (?,?,'ACTIVE',?,?,coalesce(?::timestamptz,CURRENT_TIMESTAMP))",
                id, name, country, province, createdAt == null ? null : Timestamp.from(createdAt));
        return id;
    }

    /** An owner joins with the farm (its founder); anyone else joins two minutes later. */
    private UUID member(UUID farm, User user, String role, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status,created_at) "
                        + "VALUES (?,?,?,?,?,CURRENT_TIMESTAMP + ?::interval)",
                id, farm, user.getId(), role, status, "FARM_OWNER".equals(role) ? "0 minutes" : "2 minutes");
        return id;
    }

    private UUID memberAt(UUID farm, User user, String role, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status,created_at) "
                + "VALUES (?,?,?,?,'ACTIVE',?)", id, farm, user.getId(), role, Timestamp.from(at));
        return id;
    }

    /** A history event at a chosen time, as the trigger would have written it then. */
    private void history(UUID membership, User user, UUID farm, String kind, String role, String status, Instant at) {
        jdbc.update("INSERT INTO farm_membership_events(membership_id,farm_id,user_id,kind,farm_role,status,at) "
                + "VALUES (?,?,?,?,?,?,?)", membership, farm, user.getId(), kind, role, status, Timestamp.from(at));
    }

    private void active(User user, String day, String channel, int hoursMask) {
        Instant at = LocalDate.parse(day).atStartOfDay(VN).toInstant().plusSeconds(8 * 3600);
        jdbc.update("INSERT INTO user_activity_days(user_id,activity_date,channel,first_seen_at,last_seen_at,"
                        + "hour_mask) VALUES (?,?::date,?,?,?,?)", user.getId(), day, channel, Timestamp.from(at),
                Timestamp.from(at.plusSeconds(3600)), hoursMask);
    }

    private void aiOperation(UUID farm, User actor, String meter, Instant completed) {
        String month = completed.toString().substring(0, 7);
        Instant start = Instant.parse(month + "-01T00:00:00Z");
        Instant end = start.atZone(java.time.ZoneOffset.UTC).plusMonths(1).toInstant();
        jdbc.update("INSERT INTO farm_ai_usage_buckets(farm_id,meter,period_start,period_end,used) VALUES (?,?,?,?,0) "
                + "ON CONFLICT DO NOTHING", farm, meter, Timestamp.from(start), Timestamp.from(end));
        Instant created = completed.minusSeconds(30);
        jdbc.update("""
                INSERT INTO farm_ai_operations(id,farm_id,actor_id,request_key,kind,target_id,fingerprint,meter,
                    period_start,period_end,policy_state,state,attempt_fence,created_at,deadline,dispatched_at,
                    completed_at,result_id)
                VALUES (?,?,?,?,?,?,?,?,?,?,'UNCONFIGURED','SUCCEEDED',?,?,?,?,?,?)
                """, UUID.randomUUID(), farm, actor.getId(), month + ":" + UUID.randomUUID(),
                "AGENT".equals(meter) ? "AGENT_MESSAGE" : "VISION_PREVIEW", UUID.randomUUID(), "a".repeat(64), meter,
                Timestamp.from(start), Timestamp.from(end), UUID.randomUUID(), Timestamp.from(created),
                Timestamp.from(created.plusSeconds(300)), Timestamp.from(created), Timestamp.from(completed),
                UUID.randomUUID());
    }

    private static boolean absent(JsonNode node) {
        return node.isNull() || node.isMissingNode();
    }

    private JsonNode data(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    private static List<String> values(JsonNode list, String field) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : list) out.add(n.path(field).asString());
        return out;
    }

    // ---- recording -----------------------------------------------------------------------------------------------

    @Test void aSignedInRequestIsRecordedAsAWebOrAppDayOnceFlushedAndShowsAsLastSeen() throws Exception {
        User admin = account(true);
        User worker = account(false);
        User owner = account(false);
        mvc.perform(as(get("/auth/me"), worker)).andExpect(status().isOk());
        mvc.perform(get("/auth/me").cookie(new Cookie("sc_at", jwt.generateToken(owner)))
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; }))
                .andExpect(status().isOk());
        // Nothing is written on the request path.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_activity_days WHERE user_id IN (?,?)", Long.class,
                worker.getId(), owner.getId())).isZero();
        recorder.flush();

        JsonNode app = data(as(get("/admin/users/{id}/activity", worker.getId()), admin));
        assertThat(app).hasSize(1);
        assertThat(app.get(0).path("app").asBoolean()).isTrue();
        assertThat(app.get(0).path("web").asBoolean()).isFalse();
        JsonNode web = data(as(get("/admin/users/{id}/activity", owner.getId()), admin));
        assertThat(web.get(0).path("web").asBoolean()).isTrue();
        assertThat(web.get(0).path("app").asBoolean()).isFalse();

        assertThat(absent(data(as(get("/admin/users/{id}", worker.getId()), admin)).path("lastSeenAt"))).isFalse();
        User idle = account(false);
        assertThat(absent(data(as(get("/admin/users/{id}", idle.getId()), admin)).path("lastSeenAt"))).isTrue();
        assertThat(data(as(get("/admin/users/{id}/activity", idle.getId()), admin))).isEmpty();
    }

    @Test void slotsMergeByDayAndChannelAcrossThreadsAndAFlushSkipsAccountsThatNoLongerExist() throws Exception {
        User user = account(false);
        UUID gone = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> done = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            done.add(pool.submit(() -> {
                for (int j = 0; j < 500; j++) {
                    recorder.record(user.getId(), UserActivityRecorder.Channel.APP);
                    recorder.record(gone, UserActivityRecorder.Channel.WEB);
                }
            }));
        }
        for (Future<?> f : done) f.get();
        pool.shutdown();
        recorder.flush();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_activity_days WHERE user_id=?", Long.class,
                user.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_activity_days WHERE user_id=?", Long.class, gone))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_last_seen WHERE user_id=?", Long.class,
                user.getId())).isEqualTo(1);
    }

    @Test void aRequestJustBeforeAndJustAfterBusinessMidnightLandsOnTwoDays() {
        User user = account(false);
        UserActivityRecorder late = new UserActivityRecorder(jdbc,
                new PlatformTime(VN, Clock.fixed(Instant.parse("2031-03-02T16:59:59Z"), VN)));
        late.record(user.getId(), UserActivityRecorder.Channel.WEB);
        late.flush();
        UserActivityRecorder early = new UserActivityRecorder(jdbc,
                new PlatformTime(VN, Clock.fixed(Instant.parse("2031-03-02T17:00:00Z"), VN)));
        early.record(user.getId(), UserActivityRecorder.Channel.WEB);
        early.flush();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT activity_date::text AS d, hour_mask FROM user_activity_days WHERE user_id=? ORDER BY 1",
                user.getId());
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("d")).isEqualTo("2031-03-02");
        assertThat(rows.get(0).get("hour_mask")).isEqualTo(1 << 23);
        assertThat(rows.get(1).get("d")).isEqualTo("2031-03-03");
        assertThat(rows.get(1).get("hour_mask")).isEqualTo(1);
    }

    @Test void activityOlderThanTheRetentionCutoffIsDeletedAndNewerDaysStay() {
        User user = account(false);
        active(user, "2024-01-01", "WEB", 1);
        active(user, "2026-01-01", "WEB", 1);
        retention.purgeBefore(LocalDate.parse("2025-01-01"));
        assertThat(jdbc.queryForList("SELECT activity_date::text FROM user_activity_days WHERE user_id=?",
                String.class, user.getId())).containsExactly("2026-01-01");
    }

    // ---- platform use --------------------------------------------------------------------------------------------

    @Test void platformUseCountsEachDayByTheRoleHeldThatDayAndTheFunnelOnlySelfRegisteredAccounts() throws Exception {
        User admin = account(true);
        User owner = account(false);
        User worker = account(false);
        User loose = account(false);
        origin(owner, "REGISTRATION");
        origin(worker, "WORKER_INVITATION");
        origin(loose, "REGISTRATION");
        UUID farm = farm("Trại hoạt động", "79");
        member(farm, owner, "FARM_OWNER", "ACTIVE");
        UUID workerMembership = member(farm, worker, "FIELD_WORKER", "ACTIVE");
        // On 3 March (08:00 Vietnam) the worker became an owner; 2 March still counts them as a worker.
        history(workerMembership, worker, farm, "ROLE_CHANGED", "FARM_OWNER", "ACTIVE",
                Instant.parse("2031-03-03T01:00:00Z"));
        active(owner, "2031-03-02", "WEB", 1 << 8);
        active(owner, "2031-03-02", "APP", 1 << 9);
        active(worker, "2031-03-02", "APP", (1 << 6) | (1 << 7));
        active(worker, "2031-03-03", "APP", 1 << 6);
        active(loose, "2031-03-03", "WEB", 1 << 20);
        active(admin, "2031-03-02", "WEB", 1 << 8);
        jdbc.update("UPDATE users SET created_at=?, email_verified=true WHERE id IN (?,?)",
                Timestamp.from(Instant.parse("2031-03-02T03:00:00Z")), owner.getId(), worker.getId());
        jdbc.update("UPDATE users SET created_at=?, email_verified=false WHERE id=?",
                Timestamp.from(Instant.parse("2031-03-02T03:00:00Z")), loose.getId());
        aiOperation(farm, owner, "AGENT", Instant.parse("2031-03-02T05:00:00Z"));
        aiOperation(farm, owner, "AGENT", Instant.parse("2031-03-03T05:00:00Z"));
        aiOperation(farm, owner, "VISION", Instant.parse("2031-03-03T06:00:00Z"));
        aiOperation(farm, owner, "AGENT", Instant.parse("2031-02-27T05:00:00Z"));

        JsonNode stats = data(as(get("/admin/stats/activity").param("from", "2031-03-01").param("to", "2031-03-05"),
                admin));
        assertThat(stats.path("activeAccounts").asLong()).isEqualTo(3);
        assertThat(stats.path("days")).hasSize(4);
        JsonNode second = stats.path("days").get(1);
        assertThat(second.path("day").asString()).isEqualTo("2031-03-02");
        assertThat(second.path("owners").asLong()).isEqualTo(1);
        assertThat(second.path("workers").asLong()).isEqualTo(1);
        assertThat(second.path("web").asLong()).isEqualTo(1);
        assertThat(second.path("app").asLong()).isEqualTo(2);
        JsonNode third = stats.path("days").get(2);
        assertThat(third.path("owners").asLong()).isEqualTo(1);
        assertThat(third.path("workers").asLong()).isZero();
        assertThat(third.path("others").asLong()).isEqualTo(1);
        assertThat(stats.path("channels").path("both").asLong()).isEqualTo(1);
        assertThat(stats.path("channels").path("appOnly").asLong()).isEqualTo(1);
        assertThat(stats.path("channels").path("webOnly").asLong()).isEqualTo(1);
        long sixOnSunday = 0;
        for (JsonNode cell : stats.path("hours")) {
            if (cell.path("hour").asInt() == 6 && cell.path("weekday").asInt() == 7) {
                sixOnSunday = cell.path("accounts").asLong();
            }
        }
        assertThat(sixOnSunday).isEqualTo(1);
        JsonNode funnel = stats.path("funnel");
        assertThat(funnel.path("signedUp").asLong()).isEqualTo(2);
        assertThat(funnel.path("verified").asLong()).isEqualTo(1);
        assertThat(funnel.path("ownFarm").asLong()).isEqualTo(1);
        assertThat(funnel.path("paid").asLong()).isZero();
        assertThat(funnel.path("provisioned").asLong()).isEqualTo(1);
        assertThat(funnel.path("unknownOrigin").asLong()).isZero();
        JsonNode allTimeFunnel = stats.path("allTimeFunnel");
        assertThat(allTimeFunnel.path("signedUp").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(allTimeFunnel.path("ownFarm").asLong()).isGreaterThanOrEqualTo(1);
        JsonNode stalled = stats.path("stalledInWindow");
        assertThat(stalled.size()).isEqualTo(2);
        assertThat(stalled.get(0).path("stage").asString()).isEqualTo("FREE_FARM");
        assertThat(stalled.get(1).path("stage").asString()).isEqualTo("UNVERIFIED");
        // Exact to the window: the 27 February operation is outside it although its month overlaps the window.
        assertThat(stats.path("topFarms").get(0).path("agentUsed").asLong()).isEqualTo(2);
        assertThat(stats.path("topFarms").get(0).path("visionUsed").asLong()).isEqualTo(1);

        mvc.perform(as(get("/admin/stats/activity").param("from", "2031-01-01").param("to", "2031-05-01"), admin))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get("/admin/stats/activity").param("from", "2031-03-05").param("to", "2031-03-01"), admin))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get("/admin/users/{id}/activity", owner.getId()).param("days", "0"), admin))
                .andExpect(status().isBadRequest());
    }

    // ---- network -------------------------------------------------------------------------------------------------

    @Test void theSummaryCountsFarmsByProvinceAndListsPlacelessAbroadSharedAndUnattached() throws Exception {
        User admin = account(true);
        User owner = account(false);
        User both = account(false);
        User loose = account(false);
        UUID dongNai = farm("Trại tóm tắt A", "75");
        UUID nowhere = farm("Trại tóm tắt B", null);
        UUID abroad = farm("Trại tóm tắt C", null, "LA", null);
        member(dongNai, owner, "FARM_OWNER", "ACTIVE");
        member(nowhere, owner, "FARM_OWNER", "ACTIVE");
        member(dongNai, both, "FIELD_WORKER", "ACTIVE");
        member(nowhere, both, "FIELD_WORKER", "ACTIVE");
        member(abroad, both, "FIELD_WORKER", "DISABLED");

        JsonNode s = data(as(get("/admin/network/summary"), admin));
        JsonNode province = null;
        for (JsonNode p : s.path("provinces")) if (p.path("code").asString().equals("75")) province = p;
        assertThat(province).isNotNull();
        assertThat(province.path("farms").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(values(s.path("noProvince"), "name")).contains("Trại tóm tắt B").doesNotContain("Trại tóm tắt C");
        assertThat(values(s.path("abroad"), "name")).contains("Trại tóm tắt C");
        assertThat(values(s.path("shared"), "userId")).contains(owner.getId().toString(), both.getId().toString());
        assertThat(values(s.path("unattached"), "userId")).contains(loose.getId().toString());
        assertThat(s.path("unattached").get(0).has("email")).isFalse();
        assertThat(s.path("months").size()).isPositive();
    }

    @Test void theNetworkAsOfAPastDayShowsWhoWorkedWhereThenFromTheMembershipHistory() throws Exception {
        User admin = account(true);
        User owner = account(false);
        User worker = account(false);
        Instant founded = Instant.parse("2026-01-10T03:00:00Z");
        UUID farm = farm("Trại lịch sử", "92", "VN", founded);
        memberAt(farm, owner, "FARM_OWNER", founded);
        UUID m = memberAt(farm, worker, "FIELD_WORKER", Instant.parse("2026-01-15T03:00:00Z"));
        history(m, worker, farm, "LEFT", "FIELD_WORKER", "DISABLED", Instant.parse("2026-03-01T03:00:00Z"));
        // The row follows (its trigger adds today's LEFT too, after the March one: the state stays left).
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", m);

        JsonNode february = data(as(get("/admin/network/farms/{id}", farm).param("asOf", "2026-02-01"), admin));
        assertThat(values(february.path("members"), "userId"))
                .containsExactly(owner.getId().toString(), worker.getId().toString());
        JsonNode april = data(as(get("/admin/network/farms/{id}", farm).param("asOf", "2026-04-01"), admin));
        assertThat(values(april.path("members"), "userId")).containsExactly(owner.getId().toString());
        JsonNode now = data(as(get("/admin/network/farms/{id}", farm), admin));
        assertThat(values(now.path("members"), "userId")).containsExactly(owner.getId().toString());
        mvc.perform(as(get("/admin/network/farms/{id}", farm).param("asOf", "2026-01-01"), admin))
                .andExpect(status().isNotFound());

        JsonNode person = data(as(get("/admin/network/people/{id}", worker.getId()).param("asOf", "2026-02-01"),
                admin));
        assertThat(values(person.path("places"), "farmId")).containsExactly(farm.toString());
        assertThat(person.path("places").get(0).path("provinceCode").asString()).isEqualTo("92");
        assertThat(data(as(get("/admin/network/people/{id}", worker.getId()), admin)).path("places")).isEmpty();

        JsonNode inCanTho = data(as(get("/admin/network/farms").param("provinces", "92")
                .param("asOf", "2026-02-01"), admin));
        assertThat(values(inCanTho.path("farms"), "id")).contains(farm.toString());
        mvc.perform(as(get("/admin/network/summary").param("asOf", LocalDate.now(VN).plusDays(2).toString()),
                admin)).andExpect(status().isBadRequest());
        mvc.perform(as(get("/admin/network/farms").param("provinces", "7a"), admin))
                .andExpect(status().isBadRequest());
    }

    @Test void aCrowdedProvinceIsCutAtThreeHundredFarmsAndCardSearchIgnoresMarks() throws Exception {
        User admin = account(true);
        jdbc.update("INSERT INTO farms(id,name,status,country_code,province_code) "
                + "SELECT gen_random_uuid(), 'Trại đông ' || g, 'ACTIVE', 'VN', '96' FROM generate_series(1, 301) g");
        JsonNode crowded = data(as(get("/admin/network/farms").param("provinces", "96"), admin));
        assertThat(crowded.path("farms")).hasSize(300);
        assertThat(crowded.path("truncated").asBoolean()).isTrue();

        User bao = account(false, "Trần Quốc Bảo Thẻ");
        UUID farm = farm("Trại Đồng Xanh Thử Thẻ", "01");
        member(farm, bao, "FIELD_WORKER", "ACTIVE");
        JsonNode byMember = data(as(get("/admin/network/cards").param("query", "quoc bao the"), admin));
        assertThat(values(byMember.path("items"), "id")).contains(farm.toString());
        JsonNode byFarm = data(as(get("/admin/network/cards").param("query", "DONG XANH THU THE"), admin));
        assertThat(values(byFarm.path("items"), "id")).containsExactly(farm.toString());
        assertThat(data(as(get("/admin/network/cards").param("query", "%"), admin)).path("items")).isEmpty();
    }

    // ---- accounts ------------------------------------------------------------------------------------------------

    @Test void accountSearchIgnoresMarksAndTheIdleFilterKeepsAccountsNotSeenLately() throws Exception {
        User admin = account(true);
        User bao = account(false, "Trần Quốc Bảo Tìm");
        User seen = account(false, "Người Vừa Vào");
        jdbc.update("INSERT INTO user_last_seen(user_id,last_seen_at) VALUES (?, now())", seen.getId());

        assertThat(values(data(as(get("/admin/users").param("query", "quoc bao tim"), admin)).path("items"), "id"))
                .containsExactly(bao.getId().toString());
        // A typed wildcard matches itself, not everything.
        assertThat(data(as(get("/admin/users").param("query", "%"), admin)).path("items")).isEmpty();
        List<String> idle = values(data(as(get("/admin/users").param("idleDays", "30").param("size", "50"), admin))
                .path("items"), "id");
        assertThat(idle).contains(bao.getId().toString()).doesNotContain(seen.getId().toString());
        mvc.perform(as(get("/admin/users").param("idleDays", "0"), admin)).andExpect(status().isBadRequest());
    }

    // ---- log -----------------------------------------------------------------------------------------------------

    @Test void theLogIsWrittenWithEachChangeAndTellsWhoFoundedJoinedLeftAndWhoLockedWhom() throws Exception {
        User admin = account(true);
        User owner = account(false);
        User worker = account(false);
        origin(owner, "REGISTRATION");
        origin(worker, "WORKER_INVITATION");
        UUID farm = farm("Trại nhật ký", null);
        member(farm, owner, "FARM_OWNER", "ACTIVE");
        UUID m = member(farm, worker, "FIELD_WORKER", "ACTIVE");
        long version = jdbc.queryForObject("SELECT row_version FROM users WHERE id=?", Long.class, worker.getId());
        mvc.perform(as(patch("/admin/users/{id}/status", worker.getId()), admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"expectedVersion\":" + version + ",\"reason\":\"Nghỉ việc\"}"))
                .andExpect(status().isOk());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", m);

        JsonNode mine = data(as(get("/admin/directory/events").param("userId", worker.getId().toString()), admin));
        assertThat(values(mine.path("items"), "kind")).containsExactlyInAnyOrder(
                "ACCOUNT_PROVISIONED", "MEMBER_JOINED", "ACCOUNT_LOCKED", "MEMBER_LEFT");
        JsonNode locked = null;
        for (JsonNode e : mine.path("items")) if (e.path("kind").asString().equals("ACCOUNT_LOCKED")) locked = e;
        assertThat(locked.path("reason").asString()).isEqualTo("Nghỉ việc");
        assertThat(locked.path("actorName").asString()).isEqualTo(admin.getDisplayName());

        JsonNode farmEvents = data(as(get("/admin/directory/events").param("farmId", farm.toString())
                .param("group", "FARMS"), admin));
        assertThat(values(farmEvents.path("items"), "kind"))
                .containsExactlyInAnyOrder("FARM_CREATED", "MEMBER_JOINED", "MEMBER_LEFT");
        for (JsonNode e : farmEvents.path("items")) {
            if (e.path("kind").asString().equals("FARM_CREATED")) {
                assertThat(e.path("userId").asString()).isEqualTo(owner.getId().toString());
            }
        }
        JsonNode accounts = data(as(get("/admin/directory/events").param("userId", owner.getId().toString())
                .param("group", "ACCOUNTS"), admin));
        assertThat(values(accounts.path("items"), "kind")).containsExactly("ACCOUNT_REGISTERED");
        JsonNode page = data(as(get("/admin/directory/events").param("farmId", farm.toString()).param("size", "2"),
                admin));
        assertThat(page.path("items")).hasSize(2);
        assertThat(page.path("page").path("totalElements").asLong()).isEqualTo(3);
        mvc.perform(as(get("/admin/directory/events").param("group", "NOPE"), admin))
                .andExpect(status().isBadRequest());
    }

    // ---- farm use and access -------------------------------------------------------------------------------------

    @Test void aFarmsUseCountsItsActiveMembersAndAnUnknownFarmIsNotFound() throws Exception {
        User admin = account(true);
        User owner = account(false);
        UUID farm = farm("Trại mức dùng", "01");
        member(farm, owner, "FARM_OWNER", "ACTIVE");
        active(owner, LocalDate.now(VN).toString(), "WEB", 1);

        JsonNode usage = data(as(get("/admin/farms/{id}/usage", farm), admin));
        assertThat(usage.path("members").asLong()).isEqualTo(1);
        assertThat(usage.path("activeMembers7d").asLong()).isEqualTo(1);
        mvc.perform(as(get("/admin/farms/{id}/usage", UUID.randomUUID()), admin)).andExpect(status().isNotFound());
    }

    @Test void onlyASuperAdminReadsActivityTheNetworkOrTheLog() throws Exception {
        User owner = account(false);
        UUID farm = farm("Trại riêng", "01");
        member(farm, owner, "FARM_OWNER", "ACTIVE");
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
                get("/admin/users/{id}/activity", owner.getId()),
                get("/admin/stats/activity").param("from", "2031-03-01").param("to", "2031-03-02"),
                get("/admin/farms/{id}/usage", farm), get("/admin/network/summary"),
                get("/admin/network/farms").param("provinces", "01"), get("/admin/network/farms/{id}", farm),
                get("/admin/network/people/{id}", owner.getId()), get("/admin/network/cards"),
                get("/admin/directory/events")}) {
            mvc.perform(as(request, owner)).andExpect(status().isForbidden());
        }
    }
}
