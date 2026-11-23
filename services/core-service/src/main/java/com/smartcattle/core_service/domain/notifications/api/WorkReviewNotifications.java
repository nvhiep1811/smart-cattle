package com.smartcattle.core_service.domain.notifications.api;

import java.util.UUID;

/** Review-flow notices for a task's owners or assignee; written to the inbox inside the caller's transaction. */
public interface WorkReviewNotifications {
    /** The assignee handed a task in for review: its owners get "Mai nộp kết quả · <task>". */
    void handedIn(UUID farm, UUID task, UUID actor);
    /** The owner sent a handed-in task back: its assignee gets the task and the owner's note. */
    void returned(UUID farm, UUID task);
    /** The assignee cannot do a task: its owners get the reason and the worker's note. */
    void blocked(UUID farm, UUID task, UUID actor);
    /** Handed-in work failed a server check (the work may not be done): its owners are told at once, with why. */
    void suspect(UUID farm, UUID task, String why);
    /** A worker's readings show a sick cow while they wait for review: its owners are told at once, with what was seen. */
    void sick(UUID farm, UUID task, String seen);
    /**
     * Urgent readings still wait for the owner's decision long after they were sent: its owners are reminded, once
     * (title "Khẩn chờ duyệt · <task>").
     */
    void urgentWaiting(UUID farm, UUID task);
    /**
     * A sale ticket's Cân & giao bò was not done by the end of the buyer's day: the buyer did not come. Its owners are
     * told once ("Khách chưa tới · <task>"); the worker is not charged for it.
     */
    void buyerLate(UUID farm, UUID task);
    /** A lot's ration followed its trough (a bag more or less each meal): its owners are told, with why. */
    void appetite(UUID farm, UUID task, String title, String why);
}
