package com.smartcattle.core_service.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class PasskeyRegisterVerifyRequest {
    @NotBlank
    private String registrationId;

    @NotBlank
    private String credentialJson;

    private String credentialName;

    private String deviceId;
}
