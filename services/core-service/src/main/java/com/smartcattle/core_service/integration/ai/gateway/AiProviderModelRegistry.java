package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Hard bounded, lease-owned models; closed entries cannot invalidate physical in-flight calls. */
public final class AiProviderModelRegistry implements ProviderCall, AutoCloseable {
    public interface Model extends AutoCloseable {
        GenerationOutput call(Route route, GenerationRequest request);
        @Override void close();
    }
    private record Key(Route route, CredentialRef credential) { }
    private final class Entry {
        private final Model model;
        private final EnumMap<Capability, CircuitBreaker> circuits = new EnumMap<>(Capability.class);
        private Instant lastUsed = clock.instant(), openedAt;
        private int leases;
        private boolean retiring;
        private Entry(Model model) { this.model = model; }
        private CircuitBreaker circuit(Capability cap) {
            synchronized (AiProviderModelRegistry.this) {
                return circuits.computeIfAbsent(cap, ignored -> cooldowns.newCircuit("farm-ai-" + cap.name()));
            }
        }
        private boolean evictable() {
            return leases == 0 && circuits.values().stream().noneMatch(circuit -> circuit.getState() == CircuitBreaker.State.HALF_OPEN
                    || circuit.getState() == CircuitBreaker.State.OPEN && (openedAt == null || clock.instant().isBefore(openedAt.plusSeconds(30))));
        }
    }
    public final class Lease implements AutoCloseable {
        private final AiInvocationContext context;
        private final AiRoutePlan.Attempt attempt;
        private final Entry entry;
        private final AtomicBoolean released = new AtomicBoolean();
        private Lease(AiInvocationContext context, AiRoutePlan.Attempt attempt, Entry entry) { this.context = context; this.attempt = attempt; this.entry = entry; }
        public GenerationOutput call(GenerationRequest request) {
            return callBefore(request, Long.MAX_VALUE);
        }
        private GenerationOutput callBefore(GenerationRequest request, long deadlineNanos) {
            if (released.get() || shutdown) throw busy();
            validate.accept(context, attempt.credential());
            if (System.nanoTime() >= deadlineNanos || Thread.currentThread().isInterrupted())
                throw new GatewayAttemptFailure(FailureKind.TIMEOUT, AiFailureEvidence.NO_DISPATCH);
            return entry.model.call(attempt.route(), request);
        }
        @Override public void close() {
            if (!released.compareAndSet(false, true)) return;
            synchronized (AiProviderModelRegistry.this) {
                entry.leases--; entry.lastUsed = clock.instant();
                if (entry.retiring && entry.leases == 0) { retired.remove(entry); dispose(entry); }
            }
        }
    }
    private final BiFunction<AiInvocationContext, AiRoutePlan.Attempt, Model> loader;
    private final BiConsumer<AiInvocationContext, CredentialRef> validate;
    private final Clock clock;
    private final CircuitCooldowns cooldowns;
    private final int capacity;
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, .75f, true);
    private final Set<Entry> retired = new HashSet<>();
    private volatile boolean shutdown;
    private final SpringAiProviderModels legacy;
    public AiProviderModelRegistry(AiCredentialResolver credentials, SpringAiProviderModels legacy) {
        this(credentials, legacy, null);
    }
    // Endpoint overrides: tests, and the dev-only allowlisted OpenAI relay (OpenAiEndpointOverride); never user input.
    AiProviderModelRegistry(AiCredentialResolver credentials, SpringAiProviderModels legacy, Map<Provider, String> endpoints) {
        this((context, attempt) -> {
            try (var secret = credentials.requireSecret(context, attempt.credential())) {
                String value = secret.value();
                var models = endpoints == null
                        ? new SpringAiProviderModels(provider -> value, List.of(attempt.route()))
                        : new SpringAiProviderModels(provider -> value, List.of(attempt.route()), endpoints);
                return new Model() {
                    @Override public GenerationOutput call(Route route, GenerationRequest request) { return models.call(route, request); }
                    @Override public void close() { models.close(); }
                };
            }
        }, credentials::requireAllowed, Clock.systemUTC(), 128, legacy);
    }
    AiProviderModelRegistry(BiFunction<AiInvocationContext, AiRoutePlan.Attempt, Model> loader,
                            BiConsumer<AiInvocationContext, CredentialRef> validate, Clock clock, int capacity) {
        this(loader, validate, clock, capacity, null);
    }
    private AiProviderModelRegistry(BiFunction<AiInvocationContext, AiRoutePlan.Attempt, Model> loader,
                                    BiConsumer<AiInvocationContext, CredentialRef> validate, Clock clock, int capacity, SpringAiProviderModels legacy) {
        if (capacity < 1 || capacity > 128) throw new IllegalArgumentException("Invalid AI model registry capacity");
        this.loader = loader; this.validate = validate; this.clock = clock; this.cooldowns = new CircuitCooldowns(clock);
        this.capacity = capacity; this.legacy = legacy;
    }
    public Lease acquire(AiInvocationContext context, AiRoutePlan.Attempt attempt) {
        if (shutdown) throw busy();
        validate.accept(context, attempt.credential());
        synchronized (this) {
            if (shutdown) throw busy();
            var iterator = entries.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next().getValue();
                if (!clock.instant().isBefore(entry.lastUsed.plusSeconds(300))) { iterator.remove(); retire(entry); }
            }
            Key key = new Key(attempt.route(), attempt.credential());
            Entry entry = entries.get(key);
            if (entry == null) {
                if (entries.size() + retired.size() >= capacity) {
                    var candidate = entries.entrySet().iterator();
                    while (candidate.hasNext()) {
                        var old = candidate.next().getValue();
                        if (old.evictable()) { candidate.remove(); retire(old); break; }
                    }
                }
                if (entries.size() + retired.size() >= capacity) throw busy();
                entry = new Entry(loader.apply(context, attempt)); entries.put(key, entry);
            }
            entry.leases++; entry.lastUsed = clock.instant();
            return new Lease(context, attempt, entry);
        }
    }
    private void retire(Entry entry) {
        entry.retiring = true;
        if (entry.leases == 0) dispose(entry); else retired.add(entry);
    }
    private void dispose(Entry entry) {
        entry.circuits.values().forEach(cooldowns::untrack);
        entry.model.close();
    }
    @Override public GenerationOutput call(Route route, GenerationRequest request) {
        if (legacy == null) throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH);
        return legacy.call(route, request);
    }
    @Override public PreparedCall prepare(AiInvocationContext context, AiRoutePlan.Attempt attempt, GenerationRequest request) {
        if (context == null) return ProviderCall.super.prepare(null, attempt, request);
        var lease = acquire(context, attempt);
        CircuitBreaker circuit = attempt.credential().source() == CredentialSource.FARM ? lease.entry.circuit(request.capability()) : null;
        try { if (circuit != null) circuit.acquirePermission(); }
        catch (CallNotPermittedException unavailable) {
            Integer retryAfter = cooldowns.remainingOpenSeconds(circuit);
            lease.close();
            throw new GatewayAttemptFailure(FailureKind.CIRCUIT, AiFailureEvidence.NO_DISPATCH, retryAfter);
        }
        long started = System.nanoTime(); var recorded = new AtomicBoolean();
        return new PreparedCall() {
            @Override public GenerationOutput call() { return lease.call(request); }
            @Override public GenerationOutput callBefore(long deadlineNanos) { return lease.callBefore(request, deadlineNanos); }
            @Override public void outcome(RuntimeException failure) {
                if (circuit == null || !recorded.compareAndSet(false, true)) return;
                if (failure == null) circuit.onSuccess(System.nanoTime() - started, TimeUnit.NANOSECONDS);
                else if (failure instanceof GatewayAttemptFailure failed && failed.kind().allowsFallback()) {
                    circuit.onError(System.nanoTime() - started, TimeUnit.NANOSECONDS, failure);
                    synchronized (AiProviderModelRegistry.this) { if (circuit.getState() == CircuitBreaker.State.OPEN) lease.entry.openedAt = clock.instant(); }
                } else circuit.releasePermission();
            }
            @Override public void close() { lease.close(); }
        };
    }
    private static GatewayAttemptFailure busy() { return new GatewayAttemptFailure(FailureKind.BUSY, AiFailureEvidence.NO_DISPATCH); }
    @Override public synchronized void close() {
        if (shutdown) return;
        shutdown = true;
        for (Entry entry : new ArrayList<>(entries.values())) retire(entry);
        entries.clear();
        cooldowns.clear();
    }
}
