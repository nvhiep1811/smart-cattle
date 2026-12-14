package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyUpdate;
import java.util.EnumSet;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Strict policy JSON boundary, deliberately isolated from payment JSON adapters. */
@Component
public class EntitlementPolicyCodec {
    // Technical ingress bound, not a commercial quota. A v1 policy is well below this size.
    private static final int MAX_JSON_CHARACTERS = 4096;
    private static final Set<String> ROOT_KEYS = Set.of("schemaVersion", "capabilities", "limits");
    private static final Set<String> V1_LIMIT_KEYS = Set.of("activeCattle", "workerSeats");
    private static final Set<String> V2_LIMIT_KEYS = Set.of("activeCattle", "workerSeats", "aiAgentMonthly", "aiVisionMonthly");
    private static final Set<String> V3_LIMIT_KEYS = Set.of("activeCattle", "workerSeats", "aiAgentMonthly", "aiVisionMonthly", "farms");
    private static final Set<String> V4_LIMIT_KEYS = Set.of("aiAgentWindowLimit", "aiVisionWindowLimit", "aiWindowHours");
    private final JsonMapper json = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public PolicyUpdate decodeUpdate(String body) {
        if (body == null || body.isBlank() || body.length() > 8192) throw invalid();
        try {
            JsonNode root = json.readTree(body);
            fields(root, Set.of("expectedVersion", "policy"));
            JsonNode version = root.get("expectedVersion");
            if (!version.isIntegralNumber() || !version.canConvertToLong() || version.longValue() < 0) throw invalid();
            EntitlementPolicy policy = decode(root.get("policy").toString());
            // Existing farm catalog and settlement snapshots still use the legacy policy schemas.
            if (policy.schemaVersion() >= 3) throw invalid();
            return new PolicyUpdate(version.longValue(), policy);
        } catch (AppException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw invalid();
        }
    }

    public EntitlementPolicy decode(String json) {
        if (json == null || json.length() > MAX_JSON_CHARACTERS || json.isBlank()) throw invalid();
        try {
            JsonNode root = this.json.readTree(json);
            fields(root, ROOT_KEYS);
            JsonNode schema = root.get("schemaVersion");
            if (!schema.isIntegralNumber() || !schema.canConvertToInt()
                    || (schema.intValue() < 1 || schema.intValue() > 4)) throw invalid();
            int schemaVersion = schema.intValue();
            JsonNode capabilityList = root.get("capabilities");
            if (!capabilityList.isArray()) throw invalid();
            Set<Capability> capabilities = EnumSet.noneOf(Capability.class);
            for (JsonNode capability : capabilityList) {
                if (!capability.isString() || !capabilities.add(Capability.valueOf(capability.stringValue()))) throw invalid();
            }
            JsonNode limits = root.get("limits");
            fields(limits, switch (schemaVersion) {
                case 1 -> V1_LIMIT_KEYS;
                case 2 -> V2_LIMIT_KEYS;
                case 3 -> V3_LIMIT_KEYS;
                case 4 -> V4_LIMIT_KEYS;
                default -> throw invalid();
            });
            PolicyLimits parsedLimits = schemaVersion == 4
                    ? PolicyLimits.windowLimits(
                            requiredNonNegativeLong(limits.get("aiAgentWindowLimit")),
                            requiredNonNegativeLong(limits.get("aiVisionWindowLimit")),
                            requiredWindowHours(limits.get("aiWindowHours")))
                    : new PolicyLimits(limit(limits.get("activeCattle")), limit(limits.get("workerSeats")),
                            schemaVersion == 1 ? null : monthlyLimit(limits.get("aiAgentMonthly")),
                            schemaVersion == 1 ? null : monthlyLimit(limits.get("aiVisionMonthly")),
                            schemaVersion == 3 ? limit(limits.get("farms")) : null);
            var policy = new EntitlementPolicy(schemaVersion, capabilities, parsedLimits);
            validate(policy);
            return policy;
        } catch (AppException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            // Never echo raw policy input into responses/logs.
            throw invalid();
        }
    }

