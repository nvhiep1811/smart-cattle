-- SmartCattle development seed: barns with cattle, recent health cases, weigh-ins and today's care.
-- Run AFTER seed-dev.sql (it reuses the demo farm, accounts and barns A/B) on a database at V90 or later. Transactional and idempotent:
-- re-running deletes and recreates its own rows (barns 30000000-…-0003..0007, cattle 43000000-…,
-- intake 44…, growth 45…, health 46…, care 47…, vaccination schedules 48… and targets 49…, vaccination records
-- 4b…, AI skin scans 4a…). Times are relative to the current day in
-- Asia/Ho_Chi_Minh, so the barn overview always has data for "today", the last 14 days and the last 60 days.
--   docker cp infrastructure/postgres/seed-dev-barns.sql smartcattle-db:/tmp/seed-dev-barns.sql
--   docker exec smartcattle-db psql -v ON_ERROR_STOP=1 -U smartcattle -d smartcattle_db -f /tmp/seed-dev-barns.sql

BEGIN;

-- Local business day and a local timestamp on a day relative to it.
CREATE FUNCTION pg_temp.local_day(p_offset int) RETURNS date LANGUAGE sql AS
$$ SELECT (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date + p_offset $$;
CREATE FUNCTION pg_temp.local_at(p_offset int, p_time time) RETURNS timestamp LANGUAGE sql AS
$$ SELECT pg_temp.local_day(p_offset) + p_time $$;
CREATE FUNCTION pg_temp.uid(p_prefix text, p_n int) RETURNS uuid LANGUAGE sql AS
$$ SELECT (p_prefix || '-0000-0000-0000-' || lpad(p_n::text, 12, '0'))::uuid $$;

-- ---------------------------------------------------------------- clean up this seed's rows

DO $$
DECLARE ids uuid[];
BEGIN
    SELECT array_agg(id) INTO ids FROM cattle WHERE id::text LIKE '43000000-%';
    IF ids IS NOT NULL THEN
        DELETE FROM care_records WHERE cattle_id = ANY(ids);
        DELETE FROM treatment_records WHERE cattle_id = ANY(ids);
        DELETE FROM cattle_movement_records WHERE cattle_id = ANY(ids);
        DELETE FROM expense_records WHERE cattle_id = ANY(ids);
        DELETE FROM cattle_audit_logs WHERE cattle_id = ANY(ids);
        DELETE FROM cattle_batch_memberships WHERE cattle_id = ANY(ids);
    END IF;
END $$;
DELETE FROM diagnosis_records WHERE id::text LIKE '4a000000-%';
DELETE FROM diagnosis_previews WHERE id::text LIKE '4a000000-%';
DELETE FROM vaccination_records WHERE id::text LIKE '4b000000-%';
DELETE FROM vaccination_targets WHERE id::text LIKE '49000000-%';
DELETE FROM vaccination_schedules WHERE id::text LIKE '48000000-%';
DELETE FROM care_schedules WHERE id::text LIKE '47000000-%';
DELETE FROM health_records WHERE id::text LIKE '46000000-%';
DELETE FROM growth_records WHERE id::text LIKE '45000000-%';
DELETE FROM cattle_intake_records WHERE id::text LIKE '44000000-%';
DELETE FROM cattle WHERE id::text LIKE '43000000-%';
DELETE FROM barns WHERE id IN ('30000000-0000-0000-0000-000000000003', '30000000-0000-0000-0000-000000000004',
    '30000000-0000-0000-0000-000000000005', '30000000-0000-0000-0000-000000000006', '30000000-0000-0000-0000-000000000007');

-- ---------------------------------------------------------------- barns (A and B come from seed-dev.sql)

INSERT INTO barns (id, farm_id, name, capacity, status, description, purpose, layout_type, length_m, width_m, row_count, slots_per_row) VALUES
    ('30000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', 'Chuồng C - Bê cai sữa', 32, 'ACTIVE', 'Bê sau cai sữa, cho ăn ba bữa mỗi ngày.', 'WEANED_CALF', 'PEN', 16, 6, 2, 16),
    ('30000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', 'Chuồng D - Bò sinh sản', 20, 'ACTIVE', 'Bò cái sinh sản và bò chửa.', 'BREEDING', 'TIE_STALL', 20, 10, 2, 10),
    ('30000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000001', 'Chuồng cách ly', 6, 'ACTIVE', 'Theo dõi bò bệnh, tách khỏi đàn.', 'ISOLATION', 'PEN', 9, 4, 2, 3),
    ('30000000-0000-0000-0000-000000000006', '20000000-0000-0000-0000-000000000001', 'Chuồng F - Bò chờ xuất bán', 16, 'ACTIVE', 'Bò đạt trọng lượng, chờ xuất bán.', 'PRE_SALE', 'GROUP', 12, 6, NULL, NULL),
    ('30000000-0000-0000-0000-000000000007', '20000000-0000-0000-0000-000000000001', 'Chuồng G - Dự phòng', 20, 'INACTIVE', 'Đang sửa mái, chưa dùng.', NULL, 'GROUP', NULL, NULL, NULL, NULL);

-- ---------------------------------------------------------------- cattle, intake and weigh-ins

DO $$
DECLARE
    farm uuid := '20000000-0000-0000-0000-000000000001';
    owner uuid := '10000000-0000-0000-0000-000000000002';
    worker uuid := '10000000-0000-0000-0000-000000000003';
    -- barn, how many, base weight, breed, sex
    plan jsonb := '[
      {"barn":"30000000-0000-0000-0000-000000000001","count":15,"base":400,"breed":"Brahman lai","sex":"MALE"},
      {"barn":"30000000-0000-0000-0000-000000000002","count":9,"base":255,"breed":"Droughtmaster lai","sex":"MALE"},
      {"barn":"30000000-0000-0000-0000-000000000003","count":12,"base":160,"breed":"Brahman lai","sex":"FEMALE"},
      {"barn":"30000000-0000-0000-0000-000000000004","count":9,"base":395,"breed":"Red Sindhi","sex":"FEMALE"},
      {"barn":"30000000-0000-0000-0000-000000000005","count":2,"base":340,"breed":"Limousin lai","sex":"MALE"},
      {"barn":"30000000-0000-0000-0000-000000000006","count":6,"base":485,"breed":"Charolais lai","sex":"MALE"},
      {"barn":null,"count":3,"base":230,"breed":"Brahman lai","sex":"MALE"}
    ]';
    item jsonb;
    n int := 0;
    i int;
    k int;
    cow uuid;
    base numeric;
    gain numeric;
