ALTER TABLE sale_previews
    ALTER COLUMN payload DROP NOT NULL,
    ADD COLUMN tombstone_expires_at TIMESTAMPTZ;

ALTER TABLE cattle_command_receipts
    ALTER COLUMN response DROP NOT NULL;

CREATE INDEX idx_sale_previews_tombstone_purge
    ON sale_previews (tombstone_expires_at,id)
    WHERE sale_transaction_id IS NULL AND payload IS NULL;

WITH linked AS (
    UPDATE sale_previews
    SET payload=NULL,tombstone_expires_at=NULL
    WHERE sale_transaction_id IS NOT NULL AND payload IS NOT NULL
    RETURNING id,farm_id,created_by
)
UPDATE cattle_command_receipts r
SET response=NULL
FROM linked p
WHERE r.farm_id=p.farm_id AND r.user_id=p.created_by AND r.method='POST'
  AND r.route='/sale-transactions/preview' AND r.response->>'id'=p.id::text;

WITH expired AS (
    UPDATE sale_previews
    SET payload=NULL,tombstone_expires_at=clock_timestamp()+interval '30 days'
    WHERE sale_transaction_id IS NULL AND payload IS NOT NULL AND expires_at<=clock_timestamp()
    RETURNING id,farm_id,created_by
)
DELETE FROM cattle_command_receipts r
USING expired p
WHERE r.farm_id=p.farm_id AND r.user_id=p.created_by AND r.method='POST'
  AND r.route='/sale-transactions/preview' AND r.response->>'id'=p.id::text;

UPDATE cattle_command_receipts r
SET response=NULL
WHERE r.method='POST' AND r.route='/sale-transactions/confirm'
  AND r.response->>'id' IN (SELECT id::text FROM sale_transactions);
