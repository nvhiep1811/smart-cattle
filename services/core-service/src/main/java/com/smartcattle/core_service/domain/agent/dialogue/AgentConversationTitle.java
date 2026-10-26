package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

/** Plain-text metadata only; never summarize provider replies or protected tool results. */
final class AgentConversationTitle {
    private static final String DEFAULT_TITLE = "Cuộc trò chuyện";
    private static final int MAX_LENGTH = 120;

    private AgentConversationTitle() { }

    static String display(String title) {
        return title == null ? DEFAULT_TITLE : title;
    }

    static String fromPrompt(String prompt) {
        if (AgentPromptPrivacyPolicy.containsSensitiveData(prompt)) return DEFAULT_TITLE;
        String normalized = normalize(prompt);
        if (normalized.isEmpty() || AgentPromptPrivacyPolicy.containsSensitiveData(normalized)) return DEFAULT_TITLE;
        return normalized.codePointCount(0, normalized.length()) <= MAX_LENGTH ? normalized
                : normalized.substring(0, normalized.offsetByCodePoints(0, MAX_LENGTH));
    }

    static String manual(String title) {
        String normalized = normalize(title);
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > MAX_LENGTH
                || AgentPromptPrivacyPolicy.containsSensitiveData(normalized)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Conversation title must contain 1 to 120 characters and no credentials or payment details");
        }
        return normalized;
    }

    private static String normalize(String text) {
        if (text == null) return "";
        var result = new StringBuilder();
        boolean space = false;
        for (int index = 0; index < text.length();) {
            int point = text.codePointAt(index);
            index += Character.charCount(point);
            if (Character.isWhitespace(point) || Character.isSpaceChar(point) || Character.isISOControl(point)) {
                space = !result.isEmpty();
            } else if (Character.getType(point) != Character.FORMAT) {
                if (space) result.append(' ');
                result.appendCodePoint(point);
                space = false;
            }
        }
        return result.toString();
    }
}
