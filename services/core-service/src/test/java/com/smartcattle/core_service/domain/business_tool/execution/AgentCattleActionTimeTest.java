package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.execution.CattleActionTools;

import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentCattleActionTimeTest {
    @ParameterizedTest @ValueSource(booleans = {false, true})
    void actualEligibilityUsesBusinessClockRatherThanJvmZone(boolean movement) {
        // On an UTC host 06:30 local business time is already past at 00:00Z (07:00 in Vietnam).
        Instant now = Instant.parse("2026-10-17T00:00:00Z");
        UUID farm = UUID.randomUUID(), cow = UUID.randomUUID(), destination = UUID.randomUUID();
        var cattle = mock(CattleRepository.class);
        var catalogs = mock(CatalogRepository.class);
        when(cattle.get(farm, cow)).thenReturn(new CattleResponse(cow, farm, "C001", "Fixture", Sex.FEMALE,
                LocalDate.of(2024, 1, 1), null, Status.ACTIVE, null, null, null, "Fixture",
                LocalDate.of(2026, 1, 1), BigDecimal.ZERO, new BigDecimal("200"), "HEALTHY", now, now, null));
        when(catalogs.barn(farm, destination)).thenReturn(new BarnResponse(destination, farm, "Destination", 10,
                BarnStatus.ACTIVE, null, 0, now, now));
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.usingContext().clockProvider(() -> Clock.fixed(now, ZoneOffset.UTC)).getValidator();
            var actions = new CattleActionTools(mock(FarmCommandGuard.class), cattle, catalogs,
                    mock(CattleService.class), validator, new OperationsClock(Clock.fixed(now, ZoneId.of("Asia/Ho_Chi_Minh"))));
            LocalDateTime observed = LocalDateTime.parse("2026-10-17T06:30:00");
            var action = movement
                    ? actions.validateMovement(farm, new CattleActionPayloads.Movement(cow, destination, observed, "Phân đàn"))
                    : actions.validateGrowth(farm, new CattleActionPayloads.Growth(cow, observed, new BigDecimal("234.567"), null));
            assertThat(action.targetId()).isEqualTo(cow);
            assertThat(action.executionBasis().entryDate()).isEqualTo(LocalDate.of(2026, 1, 1));
            LocalDateTime future = LocalDateTime.parse("2026-10-17T07:00:01");
            assertThatThrownBy(() -> {
                if (movement) actions.validateMovement(farm, new CattleActionPayloads.Movement(cow, destination, future, "Phân đàn"));
                else actions.validateGrowth(farm, new CattleActionPayloads.Growth(cow, future, BigDecimal.ONE, null));
            }).isInstanceOf(AppException.class);
        }
    }
}
