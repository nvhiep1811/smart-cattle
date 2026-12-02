package com.smartcattle.core_service.domain.platform.account;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/users")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformAccountController {
    private final PlatformAccountService accounts;

    @GetMapping
    public ApiResponse<PageResponse<PlatformAccountView>> list(
            @RequestParam(required = false) String query, @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Integer idleDays,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("Platform accounts retrieved", accounts.list(query, enabled, idleDays, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<PlatformAccountView> get(@PathVariable UUID id) {
        return ApiResponse.success("Platform account retrieved", accounts.get(id));
    }

    @GetMapping("/{id}/farms")
    public ApiResponse<List<PlatformUserFarmView>> farms(@PathVariable UUID id) {
        return ApiResponse.success("Platform account farms retrieved", accounts.farms(id));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<PlatformAccountView> changeStatus(@PathVariable UUID id,
                                                       @RequestBody Map<String, Object> fields) {
        return ApiResponse.success("Platform account status updated",
                accounts.changeStatus(id, ChangeAccountStatusRequest.from(fields)));
    }
}