BEGIN
    FOR item IN SELECT * FROM jsonb_array_elements(plan) LOOP
        FOR i IN 1..(item->>'count')::int LOOP
            n := n + 1;
            cow := pg_temp.uid('43000000', n);
            base := (item->>'base')::numeric + (n * 7) % 30;
            gain := 0.55 + ((n * 13) % 50) / 100.0;   -- 0.55 – 1.04 kg/day
            INSERT INTO cattle (id, farm_id, code, breed, sex, birth_date, estimated_age_months, status, barn_id)
            VALUES (cow, farm, 'SC-27' || lpad(n::text, 3, '0'), item->>'breed', item->>'sex',
                    pg_temp.local_day(-420 - n * 9), NULL, 'ACTIVE', (item->>'barn')::uuid);
            INSERT INTO cattle_intake_records (id, farm_id, cattle_id, source, entry_date, purchase_price, initial_weight_kg, initial_health_status, created_by)
            VALUES (pg_temp.uid('44000000', n), farm, cow, 'Hợp tác xã Tân Lập', pg_temp.local_day(-90), 16000000 + n * 150000,
                    base - gain * 85, 'Khỏe mạnh', owner);
            -- Most animals are weighed weekly for 8 weeks (every 7th never), so the 30-day gain, the 30 days
            -- before it and the weekly trend all have data.
            IF n % 7 <> 0 THEN
                FOR k IN 0..7 LOOP
                    INSERT INTO growth_records (id, farm_id, cattle_id, measured_at, weight_kg, note, created_by)
                    VALUES (pg_temp.uid('45000000', n * 10 + k), farm, cow, pg_temp.local_at(-52 + 7 * k - n % 3, '07:30'),
                            round(base + gain * (7 * k - 28) + ((n + k) % 5) - 2, 1), 'Cân định kỳ.', worker);
                END LOOP;
            END IF;
        END LOOP;
    END LOOP;
