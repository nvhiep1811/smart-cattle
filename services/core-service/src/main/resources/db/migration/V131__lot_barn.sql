-- One lot, one barn: a running lot is placed in a barn and holds the animals standing there.
ALTER TABLE production_batches ADD COLUMN barn_id UUID;
ALTER TABLE production_batches ADD CONSTRAINT fk_production_batch_barn
    FOREIGN KEY (farm_id, barn_id) REFERENCES barns(farm_id, id);

-- A running lot whose active animals all stand in one barn (isolation aside) is placed there.
UPDATE production_batches pb SET barn_id = x.barn_id
FROM (
    SELECT c.farm_id, c.production_batch_id, (array_agg(DISTINCT c.barn_id))[1] AS barn_id
    FROM cattle c JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
    WHERE c.status = 'ACTIVE' AND c.deleted_at IS NULL AND c.production_batch_id IS NOT NULL
      AND b.purpose IS DISTINCT FROM 'ISOLATION'
    GROUP BY c.farm_id, c.production_batch_id
    HAVING count(DISTINCT c.barn_id) = 1
) x
WHERE pb.farm_id = x.farm_id AND pb.id = x.production_batch_id AND pb.status = 'ACTIVE';

-- Two running lots sharing a barn: the older one keeps it, the other is left to be placed by hand.
UPDATE production_batches p SET barn_id = NULL
WHERE p.barn_id IS NOT NULL AND p.status = 'ACTIVE' AND EXISTS (
    SELECT 1 FROM production_batches q
    WHERE q.farm_id = p.farm_id AND q.barn_id = p.barn_id AND q.status = 'ACTIVE'
      AND (q.created_at, q.id) < (p.created_at, p.id));

CREATE UNIQUE INDEX uq_production_batch_running_barn ON production_batches(farm_id, barn_id)
    WHERE status = 'ACTIVE' AND barn_id IS NOT NULL;
