package com.smartcattle.core_service.domain.platform.network;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Who works where, and what happened to accounts and farms. Platform metadata only, no farm business data. Every
 * "as of" read takes the state at the end of a business day from the membership history: farms created by then, and
 * memberships whose latest event by then left them ACTIVE.
 */
public final class PlatformNetworkViews {
    private PlatformNetworkViews() { }

    /**
     * The whole network in numbers, for the map far out and the panel's totals: farms and people, people on several
     * farms (the first 30), farms per province, farms without a province or abroad (the first 50 of each), accounts in
     * no farm (the newest 50) and, for the replay bar, joins and new farms per business month since the first farm.
     */
    public record Summary(long farms, long people, long sharedCount, List<SharedPerson> shared,
                          List<ProvinceCount> provinces, long noProvinceCount, List<FarmLine> noProvince,
                          long abroadCount, List<FarmLine> abroad, long unattachedCount,
                          List<UnattachedAccount> unattached, List<MonthCount> months) { }

    public record SharedPerson(UUID userId, String name, long farms) { }

    public record ProvinceCount(String code, long farms, long people) { }

    public record FarmLine(UUID id, String name, String status, String countryCode, String ownerName, long members) { }

    /** "2026-11": memberships that joined or came back that month, and farms created. */
    public record MonthCount(String month, long joined, long farms) { }

    /** Farms of some provinces, at most {@value PlatformNetworkRepository#MAX_PROVINCE_FARMS} (truncated if more). */
    public record ProvinceFarms(List<NetworkFarm> farms, boolean truncated) { }

    public record NetworkFarm(UUID id, String name, String status, String provinceCode, String provinceName,
                              String countryCode, Instant createdAt, String planName, boolean planPaid,
                              List<NetworkMember> members) { }

    /**
     * An ACTIVE membership; owners first. {@code farms} is how many farms the person was active on at the same time
     * (2 or more: works on several); {@code lastSeenAt} is null until the account has been active.
     */
    public record NetworkMember(UUID userId, String name, String role, Instant joinedAt, boolean enabled,
                                Instant lastSeenAt, long farms) { }

    /** An account in no farm. No email: the account's own page shows it. */
    public record UnattachedAccount(UUID userId, String name, Instant createdAt, boolean enabled,
                                    Instant lastSeenAt) { }

    /** One person and the farms they were active on at the time asked, owners' farms first. */
    public record Person(UUID userId, String name, boolean enabled, Instant lastSeenAt, List<Place> places) { }

    public record Place(UUID farmId, String farmName, String provinceCode, String provinceName, String role,
                        Instant joinedAt) { }

    /**
     * One directory event, newest first. {@code userId} is the account it is about (the founder for a new farm, the
     * payer for a plan, the member for a join or leave), {@code actorName} the administrator for lock and suspend
     * events, {@code detail} the role (FARM_OWNER / FIELD_WORKER) or the plan paid for, {@code amount} the VND paid.
     */
    public record DirectoryEvent(String id, String kind, Instant at, UUID userId, String userName, UUID farmId,
                                 String farmName, UUID actorId, String actorName, String reason, String detail,
                                 Long amount) { }
}
