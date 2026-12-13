package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AccountOnboardingProperties;
import com.smartcattle.core_service.config.properties.FarmCreationProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class OnboardingServiceTest {
    @ParameterizedTest
    @CsvSource({"false,true", "true,false", "false,false"})
    void combinedRegistrationRequiresBothFeatures(boolean accountsEnabled, boolean farmsEnabled) {
        var verification = mock(FarmEmailVerificationService.class);
        var service = new OnboardingService(verification, new AccountOnboardingProperties(accountsEnabled),
                new FarmCreationProperties(farmsEnabled));

        assertThatThrownBy(() -> service.register(null)).isInstanceOfSatisfying(AppException.class, error ->
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        verifyNoInteractions(verification);
    }
}
