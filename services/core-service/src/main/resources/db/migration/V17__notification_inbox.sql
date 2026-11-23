CREATE TABLE notifications (
    id UUID PRIMARY KEY,
    recipient_user_id UUID NOT NULL REFERENCES users(id),
    farm_id UUID REFERENCES farms(id),
    type VARCHAR(30) NOT NULL CHECK (type IN ('SCHEDULE','HEALTH','WORK','SYSTEM')),
    title VARCHAR(200) NOT NULL CHECK (length(trim(title)) > 0),
    content VARCHAR(4000) NOT NULL,
    priority VARCHAR(20) NOT NULL CHECK (priority IN ('NORMAL','HIGH')),
    sent_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    read_at TIMESTAMPTZ,
    related_resource_type VARCHAR(50),
    related_resource_id UUID,
    CHECK ((related_resource_type IS NULL) = (related_resource_id IS NULL))
);
CREATE INDEX idx_notification_recipient_scope ON notifications(recipient_user_id,farm_id,sent_at DESC,id DESC);
CREATE INDEX idx_notification_unread ON notifications(recipient_user_id,farm_id,sent_at DESC,id DESC) WHERE read_at IS NULL;
