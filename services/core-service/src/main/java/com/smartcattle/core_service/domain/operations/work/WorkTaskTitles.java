package com.smartcattle.core_service.domain.operations.work;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * One wording for work that walks cows to another barn, whoever hands it out (the owner, a case walk-back, a field
 * request): "Chuyển SC-26004 sang Chuồng B", and under it where from and why ("Từ Chuồng cách ly · Khỏi bệnh").
 */
public final class WorkTaskTitles {
    private WorkTaskTitles() { }

    /** "Chuồng B" from "Chuồng B - Bò tơ": the name a worker reads on the gate. */
    public static String barn(String name) {
        if (name == null) return "";
        int dash = name.indexOf(" - ");
        return (dash > 0 ? name.substring(0, dash) : name).strip();
    }

    public static String move(List<String> codes, String toBarn) {
        String cows = codes.size() <= 3 ? String.join(", ", codes)
                : String.join(", ", codes.subList(0, 2)) + " +" + (codes.size() - 2);
        String title = "Chuyển " + cows + " sang " + barn(toBarn);
        return title.length() > 200 ? title.substring(0, 200) : title;
    }

    public static String from(List<String> fromBarns, String why) {
        String where = fromBarns.stream().filter(Objects::nonNull).map(WorkTaskTitles::barn)
                .filter(s -> !s.isEmpty()).distinct().collect(Collectors.joining(", "));
        String reason = why == null || why.isBlank() ? null : why.strip();
        if (where.isEmpty()) return reason;
        return "Từ " + where + (reason == null ? "" : " · " + reason);
    }
}
