package com.smartcattle.core_service.integration.operations.fcr;

import com.smartcattle.core_service.domain.operations.fcr.FcrPolicy;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class FcrPolicyTest {
    private final FcrPolicy policy=new FcrPolicy();
    private final LocalDateTime from=LocalDateTime.of(2026,9,1,0,0),to=from.plusDays(1);
    private final UUID cattle=UUID.randomUUID();
    private FcrPolicy.WeightBoundary weight(String start,String end) {
        return new FcrPolicy.WeightBoundary(cattle,from,start==null?null:new BigDecimal(start),
                to,end==null?null:new BigDecimal(end));
    }
    private FcrPolicy.Result assess(boolean confirmed,boolean known,boolean changed,boolean covered,
                                  List<FcrPolicy.WeightBoundary> weights,List<FcrPolicy.FeedAmount> feed) {
        return policy.evaluate(from,to,new FcrPolicy.Evidence(confirmed,known,changed,covered,weights,feed));
    }
    private List<FcrPolicy.FeedAmount> feed(String kg) {
        return List.of(new FcrPolicy.FeedAmount(kg==null?null:new BigDecimal(kg)));
    }
    @Test void oneHundredKgFeedOverTwentyKgGainIsFive() {
        var samples=List.of(weight("200","220"));
        var result=assess(true,true,false,true,samples,feed("100"));
        assertThat(result.fcr()).isEqualByComparingTo("5.000000");
        assertThat(result.fcr().scale()).isEqualTo(6);
        assertThat(result.totalGainKg()).isEqualByComparingTo("20");
        assertThat(result.boundaries()).containsExactlyElementsOf(samples);
        assertThat(result.reasons()).isEmpty();
    }
    @Test void missingConfirmationDoesNotBecomeZero() {
        var result=assess(false,true,false,true,List.of(weight("200","220")),feed("100"));
        assertThat(result.fcr()).isNull();
        assertThat(result.reasons()).containsExactly(FcrPolicy.Reason.FEED_NOT_CONFIRMED);
    }
    @Test void unknownHistoryAndMembershipChangeRemainIneligibleDespiteConfirmation() {
        var result=assess(true,false,true,true,List.of(weight("200","220")),feed("100"));
        assertThat(result.fcr()).isNull();
        assertThat(result.reasons()).contains(FcrPolicy.Reason.UNKNOWN_MEMBERSHIP_HISTORY,FcrPolicy.Reason.MEMBERSHIP_CHANGED);
    }
    @Test void missingWeightDoesNotUseZeroOrPartialGain() {
        var result=assess(true,true,false,true,List.of(weight("200",null)),feed("100"));
        assertThat(result.fcr()).isNull();
        assertThat(result.totalGainKg()).isNull();
        assertThat(result.reasons()).contains(FcrPolicy.Reason.MISSING_BOUNDARY_WEIGHT);
    }
    @Test void nearbyWeightIsNotAnExactBoundary() {
        var sample=new FcrPolicy.WeightBoundary(cattle,from.minusMinutes(1),new BigDecimal("200"),to,new BigDecimal("220"));
        var result=assess(true,true,false,true,List.of(sample),feed("100"));
        assertThat(result.fcr()).isNull();
        assertThat(result.reasons()).contains(FcrPolicy.Reason.MISSING_BOUNDARY_WEIGHT);
    }
    @Test void zeroAndNegativeGainAreNotRatios() {
        for(String end:List.of("200","190")) {
            var result=assess(true,true,false,true,List.of(weight("200",end)),feed("100"));
            assertThat(result.fcr()).isNull();
            assertThat(result.reasons()).contains(FcrPolicy.Reason.NON_POSITIVE_GAIN);
        }
    }
    @Test void unknownFeedConversionDoesNotUsePartialQuantity() {
        var result=assess(true,true,false,true,List.of(weight("200","220")),
                List.of(new FcrPolicy.FeedAmount(new BigDecimal("100")),new FcrPolicy.FeedAmount(null)));
        assertThat(result.fcr()).isNull();
        assertThat(result.totalFeedKg()).isNull();
        assertThat(result.reasons()).contains(FcrPolicy.Reason.INCOMPATIBLE_FEED_UNIT);
    }
    @Test void emptyFeedAndEmptyCattleExplainBothGaps() {
        var result=assess(true,true,false,true,List.of(),List.of());
        assertThat(result.fcr()).isNull();
        assertThat(result.reasons()).contains(FcrPolicy.Reason.NO_CATTLE,FcrPolicy.Reason.NO_FEED_DATA);
    }
    @Test void missingScheduledOccurrenceBlocksRatio() {
        var result=assess(true,true,false,false,List.of(weight("200","220")),feed("100"));
        assertThat(result.fcr()).isNull();
        assertThat(result.reasons()).containsExactly(FcrPolicy.Reason.INCOMPLETE_SCHEDULE_OCCURRENCES);
    }
    @Test void gainIsSummedAcrossStableMembersAndRoundedHalfUp() {
        var second=new FcrPolicy.WeightBoundary(UUID.randomUUID(),from,new BigDecimal("300"),to,new BigDecimal("301"));
        var result=assess(true,true,false,true,List.of(weight("200","202"),second),feed("2"));
        assertThat(result.fcr()).isEqualByComparingTo("0.666667");
    }
    @Test void invalidPeriodsAreRejected() {
        var evidence=new FcrPolicy.Evidence(true,true,false,true,List.of(weight("200","220")),feed("100"));
        assertThatIllegalArgumentException().isThrownBy(()->policy.evaluate(from,from,evidence));
        assertThatIllegalArgumentException().isThrownBy(()->policy.evaluate(to,from,evidence));
        assertThatIllegalArgumentException().isThrownBy(()->policy.evaluate(from,from.plusDays(366).plusSeconds(1),evidence));
    }
    @Test void duplicateCattleCannotDoubleCountGain() {
        assertThatIllegalArgumentException().isThrownBy(()->assess(true,true,false,true,
                List.of(weight("200","220"),weight("200","220")),feed("100")));
    }
    @Test void negativeFeedAndNonpositiveActualWeightAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(()->assess(true,true,false,true,List.of(weight("200","220")),feed("-1")));
        assertThatIllegalArgumentException().isThrownBy(()->assess(true,true,false,true,List.of(weight("0","220")),feed("100")));
        assertThatIllegalArgumentException().isThrownBy(()->assess(true,true,false,true,List.of(weight("200","-1")),feed("100")));
    }
    @Test void exactly366DaysIsAllowed() {
        var end=from.plusDays(366);
        var sample=new FcrPolicy.WeightBoundary(cattle,from,new BigDecimal("200"),end,new BigDecimal("220"));
        var result=policy.evaluate(from,end,new FcrPolicy.Evidence(true,true,false,true,List.of(sample),feed("100")));
        assertThat(result.fcr()).isEqualByComparingTo("5");
    }
    @Test void animalsMayJoinLateOrLeaveEarlyInsideThePeriod() {
        var joined=new FcrPolicy.WeightBoundary(UUID.randomUUID(),from.plusHours(9),new BigDecimal("250"),to,
                new BigDecimal("256"),true,FcrPolicy.Exit.NONE,true);
        var sold=new FcrPolicy.WeightBoundary(UUID.randomUUID(),from,new BigDecimal("300"),from.plusHours(8),
                new BigDecimal("310"),false,FcrPolicy.Exit.SOLD,true);
        var result=assess(true,true,false,true,List.of(weight("200","220"),joined,sold),feed("180"));
        assertThat(result.totalGainKg()).isEqualByComparingTo("36");
        assertThat(result.fcr()).isEqualByComparingTo("5.000000");
        assertThat(result.reasons()).isEmpty();
    }
    @Test void aDeathWithoutWeighingCountsItsFeedButNoGain() {
        var dead=new FcrPolicy.WeightBoundary(UUID.randomUUID(),from,new BigDecimal("300"),from.plusHours(10),
                new BigDecimal("300"),false,FcrPolicy.Exit.EXITED,false);
        var result=assess(true,true,false,true,List.of(weight("200","220"),dead),feed("100"));
        assertThat(result.totalGainKg()).isEqualByComparingTo("20");
        assertThat(result.fcr()).isEqualByComparingTo("5");
    }
    @Test void aSpanReachingOutsideThePeriodIsNotABoundary() {
        var late=new FcrPolicy.WeightBoundary(cattle,from,new BigDecimal("200"),to.plusMinutes(1),new BigDecimal("220"));
        assertThat(assess(true,true,false,true,List.of(late),feed("100")).reasons())
                .contains(FcrPolicy.Reason.MISSING_BOUNDARY_WEIGHT);
        var backwards=new FcrPolicy.WeightBoundary(cattle,from.plusHours(2),new BigDecimal("200"),from.plusHours(1),
                new BigDecimal("220"),true,FcrPolicy.Exit.SOLD,true);
        assertThat(assess(true,true,false,true,List.of(backwards),feed("100")).reasons())
                .contains(FcrPolicy.Reason.MISSING_BOUNDARY_WEIGHT);
    }
    @Test void callerCannotMutateReturnedEvidence() {
        var samples=new ArrayList<>(List.of(weight("200","220")));
        var result=assess(true,true,false,true,samples,feed("100"));
        samples.clear();
        assertThat(result.boundaries()).hasSize(1);
        assertThatThrownBy(()->result.boundaries().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(()->result.reasons().add(FcrPolicy.Reason.NO_CATTLE)).isInstanceOf(UnsupportedOperationException.class);
    }
}
