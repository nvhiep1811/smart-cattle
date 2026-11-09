-- Operator-only recovery for the exact V30/V32 variants shipped in 68c9f4d.
-- Not a Flyway migration; never run at startup or replace this with blanket repair.
-- Back up first, stop application writers, select the application schema, then:
-- BEGIN;
-- SET LOCAL smartcattle.support_history_reconciliation = '68c9f4d-v30-v32';
-- execute this file in the same transaction, inspect the two rows, COMMIT.
DO $support_history$
DECLARE
    previous30 INTEGER;
    previous32 INTEGER;
BEGIN
    IF current_setting('smartcattle.support_history_reconciliation', true) IS DISTINCT FROM '68c9f4d-v30-v32' THEN
        RAISE EXCEPTION 'Explicit support-history reconciliation acknowledgement is required';
    END IF;
    LOCK TABLE flyway_schema_history IN EXCLUSIVE MODE;
    SELECT checksum INTO STRICT previous30 FROM flyway_schema_history
        WHERE version='30' AND success AND type='SQL' AND script='V30__support_tickets.sql';
    SELECT checksum INTO STRICT previous32 FROM flyway_schema_history
        WHERE version='32' AND success AND type='SQL' AND script='V32__support_ticket_classification_audit.sql';
    IF previous30 IS NULL OR previous30 NOT IN (-787932178,-942929098)
        OR previous32 IS NULL OR previous32 NOT IN (-997884769,153920270) THEN
        RAISE EXCEPTION 'Unrecognized migration history; no reconciliation performed';
    END IF;
    IF previous30=-942929098 OR previous32=153920270 THEN
        IF (SELECT count(*) FROM information_schema.columns
            WHERE table_schema=current_schema() AND table_name='support_tickets' AND is_nullable='YES'
                AND ((column_name IN ('resolved_at','closed_at') AND data_type='timestamp with time zone')
                    OR (column_name='close_reason' AND data_type='character varying' AND character_maximum_length=20)
                    OR (column_name='rating' AND data_type='smallint')
                    OR (column_name='rating_comment' AND data_type='character varying' AND character_maximum_length=1000))) <> 5
            OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema()
                AND table_name='support_ticket_audit_logs' AND column_name='actor_id' AND is_nullable='YES') THEN
            RAISE EXCEPTION 'Intermediate support schema does not match its recorded migration history';
        END IF;
    END IF;
    -- Exact-version/exact-checksum conditions: no unrelated or failed history is repaired.
    UPDATE flyway_schema_history SET checksum=-787932178 WHERE version='30' AND checksum=-942929098 AND success;
    UPDATE flyway_schema_history SET checksum=-997884769 WHERE version='32' AND checksum=153920270 AND success;
END
$support_history$;
