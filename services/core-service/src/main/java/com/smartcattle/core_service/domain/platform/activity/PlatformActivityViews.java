package com.smartcattle.core_service.domain.platform.activity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Read models of the Super Admin activity screens. Counts and times only: no paths, IPs or farm business data. */
public final class PlatformActivityViews {
    private PlatformActivityViews() { }

    /**
     * One business day an account was active; {@code hours} has bit h set for each active hour h. Times are as
     * recorded by the activity recorder, which writes in batches: they can trail the real request by up to one flush
     * interval (30 s).
     */
    public record AccountActivityDay(LocalDate day, boolean web, boolean app, Instant firstSeenAt,
                                     Instant lastSeenAt, int hours) { }

    /**
     * Platform use over [from, to) business days. Each active account-day counts under the role the account held at
     * the end of that day (OWNER if it owned an active farm membership, else WORKER if it worked on one, else OTHER),
     * read from the membership history; Super Admins are left out everywhere.
     */
    public record ActivityStats(LocalDate from, LocalDate to, long activeAccounts, Channels channels,
                                List<Day> days, List<HourCell> hours, Funnel funnel, Funnel allTimeFunnel,
                                List<StalledAccount> stalledInWindow, List<StalledAccount> stalledAll,
                                Storage storage, Email email, List<TopFarm> topFarms) { }

    /** An account that entered the signup-to-paid funnel and has not yet converted to a paid plan. */
    public record StalledAccount(UUID userId, String label, String stage, Instant sinceAt) { }

    /** Accounts active in the window by the channels they used. */
    public record Channels(long webOnly, long appOnly, long both) { }

    public record Day(LocalDate day, long owners, long workers, long others, long web, long app) { }

    /** Account-days active in this weekday (1 = Monday … 7 = Sunday) and hour (0–23), summed over the window. */
    public record HourCell(int weekday, int hour, long accounts) { }

    /**
     * Accounts created in the window. {@code signedUp} registered themselves; of those, {@code verified} confirmed
     * their email, {@code ownFarm} founded a farm and {@code paid} founded a farm that has an applied plan payment.
     * {@code provisioned} were created by a farm owner for a worker; {@code unknownOrigin} predate provenance records.
     */
    public record Funnel(long signedUp, long verified, long ownFarm, long paid, long provisioned,
                         long unknownOrigin) { }

    /** Stored files (ready or bound) now, and the bytes of those uploaded in the window that are still stored. */
    public record Storage(long storedBytes, long storedFiles, long addedBytes) { }

    /** Emails queued in the window that were sent, and those that finally failed. */
    public record Email(long sent, long failed) { }

    /** Successful AI operations completed in the window, by farm. */
    public record TopFarm(UUID farmId, String name, long agentUsed, long visionUsed) { }

    /** One farm's successful AI operations this business month, its stored files, members active in 7 days. */
    public record FarmUsage(Instant periodStart, Instant periodEnd, long agentUsed, long visionUsed,
                            long storedBytes, long storedFiles, long activeMembers7d, long members) { }
}
