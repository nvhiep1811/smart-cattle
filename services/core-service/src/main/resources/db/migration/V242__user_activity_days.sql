-- Which days, through which channel and in which hours (Vietnam time) an account used SmartCattle.
-- One row per account, day and channel; no IP address, path, device or request content is kept.
-- WEB = signed in through the browser cookie, APP = bearer token (the field app).
CREATE TABLE user_activity_days (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    activity_date DATE NOT NULL,
    channel VARCHAR(4) NOT NULL CHECK (channel IN ('WEB', 'APP')),
    first_seen_at TIMESTAMPTZ NOT NULL,
    last_seen_at TIMESTAMPTZ NOT NULL,
    -- Bit h set = active during hour h (0-23) of activity_date.
    hour_mask INTEGER NOT NULL CHECK (hour_mask > 0 AND hour_mask < 16777216),
    PRIMARY KEY (user_id, activity_date, channel),
    CHECK (first_seen_at <= last_seen_at)
);

CREATE INDEX ix_user_activity_days_date ON user_activity_days (activity_date);
