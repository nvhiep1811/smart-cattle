package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageAccess;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageLinks;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AttachmentMessageRegistryTest {
    private static final Purpose CHAT=Purpose.FARM_CHAT_MESSAGE;
    private static final Purpose CONVERSATION=Purpose.SUPPORT_CONVERSATION_MESSAGE;
    private static final Purpose TICKET=Purpose.SUPPORT_TICKET_MESSAGE;

    @Test void eachMessagePurposeResolvesItsExactAclAndLinkOwner() {
        var chat=access(CHAT);var support=access(CONVERSATION,TICKET);
        var chatLinks=links(CHAT);var supportLinks=links(CONVERSATION,TICKET);
        var registry=new AttachmentMessageRegistry(List.of(chat,support),List.of(chatLinks,supportLinks));
        assertThat(registry.access(CHAT)).isSameAs(chat);
        assertThat(registry.access(CONVERSATION)).isSameAs(support);
        assertThat(registry.access(TICKET)).isSameAs(support);
        assertThat(registry.links(CHAT)).isSameAs(chatLinks);
        assertThat(registry.links(CONVERSATION)).isSameAs(supportLinks);
        assertThat(registry.links(TICKET)).isSameAs(supportLinks);
    }

    @Test void duplicateAclRegistrationFailsClosed() {
        assertThatThrownBy(()->new AttachmentMessageRegistry(
                List.of(access(CHAT,CONVERSATION,TICKET),access(TICKET)),List.of(links(CHAT,CONVERSATION,TICKET))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("duplicate");
    }

    @Test void duplicateLinkRegistrationFailsClosed() {
        assertThatThrownBy(()->new AttachmentMessageRegistry(List.of(access(CHAT,CONVERSATION,TICKET)),
                List.of(links(CHAT,CONVERSATION,TICKET),links(CHAT))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("duplicate");
    }

    @Test void missingAclOrLinkOwnerFailsClosedEvenBeforeARequestArrives() {
        assertThatThrownBy(()->new AttachmentMessageRegistry(List.of(access(CHAT,TICKET)),List.of(links(CHAT,CONVERSATION,TICKET))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Missing");
        assertThatThrownBy(()->new AttachmentMessageRegistry(List.of(access(CHAT,CONVERSATION,TICKET)),List.of(links(CONVERSATION,TICKET))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Missing");
    }

    @Test void messageProvidersCannotClaimVaccinationOrCreateDraftPurposes() {
        assertThatThrownBy(()->new AttachmentMessageRegistry(List.of(access(CHAT,CONVERSATION,TICKET,Purpose.VACCINATION_EVIDENCE)),
                List.of(links(CHAT,CONVERSATION,TICKET)))).isInstanceOf(IllegalStateException.class).hasMessageContaining("Unsupported");
        assertThatThrownBy(()->new AttachmentMessageRegistry(List.of(access(CHAT,CONVERSATION,TICKET)),
                List.of(links(CHAT,CONVERSATION,TICKET,Purpose.SUPPORT_TICKET_CREATE))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Unsupported");
    }

    @Test void unsupportedLookupsCannotFallBackToAnUnrelatedMessageOwner() {
        var registry=new AttachmentMessageRegistry(List.of(access(CHAT,CONVERSATION,TICKET)),List.of(links(CHAT,CONVERSATION,TICKET)));
        for(Purpose purpose:Arrays.asList(null,Purpose.VACCINATION_EVIDENCE,Purpose.SUPPORT_TICKET_CREATE,Purpose.SUPPORT_CONVERSATION_CREATE)) {
            assertThatThrownBy(()->registry.access(purpose)).isInstanceOfSatisfying(AppException.class,
                    error->assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
            assertThatThrownBy(()->registry.links(purpose)).isInstanceOfSatisfying(AppException.class,
                    error->assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        }
    }

    private AttachmentMessageAccess access(Purpose... purposes) {
        Set<Purpose> accepted=Set.of(purposes);var owner=mock(AttachmentMessageAccess.class);
        when(owner.supports(any())).thenAnswer(call->accepted.contains(call.getArgument(0)));return owner;
    }
    private AttachmentMessageLinks links(Purpose... purposes) {
        Set<Purpose> accepted=Set.of(purposes);var owner=mock(AttachmentMessageLinks.class);
        when(owner.supports(any())).thenAnswer(call->accepted.contains(call.getArgument(0)));return owner;
    }
}
