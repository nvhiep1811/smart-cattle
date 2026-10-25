package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real JWT/method security; disabled operational checks must never touch a provider. */
@SpringBootTest(properties="app.attachments.enabled=false")
@AutoConfigureMockMvc
@Transactional
class AttachmentReadinessIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    private static final String PATH="/admin/attachments/readiness";

    @Test void anonymousCannotRunOperationalProbes() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    }
    @Test void regularAccountCannotRunOperationalProbes() throws Exception {
        mvc.perform(get(PATH).header("Authorization","Bearer "+token(false)))
                .andExpect(status().isForbidden());
    }
    @Test void adminSeesDisabledStateWithoutChangingMainReadiness() throws Exception {
        mvc.perform(get(PATH).header("Authorization","Bearer "+token(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.state").value("DISABLED"))
                .andExpect(jsonPath("$.data.storage").value("NOT_CHECKED"))
                .andExpect(jsonPath("$.data.privateAccess").value("REQUIRES_OPERATOR_VERIFICATION"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }
    @Test void adminCannotBypassProbeRateLimitByRotatingClientIp() throws Exception {
        String bearer = "Bearer " + token(true);
        for (int attempt = 0; attempt < 6; attempt++) {
            String ip = "192.0.2." + (10 + attempt);
            mvc.perform(get(PATH).header("Authorization", bearer).with(request -> {
                request.setRemoteAddr(ip); return request;
            })).andExpect(status().isOk());
        }
        mvc.perform(get(PATH).header("Authorization", bearer).with(request -> {
            request.setRemoteAddr("192.0.2.99"); return request;
        })).andExpect(status().isTooManyRequests());
    }
    private String token(boolean admin) {
        String name="readiness_"+UUID.randomUUID().toString().replace("-","");
        User user=users.saveAndFlush(User.builder().username(name).email(name+"@example.test")
                .password("unused").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
        return tokens.generateToken(user);
    }
}
