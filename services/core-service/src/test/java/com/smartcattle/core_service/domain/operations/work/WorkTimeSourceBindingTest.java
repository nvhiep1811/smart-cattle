package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

class WorkTimeSourceBindingTest {
    private final JsonMapper json=JsonMapper.builder().build();
    @Test void feedingDurationCannotBeTruncatedFromFractionalInput() {
        assertThatThrownBy(()->json.convertValue(Map.of("durationMinutes",60.5),ScheduleRequest.class)).isInstanceOf(RuntimeException.class);
    }
    @Test void careDurationCannotBeCoercedFromText() {
        assertThatThrownBy(()->json.convertValue(Map.of("durationMinutes","60"),CareDtos.ScheduleRequest.class)).isInstanceOf(RuntimeException.class);
    }
    @Test void vaccinationDurationCannotBeTruncatedFromFractionalInput() {
        assertThatThrownBy(()->json.convertValue(Map.of("durationMinutes",60.5),VaccinationDtos.ScheduleRequest.class)).isInstanceOf(RuntimeException.class);
    }
    @Test void patchDurationsAreEquallyStrictAndOmittedDurationRemainsOptional() {
        for (var type : List.of(FeedDtos.SchedulePatch.class,CareDtos.SchedulePatch.class,VaccinationDtos.SchedulePatch.class)) {
            for (var invalid : List.of(60.5,"60",0,1441,Long.MAX_VALUE,true)) {
                assertThatThrownBy(()->json.convertValue(Map.of("durationMinutes",invalid),type)).isInstanceOf(RuntimeException.class);
            }
        }
        assertThat(json.convertValue(Map.of("durationMinutes",60),ScheduleRequest.class).durationMinutes()).isEqualTo(60);
        assertThat(json.convertValue(Map.of(),CareDtos.SchedulePatch.class).durationMinutes()).isNull();
    }
    @Test void sourceTimePlanVersionsCannotBeTruncatedOrCoerced() {
        for(var type:List.of(FeedDtos.SchedulePatch.class,CareDtos.SchedulePatch.class,VaccinationDtos.SchedulePatch.class)) {
            for(var invalid:List.of(1.5,"1",-1,true))assertThatThrownBy(()->json.convertValue(Map.of("expectedTimePlanVersion",invalid),type)).isInstanceOf(RuntimeException.class);
        }
    }
}
