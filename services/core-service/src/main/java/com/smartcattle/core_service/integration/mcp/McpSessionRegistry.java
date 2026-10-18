package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.HttpIdentity;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import io.modelcontextprotocol.spec.McpStreamableServerSession;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/** Node-local, bounded binding of native session IDs. Stores no bearer, user entity or servlet context. */
@Component
@ConditionalOnProperty(name = {"app.mcp.enabled", "app.mcp.session.enabled"}, havingValue = "true")
public final class McpSessionRegistry {
    private static final String NAVIGATION_RELEASE = McpSessionRegistry.class.getName() + ".navigationRelease";
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final McpSessionProperties properties;
    private final McpGrantAccessService access;
    private final Clock clock;
    private final Semaphore streams;
    private final AtomicBoolean closing = new AtomicBoolean();

    public McpSessionRegistry(McpSessionProperties properties, McpGrantAccessService access,
            @Qualifier("mcpUtcClock") Clock clock) {
        this.properties = properties; this.access = access; this.clock = clock;
        this.streams = new Semaphore(properties.maxStreams());
    }

    private static final class Entry {
        final McpStreamableServerSession session;
        final HttpIdentity identity;
        final Instant deadline;
        final Semaphore requests = new Semaphore(4);
        final AtomicBoolean listening = new AtomicBoolean();
        volatile Instant lastSeen;
        Entry(McpStreamableServerSession session, HttpIdentity identity, Instant deadline, Instant now) {
            this.session = session; this.identity = identity; this.deadline = deadline; this.lastSeen = now;
        }
    }

    public void register(McpStreamableServerSession session, HttpIdentity identity) {
        try {
            var authorized = access.authorize(identity.binding());
            Instant tokenExpiry = identity.binding().expiresAt(), grantExpiry = authorized.grantExpiresAt();
            if (tokenExpiry == null || grantExpiry == null || !identity.context().equals(authorized.context()))
                throw new AppException(ErrorCode.UNAUTHORIZED);
            Instant now = clock.instant(), deadline = now.plus(properties.absoluteTtl());
            if (tokenExpiry.isBefore(deadline)) deadline = tokenExpiry;
            if (grantExpiry.isBefore(deadline)) deadline = grantExpiry;
            if (!deadline.isAfter(now)) throw new AppException(ErrorCode.UNAUTHORIZED);
            synchronized (entries) {
                if (closing.get() || entries.size() >= properties.maxSessions()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
                if (entries.putIfAbsent(session.getId(), new Entry(session, identity, deadline, now)) != null)
                    throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            }
        } catch (RuntimeException denied) { closeNative(session); throw denied; }
    }

    public void discard(String id) {
        if (id == null) return;
        Entry entry = entries.remove(id);
        if (entry != null) closeNative(entry.session);
    }

    private boolean matches(Entry entry, HttpIdentity identity) {
        var original = entry.identity.binding(); var current = identity.binding();
        return original.grantId().equals(current.grantId()) && original.subject().equals(current.subject())
                && original.clientId().equals(current.clientId()) && original.scopes().equals(current.scopes())
                && original.userTokenVersion() == current.userTokenVersion() && entry.identity.context().equals(identity.context());
    }

    /** Called only after fresh bearer + current grant/farm/client authorization on every HTTP verb/reply. */
    public void filter(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
            HttpIdentity identity, JsonMapper json) throws IOException, ServletException {
        String id = null; Entry entry = null;
        try {
            var headers = Collections.list(request.getHeaders("MCP-Session-Id"));
            if (headers.size() > 1) throw new AppException(ErrorCode.INVALID_INPUT);
            if (!headers.isEmpty()) {
                id = headers.getFirst();
                if (id == null || !id.matches("[A-Za-z0-9_-]{8,128}")) throw new AppException(ErrorCode.INVALID_INPUT);
                entry = entries.get(id);
                // A stolen valid ID and an unknown/wrong-node ID intentionally have the same response.
                if (entry == null || !matches(entry, identity)) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
                if (!entry.deadline.isAfter(clock.instant())) {
                    discard(id); throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
                }
            }
            if (closing.get() || !streams.tryAcquire()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        } catch (AppException denied) { reject(response, denied.getErrorCode(), json); return; }

        final String sessionId = id; final Entry selected = entry;
        boolean local = selected == null || selected.requests.tryAcquire();
        boolean get = "GET".equals(request.getMethod());
        boolean listening = local && (!get || selected == null || selected.listening.compareAndSet(false, true));
        if (!local || !listening) {
            if (local && selected != null) selected.requests.release();
            streams.release(); reject(response, ErrorCode.SERVICE_UNAVAILABLE, json); return;
        }
        if (selected != null) selected.lastSeen = clock.instant();
        var released = new AtomicBoolean();
        Runnable release = () -> {
            if (!released.compareAndSet(false, true)) return;
            streams.release();
            if (selected != null) { selected.requests.release(); if (get) { selected.listening.set(false); discard(sessionId); } }
        };
        if (selected != null && "POST".equals(request.getMethod())) request.setAttribute(NAVIGATION_RELEASE, release);
        boolean async = false;
        try {
            chain.doFilter(request, response);
            if (request.isAsyncStarted()) {
                try {
                    request.getAsyncContext().addListener(new AsyncListener() {
                        @Override public void onComplete(AsyncEvent event) { release.run(); }
                        @Override public void onTimeout(AsyncEvent event) { release.run(); }
                        @Override public void onError(AsyncEvent event) { release.run(); }
                        @Override public void onStartAsync(AsyncEvent event) { event.getAsyncContext().addListener(this); }
                    });
                    async = true;
                } catch (IllegalStateException completed) { release.run(); }
            }
        } finally {
            if (!async) release.run();
            if ("DELETE".equals(request.getMethod())) discard(sessionId);
        }
    }

    /** Only after separate bounded popup admission; leave HTTP capacity available for native SDK replies. */
    public void parkNavigation(RequestAttributes attributes) {
        if (!(attributes instanceof ServletRequestAttributes servlet)
                || !(servlet.getRequest().getAttribute(NAVIGATION_RELEASE) instanceof Runnable release))
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        release.run(); // Idempotent with completion/error/disconnect; does not remove authentication or session binding.
    }

    @Scheduled(fixedDelayString = "PT5S", initialDelayString = "PT5S")
    public void sweep() {
        Instant now = clock.instant();
        entries.forEach((id, entry) -> {
            boolean expired = !entry.deadline.isAfter(now)
                    || entry.requests.availablePermits() == 4 && !entry.lastSeen.plus(properties.idleTimeout()).isAfter(now);
            if (!expired) {
                try { expired = !access.authorize(entry.identity.binding()).context().equals(entry.identity.context()); }
                catch (RuntimeException unavailableOrRevoked) { expired = true; }
            }
            if (expired && entries.remove(id, entry)) closeNative(entry.session);
        });
    }

    private void closeNative(McpStreamableServerSession session) {
        session.closeGracefully().timeout(Duration.ofSeconds(1)).onErrorComplete().subscribe();
    }
    private void reject(HttpServletResponse response, ErrorCode code, JsonMapper json) throws IOException {
        response.setStatus(code.getHttpStatus().value()); response.setContentType("application/json");
        response.getOutputStream().write(json.writeValueAsBytes(ApiResponse.error(code)));
    }
    @PreDestroy public void close() {
        closing.set(true); entries.keySet().forEach(this::discard);
    }
}
