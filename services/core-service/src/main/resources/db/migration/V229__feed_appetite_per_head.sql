-- The bags a lot's appetite added or took off are learned for the cows it had then: they scale with the cows it has
-- now (half a lot sold, half the extra), so the suggested meal, the feed log and the lot's FCR follow the herd.
ALTER TABLE lot_feed_appetite ALTER COLUMN bags TYPE NUMERIC(8,1);
ALTER TABLE lot_feed_appetite ADD COLUMN heads INTEGER CHECK (heads IS NULL OR heads > 0);
UPDATE lot_feed_appetite a SET heads = n.heads
FROM (
    SELECT pb.id, count(c.id)::int AS heads
    FROM production_batches pb
    JOIN cattle c ON c.farm_id = pb.farm_id AND c.production_batch_id = pb.id AND c.barn_id = pb.barn_id
        AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
    GROUP BY pb.id
) n
WHERE n.id = a.production_batch_id AND n.heads > 0;
