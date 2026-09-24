package com.smartcattle.core_service.domain.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PasskeyLoginOptionsResponse {
    private String assertionId;
    private String optionsJson;
}
