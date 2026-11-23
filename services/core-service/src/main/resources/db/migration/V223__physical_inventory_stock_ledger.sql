-- Per-item opt-in physical stock tracking and append-only movement ledger for feed and medications.
CREATE TABLE inventory_stock_items (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    item_kind VARCHAR(20) NOT NULL CHECK (item_kind IN ('FEED', 'MEDICATION')),
    item_id UUID NOT NULL,
    unit VARCHAR(40) NOT NULL CHECK (length(btrim(unit)) > 0),
    low_stock_threshold NUMERIC(14, 6) CHECK (low_stock_threshold IS NULL OR low_stock_threshold >= 0),
    on_hand_quantity NUMERIC(14, 6) NOT NULL CHECK (on_hand_quantity >= 0),
    low_stock_alert_active BOOLEAN NOT NULL DEFAULT FALSE,
    low_stock_alert_epoch BIGINT NOT NULL DEFAULT 0 CHECK (low_stock_alert_epoch >= 0),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    activated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    activated_by UUID NOT NULL REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (farm_id, id),
    UNIQUE (farm_id, item_kind, item_id)
);

CREATE INDEX idx_inventory_stock_low
    ON inventory_stock_items(farm_id, item_kind, on_hand_quantity)
    WHERE low_stock_threshold IS NOT NULL;

CREATE FUNCTION protect_inventory_stock_item_identity() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Tracked inventory stock items cannot be deleted' USING ERRCODE = '23514';
    END IF;
    IF ROW(NEW.id, NEW.farm_id, NEW.item_kind, NEW.item_id, NEW.unit, NEW.activated_at, NEW.activated_by)
       IS DISTINCT FROM
       ROW(OLD.id, OLD.farm_id, OLD.item_kind, OLD.item_id, OLD.unit, OLD.activated_at, OLD.activated_by) THEN
        RAISE EXCEPTION 'Stock item identity and unit are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_protect_inventory_stock_item_identity
    BEFORE UPDATE OR DELETE ON inventory_stock_items
    FOR EACH ROW EXECUTE FUNCTION protect_inventory_stock_item_identity();

CREATE TABLE stock_ledger_entries (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    stock_item_id UUID NOT NULL,
    item_kind VARCHAR(20) NOT NULL CHECK (item_kind IN ('FEED', 'MEDICATION')),
    item_id UUID NOT NULL,
    movement_type VARCHAR(30) NOT NULL CHECK (movement_type IN (
        'OPENING', 'RECEIPT', 'ISSUE_FEED', 'ISSUE_TREATMENT', 'ADJUSTMENT', 'WASTAGE', 'PHYSICAL_RETURN'
    )),
    quantity_delta NUMERIC(14, 6) NOT NULL,
    balance_after NUMERIC(14, 6) NOT NULL CHECK (balance_after >= 0),
    unit VARCHAR(40) NOT NULL CHECK (length(btrim(unit)) > 0),
    reason VARCHAR(1000),
    source_type VARCHAR(40) NOT NULL CHECK (length(btrim(source_type)) > 0),
    source_id UUID,
    actor_id UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (farm_id, stock_item_id) REFERENCES inventory_stock_items(farm_id, id),
    CHECK (
        (movement_type = 'OPENING' AND quantity_delta >= 0)
        OR (movement_type IN ('RECEIPT', 'PHYSICAL_RETURN') AND quantity_delta > 0)
        OR (movement_type IN ('ISSUE_FEED', 'ISSUE_TREATMENT', 'WASTAGE') AND quantity_delta < 0)
        OR (movement_type = 'ADJUSTMENT' AND quantity_delta <> 0)
    )
);

CREATE UNIQUE INDEX idx_stock_ledger_source_unique
    ON stock_ledger_entries(farm_id, movement_type, source_id)
    WHERE source_id IS NOT NULL;

CREATE INDEX idx_stock_ledger_item_created
    ON stock_ledger_entries(farm_id, stock_item_id, created_at DESC, id DESC);

CREATE FUNCTION prevent_stock_ledger_mutation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Stock ledger entries are append-only' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER trg_prevent_stock_ledger_mutation
    BEFORE UPDATE OR DELETE ON stock_ledger_entries
    FOR EACH ROW EXECUTE FUNCTION prevent_stock_ledger_mutation();
