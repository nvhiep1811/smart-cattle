package com.smartcattle.core_service.domain.farm;

import com.smartcattle.core_service.domain.auth.api.AuthCookieTransport;
import com.smartcattle.core_service.domain.farm.controller.FarmEmailVerificationController;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class FarmEmailVerificationControllerTest {
    @Test void resendFailureDoesNotRevealWhetherAnAddressHasPendingRegistration() {
        FarmEmailVerificationService service = mock(FarmEmailVerificationService.class);
        doThrow(new IllegalStateException("backend unavailable")).when(service).resend("pending@example.test");
        FarmEmailVerificationController controller = new FarmEmailVerificationController(service, mock(AuthCookieTransport.class), mock(OnboardingService.class));

        var pending = controller.resend(new FarmEmailVerificationController.ResendRequest("pending@example.test"));
        var unknown = controller.resend(new FarmEmailVerificationController.ResendRequest("unknown@example.test"));

        assertThat(pending.getStatusCode()).isEqualTo(unknown.getStatusCode());
        assertThat(pending.getBody()).isEqualTo(unknown.getBody());
    }
}
