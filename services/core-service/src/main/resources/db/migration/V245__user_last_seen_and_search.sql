-- 1) One row per account with its last recorded activity, so the console can show, filter and sort by it without
--    scanning every active day. Kept by the activity recorder in the same batch as user_activity_days.
CREATE TABLE user_last_seen (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    last_seen_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_user_last_seen_at ON user_last_seen (last_seen_at);
INSERT INTO user_last_seen(user_id, last_seen_at)
SELECT user_id, max(last_seen_at) FROM user_activity_days GROUP BY user_id;

-- 2) Accent-insensitive account search ("bao" finds "Bảo"): a folded search key with a trigram index. The folding
--    lower-cases and strips Vietnamese marks with translate() (immutable, no unaccent dictionary needed); the
--    application folds the query the same way.
CREATE FUNCTION fold_vi(value TEXT) RETURNS TEXT LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT lower(translate(value,
        'àÀáÁạẠảẢãÃâÂầẦấẤậẬẩẨẫẪăĂằẰắẮặẶẳẲẵẴèÈéÉẹẸẻẺẽẼêÊềỀếẾệỆểỂễỄìÌíÍịỊỉỈĩĨòÒóÓọỌỏỎõÕôÔồỒốỐộỘổỔỗỖơƠờỜớỚợỢởỞỡỠùÙúÚụỤủỦũŨưƯừỪứỨựỰửỬữỮỳỲýÝỵỴỷỶỹỸđĐ',
        'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaeeeeeeeeeeeeeeeeeeeeeeiiiiiiiiiioooooooooooooooooooooooooooooooooouuuuuuuuuuuuuuuuuuuuuuyyyyyyyyyydd'))
$$;

ALTER TABLE users ADD COLUMN search_key TEXT
    GENERATED ALWAYS AS (fold_vi(username || ' ' || coalesce(email, '') || ' ' || coalesce(display_name, ''))) STORED;
-- pg_trgm may already be installed: infrastructure/postgres/init.sql puts it in public. Use it wherever it is; only
-- install it (in smartcattle_extensions, like btree_gist) when the database has none.
DO $$
DECLARE
    ext_schema TEXT;
BEGIN
    SELECT n.nspname INTO ext_schema
    FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace WHERE e.extname = 'pg_trgm';
    IF ext_schema IS NULL THEN
        CREATE EXTENSION pg_trgm WITH SCHEMA smartcattle_extensions;
        ext_schema := 'smartcattle_extensions';
    END IF;
    EXECUTE format('CREATE INDEX ix_users_search_key ON users USING gin (search_key %I.gin_trgm_ops)', ext_schema);
END;
$$;
