-- SmartCattle development/demo seed data.
-- Run only against a local development database AFTER Core Service has completed Flyway.
-- This script is transactional and idempotent for its fixed demo IDs. Re-running resets those demo rows;
-- do not reuse the demo accounts or farm for real/shared data.
-- PowerShell from repository root (adjust DB/user if your compose env overrides defaults):
--   docker cp infrastructure/postgres/seed-dev.sql smartcattle-db:/tmp/seed-dev.sql
--   docker exec smartcattle-db psql -v ON_ERROR_STOP=1 -U smartcattle -d smartcattle_db -f /tmp/seed-dev.sql
--   docker exec smartcattle-db rm /tmp/seed-dev.sql
--
-- Demo logins (all accounts): password = SmartCattleDev!2026
--   demo.admin   / admin@example.test   (SUPER_ADMIN)
--   demo.owner   / owner@example.test   (FARM_OWNER)
--   demo.worker1 / worker1@example.test (FIELD_WORKER)
--   demo.worker2 / worker2@example.test (FIELD_WORKER)
-- These credentials are intentionally public and MUST NOT be used outside local development.

BEGIN;
SET CONSTRAINTS ALL DEFERRED;

-- Stable IDs keep all references deterministic and make repeated execution idempotent.
INSERT INTO users (id, username, email, password, display_name, platform_role, enabled, created_at)
VALUES
    ('10000000-0000-0000-0000-000000000001', 'demo.admin',   'admin@example.test',   '$2b$10$DjJBoYw/LiB1bwHlkaYTdetAdDPl17ZBjow.jdOIIGq/CLJwNXfMe', 'SmartCattle Demo Admin', 'SUPER_ADMIN', TRUE, now() - interval '120 days'),
    ('10000000-0000-0000-0000-000000000002', 'demo.owner',   'owner@example.test',   '$2b$10$DjJBoYw/LiB1bwHlkaYTdetAdDPl17ZBjow.jdOIIGq/CLJwNXfMe', 'Nguyễn Minh An', NULL, TRUE, now() - interval '110 days'),
    ('10000000-0000-0000-0000-000000000003', 'demo.worker1', 'worker1@example.test', '$2b$10$DjJBoYw/LiB1bwHlkaYTdetAdDPl17ZBjow.jdOIIGq/CLJwNXfMe', 'Trần Quốc Bảo', NULL, TRUE, now() - interval '90 days'),
    ('10000000-0000-0000-0000-000000000004', 'demo.worker2', 'worker2@example.test', '$2b$10$DjJBoYw/LiB1bwHlkaYTdetAdDPl17ZBjow.jdOIIGq/CLJwNXfMe', 'Lê Thị Mai', NULL, TRUE, now() - interval '80 days')
ON CONFLICT (id) DO UPDATE SET
    username = EXCLUDED.username,
    email = EXCLUDED.email,
    password = EXCLUDED.password,
    display_name = EXCLUDED.display_name,
    platform_role = EXCLUDED.platform_role,
    enabled = EXCLUDED.enabled;

INSERT INTO farms (id, name, address, status, created_at)
VALUES ('20000000-0000-0000-0000-000000000001', 'Trang trại Đồng Xanh', 'Xã Tân Lập, huyện Đơn Dương, tỉnh Lâm Đồng', 'ACTIVE', now() - interval '240 days')
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, address = EXCLUDED.address, status = EXCLUDED.status;

