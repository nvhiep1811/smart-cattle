-- A lot may live in several barns (a small barn cannot hold the whole intake), while a barn still holds at most one
-- running lot. lot_barns lists the barns of the running lots: the key on the barn is that rule. production_batches.barn_id
-- stays the lot's first barn (older code and finished lots read it); the trigger keeps that barn listed while the lot runs
-- and drops the lot's barns once it ends.
CREATE TABLE lot_barns (
    farm_id             UUID        NOT NULL,
    barn_id             UUID        NOT NULL,
    production_batch_id UUID        NOT NULL,
    added_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (farm_id, barn_id),
    FOREIGN KEY (farm_id, barn_id) REFERENCES barns(farm_id, id) ON DELETE CASCADE,
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_lot_barns_lot ON lot_barns(farm_id, production_batch_id);

INSERT INTO lot_barns(farm_id, barn_id, production_batch_id, added_at)
SELECT farm_id, barn_id, id, created_at FROM production_batches WHERE status = 'ACTIVE' AND barn_id IS NOT NULL;

CREATE FUNCTION lot_barns_follow_lot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status <> 'ACTIVE' THEN
        DELETE FROM lot_barns WHERE farm_id = NEW.farm_id AND production_batch_id = NEW.id;
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.barn_id IS NOT NULL AND OLD.barn_id IS DISTINCT FROM NEW.barn_id THEN
        DELETE FROM lot_barns WHERE farm_id = NEW.farm_id AND production_batch_id = NEW.id AND barn_id = OLD.barn_id;
    END IF;
    IF NEW.barn_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM lot_barns WHERE farm_id = NEW.farm_id AND barn_id = NEW.barn_id AND production_batch_id = NEW.id) THEN
        -- The key refuses a barn another running lot holds.
        INSERT INTO lot_barns(farm_id, barn_id, production_batch_id) VALUES (NEW.farm_id, NEW.barn_id, NEW.id);
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER trg_lot_barns_follow_lot AFTER INSERT OR UPDATE OF status, barn_id ON production_batches
    FOR EACH ROW EXECUTE FUNCTION lot_barns_follow_lot();
