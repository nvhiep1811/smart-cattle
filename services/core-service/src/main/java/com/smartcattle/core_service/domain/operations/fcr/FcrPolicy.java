package com.smartcattle.core_service.domain.operations.fcr;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.ArrayList;
import java.util.HashSet;

/** Pure calculation policy. Callers must supply tenant-scoped, period-filtered evidence. */
public class FcrPolicy {
    public enum Reason {
        NO_FEED_DATA, FEED_NOT_CONFIRMED, FEED_TASKS_OPEN, UNKNOWN_MEMBERSHIP_HISTORY, MEMBERSHIP_CHANGED,
        NO_CATTLE, MISSING_BOUNDARY_WEIGHT, NON_POSITIVE_GAIN, INCOMPATIBLE_FEED_UNIT,
        INCOMPLETE_SCHEDULE_OCCURRENCES
    }
    /** A planned feed task inside the FCR window that is not yet settled (or whose feed log is missing). */
    public record OpenFeedTask(UUID workTaskId, LocalDateTime scheduledAt, String assigneeName, String state) {}
    /** How an animal's time in the lot ended inside the period; NONE when it stayed to the end. */
    public enum Exit { NONE, SOLD, EXITED, MOVED }
    /**
     * One animal's in-weight and out-weight for the period. {@code from} is the period start, or the moment it joined
     * the lot inside the period ({@code joined}); {@code to} is the period end, or the moment it was sold, died or was
     * culled, or moved to another lot ({@code exit}). A death or cull with no weighing since it joined counts as no
     * gain ({@code weighedAtExit=false}): its feed was eaten, so it stays in the ratio.
     */
    public record WeightBoundary(UUID cattleId,LocalDateTime from,BigDecimal fromKg,
                                 LocalDateTime to,BigDecimal toKg,
                                 boolean joined,Exit exit,boolean weighedAtExit) {
        public WeightBoundary(UUID cattleId,LocalDateTime from,BigDecimal fromKg,LocalDateTime to,BigDecimal toKg) {
            this(cattleId,from,fromKg,to,toKg,false,Exit.NONE,true);
        }
    }
    public record FeedAmount(BigDecimal quantityKg) {}
    public record Evidence(boolean feedConfirmed,boolean membershipKnown,boolean membershipChanged,
                           boolean occurrencesComplete,List<WeightBoundary> boundaries,List<FeedAmount> feed,
                           boolean hasFeedTasks,List<OpenFeedTask> openFeedTasks) {
        public Evidence(boolean feedConfirmed,boolean membershipKnown,boolean membershipChanged,
                        boolean occurrencesComplete,List<WeightBoundary> boundaries,List<FeedAmount> feed) {
            this(feedConfirmed,membershipKnown,membershipChanged,occurrencesComplete,boundaries,feed,false,List.of());
        }
    }
    public record Result(BigDecimal fcr,BigDecimal totalFeedKg,BigDecimal totalGainKg,
                         List<Reason> reasons,List<WeightBoundary> boundaries,List<OpenFeedTask> openFeedTasks) {
        public Result(BigDecimal fcr,BigDecimal totalFeedKg,BigDecimal totalGainKg,
                      List<Reason> reasons,List<WeightBoundary> boundaries) {
            this(fcr,totalFeedKg,totalGainKg,reasons,boundaries,List.of());
        }
    }

    public Result evaluate(LocalDateTime from,LocalDateTime to,Evidence evidence) {
        if(from==null||to==null||!from.isBefore(to)||Duration.between(from,to).compareTo(Duration.ofDays(366))>0)
            throw new IllegalArgumentException("FCR period must be [from,to), at most 366 days");
        var boundaries=List.copyOf(evidence.boundaries());
        var feed=List.copyOf(evidence.feed());
        var openTasks=evidence.openFeedTasks()==null?List.<OpenFeedTask>of():List.copyOf(evidence.openFeedTasks());
        var reasons=new ArrayList<Reason>();
        if(evidence.hasFeedTasks()) {
            if(!openTasks.isEmpty())reasons.add(Reason.FEED_TASKS_OPEN);
        } else if(!evidence.feedConfirmed()) {
            reasons.add(Reason.FEED_NOT_CONFIRMED);
        }
        if(!evidence.membershipKnown())reasons.add(Reason.UNKNOWN_MEMBERSHIP_HISTORY);
        if(evidence.membershipChanged())reasons.add(Reason.MEMBERSHIP_CHANGED);
        if(!evidence.occurrencesComplete())reasons.add(Reason.INCOMPLETE_SCHEDULE_OCCURRENCES);
        if(boundaries.isEmpty())reasons.add(Reason.NO_CATTLE);
        if(feed.isEmpty())reasons.add(Reason.NO_FEED_DATA);

        BigDecimal gain=BigDecimal.ZERO;
        boolean missing=false;
        var seen=new HashSet<UUID>();
        for(var sample:boundaries) {
            if(sample.cattleId()==null||!seen.add(sample.cattleId()))
                throw new IllegalArgumentException("Each cattle must have exactly one boundary pair");
            // An animal's own span must lie inside the period: it may join late or leave early, never reach outside.
            boolean inside=sample.from()!=null&&sample.to()!=null&&!sample.from().isBefore(from)
                    &&!sample.to().isAfter(to)&&!sample.to().isBefore(sample.from());
            if(!inside||sample.fromKg()==null||sample.toKg()==null) {
                missing=true;
            } else {
                if(sample.fromKg().signum()<=0||sample.toKg().signum()<=0)
                    throw new IllegalArgumentException("Actual weights must be positive");
                gain=gain.add(sample.toKg().subtract(sample.fromKg()));
            }
        }
        if(missing)reasons.add(Reason.MISSING_BOUNDARY_WEIGHT);
        if(missing||boundaries.isEmpty())gain=null;
        else if(gain.signum()<=0)reasons.add(Reason.NON_POSITIVE_GAIN);

        BigDecimal quantity=BigDecimal.ZERO;
        boolean incompatible=false;
        for(var amount:feed) {
            if(amount.quantityKg()==null)incompatible=true;
            else {
                if(amount.quantityKg().signum()<0)throw new IllegalArgumentException("Feed quantity cannot be negative");
                quantity=quantity.add(amount.quantityKg());
            }
        }
        if(incompatible) {
            reasons.add(Reason.INCOMPATIBLE_FEED_UNIT);
            quantity=null;
        } else if(feed.isEmpty())quantity=null;
        BigDecimal ratio=(reasons.isEmpty()&&quantity!=null&&gain!=null)?quantity.divide(gain,6,RoundingMode.HALF_UP):null;
        return new Result(ratio,quantity,gain,List.copyOf(reasons),boundaries,openTasks);
    }
}
