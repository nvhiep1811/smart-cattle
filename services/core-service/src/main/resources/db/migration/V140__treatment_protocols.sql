-- Phác đồ điều trị: a care template for one sick cow instead of a lot (scope CATTLE). Its protocol says what it treats
-- (disease, the report signs it fits), the day the case is judged, whether the disease spreads (isolate), and when to
-- change to a second round or propose culling. Lot methods (scope LOT) have none.
ALTER TABLE care_templates ADD COLUMN scope VARCHAR(10) NOT NULL DEFAULT 'LOT' CHECK (scope IN ('LOT', 'CATTLE'));
ALTER TABLE care_templates ADD COLUMN protocol JSONB;
ALTER TABLE care_templates ADD CONSTRAINT ck_care_template_protocol
    CHECK ((scope = 'LOT' AND protocol IS NULL) OR (scope = 'CATTLE' AND protocol IS NOT NULL));
CREATE INDEX idx_care_templates_scope ON care_templates(farm_id, scope);
