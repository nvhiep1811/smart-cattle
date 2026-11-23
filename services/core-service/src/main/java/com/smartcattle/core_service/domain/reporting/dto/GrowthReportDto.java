package com.smartcattle.core_service.domain.reporting.dto;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;

import java.time.LocalDate;
import java.util.UUID;

public record GrowthReportDto(UUID farmId, LocalDate from, LocalDate to, UUID cattleId,
                              PageResponse<GrowthResponse> measurements) { }
