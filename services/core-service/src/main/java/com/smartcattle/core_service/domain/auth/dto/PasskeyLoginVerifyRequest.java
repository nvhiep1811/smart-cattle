package com.smartcattle.core_service.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class PasskeyLoginVerifyRequest {
    @NotBlank
    private String assertionId;

    @NotBlank
    private String credentialJson;
}
