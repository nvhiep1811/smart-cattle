package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.auth.api.PlatformAdministratorAuthority;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanWithFormulaDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PreviewFixedPricingRequest;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PreviewFixedPricingResponse;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.UpdateFixedPricingRequest;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPricing;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPricing.PeriodSavings;
import com.smartcattle.core_service.domain.subscription.repository.ServicePlanAdminRepository;
import com.smartcattle.core_service.domain.subscription.repository.ServicePlanFixedAdminRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class ServicePlanFixedAdminService {
    private final ServicePlanAdminRepository plans;
    private final ServicePlanFixedAdminRepository fixedPlans;
    private final PlatformAdministratorAuthority administrators;

    public PreviewFixedPricingResponse previewFixedPricing(PreviewFixedPricingRequest request) {
        request.policy().validate();
        PeriodSavings savings = null;
        List<String> warnings = new ArrayList<>();
        if (request.monthlyPriceVnd() != null) {
            FixedPlanPricing.validatePriceVnd(request.monthlyPriceVnd());
        }
        if (request.yearlyPriceVnd() != null) {
            FixedPlanPricing.validatePriceVnd(request.yearlyPriceVnd());
        }
        if (request.monthlyPriceVnd() != null && request.yearlyPriceVnd() != null) {
            savings = FixedPlanPricing.savings(request.monthlyPriceVnd(), request.yearlyPriceVnd());
            if (savings.warnNoSavings()) {
                warnings.add("YEARLY_NOT_CHEAPER_THAN_TWELVE_MONTHS");
            }
        }
        return new PreviewFixedPricingResponse(savings, request.policy(), List.copyOf(warnings));
    }

    @Transactional
    public AdminServicePlanWithFormulaDto updateFixedPricing(UUID id, UpdateFixedPricingRequest request) {
        request.policy().validate();
        plans.lockForMutation(id);
        return fixedPlans.updateFixedPricing(id, request, administrators.lockCurrentAdministrator());
    }
}
