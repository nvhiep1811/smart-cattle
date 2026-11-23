-- Delivery B1: fast batched active-treatment withdrawal lookup for sale previews, confirms, and plans.
CREATE INDEX idx_treatment_withdrawal_lookup
    ON treatment_records(farm_id, cattle_id, record_status, ended_at);
