package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.FarmCreationProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Created;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Request;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.DefaultSubscriptionRepository;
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
    private final CattleCommandGuard guard;
    private final FarmCreationRepository creations;
    private final FarmRepository farms;
    private final FarmMembershipRepository memberships;
    private final DefaultSubscriptionRepository subscriptions;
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
        UUID user = guard.lock(authorizingFarm, true);
        var actor = creations.lockActor(user);
        // The actor may have changed while the source-farm or account lock was awaited.
        if (!actor.enabled() || actor.tokenVersion() != principal.getTokenVersion()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (!actor.emailVerified() || actor.platformRole() != null
                || !creations.ownsActiveFarm(user, authorizingFarm)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        String hash = fingerprint(command);
        var existing = creations.receipt(user, key);
        if (existing.isPresent()) {
            var receipt = existing.get();
            if (!receipt.requestHash().equals(hash)) throw new AppException(ErrorCode.CONFLICT);
            if (receipt.expired()) throw new AppException(ErrorCode.IDEMPOTENCY_REPLAY_EXPIRED);
            if (!creations.canReplay(user, receipt.result())) throw new AppException(ErrorCode.FORBIDDEN);
            return receipt.result();
        }
        if (creations.countOwned(user) >= properties.maxOwnedFarms()) {
            throw new AppException(ErrorCode.FARM_OWNERSHIP_LIMIT_EXCEEDED);
        }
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
        subscriptions.enroll(farm.getId());
        var result = new Created(farm.getId(), membership.getId());
        creations.record(user, key, hash, authorizingFarm, result);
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

    private String fingerprint(Request command) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(command)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required", unavailable);
        }
    }
}