    public String encode(EntitlementPolicy policy) {
        validate(policy);
        var root = json.createObjectNode();
        root.put("schemaVersion", policy.schemaVersion());
        var capabilities = root.putArray("capabilities");
        for (Capability capability : Capability.values()) {
            if (policy.capabilities().contains(capability)) capabilities.add(capability.name());
        }
        var limits = root.putObject("limits");
        if (policy.schemaVersion() == 4) {
            limits.put("aiAgentWindowLimit", policy.limits().aiAgentWindowLimit());
            limits.put("aiVisionWindowLimit", policy.limits().aiVisionWindowLimit());
            limits.put("aiWindowHours", policy.limits().aiWindowHours());
        } else {
            if (policy.limits().activeCattle() == null) limits.putNull("activeCattle");
            else limits.put("activeCattle", policy.limits().activeCattle());
            if (policy.limits().workerSeats() == null) limits.putNull("workerSeats");
            else limits.put("workerSeats", policy.limits().workerSeats());
            if (policy.schemaVersion() >= 2) {
                limits.put("aiAgentMonthly", policy.limits().aiAgentMonthly());
                limits.put("aiVisionMonthly", policy.limits().aiVisionMonthly());
            }
            if (policy.schemaVersion() == 3) {
                if (policy.limits().farms() == null) limits.putNull("farms");
                else limits.put("farms", policy.limits().farms());
            }
        }
        return json.writeValueAsString(root);
    }

    public void validate(EntitlementPolicy policy) {
        if (policy == null || (policy.schemaVersion() < 1 || policy.schemaVersion() > 4) || policy.capabilities() == null
                || policy.capabilities().stream().anyMatch(capability -> capability == null)
                || policy.limits() == null) throw invalid();
        PolicyLimits limits = policy.limits();
        if (policy.schemaVersion() == 4) {
            if (limits.activeCattle() != null || limits.workerSeats() != null || limits.farms() != null
                    || limits.aiAgentMonthly() != null || limits.aiVisionMonthly() != null) {
                throw invalid();
            }
            if (limits.aiAgentWindowLimit() == null || limits.aiVisionWindowLimit() == null
                    || limits.aiWindowHours() == null
                    || negative(limits.aiAgentWindowLimit()) || negative(limits.aiVisionWindowLimit())
                    || limits.aiWindowHours() < 1 || limits.aiWindowHours() > 168
                    || (!policy.capabilities().contains(Capability.AI_AGENT) && limits.aiAgentWindowLimit() != 0)
                    || (!policy.capabilities().contains(Capability.AI_VISION) && limits.aiVisionWindowLimit() != 0)) {
                throw invalid();
            }
            return;
        }
        if (limits.aiAgentWindowLimit() != null || limits.aiVisionWindowLimit() != null
                || limits.aiWindowHours() != null) {
            throw invalid();
        }
        if (negative(limits.activeCattle()) || negative(limits.workerSeats())) throw invalid();
        if (policy.schemaVersion() == 3) {
            if (negative(limits.farms())) throw invalid();
        } else if (limits.farms() != null || policy.capabilities().contains(Capability.FCR_REPORT)
                || policy.capabilities().contains(Capability.LOT_PROFIT)
                || policy.capabilities().contains(Capability.SUPPORT_PRIORITY)) {
            throw invalid();
        }
        if (policy.schemaVersion() == 1) {
            if (limits.aiAgentMonthly() != null || limits.aiVisionMonthly() != null) throw invalid();
        } else if (limits.aiAgentMonthly() == null || limits.aiVisionMonthly() == null
                || negative(limits.aiAgentMonthly()) || negative(limits.aiVisionMonthly())
                || (!policy.capabilities().contains(Capability.AI_AGENT) && limits.aiAgentMonthly() != 0)
                || (!policy.capabilities().contains(Capability.AI_VISION) && limits.aiVisionMonthly() != 0)) {
            throw invalid();
        }
    }

    private long requiredNonNegativeLong(JsonNode value) {
        if (value == null || value.isNull()) throw invalid();
        return limit(value);
    }

    private int requiredWindowHours(JsonNode value) {
        if (value == null || value.isNull() || !value.isIntegralNumber() || !value.canConvertToInt()) throw invalid();
        int hours = value.intValue();
        if (hours < 1 || hours > 168) throw invalid();
        return hours;
    }

    private boolean negative(Long value) {
        return value != null && value < 0;
    }

    private Long limit(JsonNode value) {
        if (value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw invalid();
        return value.longValue();
    }

    private Long monthlyLimit(JsonNode value) {
        if (value == null || value.isNull()) throw invalid();
        return limit(value);
    }

    private void fields(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || !node.propertyNames().equals(expected)) throw invalid();
    }

    private AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid subscription entitlement policy");
    }
}
