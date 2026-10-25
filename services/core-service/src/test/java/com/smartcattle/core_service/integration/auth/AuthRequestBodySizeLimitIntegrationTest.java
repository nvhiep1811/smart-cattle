package com.smartcattle.core_service.integration.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase2d_body_limit_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2d_body_limit_verify",
        "spring.datasource.hikari.schema=phase2d_body_limit_verify",
        "spring.data.redis.database=15",
        "app.security.request-body.auth-max-bytes=64",
        "app.security.request-body.passkey-verification-max-bytes=1024"
})
@AutoConfigureMockMvc
class AuthRequestBodySizeLimitIntegrationTest {
    @Autowired
    private MockMvc mvc;

    @Test
    void rejectsOversizedLoginBeforeSpringMvcAttemptsJsonDeserialization() throws Exception {
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[65]))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"))
                .andExpect(jsonPath("$.success").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/email/verification/confirm", "/auth/email/verification/resend",
            "/auth/worker-invitations/accept"})
    void rejectsOversizedEmailOnboardingBeforeMvcOrDomainMutation(String path) throws Exception {
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(new byte[65]))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"))
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void letsInLimitLoginBodyReachSpringMvc() throws Exception {
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void encodedAuthPathCannotBypassTheBodyLimit() throws Exception {
        mvc.perform(post(URI.create("/auth/%6cogin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[65]))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"));
    }

    @Test
    void matrixParameterVariantDoesNotResolveToTheAuthHandler() throws Exception {
        MvcResult result = mvc.perform(post("/auth/login;mode=encoded")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[65]))
                .andExpect(status().isBadRequest())
                .andReturn();
        assertThat(result.getHandler()).isNull();
    }
}
