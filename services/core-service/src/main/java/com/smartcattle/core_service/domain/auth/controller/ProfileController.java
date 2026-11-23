package com.smartcattle.core_service.domain.auth.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import com.smartcattle.core_service.domain.auth.dto.UserDto;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.service.ProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class ProfileController {
    private final ProfileService profiles;

    @PreAuthorize("isAuthenticated()")
    @PatchMapping("/auth/me")
    public ApiResponse<UserDto> updateCurrentUser(@AuthenticationPrincipal User currentUser,
                                                 @RequestBody Map<String, Object> fields) {
        if (currentUser == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        return ApiResponse.success("USER_PROFILE_UPDATED", "User profile updated successfully",
                profiles.update(currentUser.getId(), UpdateProfileRequest.from(fields)));
    }
}
