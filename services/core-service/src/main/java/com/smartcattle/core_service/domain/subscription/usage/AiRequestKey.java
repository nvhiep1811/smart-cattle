package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.YearMonth;
import java.time.DateTimeException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

public record AiRequestKey(YearMonth month, UUID id) {
    private static final Pattern FORMAT = Pattern.compile(
            "[0-9]{4}-[0-9]{2}:[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}");

    public static AiRequestKey parse(String value) {
        if (value == null || !FORMAT.matcher(value).matches()) throw new AppException(ErrorCode.INVALID_INPUT);
        try {
            YearMonth month = YearMonth.parse(value.substring(0, 7));
            if (month.getYear() == 0) throw new IllegalArgumentException();
            return new AiRequestKey(month, UUID.fromString(value.substring(8)));
        } catch (IllegalArgumentException | DateTimeException failure) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
    }

    public String value() { return month + ":" + id.toString().toLowerCase(Locale.ROOT); }
}
