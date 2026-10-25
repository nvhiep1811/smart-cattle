-- Barn setup: what the barn houses, how cattle are kept, its size and, for tie-stall or pen barns,
-- rows × slots. Existing barns become group housing with no size, which every rule below accepts.
ALTER TABLE barns
    ADD COLUMN purpose VARCHAR(20)
        CHECK (purpose IN ('FATTENING','YOUNG_STOCK','WEANED_CALF','BREEDING','PRE_SALE','ISOLATION','OTHER')),
    ADD COLUMN layout_type VARCHAR(20) NOT NULL DEFAULT 'GROUP'
        CHECK (layout_type IN ('GROUP','TIE_STALL','PEN')),
    ADD COLUMN length_m NUMERIC(6,2) CHECK (length_m > 0),
    ADD COLUMN width_m NUMERIC(6,2) CHECK (width_m > 0),
    ADD COLUMN row_count SMALLINT CHECK (row_count BETWEEN 1 AND 20),
    ADD COLUMN slots_per_row SMALLINT CHECK (slots_per_row BETWEEN 1 AND 200),
    ADD CONSTRAINT barns_size_pair CHECK ((length_m IS NULL) = (width_m IS NULL)),
    -- Group housing has no slots; tie-stall and pen barns hold exactly rows × slots.
    ADD CONSTRAINT barns_layout_slots CHECK (
        (layout_type = 'GROUP' AND row_count IS NULL AND slots_per_row IS NULL) OR
        (layout_type <> 'GROUP' AND row_count IS NOT NULL AND slots_per_row IS NOT NULL
            AND capacity = row_count * slots_per_row));