END $$;

-- ---------------------------------------------------------------- slots (V90)

-- Pen and tie-stall cattle spread over their rows, leaving free slots in between.
UPDATE cattle c SET slot_no = s.slot
FROM (VALUES (25, 1), (26, 2), (27, 4), (28, 5), (29, 7), (30, 10), (31, 17), (32, 18), (33, 20), (34, 23), (35, 26), (36, 30),
             (37, 1), (38, 2), (39, 3), (40, 5), (41, 6), (42, 11), (43, 12), (44, 14), (45, 15),
             (46, 1), (47, 4)) AS s(n, slot)
WHERE c.id = pg_temp.uid('43000000', s.n);

-- ---------------------------------------------------------------- health cases in the last 14 days

-- cattle numbers: A 1–15, B 16–24, C 25–36, D 37–45, cách ly 46–47, F 48–53, chưa xếp chuồng 54–56
INSERT INTO health_records (id, farm_id, cattle_id, observed_at, symptoms, temperature, severity, follow_up, created_by)
SELECT pg_temp.uid('46000000', x.n), '20000000-0000-0000-0000-000000000001', pg_temp.uid('43000000', x.cow),
       pg_temp.local_at(x.day_offset, '08:15'), x.symptoms, x.temp, x.severity, x.follow_up, '10000000-0000-0000-0000-000000000003'
FROM (VALUES
    (1, 3,  -1, 'Sốt cao, bỏ ăn, thở nhanh.', 40.6, 'SEVERE', 'Báo thú y, chuyển chuồng cách ly nếu không giảm sốt.'),
    (2, 9,  -4, 'Ho, chảy nước mũi.', 39.6, 'MODERATE', 'Theo dõi thân nhiệt 2 lần/ngày.'),
    (3, 12, -6, 'Ăn chậm hơn thường ngày.', 39.1, 'MILD', 'Theo dõi lượng ăn.'),
    (4, 19, -2, 'Tiêu chảy nhẹ, mất nước.', 39.4, 'MODERATE', 'Bù điện giải, theo dõi phân.'),
    (5, 28, -8, 'Trầy da ở chân sau.', 38.9, 'MILD', 'Sát trùng vết thương.'),
    (6, 46, -2, 'Viêm da nổi cục, sốt.', 40.2, 'SEVERE', 'Cách ly, điều trị theo phác đồ thú y.'),
    (7, 47, -5, 'Chảy dãi, loét miệng nhẹ.', 39.5, 'MODERATE', 'Theo dõi lở mồm long móng.'),
    (8, 55, -3, 'Ho khan.', 39.3, 'MODERATE', 'Xếp vào chuồng cách ly nếu nặng hơn.'),
    (9, 5,  -20, 'Sốt nhẹ (đã khỏi).', 39.2, 'MODERATE', 'Đã ổn.'),
    (10, 40, -3, 'Sưng khớp chân trước, đi khập khiễng.', 39.0, 'MODERATE', 'Hạn chế vận động, theo dõi khớp.')
) AS x(n, cow, day_offset, symptoms, temp, severity, follow_up);

-- ---------------------------------------------------------------- care schedules
-- History only (three days back, closed): daily work comes from the lots' care plans, handed out by the owner.

INSERT INTO care_schedules (id, farm_id, barn_id, cattle_id, task_content, scheduled_at, priority, assigned_membership_id, status, created_by)
SELECT pg_temp.uid('47000000', x.n), '20000000-0000-0000-0000-000000000001',
       x.barn::uuid, CASE WHEN x.cow IS NULL THEN NULL ELSE pg_temp.uid('43000000', x.cow) END,
       x.task, pg_temp.local_at(x.day_offset - 3, x.at::time), x.priority, '21000000-0000-0000-0000-000000000002',
       CASE WHEN x.status = 'COMPLETED' THEN 'COMPLETED' ELSE 'CANCELLED' END,
       '10000000-0000-0000-0000-000000000002'
