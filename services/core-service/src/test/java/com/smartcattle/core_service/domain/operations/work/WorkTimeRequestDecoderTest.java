package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkTimeRequestDecoderTest {
    private final WorkTaskRequestDecoder decoder=new WorkTaskRequestDecoder();
    private final JsonMapper json=JsonMapper.builder().build();
    private Object decode(String method,Object body) {
        try {return decoder.getClass().getMethod(method,JsonNode.class).invoke(decoder,json.valueToTree(body));}
        catch(InvocationTargetException e) {if(e.getCause() instanceof RuntimeException r)throw r;throw new AssertionError(e.getCause());}
        catch(ReflectiveOperationException e) {throw new AssertionError("Strict round decoder is missing",e);}
    }
    private Map<String,Object> group() {
        UUID a=UUID.randomUUID(),b=UUID.randomUUID();
        return Map.of("feedingScheduleIds",List.of(a,b),"expectedPlanVersions",Map.of(a,1,b,1),"effectiveFrom","2090-01-01","assignedMembershipId",UUID.randomUUID());
    }
    @Test void explicitGroupPayloadDecodesWithoutInventedDefaults() {
        assertThatCode(()->decode("round",group())).doesNotThrowAnyException();
    }
    @Test void groupRejectsParallelBypassAndServerFields() {
        var body=new HashMap<>(group());body.put("allowParallel",true);
        assertThatThrownBy(()->decode("round",body)).isInstanceOfSatisfying(AppException.class,e->assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
    @Test void splitRejectsFractionalVersionAndMissingPlacements() {
        assertThatThrownBy(()->decode("split",Map.of("expectedVersion",1.5,"effectiveFrom","2090-01-01","placements",List.of())))
                .isInstanceOfSatisfying(AppException.class,e->assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
    @Test void explicitSplitPayloadDecodesEverySource() {
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),member=UUID.randomUUID();
        assertThatCode(()->decode("split",Map.of("expectedVersion",1,"effectiveFrom","2090-01-01","placements",List.of(
                Map.of("feedingScheduleId",a,"expectedPlanVersion",2,"assignedMembershipId",member,"scheduledTime","10:00","durationMinutes",60),
                Map.of("feedingScheduleId",b,"expectedPlanVersion",2,"assignedMembershipId",member,"scheduledTime","11:00","durationMinutes",60))))).doesNotThrowAnyException();
    }
}
