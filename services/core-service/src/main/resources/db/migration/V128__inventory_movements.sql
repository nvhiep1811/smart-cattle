-- Stock book for feed and medicines (phase: basic inventory). Stock on hand is derived, never stored:
-- receipts − issues − losses, less active daily_feed_logs fed since the item's first movement.
CREATE TABLE inventory_movements (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    item_kind VARCHAR(20) NOT NULL CHECK (item_kind IN ('FEED','MEDICATION')),
    feed_type_id UUID,
    medication_id UUID,
    movement VARCHAR(10) NOT NULL CHECK (movement IN ('RECEIPT','ISSUE','LOSS')),
    quantity NUMERIC(14,3) NOT NULL CHECK (quantity > 0),
    unit_price NUMERIC(16,2) CHECK (unit_price >= 0),
    occurred_at TIMESTAMP NOT NULL,
    note VARCHAR(1000),
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, feed_type_id) REFERENCES feed_types(farm_id, id),
    FOREIGN KEY (farm_id, medication_id) REFERENCES medications(farm_id, id),
    CHECK ((item_kind = 'FEED') = (feed_type_id IS NOT NULL)),
    CHECK ((item_kind = 'MEDICATION') = (medication_id IS NOT NULL)),
    CHECK (movement = 'RECEIPT' OR unit_price IS NULL)
);
CREATE INDEX idx_inventory_movements_feed ON inventory_movements(farm_id, feed_type_id, occurred_at)
    WHERE feed_type_id IS NOT NULL;
CREATE INDEX idx_inventory_movements_medication ON inventory_movements(farm_id, medication_id, occurred_at)
    WHERE medication_id IS NOT NULL;
