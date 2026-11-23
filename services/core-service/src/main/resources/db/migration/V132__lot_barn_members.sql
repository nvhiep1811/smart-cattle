-- Every animal standing in a placed lot's barn joins the lot, with its lot history closed and reopened as the
-- application does on a reassignment.
-- Keep intermediate objects private to the migrator and remove them in this transaction.
CREATE SCHEMA sc_migration_v132;

CREATE TABLE sc_migration_v132.lot_barn_joins AS
SELECT c.farm_id, c.id AS cattle_id, pb.id AS lot, statement_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh' AS at
FROM cattle c JOIN production_batches pb ON pb.farm_id = c.farm_id AND pb.barn_id = c.barn_id AND pb.status = 'ACTIVE'
WHERE c.status = 'ACTIVE' AND c.deleted_at IS NULL AND c.production_batch_id IS DISTINCT FROM pb.id;

UPDATE cattle_batch_memberships m SET effective_to = greatest(m.effective_from, j.at)
FROM sc_migration_v132.lot_barn_joins j
WHERE m.farm_id = j.farm_id AND m.cattle_id = j.cattle_id AND m.effective_to IS NULL;

INSERT INTO cattle_batch_memberships(id, farm_id, cattle_id, production_batch_id, effective_from, source)
SELECT gen_random_uuid(), j.farm_id, j.cattle_id, j.lot,
       greatest(j.at, coalesce((SELECT max(m.effective_to) FROM cattle_batch_memberships m
                                WHERE m.farm_id = j.farm_id AND m.cattle_id = j.cattle_id), j.at)), 'REASSIGN'
FROM sc_migration_v132.lot_barn_joins j;

UPDATE cattle c SET production_batch_id = j.lot, updated_at = now()
FROM sc_migration_v132.lot_barn_joins j
WHERE c.farm_id = j.farm_id AND c.id = j.cattle_id;

DROP TABLE sc_migration_v132.lot_barn_joins;

DROP SCHEMA sc_migration_v132;
