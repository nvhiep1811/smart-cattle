-- The language a person picked in the apps. It follows them across web, mobile and the emails sent to them;
-- NULL means "never picked": clients use the device language and emails the deployment default.
ALTER TABLE users
    ADD COLUMN locale VARCHAR(5),
    ADD CONSTRAINT users_locale_supported CHECK (locale IS NULL OR locale IN ('vi', 'en'));