INSERT INTO farm_memberships (id, farm_id, user_id, farm_role, status, created_at)
VALUES
    ('21000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 'FARM_OWNER', 'ACTIVE', now() - interval '110 days'),
    ('21000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000003', 'FIELD_WORKER', 'ACTIVE', now() - interval '90 days'),
    ('21000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000004', 'FIELD_WORKER', 'ACTIVE', now() - interval '80 days')
ON CONFLICT (id) DO UPDATE SET farm_id = EXCLUDED.farm_id, user_id = EXCLUDED.user_id,
    farm_role = EXCLUDED.farm_role, status = EXCLUDED.status;

-- The default free plan is inserted by Flyway V2 and retains this stable ID.
INSERT INTO farm_subscriptions (id, farm_id, service_plan_id, status, started_at, expires_at, auto_renew)
VALUES ('22000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001',
        '00000000-0000-0000-0000-000000000001', 'ACTIVE', now() - interval '90 days', NULL, FALSE)
ON CONFLICT (id) DO UPDATE SET farm_id = EXCLUDED.farm_id, service_plan_id = EXCLUDED.service_plan_id,
    status = EXCLUDED.status, started_at = EXCLUDED.started_at, expires_at = EXCLUDED.expires_at,
    auto_renew = EXCLUDED.auto_renew;

INSERT INTO barns (id, farm_id, name, capacity, status, description)
VALUES
    ('30000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'Chuồng A - Bò vỗ béo', 30, 'ACTIVE', 'Khu chuồng chính, có máng ăn và khu theo dõi riêng.'),
    ('30000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'Chuồng B - Bò tơ', 24, 'ACTIVE', 'Khu nuôi bò tơ và bò mới nhập đàn.')
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, capacity = EXCLUDED.capacity,
    status = EXCLUDED.status, description = EXCLUDED.description;

-- One lot, one barn: each running lot is placed in its barn (V131).
INSERT INTO production_batches (id, farm_id, name, start_date, expected_end_date, status, note, barn_id)
VALUES
    ('31000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'Lứa vỗ béo tháng này', CURRENT_DATE - 75, CURRENT_DATE + 45, 'ACTIVE', 'Lứa mẫu phục vụ theo dõi tăng trưởng và lập kế hoạch xuất bán.', '30000000-0000-0000-0000-000000000001'),
    ('31000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'Lứa bò tơ đầu năm', CURRENT_DATE - 180, NULL, 'ACTIVE', 'Nhóm bò tơ đang được theo dõi riêng.', '30000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, start_date = EXCLUDED.start_date,
    expected_end_date = EXCLUDED.expected_end_date, status = EXCLUDED.status, note = EXCLUDED.note, barn_id = EXCLUDED.barn_id;

INSERT INTO cattle (id, farm_id, code, breed, sex, birth_date, estimated_age_months, status, barn_id, production_batch_id, note)
VALUES
    ('40000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'SC-26001', 'Brahman lai', 'MALE',   CURRENT_DATE - 600, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000001', '31000000-0000-0000-0000-000000000001', 'Tăng trọng đều, dự kiến đưa vào kế hoạch bán.'),
    ('40000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'SC-26002', 'Limousin lai', 'FEMALE', CURRENT_DATE - 570, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000001', '31000000-0000-0000-0000-000000000001', 'Đang theo dõi sức khỏe định kỳ.'),
    ('40000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', 'SC-26003', 'Charolais lai', 'MALE',   CURRENT_DATE - 540, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000001', '31000000-0000-0000-0000-000000000001', NULL),
    ('40000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', 'SC-26004', 'Brahman lai', 'FEMALE', CURRENT_DATE - 510, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000001', '31000000-0000-0000-0000-000000000001', 'Đã hoàn tất mũi tiêm phòng gần nhất.'),
    ('40000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000001', 'SC-26005', 'Angus lai', 'MALE',     CURRENT_DATE - 480, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000001', '31000000-0000-0000-0000-000000000001', NULL),
    ('40000000-0000-0000-0000-000000000006', '20000000-0000-0000-0000-000000000001', 'SC-26006', 'Brahman lai', 'FEMALE', CURRENT_DATE - 390, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000002', '31000000-0000-0000-0000-000000000002', 'Bò tơ, theo dõi khẩu phần riêng.'),
    ('40000000-0000-0000-0000-000000000007', '20000000-0000-0000-0000-000000000001', 'SC-26007', 'Limousin lai', 'MALE',   CURRENT_DATE - 360, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000002', '31000000-0000-0000-0000-000000000002', NULL),
    ('40000000-0000-0000-0000-000000000008', '20000000-0000-0000-0000-000000000001', 'SC-26008', 'Charolais lai', 'FEMALE', CURRENT_DATE - 330, NULL, 'ACTIVE', '30000000-0000-0000-0000-000000000002', '31000000-0000-0000-0000-000000000002', 'Được phân công theo dõi tại chuồng B.')
ON CONFLICT (id) DO UPDATE SET code = EXCLUDED.code, breed = EXCLUDED.breed, sex = EXCLUDED.sex,
    birth_date = EXCLUDED.birth_date, estimated_age_months = EXCLUDED.estimated_age_months,
    status = EXCLUDED.status, barn_id = EXCLUDED.barn_id, production_batch_id = EXCLUDED.production_batch_id,
    note = EXCLUDED.note, deleted_at = NULL;

INSERT INTO cattle_intake_records (id, farm_id, cattle_id, source, entry_date, purchase_price, initial_weight_kg, initial_health_status, created_by)
VALUES
    ('41000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', 'Trại giống Minh Phát', CURRENT_DATE - 75, 18500000, 265, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002'),
    ('41000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', 'Hợp tác xã Tân Lập', CURRENT_DATE - 72, 17900000, 248, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002'),
    ('41000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000003', 'Trại giống Minh Phát', CURRENT_DATE - 70, 19100000, 272, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002'),
    ('41000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000004', 'Hộ chăn nuôi Nguyễn Văn Hòa', CURRENT_DATE - 66, 17400000, 239, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002'),
    ('41000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000005', 'Hợp tác xã Tân Lập', CURRENT_DATE - 62, 18800000, 258, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002'),
    ('41000000-0000-0000-0000-000000000006', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000006', 'Trại giống Đức Trọng', CURRENT_DATE - 40, 13200000, 182, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002'),
    ('41000000-0000-0000-0000-000000000007', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000007', 'Trại giống Đức Trọng', CURRENT_DATE - 38, 13900000, 195, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002'),
    ('41000000-0000-0000-0000-000000000008', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000008', 'Hộ chăn nuôi Trần Thị Lan', CURRENT_DATE - 35, 12800000, 176, 'Khỏe mạnh', '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO UPDATE SET source = EXCLUDED.source, entry_date = EXCLUDED.entry_date,
    purchase_price = EXCLUDED.purchase_price, initial_weight_kg = EXCLUDED.initial_weight_kg,
    initial_health_status = EXCLUDED.initial_health_status;

INSERT INTO growth_records (id, farm_id, cattle_id, measured_at, weight_kg, note, created_by)
VALUES
    ('42000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', now() - interval '45 days', 292, 'Cân định kỳ giữa kỳ.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', now() - interval '2 days', 326, 'Tăng trọng tốt.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', now() - interval '40 days', 270, 'Cân định kỳ giữa kỳ.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', now() - interval '1 day', 296, 'Khối lượng ổn định.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000003', now() - interval '3 days', 334, 'Đạt mốc theo dõi tháng.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000006', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000006', now() - interval '1 day', 207, 'Cân lần đầu sau khi ổn định đàn.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000007', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000007', now() - interval '2 days', 221, 'Tăng trưởng phù hợp.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000008', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000008', now() - interval '1 day', 198, 'Cân kiểm tra định kỳ.', '10000000-0000-0000-0000-000000000003'),
    ('42000000-0000-0000-0000-000000000009', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000005', now() - interval '2 days', 302, 'Đã sẵn sàng theo dõi cho kế hoạch xuất bán.', '10000000-0000-0000-0000-000000000003')
ON CONFLICT (id) DO UPDATE SET measured_at = EXCLUDED.measured_at, weight_kg = EXCLUDED.weight_kg,
    note = EXCLUDED.note, created_by = EXCLUDED.created_by;

INSERT INTO feed_types (id, farm_id, name, unit, kg_per_unit, reference_price, status)
VALUES
    ('50000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'Cỏ ủ chua', 'kg', 1, 1800, 'ACTIVE'),
    ('50000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'Cám hỗn hợp tăng trọng', 'kg', 1, 12500, 'ACTIVE')
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, unit = EXCLUDED.unit, kg_per_unit = EXCLUDED.kg_per_unit,
    reference_price = EXCLUDED.reference_price, status = EXCLUDED.status;

-- Daily work now comes from the lots' care plans; these older feeding schedules are cancelled (a finished DAILY
-- schedule still counts as unverified time for its person) and only keep
-- their feed logs (no daily 07:00 / 15:30 tasks beside the plan's own feeds).
INSERT INTO feeding_schedules (id, farm_id, barn_id, production_batch_id, feed_type_id, planned_quantity,
    scheduled_time, start_date, end_date, frequency, assigned_membership_id, status, created_by)
VALUES
    ('51000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', NULL, '50000000-0000-0000-0000-000000000001', 180, '07:00', CURRENT_DATE - 14, CURRENT_DATE - 1, 'DAILY', '21000000-0000-0000-0000-000000000002', 'CANCELLED', '10000000-0000-0000-0000-000000000002'),
    ('51000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', NULL, '31000000-0000-0000-0000-000000000002', '50000000-0000-0000-0000-000000000002', 28, '15:30', CURRENT_DATE - 7, CURRENT_DATE - 1, 'DAILY', '21000000-0000-0000-0000-000000000003', 'CANCELLED', '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO UPDATE SET barn_id = EXCLUDED.barn_id, production_batch_id = EXCLUDED.production_batch_id,
    feed_type_id = EXCLUDED.feed_type_id, planned_quantity = EXCLUDED.planned_quantity, scheduled_time = EXCLUDED.scheduled_time,
    start_date = EXCLUDED.start_date, end_date = EXCLUDED.end_date, frequency = EXCLUDED.frequency,
    assigned_membership_id = EXCLUDED.assigned_membership_id, status = EXCLUDED.status;

INSERT INTO daily_feed_logs (id, farm_id, barn_id, production_batch_id, feed_type_id, schedule_id, occurrence_at,
    fed_at, quantity, unit, unit_price, quantity_kg, cost_amount, note, status, created_by)
VALUES
    ('52000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', NULL, '50000000-0000-0000-0000-000000000001', '51000000-0000-0000-0000-000000000001', (CURRENT_DATE - 2)::timestamp + time '07:00', (CURRENT_DATE - 2)::timestamp + time '07:10', 180, 'kg', 1800, 180, 324000, 'Khẩu phần buổi sáng.', 'ACTIVE', '10000000-0000-0000-0000-000000000003'),
    ('52000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', NULL, '50000000-0000-0000-0000-000000000001', '51000000-0000-0000-0000-000000000001', (CURRENT_DATE - 1)::timestamp + time '07:00', (CURRENT_DATE - 1)::timestamp + time '07:05', 185, 'kg', 1800, 185, 333000, 'Điều chỉnh tăng nhẹ theo khối lượng đàn.', 'ACTIVE', '10000000-0000-0000-0000-000000000003'),
    ('52000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', NULL, '50000000-0000-0000-0000-000000000002', NULL, NULL, now() - interval '3 hours', 24, 'kg', 12500, 24, 300000, 'Bổ sung cám hỗn hợp.', 'ACTIVE', '10000000-0000-0000-0000-000000000003')
ON CONFLICT (id) DO UPDATE SET barn_id = EXCLUDED.barn_id, production_batch_id = EXCLUDED.production_batch_id,
    feed_type_id = EXCLUDED.feed_type_id, schedule_id = EXCLUDED.schedule_id, occurrence_at = EXCLUDED.occurrence_at,
    fed_at = EXCLUDED.fed_at, quantity = EXCLUDED.quantity, unit = EXCLUDED.unit, unit_price = EXCLUDED.unit_price,
    quantity_kg = EXCLUDED.quantity_kg, cost_amount = EXCLUDED.cost_amount, note = EXCLUDED.note,
    status = EXCLUDED.status, created_by = EXCLUDED.created_by;

INSERT INTO care_schedules (id, farm_id, barn_id, cattle_id, task_content, scheduled_at, priority,
    assigned_membership_id, status, created_by)
VALUES
    ('53000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', NULL, 'Kiểm tra thể trạng và vệ sinh máng uống', now() + interval '1 day', 'NORMAL', '21000000-0000-0000-0000-000000000002', 'CANCELLED', '10000000-0000-0000-0000-000000000002'),
    ('53000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000002', 'Theo dõi sức khỏe sau điều trị', now() - interval '2 days', 'HIGH', '21000000-0000-0000-0000-000000000003', 'COMPLETED', '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO UPDATE SET barn_id = EXCLUDED.barn_id, cattle_id = EXCLUDED.cattle_id,
    task_content = EXCLUDED.task_content, scheduled_at = EXCLUDED.scheduled_at, priority = EXCLUDED.priority,
    assigned_membership_id = EXCLUDED.assigned_membership_id, status = EXCLUDED.status;

INSERT INTO care_records (id, farm_id, barn_id, cattle_id, schedule_id, performed_at, content, result, note, created_by)
VALUES ('54000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', NULL,
        '40000000-0000-0000-0000-000000000002', '53000000-0000-0000-0000-000000000002', now() - interval '2 days',
        'Kiểm tra sức khỏe sau điều trị', 'Bò ăn uống bình thường, không ghi nhận triệu chứng mới.', 'Tiếp tục theo dõi trong tuần.',
        '10000000-0000-0000-0000-000000000004')
ON CONFLICT (id) DO UPDATE SET schedule_id = EXCLUDED.schedule_id, performed_at = EXCLUDED.performed_at,
    content = EXCLUDED.content, result = EXCLUDED.result, note = EXCLUDED.note, created_by = EXCLUDED.created_by;

-- No ready-made work: the owner hands out each day's plan work in "Giao việc hôm nay" (no stale demo tasks).
DELETE FROM notifications WHERE id = '81000000-0000-0000-0000-000000000002';
DELETE FROM work_tasks WHERE id IN ('55000000-0000-0000-0000-000000000001', '55000000-0000-0000-0000-000000000002');

INSERT INTO medications (id, farm_id, name, dosage_form, unit, basic_instructions, withdrawal_period_days, reference_price, status)
VALUES ('60000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'Vitamin tổng hợp cho bò', 'Dung dịch uống', 'ml', 'Sử dụng theo hướng dẫn của bác sĩ thú y.', 0, 950, 'ACTIVE')
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, dosage_form = EXCLUDED.dosage_form, unit = EXCLUDED.unit,
    basic_instructions = EXCLUDED.basic_instructions, withdrawal_period_days = EXCLUDED.withdrawal_period_days,
    reference_price = EXCLUDED.reference_price, status = EXCLUDED.status;

INSERT INTO health_records (id, farm_id, cattle_id, observed_at, symptoms, temperature, severity, follow_up, note, created_by)
VALUES ('61000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002',
        now() - interval '5 days', 'Ăn chậm hơn thường ngày, hơi mệt.', 39.4, 'MILD', 'Theo dõi thân nhiệt và lượng ăn trong 3 ngày.', 'Dữ liệu mẫu để minh họa hồ sơ sức khỏe.', '10000000-0000-0000-0000-000000000003')
ON CONFLICT (id) DO UPDATE SET observed_at = EXCLUDED.observed_at, symptoms = EXCLUDED.symptoms,
    temperature = EXCLUDED.temperature, severity = EXCLUDED.severity, follow_up = EXCLUDED.follow_up,
    note = EXCLUDED.note, created_by = EXCLUDED.created_by;

INSERT INTO treatment_records (id, farm_id, cattle_id, health_record_id, medication_id, condition_description,
    dosage, started_at, ended_at, result, quantity_used, unit_price, cost_amount, medication_name, medication_unit,
    dosage_form, basic_instructions, withdrawal_period_days, created_by)
VALUES ('62000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002',
        '61000000-0000-0000-0000-000000000001', '60000000-0000-0000-0000-000000000001', 'Bổ sung vitamin theo dõi thể trạng.',
        '10 ml mỗi ngày trong 3 ngày', now() - interval '5 days', now() - interval '2 days', 'Thể trạng cải thiện, ăn uống bình thường.',
        30, 950, 28500, 'Vitamin tổng hợp cho bò', 'ml', 'Dung dịch uống', 'Sử dụng theo hướng dẫn của bác sĩ thú y.', 0,
        '10000000-0000-0000-0000-000000000003')
ON CONFLICT (id) DO UPDATE SET health_record_id = EXCLUDED.health_record_id, medication_id = EXCLUDED.medication_id,
    condition_description = EXCLUDED.condition_description, dosage = EXCLUDED.dosage, started_at = EXCLUDED.started_at,
    ended_at = EXCLUDED.ended_at, result = EXCLUDED.result, quantity_used = EXCLUDED.quantity_used,
    unit_price = EXCLUDED.unit_price, cost_amount = EXCLUDED.cost_amount, medication_name = EXCLUDED.medication_name,
    medication_unit = EXCLUDED.medication_unit, dosage_form = EXCLUDED.dosage_form,
    basic_instructions = EXCLUDED.basic_instructions, withdrawal_period_days = EXCLUDED.withdrawal_period_days,
    created_by = EXCLUDED.created_by;

-- Done three days ago (its target is COMPLETED); an open one with no time would block its person's new work.
INSERT INTO vaccination_schedules (id, farm_id, target_scope, barn_id, vaccine_name, prevented_disease,
    planned_dosage, scheduled_date, assigned_membership_id, status, created_by)
VALUES ('63000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'BARN',
        '30000000-0000-0000-0000-000000000001', 'Vaccine lở mồm long móng', 'Lở mồm long móng', '2 ml/con',
        CURRENT_DATE - 3, '21000000-0000-0000-0000-000000000002', 'COMPLETED', '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO UPDATE SET target_scope = EXCLUDED.target_scope, barn_id = EXCLUDED.barn_id,
    vaccine_name = EXCLUDED.vaccine_name, prevented_disease = EXCLUDED.prevented_disease,
    planned_dosage = EXCLUDED.planned_dosage, scheduled_date = EXCLUDED.scheduled_date,
    assigned_membership_id = EXCLUDED.assigned_membership_id, status = EXCLUDED.status, created_by = EXCLUDED.created_by;

INSERT INTO vaccination_targets (id, farm_id, schedule_id, cattle_id, selected, status, reason)
VALUES
    ('64000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '63000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', TRUE, 'COMPLETED', NULL),
    ('64000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '63000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000002', TRUE, 'PENDING', NULL),
    ('64000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '63000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000003', TRUE, 'PENDING', NULL)
ON CONFLICT (id) DO UPDATE SET cattle_id = EXCLUDED.cattle_id, selected = EXCLUDED.selected,
    status = EXCLUDED.status, reason = EXCLUDED.reason;

INSERT INTO vaccination_records (id, farm_id, cattle_id, schedule_id, target_id, vaccine_name, dosage,
    vaccinated_at, vaccine_lot, reaction, note, created_by)
VALUES ('65000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001',
        '63000000-0000-0000-0000-000000000001', '64000000-0000-0000-0000-000000000001', 'Vaccine lở mồm long móng', '2 ml',
        now() - interval '1 hour', 'LMLM-DEMO-2026-01', NULL, 'Không ghi nhận phản ứng bất thường.', '10000000-0000-0000-0000-000000000003')
ON CONFLICT (id) DO UPDATE SET vaccine_name = EXCLUDED.vaccine_name, dosage = EXCLUDED.dosage,
    vaccinated_at = EXCLUDED.vaccinated_at, vaccine_lot = EXCLUDED.vaccine_lot,
    reaction = EXCLUDED.reaction, note = EXCLUDED.note, created_by = EXCLUDED.created_by;

INSERT INTO expense_records (id, farm_id, barn_id, cattle_id, production_batch_id, category, amount,
    incurred_date, description, feed_type_id, medication_id, work_task_id, created_by, source_type, source_id, status)
VALUES
    ('70000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000001', NULL, 'INTAKE', 18500000, CURRENT_DATE - 75, 'Chi phí nhập bò SC-26001.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000001', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000002', NULL, 'INTAKE', 17900000, CURRENT_DATE - 72, 'Chi phí nhập bò SC-26002.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000002', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000003', NULL, 'INTAKE', 19100000, CURRENT_DATE - 70, 'Chi phí nhập bò SC-26003.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000003', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000004', NULL, 'INTAKE', 17400000, CURRENT_DATE - 66, 'Chi phí nhập bò SC-26004.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000004', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000005', NULL, 'INTAKE', 18800000, CURRENT_DATE - 62, 'Chi phí nhập bò SC-26005.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000005', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000006', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000006', NULL, 'INTAKE', 13200000, CURRENT_DATE - 40, 'Chi phí nhập bò SC-26006.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000006', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000007', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000007', NULL, 'INTAKE', 13900000, CURRENT_DATE - 38, 'Chi phí nhập bò SC-26007.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000007', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000008', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000008', NULL, 'INTAKE', 12800000, CURRENT_DATE - 35, 'Chi phí nhập bò SC-26008.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', 'INTAKE', '41000000-0000-0000-0000-000000000008', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000009', '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', NULL, NULL, 'FEED', 324000, CURRENT_DATE - 2, 'Chi phí thức ăn theo nhật ký cho ăn.', '50000000-0000-0000-0000-000000000001', NULL, NULL, '10000000-0000-0000-0000-000000000003', 'FEED', '52000000-0000-0000-0000-000000000001', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000010', '20000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', NULL, NULL, 'FEED', 333000, CURRENT_DATE - 1, 'Chi phí thức ăn theo nhật ký cho ăn.', '50000000-0000-0000-0000-000000000001', NULL, NULL, '10000000-0000-0000-0000-000000000003', 'FEED', '52000000-0000-0000-0000-000000000002', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000011', '20000000-0000-0000-0000-000000000001', NULL, NULL, '31000000-0000-0000-0000-000000000001', 'FEED', 300000, CURRENT_DATE - 3, 'Chi phí cám hỗn hợp theo nhật ký cho ăn.', '50000000-0000-0000-0000-000000000002', NULL, NULL, '10000000-0000-0000-0000-000000000003', 'FEED', '52000000-0000-0000-0000-000000000003', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000012', '20000000-0000-0000-0000-000000000001', NULL, '40000000-0000-0000-0000-000000000002', NULL, 'TREATMENT', 28500, CURRENT_DATE - 5, 'Chi phí chăm sóc sức khỏe mẫu.', NULL, '60000000-0000-0000-0000-000000000001', NULL, '10000000-0000-0000-0000-000000000003', 'TREATMENT', '62000000-0000-0000-0000-000000000001', 'ACTIVE'),
    ('70000000-0000-0000-0000-000000000013', '20000000-0000-0000-0000-000000000001', NULL, NULL, '31000000-0000-0000-0000-000000000001', 'TRANSPORT', 420000, CURRENT_DATE - 60, 'Chi phí vận chuyển lứa bò mẫu.', NULL, NULL, NULL, '10000000-0000-0000-0000-000000000002', NULL, NULL, 'ACTIVE')
ON CONFLICT (id) DO UPDATE SET barn_id = EXCLUDED.barn_id, cattle_id = EXCLUDED.cattle_id,
    production_batch_id = EXCLUDED.production_batch_id, category = EXCLUDED.category, amount = EXCLUDED.amount,
    incurred_date = EXCLUDED.incurred_date, description = EXCLUDED.description, feed_type_id = EXCLUDED.feed_type_id,
    medication_id = EXCLUDED.medication_id, work_task_id = EXCLUDED.work_task_id,
    created_by = EXCLUDED.created_by, source_type = EXCLUDED.source_type, source_id = EXCLUDED.source_id,
    status = EXCLUDED.status;

INSERT INTO sale_plans (id, farm_id, name, expected_sale_date, selection_criteria, note, status, created_by)
VALUES ('71000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'Kế hoạch xuất bán lứa tháng này',
        CURRENT_DATE + 45, 'Bò đạt từ 320 kg trở lên, sức khỏe ổn định.', 'Kế hoạch mẫu; chưa phải giao dịch bán thực tế.',
        'PLANNED', '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, expected_sale_date = EXCLUDED.expected_sale_date,
    selection_criteria = EXCLUDED.selection_criteria, note = EXCLUDED.note, status = EXCLUDED.status,
    created_by = EXCLUDED.created_by;

INSERT INTO sale_plan_items (id, farm_id, sale_plan_id, cattle_id, position, expected_weight_kg, expected_price_per_kg, preparation_status, note)
VALUES
    ('72000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '71000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', 1, 350, 78000, 'PLANNED', 'Ước tính theo lần cân gần nhất.'),
    ('72000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '71000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000003', 2, 360, 79000, 'READY', 'Đã kiểm tra hồ sơ và tình trạng sức khỏe.'),
    ('72000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '71000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000005', 3, 340, 77000, 'PLANNED', NULL)
ON CONFLICT (id) DO UPDATE SET position = EXCLUDED.position, expected_weight_kg = EXCLUDED.expected_weight_kg,
    expected_price_per_kg = EXCLUDED.expected_price_per_kg, preparation_status = EXCLUDED.preparation_status,
    note = EXCLUDED.note;

INSERT INTO notification_preferences (id, farm_membership_id, enabled_types, channels, quiet_hours_enabled,
    quiet_hours_start, quiet_hours_end, time_zone)
VALUES
    ('80000000-0000-0000-0000-000000000001', '21000000-0000-0000-0000-000000000001', ARRAY['SCHEDULE','HEALTH','WORK','SYSTEM'], ARRAY['IN_APP','EMAIL'], FALSE, NULL, NULL, 'Asia/Ho_Chi_Minh'),
    ('80000000-0000-0000-0000-000000000002', '21000000-0000-0000-0000-000000000002', ARRAY['SCHEDULE','HEALTH','WORK'], ARRAY['IN_APP','PUSH'], TRUE, '22:00', '06:00', 'Asia/Ho_Chi_Minh')
ON CONFLICT (id) DO UPDATE SET enabled_types = EXCLUDED.enabled_types, channels = EXCLUDED.channels,
    quiet_hours_enabled = EXCLUDED.quiet_hours_enabled, quiet_hours_start = EXCLUDED.quiet_hours_start,
    quiet_hours_end = EXCLUDED.quiet_hours_end, time_zone = EXCLUDED.time_zone;

INSERT INTO notifications (id, recipient_user_id, farm_id, type, title, content, priority, sent_at,
    read_at, related_resource_type, related_resource_id)
VALUES
    ('81000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'HEALTH', 'Cần theo dõi sức khỏe bò SC-26002', 'Đã ghi nhận tình trạng ăn chậm; vui lòng cập nhật kết quả theo dõi.', 'HIGH', now() - interval '4 days', NULL, 'CATTLE', '40000000-0000-0000-0000-000000000002'),
    ('81000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'SCHEDULE', 'Lịch tiêm phòng đã được cập nhật', 'Lịch tiêm vaccine lở mồm long móng được lên lịch trong hôm nay.', 'NORMAL', now() - interval '1 day', now() - interval '12 hours', 'VACCINATION_SCHEDULE', '63000000-0000-0000-0000-000000000001'),
    ('81000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', 'SYSTEM', 'Đồng bộ dữ liệu hoàn tất', 'Dữ liệu công việc trên thiết bị đã được đồng bộ.', 'NORMAL', now() - interval '30 minutes', NULL, 'FARM', '20000000-0000-0000-0000-000000000001')
ON CONFLICT (id) DO UPDATE SET recipient_user_id = EXCLUDED.recipient_user_id, farm_id = EXCLUDED.farm_id,
    type = EXCLUDED.type, title = EXCLUDED.title, content = EXCLUDED.content, priority = EXCLUDED.priority,
    sent_at = EXCLUDED.sent_at, read_at = EXCLUDED.read_at,
    related_resource_type = EXCLUDED.related_resource_type, related_resource_id = EXCLUDED.related_resource_id;

-- Working day for field staff (V127): 06:00–18:00 with a lunch break; re-running resets the breaks.
INSERT INTO farm_work_schedules (farm_id, starts_at, ends_at, updated_by, updated_at)
VALUES ('20000000-0000-0000-0000-000000000001', '06:00', '18:00', '10000000-0000-0000-0000-000000000002', now())
ON CONFLICT (farm_id) DO UPDATE SET starts_at = EXCLUDED.starts_at, ends_at = EXCLUDED.ends_at,
    updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at;
DELETE FROM farm_work_breaks WHERE farm_id = '20000000-0000-0000-0000-000000000001';
INSERT INTO farm_work_breaks (farm_id, starts_at, ends_at)
VALUES ('20000000-0000-0000-0000-000000000001', '11:00', '13:00');

-- Opening stock for the Kho board (V128): receipts, one loss and one issue; stock on hand is derived from these
-- and the feed logged since. Fixed ids keep re-runs idempotent.
INSERT INTO inventory_movements (id, farm_id, item_kind, feed_type_id, medication_id, movement, quantity, unit_price,
    occurred_at, note, created_by)
VALUES
    ('90000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'FEED',
     '50000000-0000-0000-0000-000000000001', NULL, 'RECEIPT', 3200, 1800, '2026-10-20 08:00', 'Tồn đầu kỳ',
     '10000000-0000-0000-0000-000000000002'),
    ('90000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'FEED',
     '50000000-0000-0000-0000-000000000001', NULL, 'LOSS', 60, NULL, '2026-10-27 17:00', 'Ẩm mốc góc kho',
     '10000000-0000-0000-0000-000000000002'),
    ('90000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', 'FEED',
     '50000000-0000-0000-0000-000000000002', NULL, 'RECEIPT', 400, 12500, '2026-10-20 08:00', 'Tồn đầu kỳ',
     '10000000-0000-0000-0000-000000000002'),
    ('90000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', 'MEDICATION', NULL,
     '60000000-0000-0000-0000-000000000001', 'RECEIPT', 500, 900, '2026-10-20 08:00', 'Tồn đầu kỳ',
     '10000000-0000-0000-0000-000000000002'),
    ('90000000-0000-0000-0000-000000000005', '20000000-0000-0000-0000-000000000001', 'MEDICATION', NULL,
     '60000000-0000-0000-0000-000000000001', 'ISSUE', 60, NULL, '2026-10-25 07:30', 'Bổ sung cho lô vỗ béo',
     '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO NOTHING;

-- A care method for the Phương pháp chăm sóc board (V129): Vỗ béo 40 ngày, as in the TemplateStock design.
INSERT INTO care_templates (id, farm_id, name, length_days, phases, tasks, created_by, updated_by)
VALUES ('91000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', 'Vỗ béo 40 ngày', 40,
    '[{"name": "Nhập và theo dõi", "fromDay": 1, "toDay": 7}, {"name": "Khẩu phần A", "fromDay": 8, "toDay": 20}, {"name": "Vỗ béo", "fromDay": 21, "toDay": 40}]'::jsonb,
    '[{"kind": "FEED", "title": "Cho ăn · khẩu phần A", "time": "06:00", "durationMinutes": 30, "fromDay": 1, "toDay": 40, "quantity": 4, "unit": "kg/con"}, {"kind": "FEED", "title": "Cho ăn · khẩu phần A", "time": "16:00", "durationMinutes": 30, "fromDay": 1, "toDay": 40, "quantity": 4, "unit": "kg/con"}, {"kind": "WATER", "title": "Kiểm tra máng uống", "time": "07:00", "durationMinutes": 15, "fromDay": 1, "toDay": 40, "quantity": null, "unit": null}, {"kind": "WATER", "title": "Kiểm tra máng uống", "time": "14:00", "durationMinutes": 15, "fromDay": 1, "toDay": 40, "quantity": null, "unit": null}, {"kind": "CARE", "title": "Đo nhiệt độ", "time": "07:30", "durationMinutes": 15, "fromDay": 1, "toDay": 7, "quantity": null, "unit": null}, {"kind": "CARE", "title": "Đo nhiệt độ", "time": "17:30", "durationMinutes": 15, "fromDay": 1, "toDay": 7, "quantity": null, "unit": null}, {"kind": "CLEAN", "title": "Dọn chuồng", "time": "17:00", "durationMinutes": 45, "fromDay": 1, "toDay": 40, "quantity": null, "unit": null}, {"kind": "VACCINE", "title": "Tiêm tụ huyết trùng", "time": "15:30", "durationMinutes": 40, "fromDay": 1, "toDay": 1, "quantity": null, "unit": null}, {"kind": "CARE", "title": "Tẩy giun", "time": "08:00", "durationMinutes": 60, "fromDay": 3, "toDay": 3, "quantity": null, "unit": null}, {"kind": "VACCINE", "title": "LMLM 1", "time": "08:00", "durationMinutes": 90, "fromDay": 14, "toDay": 14, "quantity": null, "unit": null}, {"kind": "FEED", "title": "Đổi cám", "time": "06:00", "durationMinutes": 30, "fromDay": 21, "toDay": 21, "quantity": null, "unit": null}, {"kind": "WEIGH", "title": "Cân 1", "time": "08:00", "durationMinutes": 60, "fromDay": 30, "toDay": 30, "quantity": null, "unit": null}, {"kind": "WEIGH", "title": "Cân xuất", "time": "08:00", "durationMinutes": 90, "fromDay": 40, "toDay": 40, "quantity": null, "unit": null}]'::jsonb,
    '10000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO NOTHING;

-- Lứa vỗ béo tháng này runs that method (today is its day 12); Lứa bò tơ đầu năm is left without one to apply.
INSERT INTO production_batch_care_plans (production_batch_id, farm_id, template_id, template_name, length_days,
    start_date, phases, tasks, applied_by, applied_at)
SELECT '31000000-0000-0000-0000-000000000001', farm_id, id, name, length_days, CURRENT_DATE - 11, phases, tasks,
    '10000000-0000-0000-0000-000000000002', now()
FROM care_templates WHERE id = '91000000-0000-0000-0000-000000000001'
ON CONFLICT (production_batch_id) DO NOTHING;

-- The method's tasks name what they use from the stock book (feed kg per head, medicine per head), so Kho counts
-- each lot's plan ahead; three medicines and their opening stock for that.
INSERT INTO medications (id, farm_id, name, dosage_form, unit, basic_instructions, withdrawal_period_days, reference_price, status)
VALUES
    ('60000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', 'Vắc-xin tụ huyết trùng', 'Tiêm', 'ml', 'Tiêm dưới da 2 ml/con.', 0, 4500, 'ACTIVE'),
    ('60000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', 'Vắc-xin LMLM', 'Tiêm', 'liều', 'Tiêm bắp 1 liều/con.', 0, 18000, 'ACTIVE'),
    ('60000000-0000-0000-0000-000000000004', '20000000-0000-0000-0000-000000000001', 'Ivermectin 1%', 'Tiêm', 'ml', '1 ml/50 kg thể trọng.', 28, 2200, 'ACTIVE')
ON CONFLICT (id) DO NOTHING;

INSERT INTO inventory_movements (id, farm_id, item_kind, feed_type_id, medication_id, movement, quantity, unit_price, occurred_at, note, created_by)
VALUES
    ('90000000-0000-0000-0000-000000000006', '20000000-0000-0000-0000-000000000001', 'MEDICATION', NULL,
     '60000000-0000-0000-0000-000000000002', 'RECEIPT', 6, 4500, '2026-10-20 08:00', 'Tồn đầu kỳ', '10000000-0000-0000-0000-000000000002'),
    ('90000000-0000-0000-0000-000000000007', '20000000-0000-0000-0000-000000000001', 'MEDICATION', NULL,
     '60000000-0000-0000-0000-000000000003', 'RECEIPT', 25, 18000, '2026-10-20 08:00', 'Tồn đầu kỳ', '10000000-0000-0000-0000-000000000002'),
    ('90000000-0000-0000-0000-000000000008', '20000000-0000-0000-0000-000000000001', 'MEDICATION', NULL,
     '60000000-0000-0000-0000-000000000004', 'RECEIPT', 50, 2200, '2026-10-20 08:00', 'Tồn đầu kỳ', '10000000-0000-0000-0000-000000000002')
ON CONFLICT (id) DO NOTHING;

-- Feeds use Cám hỗn hợp tăng trọng; the vaccines and the deworming name their medicine and dose per head.
UPDATE care_templates t SET tasks = (
    SELECT jsonb_agg(CASE
        WHEN x->>'kind' = 'FEED' AND x->>'title' LIKE 'Cho ăn%' THEN x || '{"feedTypeId": "50000000-0000-0000-0000-000000000002"}'
        WHEN x->>'title' = 'Tiêm tụ huyết trùng' THEN x || '{"medicationId": "60000000-0000-0000-0000-000000000002", "quantity": 2, "unit": "ml/con"}'
        WHEN x->>'title' = 'LMLM 1' THEN x || '{"medicationId": "60000000-0000-0000-0000-000000000003", "quantity": 1, "unit": "liều/con"}'
        WHEN x->>'title' = 'Tẩy giun' THEN x || '{"medicationId": "60000000-0000-0000-0000-000000000004", "quantity": 4, "unit": "ml/con"}'
        ELSE x END ORDER BY ord)
    FROM jsonb_array_elements(t.tasks) WITH ORDINALITY AS e(x, ord))
WHERE t.id = '91000000-0000-0000-0000-000000000001' AND NOT t.tasks::text LIKE '%feedTypeId%';

UPDATE production_batch_care_plans p SET tasks = t.tasks
FROM care_templates t
WHERE p.production_batch_id = '31000000-0000-0000-0000-000000000001' AND t.id = p.template_id AND NOT p.tasks::text LIKE '%feedTypeId%';

-- Lê Thị Mai helps in Chuồng A, so "Giao việc hôm nay" splits that barn's plan work between two people.
INSERT INTO farm_worker_barns (farm_id, membership_id, barn_id)
VALUES ('20000000-0000-0000-0000-000000000001', '21000000-0000-0000-0000-000000000003', '30000000-0000-0000-0000-000000000001')
ON CONFLICT DO NOTHING;

-- Every animal standing in a placed lot's barn belongs to the lot, as V132 does for existing farms.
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
