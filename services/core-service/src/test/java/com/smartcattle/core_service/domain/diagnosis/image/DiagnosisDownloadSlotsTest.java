package com.smartcattle.core_service.domain.diagnosis.image;

import com.smartcattle.core_service.common.exception.AppException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DiagnosisDownloadSlotsTest {
    @Test void ninthLocalTransferIsRejectedUntilActualOwnerCloses() {
        var redis=mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class),anyList(),anyString())).thenReturn(1L);
        when(redis.opsForZSet()).thenReturn(mock(ZSetOperations.class));
        try(var slots=new DiagnosisDownloadSlots(redis)) {
            List<DiagnosisDownloadSlots.Permit> held=new ArrayList<>();
            try {
                for(int i=0;i<8;i++) held.add(slots.acquire(UUID.randomUUID()));
                assertThatThrownBy(() -> slots.acquire(UUID.randomUUID())).isInstanceOf(AppException.class);
                held.removeFirst().close();
                try(var next=slots.acquire(UUID.randomUUID())) {next.verify();}
            } finally {held.forEach(DiagnosisDownloadSlots.Permit::close);}
        }
    }
    @Test void redisFailureDoesNotLeakLocalSlotsAndCloseIsIdempotent() {
        var redis=mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class),anyList(),anyString())).thenThrow(new IllegalStateException("Unavailable"));
        when(redis.opsForZSet()).thenReturn(mock(ZSetOperations.class));
        try(var slots=new DiagnosisDownloadSlots(redis)) {
            for(int i=0;i<12;i++) assertThatThrownBy(() -> slots.acquire(UUID.randomUUID())).isInstanceOf(AppException.class);
            when(redis.execute(any(RedisScript.class),anyList(),anyString())).thenReturn(1L);
            var permit=slots.acquire(UUID.randomUUID());permit.verify();permit.close();permit.close();
            verify(redis.opsForZSet(),times(1)).remove(anyString(),anyString());
        }
    }
}
