package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=plan_formula_verify",
        "spring.jpa.properties.hibernate.default_schema=plan_formula_verify",
        "spring.datasource.hikari.schema=plan_formula_verify"
})
@AutoConfigureMockMvc
@Transactional
class PlanFormulaAdminIntegrationTest {
    private static final String PLANS = "/admin/service-plans";
    private static final String STANDARD_FORMULA = """
            {"baseFeeVnd":490000,"perCowVnd":15000,"freeCows":0,"staffBase":3,"staffPerStep":1,"farms":3,
             "scanOn":true,"scanBase":0,"scanPerCow":1.5,"botOn":true,"botBase":0,"botPerCow":1,
             "fcrReport":true,"lotProfit":true,"stepCows":50}
            """;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    @DynamicPropertySource
    static void testDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DedicatedTestDatabase::requireConfiguredTarget);
    }

    @Test
    void createsFormulaDraftWithoutPrice() throws Exception {
        mvc.perform(post(PLANS).header("Authorization", authorization(true)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"NEW_FORMULA\",\"name\":\"Tiêu chuẩn\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("DISABLED"))
                .andExpect(jsonPath("$.data.plan.billingPeriodMonths").value(12));
    }

    @Test
    void pricedFarmDraftIsRejected() throws Exception {
        mvc.perform(post(PLANS).header("Authorization", authorization(true)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"RETIRED_FARM_DRAFT","name":"Old farm offer",
                                 "price":1800000,"billingPeriodMonths":1,"currency":"VND","features":[],"limits":{}}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void oneOfPriceOrPeriodIsRejected() throws Exception {
        var admin = authorization(true);
        for (String[] input : new String[][] {{"price", "billingPeriodMonths"}, {"billingPeriodMonths", "price"}}) {
            mvc.perform(post(PLANS).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"code":"INCOMPLETE_PLAN","name":"Tiêu chuẩn","currency":"VND","features":[],
                                     "limits":{},"%s":12}
                                    """.formatted(input[0])))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.data." + input[0]).isString());
        }
    }

    @Test
    void publishRequiresValidFormula() throws Exception {
        String admin = authorization(true);
        var created = mvc.perform(post(PLANS).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"NEW_FORMULA\",\"name\":\"Tiêu chuẩn\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID id = UUID.fromString(json.readTree(created.getResponse().getContentAsString())
                .path("data").path("plan").path("id").asText());
        var activate = patch(PLANS + "/" + id + "/status").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":0,\"status\":\"ACTIVE\"}");
        mvc.perform(activate).andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.formula").isString());
        save(id, admin, 0, formula()).andExpect(status().isOk());
        jdbc.update("UPDATE service_plans SET formula=jsonb_set(formula,'{stepCows}','0') WHERE id=?", id);
        mvc.perform(activate).andExpect(status().isBadRequest()).andExpect(jsonPath("$.data['formula.stepCows']").isString());
        jdbc.update("UPDATE service_plans SET formula=jsonb_set(formula,'{stepCows}','50') WHERE id=?", id);
        mvc.perform(activate).andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.price").value(1_240_000));
    }

    @Test
    void adminSavesAFormulaAndReadsItBack() throws Exception {
        UUID plan = plan();
        String admin = authorization(true);
        String row = "$.data[?(@.plan.id == '%s')]".formatted(plan);

        mvc.perform(get(PLANS).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath(row + ".formulaRevision").value(0))
                .andExpect(jsonPath(row + ".formula").value(contains(nullValue())));
        save(plan, admin, 0, formula())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.id").value(plan.toString()))
                .andExpect(jsonPath("$.data.formula.scanPerCow").value(1.5))
                .andExpect(jsonPath("$.data.formulaRevision").value(1))
                .andExpect(jsonPath("$.data.purchasable").value(true));
        mvc.perform(get(PLANS).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath(row + ".formulaRevision").value(1))
                .andExpect(jsonPath(row + ".formula.perCowVnd").value(15000));
    }

    @Test
    void previewReturnsAQuoteWithoutEditingTheCatalog() throws Exception {
        UUID plan = plan();
        var payload = json.createObjectNode().put("cows", 250);
        payload.set("formula", formula());
        preview(authorization(true), payload)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.priceVnd").value(4240000))
                .andExpect(jsonPath("$.data.staffSeats").value(8))
                .andExpect(jsonPath("$.data.farms").value(3))
                .andExpect(jsonPath("$.data.aiVisionMonthly").value(375))
                .andExpect(jsonPath("$.data.aiAgentMonthly").value(250));
        assertThat(jdbc.queryForObject("SELECT formula_revision FROM service_plans WHERE id=?", Long.class, plan))
                .isZero();
    }

    @Test
    void publishesFormulaDraftWithoutALegacyPolicy() throws Exception {
        String admin = authorization(true);
        String code = "ANNUAL_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(java.util.Locale.ROOT);
        var created = mvc.perform(post(PLANS).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"%s","name":"Tiêu chuẩn"}
                                """.formatted(code)))
                .andExpect(status().isCreated()).andReturn();
        UUID plan = UUID.fromString(json.readTree(created.getResponse().getContentAsString())
                .path("data").path("plan").path("id").asText());
        save(plan, admin, 0, formula()).andExpect(status().isOk());

        mvc.perform(patch(PLANS + "/" + plan + "/status").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":0,\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.plan.price").value(1_240_000));
        mvc.perform(get("/service-plans")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == '%s')].price".formatted(code)).value(contains(1_240_000.0)));
    }

    @Test
    void aStaleVersionIsRefused() throws Exception {
        UUID plan = plan();
        String admin = authorization(true);
        save(plan, admin, 0, formula()).andExpect(status().isOk());
        save(plan, admin, 0, formula().put("perCowVnd", 25000))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT formula->>'perCowVnd' FROM service_plans WHERE id=?", String.class, plan))
                .isEqualTo("15000");
    }

    @Test
    void negativeOrInsaneValuesAreRefused() throws Exception {
        UUID plan = plan();
        String admin = authorization(true);
        var invalid = formula().put("perCowVnd", -1).put("stepCows", 0).put("farms", 0).put("scanPerCow", -1);
        save(plan, admin, 0, invalid)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data['formula.perCowVnd']").value("Must be zero or greater"))
                .andExpect(jsonPath("$.data['formula.stepCows']").value("Must be greater than zero"))
                .andExpect(jsonPath("$.data['formula.farms']").value("Must be greater than zero"))
                .andExpect(jsonPath("$.data['formula.scanPerCow']").value("Must be zero or greater"));

        var payload = json.createObjectNode().put("cows", 200);
        payload.set("formula", invalid);
        preview(admin, payload).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data['formula.perCowVnd']").value("Must be zero or greater"));
    }

    @Test
    void onlySuperAdminMaySaveOrPreview() throws Exception {
        UUID plan = plan();
        String owner = authorization(false);
        save(plan, owner, 0, formula()).andExpect(status().isForbidden());
        var payload = json.createObjectNode().put("cows", 200);
        payload.set("formula", formula());
        preview(owner, payload).andExpect(status().isForbidden());
    }

    private ResultActions save(UUID plan, String token, long revision, ObjectNode formula) throws Exception {
        var payload = json.createObjectNode().put("expectedRevision", revision);
        payload.set("formula", formula);
        return mvc.perform(put(PLANS + "/" + plan + "/formula").header("Authorization", token)
                .header("Accept-Language", "fr")
                .contentType(MediaType.APPLICATION_JSON).content(payload.toString()));
    }

    private ResultActions preview(String token, ObjectNode payload) throws Exception {
        return mvc.perform(post(PLANS + "/formula/preview").header("Authorization", token)
                .header("Accept-Language", "fr")
                .contentType(MediaType.APPLICATION_JSON).content(payload.toString()));
    }

    private ObjectNode formula() throws Exception {
        return (ObjectNode) json.readTree(STANDARD_FORMULA);
    }

    private UUID plan() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Tiêu chuẩn',490000,'VND',12,'ACTIVE')
                """, id, "FORMULA_" + id);
        return id;
    }

    private String authorization(boolean admin) {
        String identity = "formula_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(identity).email(identity + "@example.test")
                .password(UUID.randomUUID().toString()).platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
        if (!admin) {
            UUID farm = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Trại kiểm thử công thức')", farm);
            jdbc.update("""
                    INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')
                    """, UUID.randomUUID(), farm, user.getId());
        }
        return "Bearer " + tokens.generateToken(user);
    }
}
