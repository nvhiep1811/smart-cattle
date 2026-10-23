package com.smartcattle.core_service.domain.sync.device;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.sync.device.SyncDeviceDtos.Device;
import com.smartcattle.core_service.domain.sync.device.SyncDeviceDtos.RegisterRequest;
import jakarta.validation.Validator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SyncDeviceService {
    private final FarmCommandGuard guard;
    private final TenantAccessPolicy access;
    private final SyncDeviceRepository devices;
    private final Validator validator;

    @Transactional
    public Device register(UUID farm, RegisterRequest request) {
        var member = authorize(farm);
        if (request == null || !validator.validate(request).isEmpty() || request.appVersion().indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return devices.register(member.getUser().getId(), member.getId(), request)
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Device revoked or platform changed"));
    }

    @Transactional
    public Device revoke(UUID farm, UUID id) {
        var member = authorize(farm);
        return devices.revoke(member.getUser().getId(), member.getId(), id)
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    private FarmMembership authorize(UUID farm) {
        guard.lock(farm, false);
        var member = access.require(farm, false);
        if (member.getUser().getPlatformRole() == PlatformRole.SUPER_ADMIN) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return member;
    }
}
