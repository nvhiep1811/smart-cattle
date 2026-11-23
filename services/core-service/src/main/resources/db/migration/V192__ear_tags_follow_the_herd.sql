-- Every cow's code is a tag of the stock (kho thẻ tai), whatever path made the cow: direct add, intake approval, import
-- or seed. Without this a cow added outside an intake wore a tag the stock never had. A tag's state is still read from
-- the herd (V162); this only makes sure the tag row exists. Existing herds are filled in once.
INSERT INTO ear_tags (id, farm_id, code, created_at)
SELECT gen_random_uuid(), c.farm_id, c.code, min(c.created_at)
FROM cattle c
WHERE c.deleted_at IS NULL
GROUP BY c.farm_id, c.code
ON CONFLICT (farm_id, code) DO NOTHING;

-- Tags now appear with every cow, so they go with their farm like the herd does (farms are stopped, not deleted, in
-- use; only fixtures and erasure delete a farm row). Nothing references ear_tags.
ALTER TABLE ear_tags DROP CONSTRAINT ear_tags_farm_id_fkey,
    ADD CONSTRAINT ear_tags_farm_id_fkey FOREIGN KEY (farm_id) REFERENCES farms(id) ON DELETE CASCADE;

CREATE FUNCTION ear_tag_for_cattle() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO ear_tags (id, farm_id, code) VALUES (gen_random_uuid(), NEW.farm_id, NEW.code)
    ON CONFLICT (farm_id, code) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_cattle_ear_tag AFTER INSERT OR UPDATE OF code ON cattle
    FOR EACH ROW EXECUTE FUNCTION ear_tag_for_cattle();
