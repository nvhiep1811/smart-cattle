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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** No R2 configuration: enabled-module failure remains separate from application readiness. */
@SpringBootTest(properties = {"app.attachments.enabled=true", "app.attachments.storage-max-bytes=1024",
        "app.attachments.farm-storage-max-bytes=1024", "app.attachments.private-bucket=", "app.r2.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AttachmentReadinessUnavailableIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    @Test void sanitizedUnavailableReportDoesNotDisableTextChatReadiness() throws Exception {
        String name = "unavailable_" + UUID.randomUUID().toString().replace("-", "");
        User user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused").platformRole(PlatformRole.SUPER_ADMIN).build());
        mvc.perform(get("/admin/attachments/readiness").header("Authorization", "Bearer " + tokens.generateToken(user)))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.data.state").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.storage").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.parser").value("NOT_CHECKED"))
                .andExpect(jsonPath("$.data.scanner").value("NOT_CHECKED"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }
}
