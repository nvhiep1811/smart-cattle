package com.smartcattle.core_service.domain.operations.shared;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * A cow's skin set (V200, V201), the same at its intake and in every "Cập nhật thông số": a plain photo of each side of
 * the whole cow (Trái, Trước, Phải, Sau) and two AI scans of its skin up close. A close-up the AI suspects of LSD (at
 * any confidence) is placed: pinned on the photo of the side it was taken on, at x, y as fractions of that photo (0 at
 * its left and top), after the AI has read it. One it reads healthy is a sign of health and is not placed. The one
 * place its rules are written; the tables hold the shape of each photo.
 */
public final class SkinSet {
    public static final List<String> SIDES = List.of("LEFT", "FRONT", "RIGHT", "REAR");
    public static final int CLOSE_UPS = 2;
    public static final int PHOTOS = SIDES.size() + CLOSE_UPS;

    /** Where a close-up was taken: on the photo of its side, at x, y. */
    public record Pin(String side, BigDecimal x, BigDecimal y) { }

    /** A close-up as the set reads it: what the AI said (LSD, HEALTHY) and where it was placed, if it was. */
    public record CloseUp(String label, Pin pin) { }

    /** A close-up the AI suspects is placed on the cow; one it reads healthy is not. */
    public static boolean placed(String label) {
        return "LSD".equals(label);
    }

    private SkinSet() { }

    /** A side as sent (any case), or 400. */
    public static String side(String raw) {
        String side = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        if (!SIDES.contains(side)) throw invalid("A side is LEFT, FRONT, RIGHT or REAR");
        return side;
    }

    /** A close-up's pin as sent, to three decimals, or 400. */
    public static Pin pin(String side, BigDecimal x, BigDecimal y) {
        String s = side(side);
        if (x == null || y == null) throw invalid("Pin the close-up on the photo of its side");
        if (x.signum() < 0 || x.compareTo(BigDecimal.ONE) > 0 || y.signum() < 0 || y.compareTo(BigDecimal.ONE) > 0)
            throw invalid("A pin lies on the photo: x and y between 0 and 1");
        return new Pin(s, x.setScale(3, RoundingMode.HALF_UP), y.setScale(3, RoundingMode.HALF_UP));
    }

    /** A side photo may be added while its side has none. */
    public static void roomForSide(String side, Collection<String> photographed) {
        if (photographed.contains(side)) throw new AppException(ErrorCode.CONFLICT, "This side is photographed: take that photo off first");
    }

    /** A close-up may be added while the set has fewer than two. */
    public static void roomForCloseUp(int closeUps) {
        if (closeUps >= CLOSE_UPS) throw new AppException(ErrorCode.CONFLICT, "A cow has two close-ups: take one off first");
    }

    /** A close-up the AI suspects is placed on a side already photographed; one it reads healthy is not placed. */
    public static void place(String label, Pin pin, Collection<String> photographed) {
        if (!placed(label)) throw new AppException(ErrorCode.CONFLICT, "A close-up the AI reads healthy is not placed");
        if (!photographed.contains(pin.side())) throw invalid("Photograph that side of the cow before placing a close-up on it");
    }

    /** A side photo may be taken off while no close-up is pinned on it. */
    public static void canTakeOffSide(String side, Collection<String> closeUpSides) {
        if (closeUpSides.contains(side)) throw new AppException(ErrorCode.CONFLICT, "Take off the close-ups on this side first");
    }

    /**
     * Whether the set is whole: every side photographed once, two close-ups, each the AI suspects placed on a photographed
     * side, none it reads healthy placed.
     */
    public static boolean complete(Collection<String> photographed, List<CloseUp> closeUps) {
        return allSides(photographed) && closeUps.size() == CLOSE_UPS
                && closeUps.stream().allMatch(c -> placed(c.label())
                        ? c.pin() != null && photographed.contains(c.pin().side())
                        : c.pin() == null);
    }

    /** Every side photographed, once. */
    public static boolean allSides(Collection<String> photographed) {
        return photographed.containsAll(SIDES) && photographed.size() == SIDES.size();
    }

    private static AppException invalid(String message) {
        return new AppException(ErrorCode.INVALID_INPUT, message);
    }
}
