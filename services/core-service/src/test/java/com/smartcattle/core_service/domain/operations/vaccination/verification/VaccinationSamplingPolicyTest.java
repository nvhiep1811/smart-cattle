package com.smartcattle.core_service.domain.operations.vaccination.verification;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VaccinationSamplingPolicyTest {
    private final VaccinationSamplingPolicy policy=new VaccinationSamplingPolicy();
    List<UUID> ids(int count) {return IntStream.range(0,count).mapToObj(i->new UUID(0,i+1)).toList();}
    @Test void sampleSizesForOneTenTwentySevenAndHundred() {
        assertThat(policy.select(ids(1),10,new Random(42))).hasSize(1);
        assertThat(policy.select(ids(10),10,new Random(42))).hasSize(1);
        assertThat(policy.select(ids(27),10,new Random(42))).hasSize(3);
        assertThat(policy.select(ids(100),10,new Random(42))).hasSize(10);
    }
    @Test void ceilAndHundredPercentNoDuplicates() {
        var input=ids(27);
        assertThat(policy.select(input,33,new Random(42))).hasSize(9).doesNotHaveDuplicates().isSubsetOf(input);
        assertThat(policy.select(input,100,new Random(42))).containsExactlyInAnyOrderElementsOf(input);
        assertThat(policy.select(ids(0),10,new Random(42))).isEmpty();
        assertThat(input).containsExactlyElementsOf(ids(27));
    }
    @Test void invalidPercentAndDuplicateInputsRejected() {
        for(int invalid:List.of(0,-1,101))assertThatThrownBy(()->policy.select(ids(1),invalid,new Random(42))).isInstanceOf(IllegalArgumentException.class);
        UUID repeated=new UUID(0,1);
        assertThatThrownBy(()->policy.select(List.of(repeated,repeated),10,new Random(42))).isInstanceOf(IllegalArgumentException.class);
    }
}
