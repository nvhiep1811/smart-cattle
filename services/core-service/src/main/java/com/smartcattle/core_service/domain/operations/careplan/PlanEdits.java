package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import java.util.ArrayList;
import java.util.List;

/**
 * A lot's plan rows with one stretch of days changed (Sửa lặp lại, Thêm việc on the lot's calendar): the edited row's
 * days from..to are taken out, the rest of it keeping its days and step, and the new task, if any, goes there. One row
 * model throughout (fromDay, toDay, everyDays): a change to some days is rows split, never a separate list of exceptions.
 */
final class PlanEdits {
    private PlanEdits() {}

    /** A task's name within a day: its time and title. */
    static String slot(Task t) {
        return t.time() + "|" + t.title();
    }

    /**
     * The rows with slot's days from..to replaced by `task` over those days, in the edited row's place (slot null: the
     * task is added last; task null: those days are taken out).
     */
    static List<Task> edit(List<Task> rows, String slot, int from, int to, Task task) {
        var out = new ArrayList<Task>();
        boolean placed = false;
        for (Task row : rows) {
            if (slot == null || !slot.equals(slot(row)) || row.toDay() < from || row.fromDay() > to) {
                out.add(row);
                continue;
            }
            if (row.fromDay() < from) out.add(row.until(from - 1));
            if (task != null && !placed) {
                out.add(task.over(from, to));
                placed = true;
            }
            int next = row.fromDay() + Math.max(0, to + 1 - row.fromDay() + row.every() - 1) / row.every() * row.every();
            if (next <= row.toDay()) out.add(row.over(next, row.toDay()));
        }
        if (task != null && !placed) out.add(task.over(from, to));
        return out;
    }

    /** True when two rows of the same slot fall on one day (the day's work could not tell them apart). */
    static boolean clash(List<Task> rows) {
        for (int i = 0; i < rows.size(); i++)
            for (int j = i + 1; j < rows.size(); j++) {
                Task a = rows.get(i), b = rows.get(j);
                if (!slot(a).equals(slot(b))) continue;
                for (int d = Math.max(a.fromDay(), b.fromDay()); d <= Math.min(a.toDay(), b.toDay()); d++)
                    if (a.on(d) && b.on(d)) return true;
            }
        return false;
    }
}
