package com.smartcattle.core_service.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class PasswordLoginRequest {
    @NotBlank
    private String usernameOrEmail;

    @NotBlank
    private String password;

    private String deviceId;
}
