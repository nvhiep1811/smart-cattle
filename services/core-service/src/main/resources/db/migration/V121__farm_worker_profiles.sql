-- Field staff records: employment profile, assigned barns, leaving, and code (QR) activation.

-- Field workers sign in with their phone number; many have no email. UNIQUE still holds for non-null values.
ALTER TABLE users ALTER COLUMN email DROP NOT NULL;

CREATE TABLE farm_worker_profiles (
    membership_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    employee_code VARCHAR(20) NOT NULL CHECK (employee_code ~ '^NV-[0-9]{3,}$'),
    phone VARCHAR(20) CHECK (phone ~ '^\+?[0-9]{9,15}$'),
    gender VARCHAR(10) CHECK (gender IN ('MALE','FEMALE','OTHER')),
    birth_date DATE,
    employment_type VARCHAR(20) NOT NULL DEFAULT 'PERMANENT'
        CHECK (employment_type IN ('PERMANENT','SEASONAL','PROBATION')),
    start_date DATE,
    end_date DATE,
    emergency_name VARCHAR(150),
    emergency_relation VARCHAR(50),
    emergency_phone VARCHAR(20) CHECK (emergency_phone ~ '^\+?[0-9]{9,15}$'),
    left_on DATE,
    leave_reason VARCHAR(20) CHECK (leave_reason IN ('SEASON_ENDED','CONTRACT_ENDED','RESIGNED','OTHER')),
    leave_note VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, membership_id) REFERENCES farm_memberships(farm_id, id),
    UNIQUE (farm_id, employee_code),
    CHECK (end_date IS NULL OR start_date IS NULL OR end_date >= start_date),
    CHECK ((left_on IS NULL) = (leave_reason IS NULL))
);
CREATE UNIQUE INDEX farm_worker_profile_phone_idx ON farm_worker_profiles(farm_id, phone) WHERE phone IS NOT NULL;

CREATE TABLE farm_worker_barns (
    farm_id UUID NOT NULL,
    membership_id UUID NOT NULL,
    barn_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (membership_id, barn_id),
    FOREIGN KEY (farm_id, membership_id) REFERENCES farm_memberships(farm_id, id),
    FOREIGN KEY (farm_id, barn_id) REFERENCES barns(farm_id, id)
);
CREATE INDEX farm_worker_barns_barn_idx ON farm_worker_barns(farm_id, barn_id);

-- EMAIL invitations carry a link in the outbox; CODE invitations are shown to the owner as a code / QR.
ALTER TABLE farm_worker_invitations
    ADD COLUMN channel VARCHAR(10) NOT NULL DEFAULT 'EMAIL' CHECK (channel IN ('EMAIL','CODE'));

-- Existing workers get codes in joining order; the rest of the profile is filled in by the owner.
INSERT INTO farm_worker_profiles(membership_id, farm_id, employee_code, start_date)
SELECT m.id, m.farm_id,
       'NV-' || lpad(row_number() OVER (PARTITION BY m.farm_id ORDER BY m.created_at, m.id)::text, 3, '0'),
       (m.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
FROM farm_memberships m
WHERE m.farm_role = 'FIELD_WORKER';