FROM (VALUES
    (1, '30000000-0000-0000-0000-000000000001', NULL, 'Vệ sinh máng ăn và máng uống', 0, '07:00', 'NORMAL', 'PLANNED'),
    (2, NULL, 3, 'Đo thân nhiệt và cho uống thuốc hạ sốt', 0, '09:00', 'HIGH', 'PLANNED'),
    (3, '30000000-0000-0000-0000-000000000002', NULL, 'Bổ sung khoáng vào khẩu phần', 0, '10:30', 'NORMAL', 'IN_PROGRESS'),
    (4, '30000000-0000-0000-0000-000000000003', NULL, 'Cho bê ăn bữa trưa', 0, '11:00', 'NORMAL', 'PLANNED'),
    (5, '30000000-0000-0000-0000-000000000003', NULL, 'Kiểm tra cân nặng bê mới cai sữa', 0, '15:00', 'NORMAL', 'PLANNED'),
    (6, NULL, 28, 'Sát trùng vết trầy chân sau', 0, '16:00', 'LOW', 'PLANNED'),
    (7, '30000000-0000-0000-0000-000000000005', NULL, 'Phun sát trùng chuồng cách ly', 0, '08:00', 'URGENT', 'PLANNED'),
    (8, NULL, 46, 'Tiêm thuốc theo phác đồ thú y', 0, '14:00', 'URGENT', 'PLANNED'),
    (9, '30000000-0000-0000-0000-000000000004', NULL, 'Kiểm tra bò chửa sắp đẻ', 0, '17:00', 'HIGH', 'PLANNED'),
    (10, '30000000-0000-0000-0000-000000000001', NULL, 'Dọn phân và thay rơm lót', 0, '06:00', 'NORMAL', 'COMPLETED'),
    (11, '30000000-0000-0000-0000-000000000002', NULL, 'Cân định kỳ cả chuồng', 1, '07:30', 'NORMAL', 'PLANNED'),
    (12, '30000000-0000-0000-0000-000000000006', NULL, 'Chuẩn bị hồ sơ xuất bán', 2, '09:00', 'NORMAL', 'PLANNED')
) AS x(n, barn, cow, task, day_offset, at, priority, status);

-- ---------------------------------------------------------------- vaccination and AI skin scans (health index)

-- Barn D: LMLM due in 6 days (on time). Isolation barn: haemorrhagic septicaemia was due 3 days ago (overdue).
INSERT INTO vaccination_schedules (id, farm_id, target_scope, barn_id, vaccine_name, prevented_disease, planned_dosage, scheduled_date, status, created_by)
VALUES (pg_temp.uid('48000000', 1), '20000000-0000-0000-0000-000000000001', 'BARN', '30000000-0000-0000-0000-000000000004',
        'LMLM mũi 2', 'Lở mồm long móng', '2 ml tiêm bắp', pg_temp.local_day(6), 'PLANNED', '10000000-0000-0000-0000-000000000002'),
       (pg_temp.uid('48000000', 2), '20000000-0000-0000-0000-000000000001', 'BARN', '30000000-0000-0000-0000-000000000005',
        'Tụ huyết trùng', 'Tụ huyết trùng trâu bò', '2 ml tiêm dưới da', pg_temp.local_day(-3), 'PLANNED', '10000000-0000-0000-0000-000000000002');
INSERT INTO vaccination_targets (id, farm_id, schedule_id, cattle_id, selected, status)
SELECT pg_temp.uid('49000000', n), '20000000-0000-0000-0000-000000000001',
       pg_temp.uid('48000000', CASE WHEN n <= 45 THEN 1 ELSE 2 END), pg_temp.uid('43000000', n), true, 'PENDING'
FROM generate_series(37, 47) AS n;
-- Barn C: first dose given 20 days ago.
INSERT INTO vaccination_records (id, farm_id, cattle_id, vaccine_name, dosage, vaccinated_at, created_by)
SELECT pg_temp.uid('4b000000', n), '20000000-0000-0000-0000-000000000001', pg_temp.uid('43000000', n),
       'LMLM mũi 1', '2 ml tiêm bắp', pg_temp.local_at(-20, '08:00'), '10000000-0000-0000-0000-000000000003'
FROM generate_series(25, 36) AS n;

