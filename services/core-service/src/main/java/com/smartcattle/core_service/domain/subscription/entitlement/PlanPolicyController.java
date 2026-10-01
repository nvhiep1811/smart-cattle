package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PlanPolicyView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/service-plans/{id}/policy")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlanPolicyController {
    private final PlanPolicyService service;
    private final EntitlementPolicyCodec codec;

    @GetMapping
    public ApiResponse<PlanPolicyView> get(@PathVariable UUID id) {
        return ApiResponse.success("Service plan policy retrieved", service.get(id));
    }

    @PutMapping(consumes = "application/json")
    public ApiResponse<PlanPolicyView> update(@PathVariable UUID id, @RequestBody String body) {
        // Raw JSON is intentional: binding a tree/record first would silently erase duplicate/missing keys.
        return ApiResponse.success("Service plan policy updated", service.update(id, codec.decodeUpdate(body)));
    }
}
