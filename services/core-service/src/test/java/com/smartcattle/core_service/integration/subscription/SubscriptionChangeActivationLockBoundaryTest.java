package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository.Active;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository.Change;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository.DueChange;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionChangeActivationService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionLifecycleEmailPublisher;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Runs real activation orchestration without a Spring context, database, Docker, or providers. */
class SubscriptionChangeActivationLockBoundaryTest {
    private static final Instant DATABASE_NOW = Instant.parse("2090-01-01T00:00:00Z");

    @ParameterizedTest(name = "renewal shifts selected change into future; samePlan={0}")
    @ValueSource(booleans = {false, true})
    void renewalAtFarmLockMustNotApplyFutureChange(boolean samePlan) {
        var queries = mock(SubscriptionChangeActivationRepository.class);
        var transactions = mock(PlatformTransactionManager.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var transaction = new SimpleTransactionStatus();
        UUID farm = UUID.randomUUID(), changeId = UUID.randomUUID(), subscriptionId = UUID.randomUUID();
        UUID activePlan = UUID.randomUUID(), targetPlan = samePlan ? activePlan : UUID.randomUUID();
        Instant now = DATABASE_NOW;
        Instant originallyDue = now.minus(1, ChronoUnit.DAYS);
        Instant renewedExpiry = now.plus(28, ChronoUnit.DAYS);
        var selected = new Change(changeId, farm, targetPlan, originallyDue,
                originallyDue.plus(30, ChronoUnit.DAYS), "SCHEDULED");
        var shifted = new Change(changeId, farm, targetPlan, renewedExpiry,
                renewedExpiry.plus(30, ChronoUnit.DAYS), "SCHEDULED");
        var liveChange = new AtomicReference<>(selected);
        when(transactions.getTransaction(any())).thenReturn(transaction);
        when(queries.currentTime()).thenReturn(now);
        when(queries.firstDue(50)).thenReturn(List.of(new DueChange(changeId, farm, originallyDue)));
        when(queries.findChange(changeId)).thenAnswer(invocation -> List.of(liveChange.get()));
        // A serialized renewal changes both expiry and scheduled effective time while activation
        // waits for this farm lock. The row lock must expose the shifted row, not the selected one.
        doAnswer(invocation -> {
            liveChange.set(shifted);
            return null;
        }).when(queries).lockFarm(farm);
        when(queries.lockChange(selected)).thenAnswer(invocation -> List.of(liveChange.get()));
        when(queries.lockActive(farm)).thenReturn(List.of(new Active(subscriptionId, activePlan,
                originallyDue.minus(30, ChronoUnit.DAYS), renewedExpiry)));

        new SubscriptionChangeActivationService(queries, transactions, emails).activateDue();

        var order = inOrder(queries, transactions);
        order.verify(queries).firstDue(50);
        order.verify(transactions).getTransaction(any());
        order.verify(queries).setLocalLockTimeout();
        order.verify(queries).findChange(changeId);
        order.verify(queries).lockFarm(farm);
        order.verify(queries).lockChange(selected);
        order.verify(queries).currentTime();
        order.verify(transactions).commit(transaction);
        // These are the service's persisted side-effect boundaries, not assertions on a stubbed result.
        verify(queries, never()).markApplied(any(Timestamp.class), eq(changeId));
        verify(queries, never()).extendActive(any(Timestamp.class), any(UUID.class), any(), any());
        verify(queries, never()).expireActive(any(Timestamp.class), any(UUID.class));
        verify(queries, never()).insertActive(any(UUID.class), any(UUID.class), any(UUID.class),
                any(Timestamp.class), any(Timestamp.class), any(), any());
        verify(transactions, never()).rollback(transaction);
        verifyNoInteractions(emails);
    }

    @ParameterizedTest(name = "locked change exactly due on database clock activates; samePlan={0}")
    @ValueSource(booleans = {false, true})
    void lockedChangeAtDatabaseNowStillActivates(boolean samePlan) {
        var queries = mock(SubscriptionChangeActivationRepository.class);
        var transactions = mock(PlatformTransactionManager.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var transaction = new SimpleTransactionStatus();
        UUID farm = UUID.randomUUID(), changeId = UUID.randomUUID(), subscriptionId = UUID.randomUUID();
        UUID activePlan = UUID.randomUUID(), targetPlan = samePlan ? activePlan : UUID.randomUUID();
        Instant expiresAt = DATABASE_NOW.plus(30, ChronoUnit.DAYS);
        var due = new Change(changeId, farm, targetPlan, DATABASE_NOW, expiresAt, "SCHEDULED");
        when(transactions.getTransaction(any())).thenReturn(transaction);
        when(queries.currentTime()).thenReturn(DATABASE_NOW);
        when(queries.firstDue(50)).thenReturn(List.of(new DueChange(changeId, farm, DATABASE_NOW)));
        when(queries.findChange(changeId)).thenReturn(List.of(due));
        when(queries.lockChange(due)).thenReturn(List.of(due));
        when(queries.lockActive(farm)).thenReturn(List.of(new Active(subscriptionId, activePlan,
                DATABASE_NOW.minus(30, ChronoUnit.DAYS), DATABASE_NOW)));

        new SubscriptionChangeActivationService(queries, transactions, emails).activateDue();

        // A future JVM timestamp is due on this database clock: neither unconditional skip nor
        // comparison with Instant.now() can satisfy these positive controls.
        var order = inOrder(queries, transactions, emails);
        order.verify(queries).lockFarm(farm);
        order.verify(queries).lockChange(due);
        order.verify(queries).currentTime();
        order.verify(queries).lockActive(farm);
        if (samePlan) {
            order.verify(queries).extendActive(Timestamp.from(expiresAt), subscriptionId, null, null);
            verify(queries, never()).expireActive(any(), any());
            verify(queries, never()).insertActive(any(), any(), any(), any(), any(), any(), any());
        } else {
            order.verify(queries).expireActive(Timestamp.from(DATABASE_NOW), subscriptionId);
            order.verify(queries).insertActive(any(UUID.class), eq(farm), eq(targetPlan),
                    eq(Timestamp.from(DATABASE_NOW)), eq(Timestamp.from(expiresAt)), isNull(), isNull());
            verify(queries, never()).extendActive(any(), any(), any(), any());
        }
        order.verify(queries).markApplied(any(Timestamp.class), eq(changeId));
        order.verify(emails).changeApplied(farm, changeId, targetPlan, DATABASE_NOW);
        order.verify(transactions).commit(transaction);
        verify(transactions, never()).rollback(transaction);
    }
}
