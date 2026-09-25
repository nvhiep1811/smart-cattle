ALTER TABLE farms DROP CONSTRAINT ck_farms_province_country;
ALTER TABLE farms ADD CONSTRAINT ck_farms_province_country
    CHECK (province_code IS NULL OR (country_code = 'VN') IS TRUE);

ALTER TABLE subscription_payment_settlements DROP CONSTRAINT ck_settlement_province_country;
ALTER TABLE subscription_payment_settlements ADD CONSTRAINT ck_settlement_province_country
    CHECK (province_code_at_apply IS NULL OR (country_code_at_apply = 'VN') IS TRUE);
