package com.smartcattle.core_service.integration.auth;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.account-onboarding.enabled=false", "app.farm-creation.enabled=false",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@Transactional
class AuthRegistrationRouteIntegrationTest {
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void standaloneAuthRegistrationIsNotPublicOrCreatingAccounts() throws Exception {
        assertThat(handlerMapping.getHandlerMethods().keySet())
                .noneMatch(mapping -> mapping.getPatternValues().contains("/auth/register")
                        && mapping.getMethodsCondition().getMethods().contains(RequestMethod.POST));

        String username = "legacy_register_" + UUID.randomUUID().toString().replace("-", "");
        String body = """
                {"username":"%s","email":"%s@example.test","password":"StrongPass!123"}
                """.formatted(username, username);

        mvc.perform(post("/auth/register")
                        .contentType(APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        assertThat(jdbc.queryForObject("select count(*) from users where username = ?", Integer.class, username))
                .isZero();
    }

    @Test
    void disabledRegistrationDoesNotCreateFarmDrafts() throws Exception {
        String username = "farm_onboarding_" + UUID.randomUUID().toString().replace("-", "");
        String body = """
                {"username":"%s","email":"%s@example.test","password":"StrongPass!123", "farmName":"Test farm","acceptedTerms":true}
                """.formatted(username, username);

        mvc.perform(post("/auth/email/verification/preview").contentType(APPLICATION_JSON)
                .content("{\"token\":\"unavailable\"}")).andExpect(status().isServiceUnavailable());
        mvc.perform(post("/auth/email/verification/confirm").contentType(APPLICATION_JSON)
                .content("{\"token\":\"unavailable\",\"password\":\"StrongPass!123\",\"acceptedTerms\":true}"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/auth/email/verification/resend").contentType(APPLICATION_JSON)
                .content("{\"email\":\"unavailable@example.test\"}")).andExpect(status().isServiceUnavailable());
        mvc.perform(post("/onboarding/farms")
                        .contentType(APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isServiceUnavailable());

        assertThat(jdbc.queryForObject("select count(*) from users where username = ?", Integer.class, username))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from farm_registration_drafts where username = ?",
                Integer.class, username)).isZero();
    }
}
