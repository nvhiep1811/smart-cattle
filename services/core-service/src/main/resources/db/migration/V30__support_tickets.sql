CREATE TABLE support_tickets (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    created_by UUID NOT NULL REFERENCES users(id),
    title VARCHAR(200) NOT NULL CHECK (length(btrim(title)) > 0),
    content VARCHAR(10000) NOT NULL CHECK (length(btrim(content)) > 0),
    category VARCHAR(20) NOT NULL CHECK (category IN ('TECHNICAL', 'ACCOUNT', 'BILLING', 'OTHER')),
    priority VARCHAR(10) NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH')),
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED')),
    assigned_admin_id UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (id, farm_id)
);
CREATE INDEX idx_support_tickets_creator ON support_tickets(farm_id, created_by, created_at DESC, id DESC);
CREATE INDEX idx_support_tickets_admin ON support_tickets(created_at DESC, id DESC);

-- Domain audit split: no ticket body or other farm operational data is copied here.
CREATE TABLE support_ticket_audit_logs (
    id UUID PRIMARY KEY,
    ticket_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES users(id),
    action VARCHAR(20) NOT NULL CHECK (action = 'CREATE'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (ticket_id, farm_id) REFERENCES support_tickets(id, farm_id),
    UNIQUE (ticket_id, action)
);
