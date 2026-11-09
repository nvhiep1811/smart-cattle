-- Additive presentation metadata. Never infer historical events from persisted human text.
ALTER TABLE notifications
    ADD COLUMN event_code varchar(80),
    ADD COLUMN event_params jsonb NOT NULL DEFAULT '{}'::jsonb,
    ADD CONSTRAINT ck_notifications_event_params_object CHECK (jsonb_typeof(event_params) = 'object');
