package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.FarmCreationProperties;
import com.smartcattle.core_service.config.properties.AccountOnboardingProperties;
import com.smartcattle.core_service.domain.auth.api.OwnerAccountRegistration;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Created;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Request;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.ActivationMode;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionEnrollment;
import com.smartcattle.core_service.domain.farm.spi.FarmFreeEligibility;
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
    private final AccountOnboardingProperties onboarding;
    private final OwnerAccountRegistration registrations;
    private final FarmFreeEligibility free;
    private final FarmCommandGuard guard;
    private final FarmCreationRepository creations;
    private final FarmRepository farms;
    private final FarmMembershipRepository memberships;
    private final FarmSubscriptionEnrollment subscriptions;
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
        boolean accountPolicy = free.lockCreationPolicy();
        // Feature flags can stop new entry points, never restore unrestricted Free after cutover.
        if (accountPolicy && !onboarding.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        if (!accountPolicy && authorizingFarm == null) throw new AppException(ErrorCode.INVALID_INPUT);
        UUID user = accountPolicy ? principal.getId() : guard.lock(authorizingFarm, true);
        var actor = creations.lockActor(user);
        // The actor may have changed while the source-farm or account lock was awaited.
        if (!actor.enabled() || actor.tokenVersion() != principal.getTokenVersion()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (!actor.emailVerified() || actor.platformRole() != null) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (accountPolicy) {
            if (!registrations.isVerifiedSelfRegistration(user) && !free.inspect(user).legacyOwner()) {
                throw new AppException(ErrorCode.OWNER_ACCOUNT_REQUIRED);
            }
            // Optional selector is not authority; a foreign selector is still rejected, not silently ignored.
            if (authorizingFarm != null && !creations.ownsSelectableFarm(user, authorizingFarm)) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
        } else if (!creations.ownsActiveFarm(user, authorizingFarm)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var existing = creations.receipt(user, key);
        if (existing.isPresent()) {
            var receipt = existing.get();
            if (receipt.fingerprintVersion() == 1 && command.activationMode() != ActivationMode.AUTO
                    || !receipt.requestHash().equals(fingerprint(command, receipt.fingerprintVersion()))) {
                throw new AppException(ErrorCode.CONFLICT);
            }
            if (receipt.expired()) throw new AppException(ErrorCode.IDEMPOTENCY_REPLAY_EXPIRED);
            if (!creations.canReplay(user, receipt.result())) throw new AppException(ErrorCode.FORBIDDEN);
            return receipt.result();
        }
        if (creations.countOwned(user) >= properties.maxOwnedFarms()) {
            throw new AppException(ErrorCode.FARM_OWNERSHIP_LIMIT_EXCEEDED);
        }
        if (!accountPolicy && command.activationMode() != ActivationMode.AUTO) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        boolean useFree = !accountPolicy || command.activationMode() != ActivationMode.PAID && free.inspect(user).eligible();
        if (!useFree && command.activationMode() == ActivationMode.FREE) {
            throw new AppException(ErrorCode.FREE_ALLOCATION_UNAVAILABLE);
        }
        var farm = new Farm();
        farm.setName(command.name());
        farm.setAddress(command.address());
        farm.setCountryCode(command.countryCode());
        farm.setProvinceCode(command.provinceCode());
        farm.setStatus(useFree ? Farm.Status.ACTIVE : Farm.Status.PENDING_ACTIVATION);
        farms.saveAndFlush(farm);
        var membership = new FarmMembership();
        membership.setFarm(farm);
        membership.setUser(principal);
        membership.setFarmRole(FarmRole.FARM_OWNER);
        memberships.saveAndFlush(membership);
        if (useFree) {
            if (accountPolicy) free.claim(user, farm.getId());
            subscriptions.enroll(farm.getId());
        }
        var result = new Created(farm.getId(), membership.getId(), farm.getStatus().name(),
                useFree ? "FREE" : "PENDING_PAYMENT");
        int version = accountPolicy ? 2 : 1;
        creations.record(user, key, fingerprint(command, version), version, authorizingFarm, result);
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
        return new Request(request.name().strip(), address == null || address.isBlank() ? null : address, country, province,
                request.activationMode());
    }

    private UUID commandKey(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A UUID Idempotency-Key is required");
        }
        return UUID.fromString(value);
    }

    private record LegacyRequest(String name, String address, String countryCode, String provinceCode) { }

    private String fingerprint(Request command, int version) {
        try {
            Object payload = switch (version) {
                case 1 -> new LegacyRequest(command.name(), command.address(), command.countryCode(), command.provinceCode());
                case 2 -> command;
                default -> throw new AppException(ErrorCode.CONFLICT);
            };
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(payload)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required", unavailable);
        }
    }
}
