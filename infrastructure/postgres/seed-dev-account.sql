-- Development owners, annual formula plans and their coverage fixtures.
-- Run after Flyway and seed-dev.sql, then load seed-dev-barns.sql and seed-dev-support.sql.
BEGIN;

-- A freshly migrated database can still have retired plans from earlier migrations.
UPDATE service_plans SET is_default=false, status='DISABLED', version=version+1
WHERE code NOT IN ('OWNER_BASIC','OWNER_STANDARD','OWNER_PROFESSIONAL')
  AND (is_default OR (formula IS NULL AND status='ACTIVE'));

WITH sample(id, code, name, base_fee, per_cow, free_cows, staff_base, staff_per_step, farms,
            scan_per_cow, bot_per_cow, fcr_report, lot_profit) AS (
    VALUES
        ('00000000-0000-4000-8000-000000005610'::uuid, 'OWNER_BASIC', 'Cơ bản',
         0, 10000, 50, 2, 1, 1, 1.0, 0.4, false, false),
        ('00000000-0000-4000-8000-000000005611'::uuid, 'OWNER_STANDARD', 'Tiêu chuẩn',
         490000, 15000, 0, 3, 1, 3, 1.5, 1.0, true, true),
        ('00000000-0000-4000-8000-000000005612'::uuid, 'OWNER_PROFESSIONAL', 'Chuyên nghiệp',
         990000, 25000, 0, 2, 2, 10, 4.0, 2.5, true, true)
)
INSERT INTO service_plans(id, code, name, price, currency, billing_period_months, status,
                          is_default, features, limits, formula, formula_revision)
SELECT id, code, name, base_fee + CASE WHEN free_cows = 0 THEN 50*per_cow ELSE 0 END, 'VND',
       CASE WHEN code = 'OWNER_BASIC' THEN NULL ELSE 12 END, 'ACTIVE',
       code = 'OWNER_BASIC', '[]'::jsonb, '{}'::jsonb,
       jsonb_build_object(
           'baseFeeVnd', base_fee, 'perCowVnd', per_cow, 'freeCows', free_cows,
           'staffBase', staff_base, 'staffPerStep', staff_per_step, 'farms', farms,
           'scanOn', true, 'scanBase', 0, 'scanPerCow', scan_per_cow,
           'botOn', true, 'botBase', 0, 'botPerCow', bot_per_cow,
           'fcrReport', fcr_report, 'lotProfit', lot_profit, 'stepCows', 50
       ), 1
FROM sample
ON CONFLICT (code) DO UPDATE SET
    name=EXCLUDED.name, price=EXCLUDED.price, currency=EXCLUDED.currency,
    billing_period_months=EXCLUDED.billing_period_months, status=EXCLUDED.status, is_default=EXCLUDED.is_default,
    formula=EXCLUDED.formula, formula_revision=greatest(service_plans.formula_revision, 1);

DO $seed_account_prerequisite$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM users WHERE id='10000000-0000-0000-0000-000000000002' AND username='demo.owner') THEN
        RAISE EXCEPTION 'Run seed-dev.sql before seed-dev-account.sql';
    END IF;
END
$seed_account_prerequisite$;

-- Use the base fixture's authentication convention without keeping another password literal.
INSERT INTO users(id, username, email, password, display_name, enabled, email_verified)
SELECT s.id, s.username, s.email, owner.password, s.display_name, true, true
FROM users owner CROSS JOIN (VALUES
    ('00000000-0000-4000-8000-000000005601'::uuid, 'demo.standard', 'standard@example.test', 'Chủ trại Tiêu chuẩn'),
    ('00000000-0000-4000-8000-000000005621'::uuid, 'demo.grace', 'grace@example.test', 'Chủ trại đang ân hạn'),
    ('00000000-0000-4000-8000-000000005631'::uuid, 'demo.overlimit', 'overlimit@example.test', 'Chủ trại vượt hạn mức')
) AS s(id, username, email, display_name)
WHERE owner.username='demo.owner'
ON CONFLICT (id) DO NOTHING;

