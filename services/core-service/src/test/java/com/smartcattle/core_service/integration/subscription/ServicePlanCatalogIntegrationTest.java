package com.smartcattle.core_service.integration.subscription;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ServicePlanCatalogIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test void hidesDisabledIncompleteAndFractionalDongOffers() throws Exception {
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE NOT is_default");
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES
                (gen_random_uuid(),'TEST_DISABLED','Disabled',1000,'VND',1,'DISABLED'),
                (gen_random_uuid(),'TEST_NO_PERIOD','Incomplete',1000,'VND',null,'ACTIVE'),
                (gen_random_uuid(),'TEST_NO_CURRENCY','Legacy',1000,null,1,'ACTIVE'),
                (gen_random_uuid(),'TEST_FRACTION','Invalid dong',1000.50,'VND',1,'ACTIVE')
                """);
        mvc.perform(get("/service-plans")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].code").value("OWNER_BASIC"));
    }

    @Test void returnsEmptyListWhenNoPlanIsPublished() throws Exception {
        jdbc.update("UPDATE service_plans SET status='DISABLED'");
        mvc.perform(get("/service-plans")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test void anonymousCanReadDefaultPlanWithoutOpeningWriteOrFarmRoutes() throws Exception {
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE NOT is_default");
        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].code").value("OWNER_BASIC"))
                .andExpect(jsonPath("$.data[0].currency").value("VND"))
                .andExpect(jsonPath("$.data[0].billingPeriodMonths").isEmpty())
                .andExpect(jsonPath("$.data[0].price").value(0));
        mvc.perform(post("/service-plans")).andExpect(status().isUnauthorized());
        mvc.perform(get("/service-plans/private")).andExpect(status().isUnauthorized());
        mvc.perform(get("/farms/" + UUID.randomUUID() + "/subscription/entitlements"))
                .andExpect(status().isUnauthorized());
    }

    private static final String STANDARD = """
            {"baseFeeVnd":490000,"perCowVnd":15000,"freeCows":0,"stepCows":50,"staffBase":3,"staffPerStep":1,
             "farms":3,"scanOn":true,"scanBase":0,"scanPerCow":1.5,"botOn":true,"botBase":0,"botPerCow":1,
             "fcrReport":true,"lotProfit":true}
            """;
    private static final String V2 = """
            {"schemaVersion":2,"capabilities":[],"limits":{"activeCattle":100,"workerSeats":2,
             "aiAgentMonthly":0,"aiVisionMonthly":0}}
            """;

    @Test void catalogSellsActiveFormulaPlans() throws Exception {
        formulaPlan("TEST_STANDARD", STANDARD, "ACTIVE", 1);
        formulaPlan("TEST_DISABLED_FORMULA", STANDARD, "DISABLED", 1);
        formulaPlan("TEST_INVALID_FORMULA", STANDARD.replace("\"stepCows\":50", "\"stepCows\":0"), "ACTIVE", 1);
        formulaPlan("TEST_UNPUBLISHED_FORMULA", STANDARD, "ACTIVE", 0);
        formulaPlan("TEST_OVER_HERD_LIMIT", STANDARD.replace("\"stepCows\":50", "\"stepCows\":1001"), "ACTIVE", 1);
        formulaPlan("TEST_OVER_PRICE_LIMIT", STANDARD.replace("\"baseFeeVnd\":490000", "\"baseFeeVnd\":1000000000000"),
                "ACTIVE", 1);

        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_STANDARD')].purchasable").value(true))
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_DISABLED_FORMULA')]").isEmpty())
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_INVALID_FORMULA')]").isEmpty())
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_UNPUBLISHED_FORMULA')]").isEmpty())
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_OVER_HERD_LIMIT')].purchasable").value(false))
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_OVER_PRICE_LIMIT')].purchasable").value(false));
    }

    @Test void catalogShowsFormulaWithoutLogin() throws Exception {
        formulaPlan("TEST_STANDARD", STANDARD, "ACTIVE", 1);

        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_STANDARD')].formula.perCowVnd").value(15000))
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_STANDARD')].formula.scanPerCow").value(1.5))
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_STANDARD')].minCows").value(50))
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_STANDARD')].price").value(1240000.0))
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_STANDARD')].billingPeriodMonths").value(12))
                .andExpect(jsonPath("$.data[?(@.defaultPlan == true)].formula.freeCows").value(50))
                .andExpect(jsonPath("$.data[?(@.defaultPlan == true)].minCows").value(1))
                .andExpect(jsonPath("$.data[?(@.defaultPlan == true)].price").value(0.0))
                .andExpect(jsonPath("$.data[?(@.defaultPlan == true)].purchasable").value(true));
    }

    @Test void onlyFormulaPlansArePublished() throws Exception {
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,
                    entitlement_policy,entitlement_policy_revision)
                VALUES (gen_random_uuid(),'TEST_FARM_ONLY','Old farm plan',1800000,'VND',1,'ACTIVE',?::jsonb,1)
                """, V2);
        formulaPlan("TEST_STANDARD", STANDARD, "ACTIVE", 1);

        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_FARM_ONLY')]").isEmpty())
                .andExpect(jsonPath("$.data[?(@.code == 'TEST_STANDARD')].formula").isNotEmpty());
    }

    private void formulaPlan(String code, String formula, String status, int revision) {
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (gen_random_uuid(),?, 'Formula offer',490000,'VND',12,?,?::jsonb,?)
                """, code, status, formula, revision);
    }
}
