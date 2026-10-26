package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.domain.operations.work.WorkTimeController;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkTimeReadContractTest {
    @Test void roundHasGetRouteForRefetchAfterPageReloadAndConflict() {
        assertThat(Arrays.stream(WorkTimeController.class.getDeclaredMethods())
                .map(method->method.getAnnotation(GetMapping.class)).filter(annotation->annotation!=null)
                .flatMap(annotation->Arrays.stream(annotation.value())))
                .contains("/execution-rounds/{id}");
    }
    @Test void extremeJavaDatesAreRejectedBeforeDatabaseOrWindowExpansion() {
        assertThatThrownBy(()->new Window(LocalDateTime.MAX.minusHours(2),LocalDateTime.MAX.minusHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->new Rule(LocalDate.MAX,null,LocalTime.NOON,30,true))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
