package com.smartcattle.core_service.domain.operations.work;

import org.junit.jupiter.api.Test;
import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class WorkTimeRulesTest {
    private Class<?> type(String name) {
        try { return Class.forName("com.smartcattle.core_service.domain.operations.work." + name); }
        catch (ClassNotFoundException exception) { throw new AssertionError("Missing approved time-rule implementation", exception); }
    }
    private Object window(String start, String end) {
        try { return type("WorkTimeDtos$Window").getConstructor(LocalDateTime.class, LocalDateTime.class)
                .newInstance(LocalDateTime.parse(start), LocalDateTime.parse(end)); }
        catch (InvocationTargetException exception) { throw (RuntimeException) exception.getCause(); }
        catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }
    private Object rule(String first, String last, String at, int duration, boolean daily) {
        try { return type("WorkTimeDtos$Rule").getConstructor(LocalDate.class, LocalDate.class, LocalTime.class, int.class, boolean.class)
                .newInstance(LocalDate.parse(first), last == null ? null : LocalDate.parse(last), LocalTime.parse(at), duration, daily); }
        catch (InvocationTargetException exception) { throw (RuntimeException) exception.getCause(); }
        catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }
    private Object invoke(String method, String argumentType, Object first, Object second) {
        try { return type("WorkTimeRules").getMethod(method, type(argumentType), type(argumentType)).invoke(null, first, second); }
        catch (InvocationTargetException exception) { throw (RuntimeException) exception.getCause(); }
        catch (ReflectiveOperationException exception) { throw new AssertionError(exception); }
    }
    @Test void adjacentIntervalsDoNotOverlap() {
        Object a = window("2026-10-10T10:00", "2026-10-10T11:00");
        assertThat(invoke("overlaps", "WorkTimeDtos$Window", a, window("2026-10-10T11:00", "2026-10-10T12:00"))).isEqualTo(false);
        assertThat(invoke("overlaps", "WorkTimeDtos$Window", a, window("2026-10-10T10:30", "2026-10-10T11:30"))).isEqualTo(true);
        assertThat(invoke("overlaps", "WorkTimeDtos$Window", a, window("2026-10-10T09:00", "2026-10-10T12:00"))).isEqualTo(true);
    }
    @Test void overnightRecurrenceIntersectsPreviousDay() {
        Object a = rule("2026-10-10", "2026-10-10", "23:30", 90, false);
        assertThat(invoke("intersects", "WorkTimeDtos$Rule", a, rule("2026-10-11", "2026-10-11", "00:30", 30, false))).isEqualTo(true);
        assertThat(invoke("intersects", "WorkTimeDtos$Rule", a, rule("2026-10-11", "2026-10-11", "01:00", 30, false))).isEqualTo(false);
    }
    @Test void unboundedDailyRulesFinishWithoutExpansion() {
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            Object a = rule("2026-01-01", null, "08:00", 60, true);
            assertThat(invoke("intersects", "WorkTimeDtos$Rule", a, rule("2090-01-01", null, "08:30", 30, true))).isEqualTo(true);
            assertThat(invoke("intersects", "WorkTimeDtos$Rule", a, rule("2090-01-01", null, "09:00", 30, true))).isEqualTo(false);
            assertThat(invoke("intersects", "WorkTimeDtos$Rule", rule("2026-01-01", "2026-01-02", "08:00", 60, true),
                    rule("2026-01-03", null, "08:00", 60, true))).isEqualTo(false);
        });
    }
    @Test void positiveFiniteBoundsOnly() {
        assertThatThrownBy(() -> window("2026-10-10T10:00", "2026-10-10T10:00")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> window("2026-10-10T10:00", "2026-10-11T10:01")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> window("2026-10-10T10:00:00.000000001", "2026-10-10T11:00")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rule("2026-10-10", "2026-10-10", "10:00", 0, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rule("2026-10-10", null, "10:00", 30, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rule("2026-10-10", "2026-10-09", "10:00", 30, true)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void suggestionChecksFullDurationAndSearchBoundary() throws Exception {
        Object requested = window("2026-10-10T10:00", "2026-10-10T11:00");
        var method = type("WorkTimeRules").getMethod("firstFree", type("WorkTimeDtos$Window"), LocalDateTime.class, List.class);
        Object result = method.invoke(null, requested, LocalDateTime.parse("2026-10-10T13:00"), List.of(
                window("2026-10-10T10:30", "2026-10-10T11:00"), window("2026-10-10T11:30", "2026-10-10T12:00")));
        Object suggested = ((Optional<?>) result).orElseThrow();
        assertThat(suggested.getClass().getMethod("startsAt").invoke(suggested)).isEqualTo(LocalDateTime.parse("2026-10-10T12:00"));
        assertThat(method.invoke(null, requested, LocalDateTime.parse("2026-10-10T12:59"), List.of(
                window("2026-10-10T10:00", "2026-10-10T12:00")))).isEqualTo(Optional.empty());
    }
}
