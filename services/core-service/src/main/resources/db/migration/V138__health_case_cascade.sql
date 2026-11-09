-- Health cases go with their cow (cows are only hard-deleted when they have no history, e.g. in fixtures), and records
-- outlive a case removed with it.
ALTER TABLE health_cases DROP CONSTRAINT health_cases_farm_id_cattle_id_fkey;
ALTER TABLE health_cases ADD CONSTRAINT health_cases_farm_id_cattle_id_fkey
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id) ON DELETE CASCADE;
ALTER TABLE health_records DROP CONSTRAINT health_records_case_id_fkey;
ALTER TABLE health_records ADD CONSTRAINT health_records_case_id_fkey
    FOREIGN KEY (case_id) REFERENCES health_cases(id) ON DELETE SET NULL;
ALTER TABLE treatment_records DROP CONSTRAINT treatment_records_case_id_fkey;
ALTER TABLE treatment_records ADD CONSTRAINT treatment_records_case_id_fkey
    FOREIGN KEY (case_id) REFERENCES health_cases(id) ON DELETE SET NULL;
ALTER TABLE diagnosis_records DROP CONSTRAINT diagnosis_records_case_id_fkey;
ALTER TABLE diagnosis_records ADD CONSTRAINT diagnosis_records_case_id_fkey
    FOREIGN KEY (case_id) REFERENCES health_cases(id) ON DELETE SET NULL;
