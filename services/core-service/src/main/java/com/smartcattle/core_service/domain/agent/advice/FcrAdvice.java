package com.smartcattle.core_service.domain.agent.advice;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** A closed set of general questions. A named animal, a lot or another request must go to the planner. */
public final class FcrAdvice {
    private static final Pattern FORMULA = Pattern.compile(
            "(?:(?:cach tinh|cong thuc(?: tinh)?|tinh) fcr(?: cho (?:mot )?(?:(?:dan|lo)(?: bo)?(?: moi)?|bo))?"
            + "(?: (?:the nao|nhu the nao|can (?:nhung )?(?:du lieu|thong tin) (?:gi|nao)))?"
            + "|(?:how (?:do (?:i|we)|can (?:i|we)|to) calculate|what (?:data|inputs) (?:do i need|are needed) to calculate)"
            + " fcr(?: for (?:a |my |the )?(?:new )?(?:lot|batch|herd|cattle))?|(?:what is the )?fcr formula)[?!.]*");
    private static final Pattern LEFTOVER_QUESTION = Pattern.compile(
            "(?:(?:(?:vay |con )?(?:neu |khi )?)(?:bo an (?:du|thua)|(?:con )?thuc an (?:du|thua))(?: thi sao)?"
            + "|what (?:about (?:the )?(?:leftover|uneaten) feed"
            + "|if (?:they|the cattle) (?:left|leave) (?:some|part|all) of (?:it|the feed) uneaten))[?!.]*");
    private static final Pattern GAIN_QUESTION = Pattern.compile(
            "(?:(?:vay |con )?(?:(?:neu|khi) )?(?:bo (?:khong tang (?:can|trong)|sut can|giam can)"
            + "|(?:tong )?tang (?:trong|can) (?:bang (?:0|khong)|am|khong duong|la 0|= ?0))"
            + "(?:,? (?:thi )?(?:sao|co tinh (?:duoc )?(?:chi so (?:do|nay)|fcr) khong))?"
            + "|(?:what (?:happens )?if|can (?:i|we) (?:still )?calculate (?:it|fcr) if) "
            + "(?:(?:their |the )?weight (?:did not increase|didn't increase|stayed the same|decreased)"
            + "|(?:their |the )?(?:weight )?gain is (?:zero|0|negative|non-positive)"
            + "|(?:they|the cattle|the cows) (?:lost weight|did not gain weight|didn't gain weight)))"
            + "[?!.]*");

    private FcrAdvice() {}

    static String normalize(String prompt) {
        return Normalizer.normalize(prompt.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ");
    }

    /** Bare commands such as "Tính FCR cho lô" can request farm data, not a definition. */
    public static boolean asksForFormula(String prompt) {
        String question = normalize(prompt);
        return FORMULA.matcher(question).matches() && (!question.startsWith("tinh ")
                || question.contains(" the nao") || question.contains(" can "));
    }

    static boolean formulaQuestion(String prompt) {
        String question = normalize(prompt);
        return FORMULA.matcher(question).matches()
                || question.startsWith("fcr: ") && LEFTOVER_QUESTION.matcher(question.substring(5)).matches();
    }

    public static boolean followUpQuestion(String prompt) {
        return prompt != null && prompt.length() <= 2000 - "FCR: ".length()
                && (gainQuestion(prompt) || LEFTOVER_QUESTION.matcher(normalize(prompt)).matches());
    }

    public static boolean gainQuestion(String prompt) {
        return prompt != null && prompt.length() <= 2000 - "FCR: ".length()
                && GAIN_QUESTION.matcher(normalize(prompt)).matches();
    }
}
