-- ==================================================
-- SmartCattle PostgreSQL Initialization Script
-- Auto-executed on container initialization
-- ==================================================

-- Enable essential extensions
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "pg_trgm";

DO $$
BEGIN
    RAISE NOTICE 'SmartCattle PostgreSQL initialization completed successfully with extensions uuid-ossp and pg_trgm.';
END $$;
