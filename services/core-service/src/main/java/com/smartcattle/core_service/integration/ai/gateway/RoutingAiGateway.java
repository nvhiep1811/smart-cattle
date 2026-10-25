package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** At most one call per configured route. A timed-out physical call retains its bulkhead slot. */
public final class RoutingAiGateway implements AiGateway, AutoCloseable {
    private record Key(Capability capability, Provider provider) { }
    private record Guard(Bulkhead bulkhead, CircuitBreaker circuit) { }
    private record LogicalOutcome(RuntimeException failure) { }
    private final Map<Capability, List<Route>> routes;
    private final Duration overallTimeout;
    private final boolean failover;
    private final ProviderCall provider;
    private final AiAttemptObserver observer;
    private final Map<Key, Guard> guards = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    public RoutingAiGateway(Map<Capability, List<Route>> routes, Duration overallTimeout, boolean failover,
                            ProviderCall provider, AiAttemptObserver observer) {
        if (overallTimeout == null || overallTimeout.isZero() || overallTimeout.isNegative()
                || overallTimeout.compareTo(Duration.ofSeconds(60)) > 0) throw new IllegalArgumentException("Invalid AI deadline");
        this.routes = new EnumMap<>(Capability.class);
        this.observer = Objects.requireNonNull(observer);
        routes.forEach((capability, entries) -> {
            if (entries == null || entries.isEmpty() || entries.size() > 4
                    || entries.stream().map(Route::provider).distinct().count() != entries.size()) {
                throw new IllegalArgumentException("Invalid ordered AI routes");
            }
            this.routes.put(capability, List.copyOf(entries));
            for (Route route : entries) {
                Guard configuredGuard = guard(capability, route);
                guards.put(new Key(capability, route.provider()), configuredGuard);
                try { this.observer.circuit(capability, route, () -> switch (configuredGuard.circuit().getState()) {
                    case CLOSED -> 0; case OPEN -> 1; case HALF_OPEN -> 2;
                    case DISABLED -> 3; case FORCED_OPEN -> 4; case METRICS_ONLY -> 5;
                }); } catch (RuntimeException ignored) { /* Telemetry never controls admission. */ }
            }
        });
        this.overallTimeout = overallTimeout;
        this.failover = failover;
        this.provider = Objects.requireNonNull(provider);
    }

