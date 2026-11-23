package com.smartcattle.core_service.integration.catalog;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.exception.GlobalExceptionHandler;
import com.smartcattle.core_service.common.time.BusinessClock;
import com.smartcattle.core_service.domain.catalog.api.CatalogChangePublisher;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.catalog.spi.LotPlacementEffects;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.domain.catalog.service.CatalogService;
import com.smartcattle.core_service.domain.catalog.service.BarnSlotService;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.config.properties.BarnAreaProperties;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CatalogOwnershipCompatibilityTest {
    private final UUID farm=UUID.randomUUID(),id=UUID.randomUUID();

    @Test void missingCatalogResourceRetains404CodeAndMessageWithoutCattleExceptionOwnership() {
        var repo=new CatalogRepository(mock(JdbcTemplate.class));
        for (Runnable query : List.<Runnable>of(()->repo.barn(farm,id),()->repo.batch(farm,id))) {
            var thrown=catchThrowable(query::run);
            assertThat(thrown).isInstanceOf(AppException.class);
            var error=(AppException) thrown;
            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
            var response=new GlobalExceptionHandler().handleAppException(error);
            assertThat(response.getStatusCode().value()).isEqualTo(404);
            assertThat(response.getBody().getCode()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(response.getBody().getMessage()).isEqualTo("Resource not found in selected farm");
        }
    }

    @Test void catalogLookupKeepsTenantAuthorizationBeforeTheBoundedOwnerQuery() {
        var guard=mock(FarmCommandGuard.class);var repo=mock(CatalogRepository.class);
        var row=new BarnResponse(id,farm,"Barn",10,BarnStatus.ACTIVE,null,3,Instant.EPOCH,null);
        when(repo.barn(farm,id)).thenReturn(row);
        CatalogLookup lookup=new CatalogService(mock(CatalogChangePublisher.class),guard,repo,new BarnAreaProperties(null),mock(BarnSlotService.class),mock(LotPlacementEffects.class),mock(FarmSubscriptionAccess.class));
        assertThat(lookup.requireBarn(farm,id)).isEqualTo(row);
        var ordered=inOrder(guard,repo);ordered.verify(guard).authorize(farm,false);ordered.verify(repo).barn(farm,id);
    }

    @Test void ownerLocalTimestampMappingPreservesUtcAuditAndNullableUpdatedAt() {
        var jdbc=mock(JdbcTemplate.class);var at=Instant.parse("2026-10-22T01:02:03.123456Z");
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            var row=mock(ResultSet.class);
            when(row.getObject("id",UUID.class)).thenReturn(id);
            when(row.getObject("farm_id",UUID.class)).thenReturn(farm);
            when(row.getString("status")).thenReturn("ACTIVE");
            when(row.getString("layout_type")).thenReturn("GROUP");
            when(row.getTimestamp("created_at")).thenReturn(Timestamp.from(at));
            RowMapper<BarnResponse> mapper=call.getArgument(1);
            return List.of(mapper.mapRow(row,0));
        });
        var row=new CatalogRepository(jdbc).barn(farm,id);
        assertThat(row.createdAt()).isEqualTo(at);assertThat(row.updatedAt()).isNull();
    }

    @Test void sharedClockPortUsesExactlyTheExistingBusinessZoneAndFixedClock() {
        BusinessClock clock=new OperationsClock(Clock.fixed(Instant.parse("2026-10-22T23:00:00Z"),
                ZoneId.of("Asia/Ho_Chi_Minh")));
        assertThat(clock.now()).isEqualTo(LocalDateTime.of(2026,10,23,6,0));
    }
}
