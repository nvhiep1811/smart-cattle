package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.FarmCreationProperties;
import com.smartcattle.core_service.domain.auth.api.OwnerAccountRegistration;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Created;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Request;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.spi.FarmCapacity;
import com.smartcattle.core_service.domain.farm.repository.FarmCreationRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRepository;
import com.smartcattle.core_service.domain.geo.policy.CountryCodePolicy;
import com.smartcattle.core_service.domain.geo.service.ProvinceService;
import jakarta.validation.Validator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class FarmCreationService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final FarmCreationProperties properties;
    private final OwnerAccountRegistration registrations;
    private final FarmCommandGuard guard;
    private final FarmCreationRepository creations;
    private final FarmRepository farms;
    private final FarmMembershipRepository memberships;
    private final FarmCapacity capacity;
    private final CountryCodePolicy countries;
    private final ProvinceService provinces;
    private final Validator validator;

    @Transactional
    public Created create(UUID authorizingFarm, String idempotencyKey, Request request) {
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User principal) || principal.getId() == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        UUID key = commandKey(idempotencyKey);
        Request command = normalize(request);
        UUID user = authorizingFarm == null ? principal.getId() : guard.lock(authorizingFarm, true);
        var actor = creations.lockActor(user);
        // The actor may have changed while the source-farm or account lock was awaited.
        if (!actor.enabled() || actor.tokenVersion() != principal.getTokenVersion()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (!actor.emailVerified() || actor.platformRole() != null) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (!registrations.isVerifiedSelfRegistration(user) && !creations.ownsActiveFarm(user, null)) {
            throw new AppException(ErrorCode.OWNER_ACCOUNT_REQUIRED);
        }
        if (authorizingFarm != null && !creations.ownsActiveFarm(user, authorizingFarm)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var existing = creations.receipt(user, key);
        if (existing.isPresent()) {
            var receipt = existing.get();
            if (!matchesReceipt(command, receipt)) throw new AppException(ErrorCode.CONFLICT);
            if (receipt.expired()) throw new AppException(ErrorCode.IDEMPOTENCY_REPLAY_EXPIRED);
            if (!creations.canReplay(user, receipt.result())) throw new AppException(ErrorCode.FORBIDDEN);
            return new Created(receipt.result().farmId(), receipt.result().membershipId());
        }
        capacity.requireFarmIncrease(user);
        var farm = new Farm();
        farm.setName(command.name());
        farm.setAddress(command.address());
        farm.setCountryCode(command.countryCode());
        farm.setProvinceCode(command.provinceCode());
        farms.saveAndFlush(farm);
        var membership = new FarmMembership();
        membership.setFarm(farm);
        membership.setUser(principal);
        membership.setFarmRole(FarmRole.FARM_OWNER);
        memberships.saveAndFlush(membership);
        var result = new Created(farm.getId(), membership.getId());
        creations.record(user, key, fingerprint(command), 1, authorizingFarm, result);
        return result;
    }

    private Request normalize(Request request) {
        if (request == null || !validator.validate(request).isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT);
        if (request.name().codePoints().anyMatch(Character::isISOControl)
                || request.address() != null && request.address().codePoints().anyMatch(Character::isISOControl)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String address = request.address() == null ? null : request.address().strip();
        String country = countries.requireKnown(request.countryCode() == null ? "VN" : request.countryCode());
        String province = provinces.requireKnown(request.provinceCode());
        if (province != null && !"VN".equals(country)) throw new AppException(ErrorCode.INVALID_INPUT);
        return new Request(request.name().strip(), address == null || address.isBlank() ? null : address, country, province);
    }

    private UUID commandKey(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A UUID Idempotency-Key is required");
        }
        return UUID.fromString(value);
    }

    private record VersionTwoRequest(String name, String address, String countryCode, String provinceCode,
            String activationMode) { }

    private boolean matchesReceipt(Request command, FarmCreationRepository.Receipt receipt) {
        if (receipt.fingerprintVersion() == 1) return receipt.requestHash().equals(fingerprint(command));
        if (receipt.fingerprintVersion() != 2) return false;
        // A pre-existing receipt may include the retired activation selector.
        for (String mode : new String[] {"AUTO", "FREE", "PAID"}) {
            var previous = new VersionTwoRequest(command.name(), command.address(), command.countryCode(),
                    command.provinceCode(), mode);
            if (receipt.requestHash().equals(fingerprint(previous))) return true;
        }
        return false;
    }

    private String fingerprint(Object payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(payload)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required", unavailable);
        }
    }
}
