package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class AttachmentDownloadSlotsIntegrationTest {
    @Autowired AttachmentDownloadSlots slots;
    @Autowired StringRedisTemplate redis;
    @Test void twoPerActorAndEightPerCoreWithExactRelease() {
        UUID actor=UUID.randomUUID();
        try(var a=slots.acquire(actor);var b=slots.acquire(actor)) {
            assertThatThrownBy(()->slots.acquire(actor)).isInstanceOfSatisfying(AppException.class,
                    error->assertThat(error.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        }
        assertThat(redis.opsForZSet().size("attachment:download:"+actor)).isIn(null,0L);
        var owners=new ArrayList<UUID>();var held=new ArrayList<AttachmentDownloadSlots.Permit>();
        try {
            for(int i=0;i<8;i++) { UUID id=UUID.randomUUID();owners.add(id);held.add(slots.acquire(id)); }
            assertThatThrownBy(()->slots.acquire(UUID.randomUUID())).isInstanceOfSatisfying(AppException.class,
                    error->assertThat(error.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        } finally { held.forEach(AttachmentDownloadSlots.Permit::close); }
        for(UUID id:owners) assertThat(redis.opsForZSet().size("attachment:download:"+id)).isIn(null,0L);
    }
    @Test void closedPermitCannotContinueStreaming() {
        UUID actor=UUID.randomUUID();
        try(var permit=slots.acquire(actor)) {
            permit.verify();
            permit.close();permit.close();
            assertThatThrownBy(permit::verify).isInstanceOfSatisfying(AppException.class,
                    error->assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        }
        assertThat(redis.opsForZSet().size("attachment:download:"+actor)).isIn(null,0L);
    }
}
