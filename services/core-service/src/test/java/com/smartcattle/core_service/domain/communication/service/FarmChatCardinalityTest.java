package com.smartcattle.core_service.domain.communication.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.ConversationType;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.CreateCommand;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.CreateConversationRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.AbstractList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FarmChatCardinalityTest {
    @Test
    void dtoRejectsFiftyTargetsButAcceptsFortyNine() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            assertThat(validator.validate(request(targets(49)))).isEmpty();
            assertThat(validator.validate(request(targets(50))))
                    .anySatisfy(violation -> assertThat(violation.getPropertyPath().toString())
                            .isEqualTo("memberMembershipIds"));
        }
    }

    @Test
    void serviceRejectsOversizedCollectionBeforeCopyHashOrSort() {
        List<UUID> oversized = new AbstractList<>() {
            @Override public int size() { return 50; }
            @Override public UUID get(int index) {
                throw new AssertionError("Oversized targets must be rejected before reading or copying elements");
            }
            @Override public Object[] toArray() {
                throw new AssertionError("Oversized targets must be rejected before copying");
            }
        };
        assertThatThrownBy(() -> normalize(request(oversized)))
                .isInstanceOfSatisfying(AppException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    void serviceStillAcceptsFortyNineUniqueTargetsAndCanonicalizesOrder() {
        List<UUID> descending = IntStream.iterate(49, index -> index > 0, index -> index - 1)
                .mapToObj(index -> new UUID(0, index)).toList();
        CreateCommand command = normalize(request(descending));
        assertThat(command.targetMembershipIds()).containsExactlyElementsOf(targets(49));
        assertThat(command.title()).isEqualTo("Group");
        assertThat(command.initialMessage()).isEqualTo("hello");
    }

    @Test
    void serviceStillRejectsDuplicateTargets() {
        UUID id = new UUID(0, 1);
        assertThatThrownBy(() -> normalize(request(List.of(id, id))))
                .isInstanceOfSatisfying(AppException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    private static CreateCommand normalize(CreateConversationRequest request) {
        // Isolate normalization from auth, transaction, database and attachment side effects.
        var service = new FarmChatService(null, null, null, null, null);
        return ReflectionTestUtils.invokeMethod(service, "normalizeCreate", request);
    }

    private static CreateConversationRequest request(List<UUID> ids) {
        return new CreateConversationRequest(ConversationType.GROUP, " Group ", ids, " hello ");
    }

    private static List<UUID> targets(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(index -> new UUID(0, index)).toList();
    }
}
