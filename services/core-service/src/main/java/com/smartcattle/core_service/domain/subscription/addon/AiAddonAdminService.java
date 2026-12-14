package com.smartcattle.core_service.domain.subscription.addon;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.PlatformAdministratorAuthority;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.AiAddonSkuDto;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.CreateAiAddonSkuRequest;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.UpdateAiAddonSkuRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AiAddonAdminService {
    private static final Set<String> ALLOWED_STATUSES = Set.of("DRAFT", "ACTIVE", "DISABLED");

    private final AiAddonRepository repository;
    private final PlatformAdministratorAuthority administrators;

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional(readOnly = true)
    public List<AiAddonSkuDto> listAll() {
        return repository.listAllSkus();
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public AiAddonSkuDto create(CreateAiAddonSkuRequest request) {
        validateVisionOnly(request.meter(), request.status());
        UUID actorId = administrators.lockCurrentAdministrator();
        try {
            return repository.createSku(actorId, request.code().trim(), request.name().trim(),
                    request.credits(), request.priceVnd(), request.validityDays(), request.status());
        } catch (DuplicateKeyException duplicate) {
            throw new AppException(ErrorCode.CONFLICT);
        }
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public AiAddonSkuDto update(UUID skuId, UpdateAiAddonSkuRequest request) {
        validateVisionOnly(request.meter(), request.status());
        UUID actorId = administrators.lockCurrentAdministrator();
        return repository.updateSku(skuId, actorId, request.name().trim(),
                request.credits(), request.priceVnd(), request.validityDays(),
                request.status(), request.expectedRevision());
    }

    private void validateVisionOnly(AiMeter meter, String status) {
        if (meter != AiMeter.VISION) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        if (status == null || !ALLOWED_STATUSES.contains(status)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
    }
}
