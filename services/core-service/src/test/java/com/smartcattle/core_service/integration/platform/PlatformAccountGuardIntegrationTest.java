package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.dto.RefreshTokenRequest;
import com.smartcattle.core_service.domain.platform.account.ChangeAccountStatusRequest;
import com.smartcattle.core_service.domain.platform.account.PlatformAccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManager;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class PlatformAccountGuardIntegrationTest {
    @Autowired UserRepository users;
    @Autowired PlatformAccountService accounts;
    @Autowired AuthService auth;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    private User user(boolean admin) {
        String name = "account_guard_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused").enabled(true).platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private void asAdmin(User actor, Runnable action) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
        try { action.run(); } finally { SecurityContextHolder.clearContext(); }
    }

    @Test void staleAdminRoleCannotChangeStatusAndNoOpDoesNotProduceAudit() {
        User admin = user(true), target = user(false);
        asAdmin(admin, () -> {
            assertThatThrownBy(() -> accounts.changeStatus(target.getId(), new ChangeAccountStatusRequest(true, 0, "No-op")))
                    .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
            jdbc.update("UPDATE users SET platform_role=NULL,row_version=row_version+1 WHERE id=?", admin.getId());
            assertThatThrownBy(() -> accounts.changeStatus(target.getId(), new ChangeAccountStatusRequest(false, 0, "Stale grant")))
                    .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        });
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, target.getId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_status_audit_logs WHERE user_id=?", Integer.class, target.getId())).isZero();
    }

    @Test void reactivationDoesNotReviveOldRefreshTokenAndSearchFiltersRemainConsistent() {
        User admin = user(true), target = user(false);
        String token = auth.createRefreshToken(target).getToken();
        em.flush();
        asAdmin(admin, () -> {
            accounts.changeStatus(target.getId(), new ChangeAccountStatusRequest(false, 0, "Disable"));
            assertThat(accounts.list(target.getUsername(), false, 0, 1).page().totalElements()).isEqualTo(1);
            assertThat(accounts.list(target.getUsername(), true, 0, 1).items()).isEmpty();
            assertThat(accounts.list(target.getUsername(), false, 1, 1).items()).isEmpty();
            assertThatThrownBy(() -> accounts.list(null, null, 0, 51)).isInstanceOf(AppException.class);
            accounts.changeStatus(target.getId(), new ChangeAccountStatusRequest(true, 1, "Enable"));
        });
        em.clear();
        RefreshTokenRequest request = new RefreshTokenRequest();
        request.setRefreshToken(token);
        assertThatThrownBy(() -> auth.refreshToken(request))
                .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));
    }
}
