package com.smartcattle.core_service.domain.agent.dialogue;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Synchronous Agent requests only. Never use the request reference as a metric tag. */
@Component
@RequiredArgsConstructor
@Slf4j
final class AgentTurnTelemetry extends OncePerRequestFilter {
    private static final Pattern TURN = Pattern.compile("/agent/conversations/[^/]+/(?:messages|(?:delegated-)?action-drafts)$");
    private static final ThreadLocal<Sample> ACTIVE = new ThreadLocal<>();
    private final MeterRegistry meters;

    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || !TURN.matcher(request.getRequestURI()).find();
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ref = reference(request.getHeader("Idempotency-Key"));
        if (ref != null) {
            response.setHeader("X-Agent-Reference", ref);
            MDC.put("agentRef", ref);
        }
        Sample sample = new Sample(meters, request.getRequestURI().endsWith("/messages") ? "ask" : "act");
        ACTIVE.set(sample);
        boolean completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            ACTIVE.remove();
            MDC.remove("agentRef");
            String outcome = !completed || response.getStatus() >= 400 ? "error" : sample.fallback ? "fallback" : "ok";
            sample.next("end");
            long elapsed = System.nanoTime() - sample.start;
            Timer.builder("smartcattle.agent.turn").tags("mode", sample.mode, "outcome", outcome)
                    .publishPercentileHistogram().register(meters).record(elapsed, TimeUnit.NANOSECONDS);
            log.info("Agent ref={} mode={} outcome={} status={} elapsedMs={}", ref, sample.mode, outcome,
                    response.getStatus(), TimeUnit.NANOSECONDS.toMillis(elapsed));
        }
    }

    private static String reference(String key) {
        if (key == null || key.isBlank()) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static void phase(String name) {
        Sample sample = ACTIVE.get();
        if (sample != null) sample.next(name);
    }

    static void fallback() {
        Sample sample = ACTIVE.get();
        if (sample != null) sample.fallback = true;
    }

    @RequiredArgsConstructor
    private static final class Sample {
        final MeterRegistry meters;
        final String mode;
        final long start = System.nanoTime();
        long since = start;
        String phase = "admission";
        boolean fallback;

        void next(String name) {
            long now = System.nanoTime();
            meters.timer("smartcattle.agent.phase", "mode", mode, "phase", phase)
                    .record(now - since, TimeUnit.NANOSECONDS);
            since = now;
            phase = name;
        }
    }
}
