ALTER TABLE farms ADD COLUMN country_code VARCHAR(2);

UPDATE farms SET country_code = 'VN' WHERE province_code IS NOT NULL;

ALTER TABLE farms ADD CONSTRAINT ck_farms_country_format
    CHECK (country_code IS NULL OR country_code ~ '^[A-Z]{2}$');

ALTER TABLE farms ADD CONSTRAINT ck_farms_province_country
    CHECK (province_code IS NULL OR country_code = 'VN');

ALTER TABLE subscription_payment_settlements
    ADD COLUMN country_code_at_apply VARCHAR(2),
    ADD COLUMN province_code_at_apply VARCHAR(2);

ALTER TABLE subscription_payment_settlements ADD CONSTRAINT ck_settlement_province_country
    CHECK (province_code_at_apply IS NULL OR country_code_at_apply = 'VN');
