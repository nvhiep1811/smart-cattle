package com.smartcattle.core_service.domain.reporting.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.BarnSlots;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.HealthIndex;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.SlotCattle;
import com.smartcattle.core_service.domain.reporting.dto.CattleTwinDtos.Feed;
import com.smartcattle.core_service.domain.reporting.repository.CattleTwinRepository;
import com.smartcattle.core_service.domain.reporting.repository.CattleTwinRepository.Base;
import com.smartcattle.core_service.domain.reporting.repository.CowWatchRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CattleTwinServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 30);
    private final UUID farm = UUID.randomUUID(), cow = UUID.randomUUID(), barn = UUID.randomUUID();
    private final CattleTwinRepository repo = mock(CattleTwinRepository.class);
    private final BarnSlotReadService barns = mock(BarnSlotReadService.class);
    private final CowWatchRepository watches = mock(CowWatchRepository.class);
    private final CattleTwinService service = new CattleTwinService(mock(FarmCommandGuard.class), repo, watches, barns,
            new OperationsClock(Clock.fixed(Instant.parse("2026-09-30T05:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"))));

    {
        when(watches.cow(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(CowWatchRepository.Watch.NONE);
    }

    @ParameterizedTest
    @CsvSource({"2026-01-01,12,20", "2026-05-31,3,7", "2026-09-30,8,8", "2026-08-31,0,0"})
    void estimatedAgeIsAtIntakeRatherThanProfileCreation(String entry, int estimate, int expected) {
        when(repo.base(farm, cow)).thenReturn(Optional.of(base(null, estimate, LocalDate.parse(entry), null)));

        assertThat(service.twin(farm, cow).ageMonths()).isEqualTo(expected);
    }

    @Test
    void knownBirthDateTakesPrecedenceOverEstimate() {
        when(repo.base(farm, cow)).thenReturn(Optional.of(base(LocalDate.of(2024, 1, 1), 12,
                LocalDate.of(2026, 1, 1), null)));

        assertThat(service.twin(farm, cow).ageMonths()).isEqualTo(32);
    }

    @Test
    void missingAgeOrIntakeAnchorDoesNotInventAnAgeFromCreatedAt() {
        when(repo.base(farm, cow)).thenReturn(Optional.of(base(null, null, TODAY, null)));
        assertThat(service.twin(farm, cow).ageMonths()).isNull();

        when(repo.base(farm, cow)).thenReturn(Optional.of(base(null, 12, null, null)));
        assertThat(service.twin(farm, cow).ageMonths()).isNull();
    }

    @Test
    void noLogsRetainSevenZeroDaysAndZeroAverage() {
        Feed feed = feed(Map.of());

        assertThat(feed.averageKgPerHead()).isEqualByComparingTo("0");
        assertThat(feed.complete()).isTrue();
        assertThat(feed.days()).hasSize(7).allSatisfy(day -> {
            assertThat(day.kgPerHead()).isEqualByComparingTo("0");
            assertThat(day.complete()).isTrue();
        });
        assertThat(feed.days().getFirst().date()).isEqualTo(LocalDate.of(2026, 9, 24));
        assertThat(feed.days().getLast().date()).isEqualTo(TODAY);
    }

    @Test
    void fullyKnownFeedRetainsPerHeadAndSevenDayAverage() {
        Feed feed = feed(Map.of(TODAY.minusDays(1), new BigDecimal("44"), TODAY, new BigDecimal("33")));

        assertThat(feed.headcount()).isEqualTo(2);
        assertThat(feed.averageKgPerHead()).isEqualByComparingTo("5.50");
        assertThat(feed.complete()).isTrue();
        assertThat(feed.days().get(5).kgPerHead()).isEqualByComparingTo("22");
        assertThat(feed.days().get(6).kgPerHead()).isEqualByComparingTo("16.50");
        assertThat(feed.days()).allSatisfy(day -> assertThat(day.complete()).isTrue());
    }

    @Test
    void unknownKilogramsAreNotZeroAndInvalidateTheWeekEvenAlongsideKnownDays() {
        Map<LocalDate, BigDecimal> totals = new HashMap<>();
        totals.put(TODAY, null);
        totals.put(TODAY.minusDays(1), new BigDecimal("44"));

        Feed feed = feed(totals);

        assertThat(feed.averageKgPerHead()).isNull();
        assertThat(feed.complete()).isFalse();
        assertThat(feed.days().get(6).kgPerHead()).isNull();
        assertThat(feed.days().get(6).complete()).isFalse();
        assertThat(feed.days().get(5).kgPerHead()).isEqualByComparingTo("22");
        assertThat(feed.days().get(5).complete()).isTrue();
        assertThat(feed.days().getFirst().kgPerHead()).isEqualByComparingTo("0");
    }

    private Feed feed(Map<LocalDate, BigDecimal> totals) {
        when(repo.base(farm, cow)).thenReturn(Optional.of(base(null, 12, TODAY, barn)));
        HealthIndex index = HealthIndexRules.index(null, null, null, null, null);
        when(barns.slots(farm, barn)).thenReturn(new BarnSlots(barn, "A", BarnStatus.ACTIVE, 10, 2, null,
                List.of(new SlotCattle(cow, "A-01", "Brahman", Sex.MALE, 1, null, null, null, index, null, null, List.of(), List.of(), null),
                        new SlotCattle(UUID.randomUUID(), "A-02", "Brahman", Sex.MALE, 2, null, null, null, index, null, null, List.of(), List.of(), null)), 0));
        when(repo.barnFeed(farm, barn, LocalDate.of(2026, 9, 24), TODAY)).thenReturn(totals);
        return service.twin(farm, cow).feed();
    }

    private Base base(LocalDate birth, Integer estimate, LocalDate entry, UUID barnId) {
        return new Base(cow, "A-01", "Brahman", Sex.MALE, birth, estimate,
                Instant.parse("2026-09-30T01:00:00Z"), "ACTIVE", barnId, "A", "GROWING", 1,
                entry, new BigDecimal("200"), "Purchased");
    }
}
