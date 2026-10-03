package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.CatalogServicePlanDto;
import com.smartcattle.core_service.domain.subscription.repository.ServicePlanCatalogRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ServicePlanCatalogService {
    private final ServicePlanCatalogRepository plans;

    @Transactional(readOnly = true)
    public List<CatalogServicePlanDto> list() {
        return plans.findPublished();
    }
}
