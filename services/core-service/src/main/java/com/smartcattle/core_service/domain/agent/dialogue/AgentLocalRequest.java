package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.advice.FcrAdvice;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Whole-turn intents only. Extra dates, names and constraints belong to the planner. */
enum AgentLocalRequest {
    HELP, ASSIGNEES, FORMULA, OTHER;

    private static final Pattern HELP_QUERY = Pattern.compile(
            "(?:(?:xin )?chao(?: ban| tro ly)?|hi|hello|hey|help|huong dan(?: su dung)?"
            + "|(?:ban|tro ly) (?:la ai|(?:co the )?lam (?:duoc )?gi|giup (?:toi |minh )?(?:duoc )?gi)"
            + "|(?:(?:toi|minh|em) moi (?:dung|su dung) )?(?:nen )?bat dau tu dau"
            + "|(?:lam sao (?:de )?giao viec|giao viec (?:the nao|nhu the nao))"
            + "|who are you|what can you do|how (?:do|can) i (?:start|get started|assign (?:a task|tasks)))");
    private static final Pattern ASSIGNEE_QUERY = Pattern.compile(
            "(?:(?:cho (?:toi|minh|em) (?:xem )?)?(?:trai (?:minh |toi )?)?(?:hien )?(?:co )?"
            + "(?:danh sach (?:nhung )?nguoi (?:co the |du dieu kien )?(?:(?:duoc )?giao|nhan)"
            + "|(?:nhung )?ai (?:co the |du dieu kien )?(?:duoc giao|nhan)) viec"
            + "(?: cho (?:toi|minh|em) xem ten thoi)?"
            + "|who can (?:i assign (?:work|tasks|a task) to|be assigned (?:work|tasks|a task)))");

    static AgentLocalRequest classify(String prompt) {
        String normalized = Normalizer.normalize(prompt.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[\\s,.!?]+", " ").strip();
        if (HELP_QUERY.matcher(normalized).matches()) return HELP;
        if (ASSIGNEE_QUERY.matcher(normalized).matches()) return ASSIGNEES;
        if (FcrAdvice.asksForFormula(prompt)) return FORMULA;
        return OTHER;
    }
}
