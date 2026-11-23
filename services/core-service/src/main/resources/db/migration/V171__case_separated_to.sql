-- Where a cow was taken when it was separated: an isolation barn, or an empty barn on a farm without one. While its
-- case is open and it stands there, the cow is in isolation, whatever the barn is for (design: khẩn cấp và điểm nhân
-- viên, mục 2). Kept apart where it stands is separated_in_place, as before.
ALTER TABLE health_cases
    ADD COLUMN separated_to UUID,
    ADD FOREIGN KEY (farm_id, separated_to) REFERENCES barns(farm_id, id);
