package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import com.smartcattle.core_service.integration.email.EmailTemplateRenderer;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEmailRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SubscriptionLifecycleEmailPublisherTest {
    @Test
    void publisherPreservesWhichBusinessChangeWasResolved() {
        SubscriptionEmailRepository repository = mock(SubscriptionEmailRepository.class);
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        when(repository.verifiedOwner(any(UUID.class))).thenReturn("owner@example.test");
        when(repository.cancellationPlan(any(UUID.class),any(UUID.class))).thenReturn("Plus");
        when(repository.planName(any(UUID.class))).thenReturn("Plus");
        EmailTemplateRequest[] captured = new EmailTemplateRequest[1];
        doAnswer(call -> { captured[0] = call.getArgument(1); return UUID.randomUUID(); })
                .when(outbox).enqueue(anyString(), any());
        var publisher = new SubscriptionLifecycleEmailPublisher(repository, outbox,
                new EmailProperties("smtp", "fixture@example.test", "help@example.test", null, "vi", null),
                mock(OwnerFreeAllocationRepository.class));
        var renderer = new EmailTemplateRenderer(Locale.forLanguageTag("vi"));
        Instant effectiveAt = Instant.parse("2026-10-08T10:00:00Z");
        UUID farmId = UUID.randomUUID();

        publisher.cancellationResolved(farmId, UUID.randomUUID(), "APPLIED", effectiveAt);
        assertThat(captured[0].variables()).containsEntry("changeType", "CANCELLATION");
        assertThat(renderer.render(captured[0]).body()).contains("Đã hủy gói Plus", "gói mặc định");

        publisher.cancellationResolved(farmId, UUID.randomUUID(), "SUPERSEDED", effectiveAt);
        assertThat(captured[0].variables()).containsEntry("changeType", "CANCELLATION");
        assertThat(renderer.render(captured[0]).body()).contains("không còn áp dụng");

        publisher.changeApplied(farmId, UUID.randomUUID(), UUID.randomUUID(), effectiveAt);
        assertThat(captured[0].variables()).containsEntry("changeType", "PLAN_CHANGE");
        assertThat(renderer.render(captured[0]).body()).contains("Thay đổi sang gói Plus")
                .doesNotContain("Đã hủy gói");
    }
}
