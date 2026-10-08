package com.smartcattle.core_service;

import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

abstract class FarmWorkerProfileTestFixture {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    final ObjectMapper json = new ObjectMapper();

    record Actor(UUID user, UUID farm, UUID membership, String bearer) { }

    Actor owner() {
        UUID user = account(true), farm = UUID.randomUUID();
        jdbc.update("insert into farms(id,name,status) values (?,?,'ACTIVE')", farm, "Profile fixture");
        return actor(user, farm, "FARM_OWNER");
    }

    UUID account(boolean enabled) {
        UUID id = UUID.randomUUID();
        String name = "profile_" + id.toString().replace("-", "");
        jdbc.update("""
                insert into users(id,username,email,password,display_name,enabled,email_verified)
                values (?,?,?,'unused-fixture-hash','Account name',?,?)
                """, id, name, name + "@example.test", enabled, enabled);
        return id;
    }

    Actor actor(UUID user, UUID farm, String role) {
        UUID membership = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,?,'ACTIVE')",
                membership, farm, user, role);
        return new Actor(user, farm, membership, "Bearer " + jwt.generateToken(users.findById(user).orElseThrow()));
    }

    Actor worker(Actor owner) { return actor(account(true), owner.farm(), "FIELD_WORKER"); }

    String route(Actor owner, UUID membership) {
        return "/farms/" + owner.farm() + "/workers/" + membership + "/profile";
    }

    JsonNode profile(Actor owner, UUID membership, String body, int expected) throws Exception {
        return json.readTree(mvc.perform(patch(route(owner, membership))
                        .with(request -> { request.setRemoteAddr(owner.user().toString()); return request; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content(body))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    String body(String name, long version) {
        return "{\"farmDisplayName\":" + json.writeValueAsString(name) + ",\"expectedVersion\":" + version + "}";
    }

    Map<String, Object> accountRow(UUID user) { return jdbc.queryForMap("select * from users where id=?", user); }
    Map<String, Object> memberRow(UUID membership) {
        return jdbc.queryForMap("select * from farm_memberships where id=?", membership);
    }
    int audits(UUID member) {
        return jdbc.queryForObject("select count(*) from operations_audit_logs where source_id=? and action='UPDATE_PROFILE'",
                Integer.class, member);
    }
}
