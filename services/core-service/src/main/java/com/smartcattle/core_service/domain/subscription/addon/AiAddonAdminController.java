package com.smartcattle.core_service.domain.subscription.addon;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonSkuDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.CreateAiAddonSkuRequest;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.UpdateAiAddonSkuRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/ai-addon-skus")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class AiAddonAdminController {
    private final AiAddonAdminService service;

    @GetMapping
    public ApiResponse<List<AiAddonSkuDto>> list() {
        return ApiResponse.success("AI add-on SKUs retrieved", service.listAll());
    }

    @PostMapping
    public ApiResponse<AiAddonSkuDto> create(@Valid @RequestBody CreateAiAddonSkuRequest request) {
        return ApiResponse.success("AI add-on SKU created", service.create(request));
    }

    @PutMapping("/{skuId}")
    public ApiResponse<AiAddonSkuDto> update(
            @PathVariable UUID skuId,
            @Valid @RequestBody UpdateAiAddonSkuRequest request) {
        return ApiResponse.success("AI add-on SKU updated", service.update(skuId, request));
    }
}
