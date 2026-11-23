package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.command.CommandReplayPolicy;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class CommandReplayPolicyIntegrationTest extends WorkTaskTestSupport {
    @Autowired FarmCommandGuard guard;

    @Test void missingResponsePolicyIsExplicitAndIndependentOfRouteName() {
        var f = fixture();
        var calls = new AtomicInteger();
        as(f.owner(), () -> {
            guard.execute(f.farm(), true, "POST", "/opaque-preview", "once", Map.of(), String.class,
                    CommandReplayPolicy.REQUIRE_STORED_RESPONSE, () -> "preview-" + calls.incrementAndGet());
            jdbc.update("UPDATE cattle_command_receipts SET response=NULL WHERE farm_id=? AND command_key='once'", f.farm());
            assertThatThrownBy(() -> guard.execute(f.farm(), true, "POST", "/opaque-preview", "once", Map.of(), String.class,
                    CommandReplayPolicy.REQUIRE_STORED_RESPONSE, () -> "preview-" + calls.incrementAndGet()))
                    .isInstanceOf(AppException.class).hasMessageContaining("replay");
            return null;
        });
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void reconstructableReceiptStillInvokesItsDomainRecoveryPath() {
        var f = fixture();
        var calls = new AtomicInteger();
        as(f.owner(), () -> {
            guard.execute(f.farm(), true, "POST", "/opaque-confirmation", "once", Map.of(), String.class,
                    () -> "confirmed-" + calls.incrementAndGet());
            jdbc.update("UPDATE cattle_command_receipts SET response=NULL WHERE farm_id=? AND command_key='once'", f.farm());
            assertThat(guard.execute(f.farm(), true, "POST", "/opaque-confirmation", "once", Map.of(), String.class,
                    () -> "recovered-" + calls.incrementAndGet())).isEqualTo("recovered-2");
            return null;
        });
        assertThat(calls.get()).isEqualTo(2);
    }
}