INSERT INTO farms(id, name, status) VALUES
    ('00000000-0000-4000-8000-000000005602', 'Trại Tiêu chuẩn 1', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000005603', 'Trại Tiêu chuẩn 2', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000005622', 'Trại đang ân hạn', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000005632', 'Trại vượt hạn mức', 'ACTIVE')
ON CONFLICT (id) DO NOTHING;

INSERT INTO farm_memberships(id, farm_id, user_id, farm_role, status) VALUES
    ('00000000-0000-4000-8000-000000005604', '00000000-0000-4000-8000-000000005602',
     '00000000-0000-4000-8000-000000005601', 'FARM_OWNER', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000005605', '00000000-0000-4000-8000-000000005603',
     '00000000-0000-4000-8000-000000005601', 'FARM_OWNER', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000005623', '00000000-0000-4000-8000-000000005622',
     '00000000-0000-4000-8000-000000005621', 'FARM_OWNER', 'ACTIVE'),
    ('00000000-0000-4000-8000-000000005633', '00000000-0000-4000-8000-000000005632',
     '00000000-0000-4000-8000-000000005631', 'FARM_OWNER', 'ACTIVE')
ON CONFLICT (id) DO NOTHING;

INSERT INTO owner_free_allocations(owner_user_id, farm_id, source) VALUES
    ('10000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'BACKFILL'),
    ('00000000-0000-4000-8000-000000005601', '00000000-0000-4000-8000-000000005602', 'BACKFILL'),
    ('00000000-0000-4000-8000-000000005621', '00000000-0000-4000-8000-000000005622', 'BACKFILL'),
    ('00000000-0000-4000-8000-000000005631', '00000000-0000-4000-8000-000000005632', 'BACKFILL')
ON CONFLICT (owner_user_id) DO NOTHING;

INSERT INTO owner_plan_terms(id, owner_user_id, service_plan_id, herd_size, price_vnd,
                             effective_at, policy_snapshot, policy_revision)
SELECT '00000000-0000-4000-8000-000000005614', u.id, o.plan_id, o.cows, 0,
       transaction_timestamp(), o.policy, o.revision
FROM users u CROSS JOIN owner_free_offer o
WHERE u.username='demo.owner'
  AND NOT EXISTS (SELECT 1 FROM owner_plan_terms t WHERE t.owner_user_id=u.id)
ON CONFLICT DO NOTHING;

-- Match the account resolver's seven-day grace window. The expired over-limit term is kept as history.
WITH demo(id, username, cows, offset_days) AS (
    VALUES
        ('00000000-0000-4000-8000-000000005615'::uuid, 'demo.standard', 200, 350),
        ('00000000-0000-4000-8000-000000005624'::uuid, 'demo.grace', 200, -2),
        ('00000000-0000-4000-8000-000000005634'::uuid, 'demo.overlimit', 100, -8)
), paid AS (
    SELECT demo.*, u.id AS owner_id, p.id AS plan_id, p.formula, p.formula_revision,
           transaction_timestamp() + make_interval(days => demo.offset_days) AS expires_at
    FROM demo JOIN users u ON u.username=demo.username
    CROSS JOIN service_plans p WHERE p.code='OWNER_STANDARD'
)
INSERT INTO owner_plan_terms(id, owner_user_id, service_plan_id, herd_size, price_vnd, effective_at,
                             expires_at, policy_snapshot, policy_revision)
SELECT id, owner_id, plan_id, cows,
       (formula->>'baseFeeVnd')::bigint+(formula->>'perCowVnd')::bigint*(cows-(formula->>'freeCows')::int),
       expires_at - interval '1 year', expires_at,
       jsonb_build_object('schemaVersion',3,
           'capabilities', jsonb_build_array('AI_AGENT','AI_VISION','FCR_REPORT','LOT_PROFIT'),
           'limits', jsonb_build_object(
               'activeCattle', cows,
               'workerSeats', (formula->>'staffBase')::int+(formula->>'staffPerStep')::int*(cows/50),
               'farms', (formula->>'farms')::int,
               'aiVisionMonthly', round((formula->>'scanBase')::numeric+(formula->>'scanPerCow')::numeric*cows)::bigint,
               'aiAgentMonthly', round((formula->>'botBase')::numeric+(formula->>'botPerCow')::numeric*cows)::bigint
           )), formula_revision
FROM paid
WHERE NOT EXISTS (SELECT 1 FROM owner_plan_terms t WHERE t.owner_user_id=paid.owner_id)
ON CONFLICT DO NOTHING;

-- An actual herd above Basic's 50-cow limit drives the OVER_LIMIT state.
INSERT INTO barns(id,farm_id,name,capacity,status,description,layout_type)
VALUES ('30010000-0000-0000-0000-000000000001','00000000-0000-4000-8000-000000005632',
        'Chuồng vỗ béo',60,'ACTIVE','Chuồng của đàn demo vượt hạn mức.','GROUP')
ON CONFLICT (id) DO NOTHING;

INSERT INTO production_batches(id,farm_id,name,start_date,status,barn_id)
VALUES ('31010000-0000-0000-0000-000000000001','00000000-0000-4000-8000-000000005632',
        'Vỗ béo · ' || to_char(CURRENT_DATE - 90,'DD/MM/YYYY'),CURRENT_DATE - 90,'ACTIVE',
        '30010000-0000-0000-0000-000000000001')
ON CONFLICT (id) DO UPDATE SET name=EXCLUDED.name,start_date=EXCLUDED.start_date;

-- The keeper is a worker of this farm. The same demo worker also has a separate membership at Đồng Xanh.
INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
VALUES ('21010000-0000-0000-0000-000000000001','00000000-0000-4000-8000-000000005632',
        '10000000-0000-0000-0000-000000000003','FIELD_WORKER','ACTIVE')
ON CONFLICT (id) DO NOTHING;
WITH demo AS (
    SELECT '00000000-0000-4000-8000-000000005632'::uuid AS farm, n,
           lpad(n::text, 12, '0') AS suffix
    FROM generate_series(1,51) n
)
INSERT INTO cattle(id, farm_id, code, breed, sex, birth_date, status, barn_id, production_batch_id)
SELECT ('43010000-0000-0000-0000-' || suffix)::uuid, farm, 'SC-VHM-' || lpad(n::text, 3, '0'),
       'Brahman lai', CASE WHEN n % 2 = 0 THEN 'FEMALE' ELSE 'MALE' END, CURRENT_DATE - 450 - n, 'ACTIVE',
       '30010000-0000-0000-0000-000000000001', '31010000-0000-0000-0000-000000000001'
FROM demo
ON CONFLICT (id) DO UPDATE SET barn_id=EXCLUDED.barn_id, production_batch_id=EXCLUDED.production_batch_id;

INSERT INTO cattle_intake_records(id, farm_id, cattle_id, source, entry_date,
                                  purchase_price, initial_weight_kg, initial_health_status, created_by)
SELECT ('44010000-0000-0000-0000-' || right(c.id::text,12))::uuid, c.farm_id, c.id,
       'Hợp tác xã Tân Lập', CURRENT_DATE - 90, 18000000, 210 + right(c.id::text,2)::int, 'Khỏe mạnh',
       '00000000-0000-4000-8000-000000005631'
FROM cattle c
WHERE c.farm_id='00000000-0000-4000-8000-000000005632' AND c.id::text LIKE '43010000-%'
ON CONFLICT (id) DO NOTHING;

COMMIT;
