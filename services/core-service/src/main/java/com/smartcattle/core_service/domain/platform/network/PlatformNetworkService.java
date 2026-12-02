package com.smartcattle.core_service.domain.platform.network;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.platform.activity.PlatformTime;
import com.smartcattle.core_service.domain.platform.farm.PlatformFarmNotFoundException;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.DirectoryEvent;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.NetworkFarm;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.Person;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.ProvinceFarms;
import com.smartcattle.core_service.domain.platform.network.PlatformNetworkViews.Summary;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class PlatformNetworkService {
    static final int MAX_PROVINCES = 12;
    private static final Pattern PROVINCE = Pattern.compile("^[0-9]{2}$");
    /** Event groups the log filters by; member changes belong to their farm. */
    static final Map<String, Set<String>> GROUPS = Map.of(
            "ACCOUNTS", Set.of("ACCOUNT_CREATED", "ACCOUNT_REGISTERED", "ACCOUNT_PROVISIONED", "ACCOUNT_LOCKED",
                    "ACCOUNT_UNLOCKED"),
            "FARMS", Set.of("FARM_CREATED", "MEMBER_JOINED", "MEMBER_LEFT", "MEMBER_REJOINED", "ROLE_CHANGED",
                    "FARM_SUSPENDED", "FARM_REACTIVATED"),
            "PAYMENTS", Set.of("PLAN_PAID"));
    private final PlatformNetworkRepository repository;
    private final PlatformTime time;

    /** The exclusive end of business day {@code asOf}; null means now. A day after today is refused. */
    private Timestamp at(LocalDate asOf) {
        if (asOf == null) return null;
        if (asOf.isAfter(time.today())) throw new AppException(ErrorCode.INVALID_INPUT);
        return Timestamp.from(time.endOf(asOf));
    }

    public Summary summary(LocalDate asOf) {
        Timestamp at = at(asOf);
        long[] totals = repository.totals(at);
        return new Summary(totals[0], totals[1], totals[2], repository.shared(at), repository.provinces(at),
                repository.placelessCount(at, false), repository.placeless(at, false),
                repository.placelessCount(at, true), repository.placeless(at, true),
                repository.unattachedCount(at), repository.unattached(at), repository.months(time.zone().getId()));
    }

    public ProvinceFarms inProvinces(List<String> codes, LocalDate asOf) {
        if (codes == null || codes.isEmpty() || codes.size() > MAX_PROVINCES
                || codes.stream().anyMatch(c -> c == null || !PROVINCE.matcher(c).matches())) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        List<NetworkFarm> farms = repository.inProvinces(codes.stream().distinct().toArray(String[]::new), at(asOf));
        boolean truncated = farms.size() > PlatformNetworkRepository.MAX_PROVINCE_FARMS;
        return new ProvinceFarms(truncated ? farms.subList(0, PlatformNetworkRepository.MAX_PROVINCE_FARMS) : farms,
                truncated);
    }

    public NetworkFarm farm(UUID id, LocalDate asOf) {
        return repository.farm(id, at(asOf)).orElseThrow(PlatformFarmNotFoundException::new);
    }

    public Person person(UUID id, LocalDate asOf) {
        var account = repository.account(id).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        return new Person(account.id(), account.name(), account.enabled(), account.lastSeenAt(),
                repository.places(id, at(asOf)));
    }

    /** Current farms as cards, oldest first, whose name or a member's name contains the query (marks ignored). */
    public PageResponse<NetworkFarm> cards(String query, int page, int size) {
        PageResponse.validate(page, size);
        if (query != null && query.length() > 150) throw new AppException(ErrorCode.INVALID_INPUT);
        String q = query == null ? "" : query.strip();
        String pattern = "%" + likeEscape(q) + "%";
        // The repository folds the pattern with the database's fold_vi, the same function as the indexed keys.
        return PageResponse.of(repository.cards(q, pattern, size, (long) page * size), page, size,
                repository.countCards(q, pattern));
    }

    /** Escapes LIKE wildcards so a typed "%" or "_" matches itself. */
    static String likeEscape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public PageResponse<DirectoryEvent> events(UUID userId, UUID farmId, String group, int page, int size) {
        PageResponse.validate(page, size);
        String[] kinds = group == null || group.isEmpty() ? new String[0] : kinds(group);
        return PageResponse.of(repository.events(userId, farmId, kinds, size, (long) page * size), page, size,
                repository.countEvents(userId, farmId, kinds));
    }

    private static String[] kinds(String group) {
        Set<String> kinds = GROUPS.get(group);
        if (kinds == null) throw new AppException(ErrorCode.INVALID_INPUT);
        String[] out = kinds.toArray(String[]::new);
        Arrays.sort(out);
        return out;
    }
}
