package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import java.util.EnumSet;

/**
 * Versioned capability and AI window configuration for a fixed-period service plan (schemaVersion 4).
 * Shared operational caps (cattle, farms, worker seats) live separately in subscription_shared_caps.
 */
public record FixedPlanPolicy(
        boolean scanOn,
        long aiVisionWindowLimit,
        boolean botOn,
        long aiAgentWindowLimit,
        int aiWindowHours,
        boolean fcrReport,
        boolean lotProfit,
        boolean prioritySupport) {

    public static final int DEFAULT_WINDOW_HOURS = 5;
    public static final int MAX_WINDOW_HOURS = 168;

    public EntitlementPolicy toEntitlementPolicy() {
        validate();
        var capabilities = EnumSet.noneOf(Capability.class);
        if (scanOn) capabilities.add(Capability.AI_VISION);
        if (botOn) capabilities.add(Capability.AI_AGENT);
        if (fcrReport) capabilities.add(Capability.FCR_REPORT);
        if (lotProfit) capabilities.add(Capability.LOT_PROFIT);
        if (prioritySupport) capabilities.add(Capability.SUPPORT_PRIORITY);
        return new EntitlementPolicy(4, capabilities,
                PolicyLimits.windowLimits(botOn ? aiAgentWindowLimit : 0L,
                        scanOn ? aiVisionWindowLimit : 0L, aiWindowHours));
    }

    public static FixedPlanPolicy fromEntitlementPolicy(EntitlementPolicy policy) {
        if (policy == null || policy.schemaVersion() != 4 || policy.limits() == null
                || policy.limits().aiWindowHours() == null
                || policy.limits().aiVisionWindowLimit() == null
                || policy.limits().aiAgentWindowLimit() == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid fixed plan policy snapshot");
        }
        var caps = policy.capabilities();
        return new FixedPlanPolicy(
                caps.contains(Capability.AI_VISION),
                policy.limits().aiVisionWindowLimit(),
                caps.contains(Capability.AI_AGENT),
                policy.limits().aiAgentWindowLimit(),
                policy.limits().aiWindowHours(),
                caps.contains(Capability.FCR_REPORT),
                caps.contains(Capability.LOT_PROFIT),
                caps.contains(Capability.SUPPORT_PRIORITY));
    }

    public void validate() {
        if (aiWindowHours < 1 || aiWindowHours > MAX_WINDOW_HOURS) {
            throw new AppException(ErrorCode.INVALID_INPUT, "policy.aiWindowHours: Must be between 1 and 168 hours");
        }
        if (aiVisionWindowLimit < 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "policy.aiVisionWindowLimit: Must be non-negative");
        }
        if (aiAgentWindowLimit < 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "policy.aiAgentWindowLimit: Must be non-negative");
        }
        if (!scanOn && aiVisionWindowLimit != 0L) {
            throw new AppException(ErrorCode.INVALID_INPUT, "policy.aiVisionWindowLimit: Must be 0 when skin scan is off");
        }
        if (!botOn && aiAgentWindowLimit != 0L) {
            throw new AppException(ErrorCode.INVALID_INPUT, "policy.aiAgentWindowLimit: Must be 0 when assistant is off");
        }
    }
}
