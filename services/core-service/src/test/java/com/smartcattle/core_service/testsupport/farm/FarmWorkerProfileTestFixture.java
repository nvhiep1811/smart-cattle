package com.smartcattle.core_service.testsupport.farm;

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

public abstract class FarmWorkerProfileTestFixture {
    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;
    @Autowired protected JwtService jwt;
    protected final ObjectMapper json = new ObjectMapper();

    public record Actor(UUID user, UUID farm, UUID membership, String bearer) { }

    protected Actor owner() {
        UUID user = account(true), farm = UUID.randomUUID();
        jdbc.update("insert into farms(id,name,status) values (?,?,'ACTIVE')", farm, "Profile fixture");
        return actor(user, farm, "FARM_OWNER");
    }

    protected UUID account(boolean enabled) {
        UUID id = UUID.randomUUID();
        String name = "profile_" + id.toString().replace("-", "");
        jdbc.update("""
                insert into users(id,username,email,password,display_name,enabled,email_verified)
                values (?,?,?,'unused-fixture-hash','Account name',?,?)
                """, id, name, name + "@example.test", enabled, enabled);
        return id;
    }

    protected Actor actor(UUID user, UUID farm, String role) {
        UUID membership = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,?,'ACTIVE')",
                membership, farm, user, role);
        return new Actor(user, farm, membership, "Bearer " + jwt.generateToken(users.findById(user).orElseThrow()));
    }

    protected Actor worker(Actor owner) { return actor(account(true), owner.farm(), "FIELD_WORKER"); }

    protected String route(Actor owner, UUID membership) {
        return "/farms/" + owner.farm() + "/workers/" + membership + "/profile";
    }

    protected JsonNode profile(Actor owner, UUID membership, String body, int expected) throws Exception {
        return json.readTree(mvc.perform(patch(route(owner, membership))
                        .with(request -> { request.setRemoteAddr(owner.user().toString()); return request; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content(body))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    protected String body(String name, long version) {
        return "{\"farmDisplayName\":" + json.writeValueAsString(name) + ",\"expectedVersion\":" + version + "}";
    }

    protected Map<String, Object> accountRow(UUID user) { return jdbc.queryForMap("select * from users where id=?", user); }
    protected Map<String, Object> memberRow(UUID membership) {
        return jdbc.queryForMap("select * from farm_memberships where id=?", membership);
    }
    protected int audits(UUID member) {
        return jdbc.queryForObject("select count(*) from operations_audit_logs where source_id=? and action='UPDATE_PROFILE'",
                Integer.class, member);
    }
}
