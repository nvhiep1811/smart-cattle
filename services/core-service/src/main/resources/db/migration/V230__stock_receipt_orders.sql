-- A "Nhập kho" task names what is bought: the item, the quantity ordered and its unit price. The worker counts what
-- arrives without seeing the order and photographs the receipt and the goods; once the owner accepts, the counted
-- quantity is booked into the store at that price (movement_id), which becomes the price feed and medicine are costed at.
CREATE TABLE stock_receipt_orders (
    work_task_id UUID PRIMARY KEY REFERENCES work_tasks(id) ON DELETE CASCADE,
    farm_id UUID NOT NULL REFERENCES farms(id),
    item_kind VARCHAR(20) NOT NULL CHECK (item_kind IN ('FEED', 'MEDICATION')),
    item_id UUID NOT NULL,
    ordered_quantity NUMERIC(14,3) NOT NULL CHECK (ordered_quantity > 0),
    unit_price NUMERIC(16,2) NOT NULL CHECK (unit_price >= 0),
    movement_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_stock_receipt_orders_farm ON stock_receipt_orders(farm_id);
