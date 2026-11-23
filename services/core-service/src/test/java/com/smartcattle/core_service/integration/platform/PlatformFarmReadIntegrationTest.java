package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.farm.PlatformFarmService;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.aMapWithSize;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformFarmReadIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired EntityManager entities;
    @Autowired PlatformFarmService service;

    private User actor(boolean admin) {
        String name = "platform_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private UUID farm(String name, String state) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,?)", id, name, state);
        return id;
    }

    @Test void adminCanReadSuspendedFarmMetadataWithoutOperationalData() throws Exception {
        UUID id = farm("Trang trại kiểm thử", "SUSPENDED");
        jdbc.update("UPDATE farms SET address=?, country_code='VN', province_code=? WHERE id=?", "Test address", "15", id);
        mvc.perform(get("/admin/farms/{id}", id).header("Authorization", "Bearer " + tokens.generateToken(actor(true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(id.toString()))
                .andExpect(jsonPath("$.data.name").value("Trang trại kiểm thử"))
                .andExpect(jsonPath("$.data.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.createdAt").exists())
                // Platform metadata only: identity, place, owner contact, member count and plan; nothing operational.
                .andExpect(jsonPath("$.data", aMapWithSize(15)))
                .andExpect(jsonPath("$.data.ownerId").value((String) null))
                .andExpect(jsonPath("$.data.memberCount").value(0))
                .andExpect(jsonPath("$.data.planName").value((String) null))
                .andExpect(jsonPath("$.data.address").value("Test address"))
                .andExpect(jsonPath("$.data.countryCode").value("VN"))
                .andExpect(jsonPath("$.data.provinceCode").value("15"))
                .andExpect(jsonPath("$.data.provinceName").value("Tỉnh Lào Cai"))
                .andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.cattle").doesNotExist())
                .andExpect(jsonPath("$.data.memberships").doesNotExist())
                .andExpect(jsonPath("$.data.revenue").doesNotExist());
        mvc.perform(get("/admin/farms").param("query", "Trang trại kiểm thử")
                        .header("Authorization", "Bearer " + tokens.generateToken(actor(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].provinceCode").value("15"))
                .andExpect(jsonPath("$.data.items[0].countryCode").value("VN"))
                .andExpect(jsonPath("$.data.items[0].provinceName").value("Tỉnh Lào Cai"));
    }

    @Test void legacyFarmKeepsNullProvinceMetadata() throws Exception {
        UUID id = farm("Unknown province", "ACTIVE");
        mvc.perform(get("/admin/farms/{id}", id)
                        .header("Authorization", "Bearer " + tokens.generateToken(actor(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", aMapWithSize(15)))
                .andExpect(jsonPath("$.data.countryCode").value((String) null))
                .andExpect(jsonPath("$.data.provinceCode").value((String) null))
                .andExpect(jsonPath("$.data.provinceName").value((String) null));
    }

    @Test void listFiltersByLiteralNameAndStatusWithBoundedPagination() throws Exception {
        String name = "filter%_" + UUID.randomUUID();
        farm(name, "ACTIVE");
        farm(name, "ACTIVE");
        farm(name, "CLOSED");
        farm(name.replace("%_", "XX"), "ACTIVE");
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(get("/admin/farms").param("query", name).param("status", "ACTIVE")
                .param("page", "1").param("size", "1").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].name").value(name))
                .andExpect(jsonPath("$.data.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.page.totalPages").value(2));
        mvc.perform(get("/admin/farms").param("query", name).param("page", "2147483647")
                .header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
    }

    @Test void anonymousAndFarmRolesCannotReadPlatformMetadata() throws Exception {
        UUID id = farm("Private", "ACTIVE");
        mvc.perform(get("/admin/farms")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/farms/{id}", id)).andExpect(status().isUnauthorized());
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User member = actor(false);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), id, member.getId(), role);
            String token = "Bearer " + tokens.generateToken(member);
            mvc.perform(get("/admin/farms").header("Authorization", token)).andExpect(status().isForbidden());
            mvc.perform(get("/admin/farms/{id}", id).header("Authorization", token)).andExpect(status().isForbidden());
        }
    }

    @Test void revokedAdminIsRejectedUsingExistingToken() throws Exception {
        User admin = actor(true);
        String token = "Bearer " + tokens.generateToken(admin);
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        entities.clear();
        mvc.perform(get("/admin/farms").header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test void invalidFiltersAndMissingFarmHaveControlledErrors() throws Exception {
        String token = "Bearer " + tokens.generateToken(actor(true));
        for (String[] input : new String[][]{{"page", "-1"}, {"size", "0"}, {"size", "51"},
                {"status", "UNKNOWN"}, {"query", "x".repeat(151)}}) {
            mvc.perform(get("/admin/farms").param(input[0], input[1]).header("Authorization", token))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/admin/farms/{id}", UUID.randomUUID()).header("Authorization", token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FARM_NOT_FOUND"));
    }

    @Test
    @WithMockUser(roles = "FARM_OWNER")
    void serviceBoundaryRejectsNonAdminEvenWithoutController() {
        assertThatThrownBy(() -> service.list(null, null, 0, 20)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
    }

    @Test void listDefaultsAndCaseInsensitiveSearchAreSupported() throws Exception {
        String name = "MixedCase_" + UUID.randomUUID();
        farm(name, "CLOSED");
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(get("/admin/farms").param("query", "  " + name.toLowerCase() + "  ")
                        .header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.page.page").value(0))
                .andExpect(jsonPath("$.data.page.size").value(20));
        mvc.perform(get("/admin/farms").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.size").value(20));
    }
}
