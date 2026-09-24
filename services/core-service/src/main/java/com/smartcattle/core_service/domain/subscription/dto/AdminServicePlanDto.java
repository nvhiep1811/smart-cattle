package com.smartcattle.core_service.domain.subscription.dto;

public record AdminServicePlanDto(ServicePlanDto plan, String status, long version) {
}
