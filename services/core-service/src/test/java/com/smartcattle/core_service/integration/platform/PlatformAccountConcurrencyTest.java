package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.platform.account.ChangeAccountStatusRequest;
import com.smartcattle.core_service.domain.platform.account.PlatformAccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class PlatformAccountConcurrencyTest {
    @Autowired UserRepository users;
    @Autowired PlatformAccountService accounts;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;

    private User admin() {
        String name = "account_race_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).enabled(true).build());
    }

    @Test void twoAdminsCannotDisableEachOtherUsingStaleAuthenticatedPrincipals() throws Exception {
        User first = admin();
        User second = admin();
        var executor = Executors.newFixedThreadPool(2);
        try {
            var start = new CountDownLatch(1);
            var a = executor.submit(() -> disable(first, second, start));
            var b = executor.submit(() -> disable(second, first, start));
            start.countDown();
            assertThat(List.of(a.get(25, TimeUnit.SECONDS), b.get(25, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("CHANGED", "FORBIDDEN");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id IN (?,?) AND enabled", Integer.class,
                    first.getId(), second.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM user_status_audit_logs WHERE user_id IN (?,?)",
                    Integer.class, first.getId(), second.getId())).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
            jdbc.update("DELETE FROM user_status_audit_logs WHERE user_id IN (?,?)", first.getId(), second.getId());
            jdbc.update("DELETE FROM users WHERE id IN (?,?)", first.getId(), second.getId());
        }
    }

    private String disable(User actor, User target, CountDownLatch start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
        try {
            var transaction = new TransactionTemplate(transactionManager);
            transaction.setTimeout(10);
            transaction.executeWithoutResult(status -> accounts.changeStatus(target.getId(),
                    new ChangeAccountStatusRequest(false, 0, "Concurrent status test")));
            return "CHANGED";
        } catch (AppException ex) {
            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
            return "FORBIDDEN";
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
