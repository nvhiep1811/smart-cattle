package com.smartcattle.core_service.domain.agent.dialogue;

import java.util.regex.Pattern;

/** Conservative pre-provider filter; not a substitute for full DLP. */
final class AgentPromptPrivacyPolicy {
    private static final Pattern KEY_VALUE = Pattern.compile(
            "(?iu)\\b[a-z0-9_]*(?:password|secret|token|api[_-]?key|checksum|cvv|cvc|otp)[a-z0-9_]*"
                    + "\\s*[:=]\\s*\\S+|mật\\s*khẩu\\s*[:=]\\s*\\S+");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bbearer\\s+\\S+");
    private static final Pattern CARD_NUMBER = Pattern.compile("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)");
    private static final Pattern CARD_FIELD = Pattern.compile(
            "(?iu)\\b(?:card(?:\\s*number)?|số\\s*thẻ)\\s*[:=]\\s*\\d[\\d -]{12,}");
    private static final Pattern UUID_IDENTIFIER = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final Pattern BANK_ACCOUNT = Pattern.compile(
            "(?iu)(?:account(?:number)?|bankaccount|số\\s*tài\\s*khoản)\\s*[:=]\\s*\\d{6,}");

    private AgentPromptPrivacyPolicy() { }

    static boolean containsSensitiveData(String text) {
        // Numeric UUID groups must not be mistaken for a payment-card number.
        return text != null && (KEY_VALUE.matcher(text).find() || BEARER.matcher(text).find()
                || CARD_FIELD.matcher(text).find()
                || CARD_NUMBER.matcher(UUID_IDENTIFIER.matcher(text).replaceAll(" ")).find()
                || BANK_ACCOUNT.matcher(text).find());
    }
}