-- Saved AI skin scans: lumpy skin disease suspected on cows 46 and 3, the rest of barn D healthy.
INSERT INTO diagnosis_previews (id, farm_id, cattle_id, created_by, result, image_sha256, media_type, image_object_key,
                                created_at, expires_at, next_cleanup_at, state, version, attempt_token, diagnosis_id)
SELECT pg_temp.uid('4a000000', x.cow), '20000000-0000-0000-0000-000000000001', pg_temp.uid('43000000', x.cow),
       '10000000-0000-0000-0000-000000000002', '{}'::jsonb, repeat('b', 64), 'image/jpeg',
       'farms/20000000-0000-0000-0000-000000000001/diagnosis-previews/' || pg_temp.uid('4a000000', x.cow) || '/' || repeat('b', 64) || '.jpg',
       now() - make_interval(days => x.days_ago), now() - make_interval(days => x.days_ago) + interval '1 hour',
       now() - make_interval(days => x.days_ago) + interval '1 hour', 'SAVED', 1, gen_random_uuid(), pg_temp.uid('4a000000', x.cow)
FROM (VALUES (46, 1), (3, 2), (37, 9), (38, 9), (39, 13), (41, 6), (42, 21), (43, 4), (44, 9), (45, 13)) AS x(cow, days_ago);
INSERT INTO diagnosis_records (id, farm_id, cattle_id, preview_id, created_by, image_object_key, media_type, predicted_label,
                               confidence, model_version, disease_name, description, is_healthy, processing_time_ms, disclaimer, analyzed_at)
SELECT p.id, p.farm_id, p.cattle_id, p.id, p.created_by, 'dev/seed/skin.jpg', 'image/jpeg', x.label, x.confidence, 'dev-seed',
       CASE WHEN x.label = 'LSD' THEN 'Viêm da nổi cục' ELSE 'Khoẻ mạnh' END,
       CASE WHEN x.label = 'LSD' THEN 'Nốt sần nổi trên da vùng cổ và vai.' ELSE 'Không thấy tổn thương da.' END,
       x.label = 'HEALTHY', 820, 'Kết quả AI chỉ để tham khảo, cần bác sĩ thú y xác nhận.', p.created_at
FROM diagnosis_previews p
JOIN (VALUES (46, 'LSD', 81.0), (3, 'LSD', 74.0), (37, 'HEALTHY', 97.0), (38, 'HEALTHY', 95.0), (39, 'HEALTHY', 91.0),
             (41, 'HEALTHY', 96.0), (42, 'HEALTHY', 93.0), (43, 'HEALTHY', 98.0), (44, 'HEALTHY', 92.0), (45, 'HEALTHY', 94.0))
     AS x(cow, label, confidence) ON p.id = pg_temp.uid('4a000000', x.cow);

-- One lot, one barn: animals seeded into a placed lot's barn join the lot, as V132 does for existing farms.
CREATE TEMP TABLE lot_barn_joins ON COMMIT DROP AS
SELECT c.farm_id, c.id AS cattle_id, pb.id AS lot, statement_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh' AS at
FROM cattle c JOIN production_batches pb ON pb.farm_id = c.farm_id AND pb.barn_id = c.barn_id AND pb.status = 'ACTIVE'
WHERE c.status = 'ACTIVE' AND c.deleted_at IS NULL AND c.production_batch_id IS DISTINCT FROM pb.id;

UPDATE cattle_batch_memberships m SET effective_to = greatest(m.effective_from, j.at)
FROM lot_barn_joins j
WHERE m.farm_id = j.farm_id AND m.cattle_id = j.cattle_id AND m.effective_to IS NULL;

INSERT INTO cattle_batch_memberships(id, farm_id, cattle_id, production_batch_id, effective_from, source)
SELECT gen_random_uuid(), j.farm_id, j.cattle_id, j.lot,
       greatest(j.at, coalesce((SELECT max(m.effective_to) FROM cattle_batch_memberships m
                                WHERE m.farm_id = j.farm_id AND m.cattle_id = j.cattle_id), j.at)), 'REASSIGN'
FROM lot_barn_joins j;

UPDATE cattle c SET production_batch_id = j.lot, updated_at = now()
FROM lot_barn_joins j
WHERE c.farm_id = j.farm_id AND c.id = j.cattle_id;

COMMIT;
