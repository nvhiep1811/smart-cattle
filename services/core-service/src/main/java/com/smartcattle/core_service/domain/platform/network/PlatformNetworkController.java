package com.smartcattle.core_service.domain.platform.network;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.DirectoryEvent;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.NetworkFarm;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.Person;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.ProvinceFarms;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.Summary;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The farm network of the Super Admin console, read in layers so no call grows with the platform: the summary (numbers
 * per province, for the map far out), the farms of a few provinces (for the map close up), one farm, one person, and
 * the cards page. {@code asOf} (a business date, at most today) replays the network at the end of that day. Plus the
 * account/farm event log.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformNetworkController {
    private final PlatformNetworkService service;

    @GetMapping("/network/summary")
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "platform_network_summary:", actorScoped = true)
    public ApiResponse<Summary> summary(@RequestParam(required = false) String asOf) {
        return ApiResponse.success("Network summary retrieved", service.summary(date(asOf)));
    }

    @GetMapping("/network/farms")
    @RateLimit(limit = 240, durationSeconds = 60, keyPrefix = "platform_network_provinces:", actorScoped = true)
    public ApiResponse<ProvinceFarms> inProvinces(@RequestParam List<String> provinces,
                                                  @RequestParam(required = false) String asOf) {
        return ApiResponse.success("Province farms retrieved", service.inProvinces(provinces, date(asOf)));
    }

    @GetMapping("/network/farms/{id}")
    @RateLimit(limit = 240, durationSeconds = 60, keyPrefix = "platform_network_farm:", actorScoped = true)
    public ApiResponse<NetworkFarm> farm(@PathVariable UUID id, @RequestParam(required = false) String asOf) {
        return ApiResponse.success("Network farm retrieved", service.farm(id, date(asOf)));
    }

    @GetMapping("/network/people/{id}")
    @RateLimit(limit = 240, durationSeconds = 60, keyPrefix = "platform_network_person:", actorScoped = true)
    public ApiResponse<Person> person(@PathVariable UUID id, @RequestParam(required = false) String asOf) {
        return ApiResponse.success("Network person retrieved", service.person(id, date(asOf)));
    }

    @GetMapping("/network/cards")
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "platform_network_cards:", actorScoped = true)
    public ApiResponse<PageResponse<NetworkFarm>> cards(@RequestParam(required = false) String query,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "24") int size) {
        return ApiResponse.success("Farm cards retrieved", service.cards(query, page, size));
    }

    @GetMapping("/directory/events")
    @RateLimit(limit = 120, durationSeconds = 60, keyPrefix = "platform_directory_events:", actorScoped = true)
    public ApiResponse<PageResponse<DirectoryEvent>> events(
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) UUID farmId,
            @RequestParam(required = false) String group,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        return ApiResponse.success("Directory events retrieved", service.events(userId, farmId, group, page, size));
    }

    private static LocalDate date(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Expected ISO-8601 date");
        }
    }
}
