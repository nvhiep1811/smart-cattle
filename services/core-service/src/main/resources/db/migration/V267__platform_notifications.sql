-- Super Admin bell: platform-wide events (support tickets, chat, plan purchases, payments to reconcile).
-- There is one Super Admin, so read state lives on the row. While a row is unread, more of the same kind on the
-- same subject fold into it (count + latest snippet) instead of stacking up.
CREATE TABLE platform_notifications (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    kind        VARCHAR(40) NOT NULL CHECK (kind IN (
                    'TICKET_CREATED', 'TICKET_REPLIED', 'TICKET_REOPENED', 'TICKET_ACCEPTED',
                    'CONVERSATION_MESSAGE',
                    'PLAN_PURCHASED', 'PLAN_RENEWED', 'PLAN_CHANGED',
                    'PAYMENT_NEEDS_REVIEW')),
    subject_id  UUID NOT NULL,
    farm_id     UUID REFERENCES farms(id) ON DELETE SET NULL,
    details     JSONB NOT NULL DEFAULT '{}'::jsonb,
    event_count INTEGER NOT NULL DEFAULT 1 CHECK (event_count > 0),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    read_at     TIMESTAMP WITH TIME ZONE
);

CREATE UNIQUE INDEX uq_platform_notifications_unread_subject
    ON platform_notifications (kind, subject_id) WHERE read_at IS NULL;
CREATE INDEX idx_platform_notifications_recent ON platform_notifications (created_at DESC);
CREATE INDEX idx_platform_notifications_unread ON platform_notifications (subject_id) WHERE read_at IS NULL;
