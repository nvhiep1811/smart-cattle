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
}
