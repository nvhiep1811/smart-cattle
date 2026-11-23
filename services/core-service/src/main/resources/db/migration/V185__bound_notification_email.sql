-- Additive binding to the existing outbox, never a second mail sender or a backfill.
ALTER TABLE notification_deliveries ADD CONSTRAINT uq_notification_delivery_channel_identity UNIQUE(id,farm_id,channel);
ALTER TABLE email_outbox ADD CONSTRAINT uq_email_outbox_template_identity UNIQUE(id,template_id);

CREATE TABLE notification_email_deliveries (
    delivery_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    channel VARCHAR(10) NOT NULL DEFAULT 'EMAIL' CHECK (channel='EMAIL'),
    outbox_id UUID NOT NULL UNIQUE,
    template_id VARCHAR(80) NOT NULL DEFAULT 'FARM_NOTIFICATION' CHECK (template_id='FARM_NOTIFICATION'),
    created_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY(delivery_id,farm_id,channel) REFERENCES notification_deliveries(id,farm_id,channel),
    FOREIGN KEY(outbox_id,template_id) REFERENCES email_outbox(id,template_id)
);
CREATE TRIGGER notification_email_binding_immutable BEFORE UPDATE OR DELETE ON notification_email_deliveries
    FOR EACH ROW EXECUTE FUNCTION protect_notification_event_identity();
