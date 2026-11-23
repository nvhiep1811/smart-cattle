CREATE TABLE notification_preferences (
    id UUID PRIMARY KEY,
    farm_membership_id UUID NOT NULL UNIQUE REFERENCES farm_memberships(id),
    enabled_types TEXT[] NOT NULL,
    channels TEXT[] NOT NULL,
    quiet_hours_enabled BOOLEAN NOT NULL,
    quiet_hours_start TIME,
    quiet_hours_end TIME,
    time_zone VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (enabled_types <@ ARRAY['SCHEDULE','HEALTH','WORK','SYSTEM']::TEXT[]),
    CHECK (channels <@ ARRAY['IN_APP','PUSH','EMAIL']::TEXT[]),
    CHECK ((quiet_hours_enabled AND quiet_hours_start IS NOT NULL AND quiet_hours_end IS NOT NULL
            AND quiet_hours_start <> quiet_hours_end)
        OR (NOT quiet_hours_enabled AND quiet_hours_start IS NULL AND quiet_hours_end IS NULL))
);
