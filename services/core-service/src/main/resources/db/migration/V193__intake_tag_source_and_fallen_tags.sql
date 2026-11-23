-- A cow of an intake gets its ear tag from the stock (STOCK: a free tag held for it) or arrives wearing one (ON_COW).
-- A tag a cow arrives with is not the stock's until the owner accepts the intake (the herd's tags follow the herd, V192);
-- its number may be known when the owner gives the intake, or read off the cow when it arrives.
ALTER TABLE intake_order_lines
    ADD COLUMN tag_source VARCHAR(10) NOT NULL DEFAULT 'STOCK' CHECK (tag_source IN ('STOCK', 'ON_COW'));
ALTER TABLE intake_order_lines ALTER COLUMN ear_tag_code DROP NOT NULL;
ALTER TABLE intake_order_lines
    ADD CONSTRAINT ck_intake_line_tag CHECK (tag_source = 'ON_COW' OR ear_tag_code IS NOT NULL);

-- A tag that fell off or broke on a cow still in the herd: it is put back with the same number, so the cow keeps who it
-- is. Cleared when the cow wears it again.
ALTER TABLE ear_tags
    ADD COLUMN fell_at TIMESTAMPTZ,
    ADD COLUMN fell_note VARCHAR(300),
    ADD COLUMN fell_by UUID;
