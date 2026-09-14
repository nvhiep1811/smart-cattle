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
        NO_FEED_DATA, FEED_NOT_CONFIRMED, UNKNOWN_MEMBERSHIP_HISTORY, MEMBERSHIP_CHANGED,
        NO_CATTLE, MISSING_BOUNDARY_WEIGHT, NON_POSITIVE_GAIN, INCOMPATIBLE_FEED_UNIT,
        INCOMPLETE_SCHEDULE_OCCURRENCES
    }
    public record WeightBoundary(UUID cattleId,LocalDateTime from,BigDecimal fromKg,
                                 LocalDateTime to,BigDecimal toKg) {}
    public record FeedAmount(BigDecimal quantityKg) {}
    public record Evidence(boolean feedConfirmed,boolean membershipKnown,boolean membershipChanged,
                           boolean occurrencesComplete,List<WeightBoundary> boundaries,List<FeedAmount> feed) {}
    public record Result(BigDecimal fcr,BigDecimal totalFeedKg,BigDecimal totalGainKg,
                         List<Reason> reasons,List<WeightBoundary> boundaries) {}

    public Result evaluate(LocalDateTime from,LocalDateTime to,Evidence evidence) {
        if(from==null||to==null||!from.isBefore(to)||Duration.between(from,to).compareTo(Duration.ofDays(366))>0)
            throw new IllegalArgumentException("FCR period must be [from,to), at most 366 days");
        var boundaries=List.copyOf(evidence.boundaries());
        var feed=List.copyOf(evidence.feed());
        var reasons=new ArrayList<Reason>();
        if(!evidence.feedConfirmed())reasons.add(Reason.FEED_NOT_CONFIRMED);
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
            if(!from.equals(sample.from())||!to.equals(sample.to())||sample.fromKg()==null||sample.toKg()==null) {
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
        return new Result(ratio,quantity,gain,List.copyOf(reasons),boundaries);
    }
}
