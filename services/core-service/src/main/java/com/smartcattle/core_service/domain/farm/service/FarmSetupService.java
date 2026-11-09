package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.farm.dto.FarmSetupDto;
import com.smartcattle.core_service.domain.farm.dto.FarmSetupDto.Update;
import com.smartcattle.core_service.domain.farm.repository.FarmBillingAccessRepository;
import com.smartcattle.core_service.domain.geo.policy.CountryCodePolicy;
import com.smartcattle.core_service.domain.geo.service.ProvinceService;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class FarmSetupService {
    private final FarmBillingAccess access;
    private final FarmBillingAccessRepository farms;
    private final CountryCodePolicy countries;
    private final ProvinceService provinces;
    private final ObjectMapper json;

    @Transactional(readOnly = true)
    public FarmSetupDto get(UUID farmId) {
        access.require(farmId);
        return farms.setup(farmId);
    }

    @Transactional
    public FarmSetupDto update(UUID farmId, String key, Update request) {
        UUID actor = access.lock(farmId);
        if (key == null || key.isBlank() || key.length() > 128 || key.codePoints().anyMatch(Character::isISOControl)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Idempotency-Key (1..128 characters) is required");
        }
        Update command = normalize(request);
        String route = "/farms/" + farmId + "/setup";
        String hash = fingerprint(command);
        var stored = farms.setupReceipt(farmId, actor, route, key);
        if (stored.isPresent()) {
            var receipt = stored.orElseThrow();
            if (!receipt.requestHash().equals(hash)) throw new AppException(ErrorCode.CONFLICT);
            if (receipt.expired() || receipt.response() == null) throw new AppException(ErrorCode.IDEMPOTENCY_REPLAY_EXPIRED);
            return json.readValue(receipt.response(), FarmSetupDto.class);
        }
        FarmSetupDto before = farms.setup(farmId);
        if (before.version() != command.expectedVersion()) throw new AppException(ErrorCode.CONFLICT);
        String country = command.countryPresent() ? command.countryCode() : before.countryCode();
        String province = command.provincePresent() ? command.provinceCode() : before.provinceCode();
        if (province != null && country == null) country = "VN";
        if (province != null && !"VN".equals(country)) throw new AppException(ErrorCode.INVALID_INPUT, "Province requires country VN");
        FarmSetupDto next = new FarmSetupDto(farmId, command.namePresent() ? command.name() : before.name(),
                command.addressPresent() ? command.address() : before.address(), country, province, before.status(), before.version() + 1);
        farms.updateSetup(next, command.expectedVersion());
        farms.recordSetup(farmId, actor, route, key, hash, json.writeValueAsString(next));
        return next;
    }

    private Update normalize(Update request) {
        if (request == null || request.expectedVersion() < 0
                || !(request.namePresent() || request.addressPresent() || request.countryPresent() || request.provincePresent())) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String name = request.namePresent() ? text(request.name(), 150, true) : null;
        String address = request.addressPresent() ? text(request.address(), 500, false) : null;
        String country = request.countryPresent() && request.countryCode() != null
                ? countries.requireKnown(request.countryCode().strip().toUpperCase(Locale.ROOT)) : null;
        String province = request.provincePresent() ? provinces.requireKnown(request.provinceCode() == null
                ? null : request.provinceCode().strip()) : null;
        // Hash only provided, normalized fields. Merging current data before hashing would break partial-patch replay.
        return new Update(request.expectedVersion(), request.namePresent(), name, request.addressPresent(), address,
                request.countryPresent(), country, request.provincePresent(), province);
    }

    private String text(String value, int limit, boolean required) {
        String normalized = value == null ? null : value.strip();
        if (normalized != null && normalized.isEmpty()) normalized = null;
        if ((required && normalized == null) || (normalized != null && (normalized.length() > limit
                || normalized.codePoints().anyMatch(Character::isISOControl)))) throw new AppException(ErrorCode.INVALID_INPUT);
        return normalized;
    }

    private String fingerprint(Update command) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(command))); }
        catch (NoSuchAlgorithmException unavailable) { throw new IllegalStateException("SHA-256 is required", unavailable); }
    }
}
