package com.smartcattle.core_service.domain.auth.dto;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.api.AuthMembershipView;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDto {
    private UUID id;
    private String username;
    private String email;
    private String displayName;
    private boolean hasPasskey;
    private PlatformRole platformRole;
    /** "vi" or "en" once picked; absent until then, so clients fall back to the device language. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String locale;
    private List<AuthMembershipView> memberships;
}
