package com.smartcattle.core_service.domain.platform.notice;

/** What the Super Admin bell reports. The group drives the sidebar badges (Đơn hỗ trợ, Tin nhắn) and the icon. */
public enum PlatformNoticeKind {
    TICKET_CREATED(Group.TICKETS),
    TICKET_REPLIED(Group.TICKETS),
    TICKET_REOPENED(Group.TICKETS),
    TICKET_ACCEPTED(Group.TICKETS),
    CONVERSATION_MESSAGE(Group.MESSAGES),
    PLAN_PURCHASED(Group.BILLING),
    PLAN_RENEWED(Group.BILLING),
    PLAN_CHANGED(Group.BILLING),
    PAYMENT_NEEDS_REVIEW(Group.BILLING);

    public enum Group { TICKETS, MESSAGES, BILLING }

    private final Group group;

    PlatformNoticeKind(Group group) {
        this.group = group;
    }

    public Group group() { return group; }
}
