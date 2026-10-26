package com.smartcattle.core_service.integration.communication;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class FarmChatIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;

    private final List<User> fixtureUsers = new ArrayList<>();
    private final String clientIp = "farm_chat_contract_" + UUID.randomUUID();

    private UUID farm;
    private UUID otherFarm;
    private UUID ownerMembership;
    private UUID workerMembership;
    private UUID otherFarmMembership;
    private UUID disabledMembership;
    private UUID adminMembership;
    private User owner;
    private User worker;
    private User otherFarmWorker;
    private User disabledWorker;
    private User admin;
    private String ownerToken;
    private String workerToken;
    private String otherFarmWorkerToken;
    private String disabledWorkerToken;
    private String adminToken;

    @BeforeEach
    void setup() {
        owner = user("owner", "Farm Owner", null, true);
        worker = user("worker", "Field Worker", null, true);
        otherFarmWorker = user("other", "Other Farm Worker", null, true);
        disabledWorker = user("disabled", "Disabled Worker", null, false);
        admin = user("admin", "Platform Administrator", PlatformRole.SUPER_ADMIN, true);

        ownerToken = bearer(owner);
        workerToken = bearer(worker);
        otherFarmWorkerToken = bearer(otherFarmWorker);
        disabledWorkerToken = bearer(disabledWorker);
        adminToken = bearer(admin);

        farm = UUID.randomUUID();
        otherFarm = UUID.randomUUID();
        ownerMembership = UUID.randomUUID();
        workerMembership = UUID.randomUUID();
        otherFarmMembership = UUID.randomUUID();
        disabledMembership = UUID.randomUUID();
        adminMembership = UUID.randomUUID();

        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farm, "Farm chat fixture");
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", otherFarm, "Other farm chat fixture");
        membership(ownerMembership, farm, owner, "FARM_OWNER", "ACTIVE");
        membership(workerMembership, farm, worker, "FIELD_WORKER", "ACTIVE");
        membership(adminMembership, farm, admin, "FIELD_WORKER", "ACTIVE");
        membership(otherFarmMembership, otherFarm, otherFarmWorker, "FIELD_WORKER", "ACTIVE");
        membership(disabledMembership, farm, disabledWorker, "FIELD_WORKER", "DISABLED");
    }

    @AfterEach
    void cleanup() {
        if (farm != null && otherFarm != null && tableExists("farm_chat_conversations")) {
            jdbc.update("DELETE FROM farm_chat_messages WHERE conversation_id IN "
                    + "(SELECT id FROM farm_chat_conversations WHERE farm_id IN (?,?))", farm, otherFarm);
            jdbc.update("DELETE FROM farm_chat_members WHERE conversation_id IN "
                    + "(SELECT id FROM farm_chat_conversations WHERE farm_id IN (?,?))", farm, otherFarm);
            jdbc.update("DELETE FROM farm_chat_conversations WHERE farm_id IN (?,?)", farm, otherFarm);
        }
        if (farm != null) jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?", farm);
        if (otherFarm != null) jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?", otherFarm);
        if (farm != null) jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        if (otherFarm != null) jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", otherFarm);
        if (farm != null) jdbc.update("DELETE FROM farms WHERE id=?", farm);
        if (otherFarm != null) jdbc.update("DELETE FROM farms WHERE id=?", otherFarm);
        for (int index = fixtureUsers.size() - 1; index >= 0; index--) {
            users.deleteById(fixtureUsers.get(index).getId());
        }
    }

    @Test
    void createsDirectConversationWithServerControlledActorAndInitialMessage() throws Exception {
        MvcResult created = mvc.perform(createRequest(ownerToken, farm, "direct-create-1", "DIRECT", null,
                        List.of(workerMembership), "Hello"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.conversationType").value("DIRECT"))
                .andExpect(jsonPath("$.data.memberCount").value(2))
                .andExpect(jsonPath("$.data.messageCount").value(1))
                .andExpect(jsonPath("$.data.createdBy").value(owner.getId().toString()))
                .andExpect(jsonPath("$.data.farmId").value(farm.toString()))
                .andReturn();

        UUID conversation = dataId(created);
        mvc.perform(authenticated(get("/farm-chat/conversations/{id}", conversation), ownerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(conversation.toString()))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        mvc.perform(authenticated(get("/farm-chat/conversations/{id}/messages", conversation), ownerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].senderMembershipId").value(ownerMembership.toString()))
                .andExpect(jsonPath("$.data.items[0].content").value("Hello"))
                .andExpect(jsonPath("$.data.items[0].sequence").value(1))
                .andExpect(jsonPath("$.data.items[0].messageStatus").value("SENT"));
    }

    @Test
    void createsGroupWithoutInitialMessageAndMemberViewExposesOnlyAllowedIdentityFields() throws Exception {
        enableDisabledWorkerMembership();
        MvcResult created = mvc.perform(createRequest(ownerToken, farm, "group-create-1", "GROUP", "  Ca trực đêm  ",
                        List.of(workerMembership, disabledMembership), null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.conversationType").value("GROUP"))
                .andExpect(jsonPath("$.data.title").value("Ca trực đêm"))
                .andExpect(jsonPath("$.data.memberCount").value(3))
                .andExpect(jsonPath("$.data.messageCount").value(0))
                .andReturn();

        UUID conversation = dataId(created);
        MvcResult response = mvc.perform(authenticated(get("/farm-chat/conversations/{id}/members", conversation), workerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode members = json.readTree(response.getResponse().getContentAsString()).path("data");
        assertThat(members.size()).isEqualTo(3);

        Set<String> membershipIds = new HashSet<>();
        Set<String> displayNames = new HashSet<>();
        for (JsonNode member : members) {
            Set<String> fields = new HashSet<>();
            member.fieldNames().forEachRemaining(fields::add);
            assertThat(fields).containsExactlyInAnyOrder(
                    "membershipId", "userId", "displayName", "role", "joinedAt");
            membershipIds.add(member.path("membershipId").asText());
            displayNames.add(member.path("displayName").asText());
            assertThat(member.has("email")).isFalse();
            assertThat(member.has("password")).isFalse();
            assertThat(member.has("platformRole")).isFalse();
        }
        assertThat(membershipIds).containsExactlyInAnyOrder(
                ownerMembership.toString(), workerMembership.toString(), disabledMembership.toString());
        assertThat(displayNames).containsExactlyInAnyOrder("Farm Owner", "Field Worker", "Disabled Worker");
    }

    @Test
    void rejectsMissingMalformedFarmAndMissingAuthenticationWithStableCodes() throws Exception {
        mvc.perform(authenticated(get("/farm-chat/conversations"), ownerToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(authenticated(get("/farm-chat/conversations"), ownerToken)
                        .header("X-Farm-Id", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(get("/farm-chat/conversations").header("X-Farm-Id", farm)
                        .with(request -> {
                            request.setRemoteAddr(clientIp);
                            return request;
                        }))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void blocksDisabledUserDisabledMembershipAndPlatformAdminEvenWithMembership() throws Exception {
        mvc.perform(authenticated(get("/farm-chat/conversations"), disabledWorkerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        jdbc.update("UPDATE users SET enabled=TRUE WHERE id=?", disabledWorker.getId());
        entities.clear();
        mvc.perform(authenticated(get("/farm-chat/conversations"), disabledWorkerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(authenticated(get("/farm-chat/conversations"), adminToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void rejectsForeignInactiveDisabledAndPlatformAdminTargets() throws Exception {
        mvc.perform(createRequest(ownerToken, farm, "foreign-target", "DIRECT", null,
                        List.of(otherFarmMembership), null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(createRequest(ownerToken, farm, "inactive-target", "DIRECT", null,
                        List.of(disabledMembership), null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE id=?", disabledMembership);
        entities.clear();
        mvc.perform(createRequest(ownerToken, farm, "disabled-user-target", "DIRECT", null,
                        List.of(disabledMembership), null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(createRequest(ownerToken, farm, "admin-target", "DIRECT", null,
                        List.of(adminMembership), null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void hidesConversationFromNonParticipantsAndOtherTenantMembers() throws Exception {
        MvcResult created = mvc.perform(createRequest(ownerToken, farm, "scope-create", "DIRECT", null,
                        List.of(workerMembership), null))
                .andExpect(status().isCreated())
                .andReturn();
        UUID conversation = dataId(created);

        enableDisabledWorkerMembership();
        mvc.perform(authenticated(get("/farm-chat/conversations/{id}", conversation), disabledWorkerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FARM_CHAT_CONVERSATION_NOT_FOUND"));
        mvc.perform(authenticated(get("/farm-chat/conversations/{id}", conversation), otherFarmWorkerToken)
                        .header("X-Farm-Id", otherFarm))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FARM_CHAT_CONVERSATION_NOT_FOUND"));
        mvc.perform(authenticated(get("/farm-chat/conversations/{id}", UUID.randomUUID()), workerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FARM_CHAT_CONVERSATION_NOT_FOUND"));
        mvc.perform(authenticated(get("/farm-chat/conversations/{id}", conversation), ownerToken)
                        .header("X-Farm-Id", otherFarm))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void validatesConversationTypeMemberCardinalityTitleAndTargetUniqueness() throws Exception {
        List<UUID> fiftyTargets = IntStream.range(0, 50).mapToObj(ignored -> UUID.randomUUID()).toList();
        List<MockHttpServletRequestBuilder> requests = List.of(
                createRequest(ownerToken, farm, "direct-empty", "DIRECT", null, List.of(), null),
                createRequest(ownerToken, farm, "direct-many", "DIRECT", null,
                        List.of(workerMembership, disabledMembership), null),
                createRequest(ownerToken, farm, "group-title", "GROUP", "  ", List.of(workerMembership), null),
                createRequest(ownerToken, farm, "group-size", "GROUP", "Too large", fiftyTargets, null),
                createRequest(ownerToken, farm, "duplicate-target", "GROUP", "Duplicate",
                        List.of(workerMembership, workerMembership), null),
                createRequest(ownerToken, farm, "actor-target", "DIRECT", null, List.of(ownerMembership), null));

        for (MockHttpServletRequestBuilder request : requests) {
            mvc.perform(request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }

    @Test
    void validatesInitialMessageAndIdempotencyKeyBoundaries() throws Exception {
        for (String content : List.of("", "   ", "x".repeat(10001), "bad\0content")) {
            mvc.perform(createRequest(ownerToken, farm, UUID.randomUUID().toString(), "DIRECT", null,
                            List.of(workerMembership), content))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        for (String key : List.of("", "x".repeat(129), "bad\0key")) {
            mvc.perform(createRequest(ownerToken, farm, key, "DIRECT", null,
                            List.of(workerMembership), null))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        mvc.perform(createRequest(ownerToken, farm, null, "DIRECT", null, List.of(workerMembership), null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void validatesMessageContentAndIdempotencyKeyBoundaries() throws Exception {
        MvcResult created = mvc.perform(createRequest(ownerToken, farm, "message-validation-create", "DIRECT", null,
                        List.of(workerMembership), null))
                .andExpect(status().isCreated())
                .andReturn();
        UUID conversation = dataId(created);

        for (String content : List.of("", "   ", "x".repeat(10001), "bad\0content")) {
            mvc.perform(sendRequest(workerToken, farm, conversation, UUID.randomUUID().toString(), content))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        for (String key : List.of("", "x".repeat(129), "bad\0key")) {
            mvc.perform(sendRequest(workerToken, farm, conversation, key, "Valid message"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        mvc.perform(sendRequest(workerToken, farm, conversation, null, "Valid message"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void listsConversationsByUpdatedAtThenIdDescendingWithStablePageTotals() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            MvcResult created = mvc.perform(createRequest(ownerToken, farm, "list-" + index, "GROUP",
                            "Group " + index, List.of(workerMembership), null))
                    .andExpect(status().isCreated())
                    .andReturn();
            ids.add(dataId(created));
        }
        jdbc.update("UPDATE farm_chat_conversations SET updated_at=TIMESTAMPTZ '2026-09-16 00:00:00+00' "
                + "WHERE id IN (?,?,?)", ids.get(0), ids.get(1), ids.get(2));
        List<String> expected = ids.stream().map(id -> id.toString()).sorted(Comparator.reverseOrder()).toList();

        MvcResult firstPage = mvc.perform(authenticated(get("/farm-chat/conversations"), ownerToken)
                        .header("X-Farm-Id", farm).param("page", "0").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(3))
                .andExpect(jsonPath("$.data.page.totalPages").value(2))
                .andReturn();
        MvcResult secondPage = mvc.perform(authenticated(get("/farm-chat/conversations"), ownerToken)
                        .header("X-Farm-Id", farm).param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(3))
                .andReturn();

        assertThat(itemIds(firstPage)).containsExactly(expected.get(0), expected.get(1));
        assertThat(itemIds(secondPage)).containsExactly(expected.get(2));
    }

    @Test
    void listsMessagesByAscendingSequenceAndRejectsInvalidPages() throws Exception {
        MvcResult created = mvc.perform(createRequest(ownerToken, farm, "ordered-create", "DIRECT", null,
                        List.of(workerMembership), "First"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID conversation = dataId(created);
        mvc.perform(sendRequest(workerToken, farm, conversation, "ordered-2", "Second"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.sequence").value(2));
        mvc.perform(sendRequest(ownerToken, farm, conversation, "ordered-3", "Third"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.sequence").value(3));
        mvc.perform(authenticated(get("/farm-chat/conversations/{id}/messages", conversation), ownerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[0].sequence").value(1))
                .andExpect(jsonPath("$.data.items[1].sequence").value(2))
                .andExpect(jsonPath("$.data.items[2].sequence").value(3));

        for (String[] parameter : new String[][]{{"page", "-1"}, {"size", "0"}, {"size", "51"}}) {
            mvc.perform(authenticated(get("/farm-chat/conversations"), ownerToken)
                            .header("X-Farm-Id", farm).param(parameter[0], parameter[1]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            mvc.perform(authenticated(get("/farm-chat/conversations/{id}/messages", conversation), ownerToken)
                            .header("X-Farm-Id", farm).param(parameter[0], parameter[1]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }

    @Test
    void createRateLimitReturnsTooManyRequestsWithoutAffectingOtherRoutes() throws Exception {
        for (int index = 0; index < 10; index++) {
            mvc.perform(createRequest(ownerToken, farm, "rate-" + index, "GROUP", "Rate " + index,
                            List.of(workerMembership), null))
                    .andExpect(status().isCreated());
        }
        mvc.perform(createRequest(ownerToken, farm, "rate-overflow", "GROUP", "Rate overflow",
                        List.of(workerMembership), null))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
        mvc.perform(authenticated(get("/farm-chat/conversations"), ownerToken).header("X-Farm-Id", farm))
                .andExpect(status().isOk());
    }

    private User user(String suffix, String displayName, PlatformRole role, boolean enabled) {
        String username = "farm_chat_" + suffix + "_" + UUID.randomUUID();
        User created = users.saveAndFlush(User.builder()
                .username(username)
                .email(username + "@example.test")
                .password("unused-test-hash")
                .displayName(displayName)
                .platformRole(role)
                .enabled(enabled)
                .build());
        fixtureUsers.add(created);
        return created;
    }

    private void membership(UUID id, UUID selectedFarm, User user, String role, String state) {
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,?,?)",
                id, selectedFarm, user.getId(), role, state);
    }

    private void enableDisabledWorkerMembership() {
        jdbc.update("UPDATE users SET enabled=TRUE WHERE id=?", disabledWorker.getId());
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE id=?", disabledMembership);
        entities.clear();
    }

    private String bearer(User user) {
        return "Bearer " + tokens.generateToken(user);
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", token)
                .with(servletRequest -> {
                    servletRequest.setRemoteAddr(clientIp);
                    return servletRequest;
                });
    }

    private MockHttpServletRequestBuilder createRequest(String token, UUID selectedFarm, String key,
            String type, String title, List<UUID> targets, String initialMessage) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("conversationType", type);
        body.put("title", title);
        body.put("memberMembershipIds", targets);
        if (initialMessage != null) body.put("initialMessage", initialMessage);
        MockHttpServletRequestBuilder request = authenticated(post("/farm-chat/conversations"), token)
                .header("X-Farm-Id", selectedFarm)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body));
        if (key != null) request.header("Idempotency-Key", key);
        return request;
    }

    private MockHttpServletRequestBuilder sendRequest(String token, UUID selectedFarm, UUID conversation,
            String key, String content) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        MockHttpServletRequestBuilder request = authenticated(
                post("/farm-chat/conversations/{id}/messages", conversation), token)
                .header("X-Farm-Id", selectedFarm)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body));
        if (key != null) request.header("Idempotency-Key", key);
        return request;
    }

    private UUID dataId(MvcResult result) throws Exception {
        return UUID.fromString(json.readTree(result.getResponse().getContentAsString()).path("data").path("id").asText());
    }

    private List<String> itemIds(MvcResult result) throws Exception {
        List<String> ids = new ArrayList<>();
        for (JsonNode item : json.readTree(result.getResponse().getContentAsString()).path("data").path("items")) {
            ids.add(item.path("id").asText());
        }
        return ids;
    }

    private boolean tableExists(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM information_schema.tables "
                        + "WHERE table_schema=current_schema() AND table_name=?)",
                Boolean.class, table));
    }
}
