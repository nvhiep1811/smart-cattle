package com.smartcattle.core_service.domain.auth.service;

import org.junit.jupiter.api.Test;
import com.smartcattle.core_service.common.exception.AppException;
import static org.assertj.core.api.Assertions.*;
import com.smartcattle.core_service.common.exception.ErrorCode;

class PasswordServiceTest {
    private final PasswordService service = new PasswordService();
    @Test void newPasswordValidationRejectsInvalidInputAndAcceptsByteBoundary() {
        for (String invalid : new String[] {null, "short", "ắ".repeat(30), "a".repeat(73)}) {
            assertThatThrownBy(() -> service.validateNewPassword(invalid))
                    .isInstanceOfSatisfying(AppException.class, exception ->
                            assertThat(exception.getErrorCode()).isEqualTo(
                                    ErrorCode.INVALID_INPUT));
        }
        assertThatCode(() -> service.validateNewPassword("a".repeat(8))).doesNotThrowAnyException();
        assertThatCode(() -> service.validateNewPassword("a".repeat(72))).doesNotThrowAnyException();
        assertThatCode(() -> service.validateNewPassword("ắ".repeat(24))).doesNotThrowAnyException();
    }

    @Test void passwordsRespectBcryptByteLimitAndRoundTrip() {
        assertThatThrownBy(() -> service.encode("short")).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> service.encode("ắ".repeat(30))).isInstanceOf(AppException.class);
        String hash = service.encode("ValidPass!123");
        assertThat(service.matches("ValidPass!123", hash)).isTrue();
        assertThat(service.matches("InvalidPass!123", hash)).isFalse();
        assertThat(service.matches("a".repeat(100), hash)).isFalse();
    }
}
