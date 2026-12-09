package com.smartcattle.core_service.testsupport.farm;

import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

public abstract class MultiFarmTestFixture {
    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;
    @Autowired protected JwtService jwt;
    protected final ObjectMapper json = new ObjectMapper();

    public record Actor(UUID user, UUID farm, UUID membership, String bearer) { }

    protected Actor actor(String role) {
        UUID user = UUID.randomUUID();
        String name = "multi_" + user.toString().replace("-", "");
        jdbc.update("""
                INSERT INTO users(id,username,email,password,enabled,email_verified)
                VALUES (?,?,?,'fixture-unused',true,true)
                """, user, name, name + "@example.test");
        UUID farm = UUID.randomUUID(), membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Original farm");
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,?)",
                membership, user, farm, role);
        return new Actor(user, farm, membership, "Bearer " + jwt.generateToken(users.findById(user).orElseThrow()));
    }

    protected Actor additional(Actor actor, String farmStatus, String membershipStatus) {
        UUID farm = UUID.randomUUID(), membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,? ,?)", farm, "Other owned farm", farmStatus);
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role,status) VALUES (?,?,?,'FARM_OWNER',?)",
                membership, actor.user(), farm, membershipStatus);
        return new Actor(actor.user(), farm, membership, actor.bearer());
    }

    protected ResultActions create(Actor actor, String key, String body) throws Exception {
        return createFrom(actor, actor.farm(), key, body);
    }

    protected ResultActions createFrom(Actor actor, UUID source, String key, String body) throws Exception {
        return mvc.perform(post("/farms").header("Authorization", actor.bearer())
                .header("X-Farm-Id", source).header("Idempotency-Key", key)
                .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                .contentType("application/json").content(body));
    }

    protected JsonNode data(ResultActions response) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsString()).path("data");
    }

    protected Actor created(Actor actor) throws Exception {
        var result = data(create(actor, UUID.randomUUID().toString(), "{\"name\":\"Second\"}")
                .andExpect(status().isCreated()));
        return new Actor(actor.user(), UUID.fromString(result.path("farmId").asString()),
                UUID.fromString(result.path("membershipId").asString()), actor.bearer());
    }

    protected Actor paidOwner(int farmLimit) {
        Actor actor = actor("FARM_OWNER");
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                    effective_at,expires_at,policy_snapshot,policy_revision)
                SELECT ?,?,plan_id,cows,1240000,CURRENT_TIMESTAMP-INTERVAL '15 days',CURRENT_TIMESTAMP+INTERVAL '350 days',
                    jsonb_set(policy,'{limits,farms}',to_jsonb(?::int)),revision FROM owner_free_offer
                """, UUID.randomUUID(), actor.user(), farmLimit);
        return actor;
    }

    protected int owned(Actor actor) {
        return jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=? AND farm_role='FARM_OWNER'",
                Integer.class, actor.user());
    }
}
