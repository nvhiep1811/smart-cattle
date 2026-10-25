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

    @Test void publishesConfiguredOffersAndKeepsMoneyIndependentOfLanguage() throws Exception {
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE NOT is_default");
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,features,limits)
                VALUES (?,'TEST_MONTHLY','Test offer',123000,'VND',1,
                    '["REPORTING"]'::jsonb,'{"cattle":25}'::jsonb)
                """, UUID.randomUUID());
        jdbc.update("UPDATE service_plans SET version=7 WHERE code='TEST_MONTHLY'");
        for (String language : new String[]{"vi", "en"}) {
            mvc.perform(get("/service-plans").header("Accept-Language", language))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(2))
                    .andExpect(jsonPath("$.data[0].defaultPlan").value(true))
                    .andExpect(jsonPath("$.data[1].price").value(123000))
                    .andExpect(jsonPath("$.data[1].version").value(7))
                    .andExpect(jsonPath("$.data[1].currency").value("VND"))
                    .andExpect(jsonPath("$.data[1].billingPeriodMonths").value(1))
                    .andExpect(jsonPath("$.data[1].features[0]").value("REPORTING"))
                    .andExpect(jsonPath("$.data[1].limits.cattle").value(25));
        }
    }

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
                .andExpect(jsonPath("$.data[0].code").value("DEFAULT"));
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
                .andExpect(jsonPath("$.data[0].code").value("DEFAULT"))
                .andExpect(jsonPath("$.data[0].currency").value("VND"))
                .andExpect(jsonPath("$.data[0].billingPeriodMonths").isEmpty())
                .andExpect(jsonPath("$.data[0].price").value(0));
        mvc.perform(post("/service-plans")).andExpect(status().isUnauthorized());
        mvc.perform(get("/service-plans/private")).andExpect(status().isUnauthorized());
        mvc.perform(get("/farms/" + UUID.randomUUID() + "/subscription/active"))
                .andExpect(status().isUnauthorized());
    }
}
