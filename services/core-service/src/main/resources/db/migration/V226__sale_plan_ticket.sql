-- Bán bò · phiếu xuất bán: what the owner agreed with the buyer (buyer, giá/kg, giờ tới lấy) and the one lot its cows
-- come from (one open ticket a lot). Money is only recorded. Older tickets keep working: the columns are optional.
ALTER TABLE sale_plans ADD COLUMN production_batch_id UUID;
ALTER TABLE sale_plans ADD COLUMN buyer VARCHAR(200);
ALTER TABLE sale_plans ADD COLUMN price_per_kg NUMERIC
    CHECK (price_per_kg >= 0 AND price_per_kg < 1000000000000000 AND scale(price_per_kg) <= 2);
ALTER TABLE sale_plans ADD COLUMN pickup_at TIMESTAMP;
ALTER TABLE sale_plans ADD CONSTRAINT fk_sale_plans_lot
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id);

-- A ticket whose cows (not removed) all stand in one lot belongs to that lot.
UPDATE sale_plans p SET production_batch_id = one.lot
FROM (
    SELECT i.sale_plan_id, min(c.production_batch_id::text)::uuid AS lot
    FROM sale_plan_items i JOIN cattle c ON c.farm_id = i.farm_id AND c.id = i.cattle_id
    WHERE i.preparation_status <> 'REMOVED'
    GROUP BY i.sale_plan_id
    HAVING count(DISTINCT c.production_batch_id) = 1 AND count(c.production_batch_id) = count(*)
) one
WHERE p.id = one.sale_plan_id;

-- Open tickets get the buyer's time as their expected day at 06:00, as the web showed it.
UPDATE sale_plans SET pickup_at = expected_sale_date + time '06:00'
WHERE status IN ('PLANNED', 'PARTIALLY_SOLD') AND pickup_at IS NULL;

CREATE INDEX idx_sale_plans_open_lot ON sale_plans(farm_id, production_batch_id)
    WHERE status IN ('PLANNED', 'PARTIALLY_SOLD');