    @Override public <T> T generate(GenerationRequest request, Function<GenerationOutput, T> decode) {
        return generate(null, request, decode);
    }
    @Override public <T> T generate(AiInvocationContext context, GenerationRequest request, Function<GenerationOutput,T> decode) {
        validate(request);
        Objects.requireNonNull(decode);
        List<AiRoutePlan.Attempt> ordered = new AiRoutePlan(routes).plan(context, request.capability());
        if (ordered == null || ordered.isEmpty()) throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH);
        long deadline = System.nanoTime() + overallTimeout.toNanos();
        AiFailureEvidence evidence = AiFailureEvidence.NO_DISPATCH;
        int routeIndex = 0;
        for (var selected : failover ? ordered : ordered.subList(0, 1)) {
            Route route = selected.route();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0 || Thread.currentThread().isInterrupted()) break;
            if (routeIndex++ > 0) {
                try { if (context == null) observer.fallback(request.capability(), route); else observer.fallback(selected.credential().source(), request.capability(), route); }
                catch (RuntimeException ignored) { /* Telemetry never controls routing. */ }
            }
            long started = System.nanoTime();
            AtomicReference<GenerationOutput> output = new AtomicReference<>();
            String outcome = "INTERNAL";
            try {
                T result = attempt(context, selected, request, Duration.ofNanos(Math.min(remaining, route.timeout().toNanos())), decode, output);
                outcome = "SUCCESS";
                return result;
            } catch (GatewayAttemptFailure error) {
                evidence = merge(evidence, error.evidence());
                outcome = error.kind().name();
                if (!error.kind().allowsFallback()) throw failure(evidence);
            } catch (AiProviderFailure error) {
                throw new AiProviderFailure(error.getErrorCode(), "AI request unavailable", merge(evidence,
                        merge(error.evidence(), output.get() == null
                                ? AiFailureEvidence.NO_DISPATCH : AiFailureEvidence.COMPLETE_NO_RESULT)));
            } catch (AppException error) {
                // Authorization/business validation is never a provider fallback condition.
                if (context != null) throw error;
                throw new AiProviderFailure(error.getErrorCode(), "AI request unavailable",
                        output.get() == null ? evidence : merge(evidence, AiFailureEvidence.COMPLETE_NO_RESULT));
            } catch (RuntimeException error) {
                throw failure(merge(evidence, AiFailureEvidence.UNKNOWN));
            } finally {
                try {
                    if (context == null) observer.record(request.capability(), route, System.nanoTime() - started, outcome, output.get());
                    else observer.record(selected.credential().source(), request.capability(), route, System.nanoTime() - started, outcome, output.get());
                }
                catch (RuntimeException ignored) { /* Observability cannot change business outcomes. */ }
            }
        }
        throw failure(evidence);
    }

    private <T> T attempt(AiInvocationContext context, AiRoutePlan.Attempt selected, GenerationRequest request, Duration budget,
                          Function<GenerationOutput, T> decode, AtomicReference<GenerationOutput> output) {
        Route route = selected.route();
        boolean platform = selected.credential().source() == CredentialSource.PLATFORM;
        Guard guard = guards.get(new Key(request.capability(), route.provider()));
        if (!guard.bulkhead().tryAcquirePermission()) throw new GatewayAttemptFailure(FailureKind.BUSY, AiFailureEvidence.NO_DISPATCH);
        try { if (platform) guard.circuit().acquirePermission(); }
        catch (CallNotPermittedException error) {
            guard.bulkhead().onComplete();
            throw new GatewayAttemptFailure(FailureKind.CIRCUIT, AiFailureEvidence.NO_DISPATCH);
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        long started = System.nanoTime();
        long physicalDeadline = started + budget.toNanos();
        var prepared = new AtomicReference<PreparedCall>();
        var logical = new AtomicReference<LogicalOutcome>();
        try {
            workers.execute(() -> {
                PreparedCall call = null;
                try {
                    call = provider.prepare(context, selected, request); prepared.set(call);
                    var finished = logical.get();
                    if (finished != null) call.outcome(finished.failure());
                    if (finished != null || System.nanoTime() >= physicalDeadline)
                        throw new GatewayAttemptFailure(FailureKind.TIMEOUT, AiFailureEvidence.NO_DISPATCH);
                    try { if (context == null) observer.dispatched(request.capability(), route); else observer.dispatched(selected.credential().source(), request.capability(), route); }
                    catch (RuntimeException ignored) { /* Telemetry never controls provider dispatch. */ }
                    GenerationOutput result = Objects.requireNonNull(call.callBefore(physicalDeadline));
                    output.set(result);
                    future.complete(Objects.requireNonNull(decode.apply(result)));
                } catch (RuntimeException error) {
                    future.completeExceptionally(error);
                } finally {
                    try { if (call != null) call.close(); } finally { guard.bulkhead().onComplete(); }
                }
            });
        } catch (RejectedExecutionException error) {
            if (platform) guard.circuit().releasePermission(); guard.bulkhead().onComplete();
            throw new GatewayAttemptFailure(FailureKind.BUSY, AiFailureEvidence.NO_DISPATCH);
        }
        RuntimeException failure = null;
        try {
            T result = TimeLimiter.of(TimeLimiterConfig.custom().timeoutDuration(budget).cancelRunningFuture(false).build())
                    .executeFutureSupplier(() -> future);
            if (platform) guard.circuit().onSuccess(System.nanoTime() - started, TimeUnit.NANOSECONDS);
            return result;
        } catch (TimeoutException error) {
            failure = new GatewayAttemptFailure(FailureKind.TIMEOUT, AiFailureEvidence.UNKNOWN); throw recordFailure(guard, started, failure, platform);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            failure = new GatewayAttemptFailure(FailureKind.TIMEOUT, AiFailureEvidence.UNKNOWN); throw recordFailure(guard, started, failure, platform);
        } catch (AiProviderFailure error) {
            failure = error; throw recordFailure(guard, started, error, platform);
        } catch (AppException error) {
            failure = error; throw recordFailure(guard, started, error, platform);
        } catch (RuntimeException error) {
            failure = new GatewayAttemptFailure(FailureKind.INTERNAL, AiFailureEvidence.UNKNOWN); throw recordFailure(guard, started, failure, platform);
        } catch (Exception error) {
            failure = new GatewayAttemptFailure(FailureKind.INTERNAL, AiFailureEvidence.UNKNOWN); throw recordFailure(guard, started, failure, platform);
        } finally {
            logical.set(new LogicalOutcome(failure));
            var call = prepared.get();
            if (call != null) call.outcome(failure);
        }
    }

    private static <E extends RuntimeException> E recordFailure(Guard guard, long started, E failure, boolean platform) {
        // Exactly one logical outcome. Physical late completion cannot reset this circuit result.
        if (platform) guard.circuit().onError(System.nanoTime() - started, TimeUnit.NANOSECONDS, failure);
        return failure;
    }

    private static Guard guard(Capability capability, Route route) {
        String name = "ai-" + route.provider().name() + "-" + capability.name();
        return new Guard(Bulkhead.of(name, BulkheadConfig.custom().maxConcurrentCalls(route.maxConcurrentCalls())
                .maxWaitDuration(Duration.ZERO).build()), CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                .slidingWindowSize(10).minimumNumberOfCalls(5).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30)).permittedNumberOfCallsInHalfOpenState(1)
                .recordException(error -> error instanceof GatewayAttemptFailure failure
                        && failure.kind().allowsFallback()).build()));
    }
    private static void validate(GenerationRequest request) {
        if (request == null || request.capability() == null || request.system() == null || request.system().isBlank()
                || request.system().length() > 16000 || request.user() == null || request.user().isBlank()
                || request.user().length() > 24000 || request.user().indexOf('\0') >= 0
                || request.functions().size() > 11 || (request.outputSchema() != null && request.outputSchema().length() > 32000)) {
            throw new GatewayAttemptFailure(FailureKind.INVALID_INPUT, AiFailureEvidence.NO_DISPATCH);
        }
    }
    private static AiFailureEvidence merge(AiFailureEvidence left, AiFailureEvidence right) {
        if (left == AiFailureEvidence.UNKNOWN || right == AiFailureEvidence.UNKNOWN) return AiFailureEvidence.UNKNOWN;
        if (left == AiFailureEvidence.COMPLETE_NO_RESULT || right == AiFailureEvidence.COMPLETE_NO_RESULT) return AiFailureEvidence.COMPLETE_NO_RESULT;
        return AiFailureEvidence.NO_DISPATCH;
    }
    private static AiProviderFailure failure(AiFailureEvidence evidence) {
        return new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "AI request unavailable", evidence);
    }
    @Override public void close() { workers.shutdownNow(); }
}
