package com.smartcattle.core_service.common.phone;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one place phone numbers are read. People type them as they write them ("0912 345 678", "0912.345.678",
 * "+84 912 345 678", "84912345678"); separators are dropped, then:
 * <ul>
 *   <li>a Vietnamese mobile is 0 + one of 3/5/7/8/9 + 8 digits (10 digits), stored in its national form
 *       {@code 0912345678} — the form a field worker logs in with;</li>
 *   <li>a Vietnamese landline is 0 + 2 + 9 digits (11 digits, area code 02x), national form {@code 02633123456};</li>
 *   <li>a contact number of any country is E.164: + country code + subscriber, 7–15 digits in all
 *       ({@code +84912345678}, {@code +12025550123}); a +84 number must still be a Vietnamese mobile or landline.</li>
 * </ul>
 * The database checks the same shapes (V249), and the web uses the same rules (utils/phone.ts).
 */
public final class PhoneNumbers {
    /** What people put between digits. */
    private static final Pattern SEPARATORS = Pattern.compile("[\\s.()\\-]");
    /** +84 / 84 / 0, then the 9-digit Vietnamese mobile subscriber. */
    private static final Pattern VN_MOBILE = Pattern.compile("(?:\\+84|84|0)([35789][0-9]{8})");
    /** +84 / 84 / 0, then 2 + 9 digits (a landline with its 02x area code). */
    private static final Pattern VN_LANDLINE = Pattern.compile("(?:\\+84|84|0)(2[0-9]{9})");
    /** E.164: +, a country code not starting with 0, 6–14 more digits (7–15 in all). */
    private static final Pattern E164 = Pattern.compile("\\+[1-9][0-9]{6,14}");

    /** National form of a Vietnamese mobile (database check of worker phones). */
    public static final String VN_MOBILE_NATIONAL = "^0[35789][0-9]{8}$";
    /** National form of a Vietnamese mobile or landline (database check of contact phones). */
    public static final String VN_PHONE_NATIONAL = "^0([35789][0-9]{8}|2[0-9]{9})$";

    private PhoneNumbers() { }

    /** What was typed, without separators; null for blank. */
    public static String strip(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return SEPARATORS.matcher(raw.strip()).replaceAll("");
    }

    /** A Vietnamese mobile in national form ("0912345678"), or empty when it is not one. */
    public static Optional<String> vnMobile(String raw) {
        String s = strip(raw);
        if (s == null) return Optional.empty();
        Matcher m = VN_MOBILE.matcher(s);
        return m.matches() ? Optional.of("0" + m.group(1)) : Optional.empty();
    }

    /** A Vietnamese mobile or landline in national form, or empty. */
    public static Optional<String> vnPhone(String raw) {
        Optional<String> mobile = vnMobile(raw);
        if (mobile.isPresent()) return mobile;
        String s = strip(raw);
        if (s == null) return Optional.empty();
        Matcher m = VN_LANDLINE.matcher(s);
        return m.matches() ? Optional.of("0" + m.group(1)) : Optional.empty();
    }

    /**
     * A contact number in E.164. A number typed without "+" is read as Vietnamese (the farm's local form) when
     * {@code assumeVietnam}; a +84 number must be a Vietnamese mobile or landline. Empty when it is none of these.
     */
    public static Optional<String> e164(String raw, boolean assumeVietnam) {
        String s = strip(raw);
        if (s == null) return Optional.empty();
        if (s.startsWith("+84") || (assumeVietnam && !s.startsWith("+")))
            return vnPhone(s).map(national -> "+84" + national.substring(1));
        return E164.matcher(s).matches() ? Optional.of(s) : Optional.empty();
    }

    /** True when what was typed reads as a Vietnamese mobile (a login typed as a phone number). */
    public static boolean looksLikeVnMobile(String raw) {
        return vnMobile(raw).isPresent();
    }
}
