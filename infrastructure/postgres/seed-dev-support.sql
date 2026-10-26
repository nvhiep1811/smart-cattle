-- SmartCattle development seed: support tickets and support conversations in every state.
-- Run AFTER seed-dev.sql (it uses the demo farm and accounts). Transactional and idempotent: re-running
-- deletes and recreates the demo support rows (ticket ids …-0000-0000-0000-9000000000NN, whose first six hex
-- digits differ so each ticket gets its own code "#E81C4B"; conversation ids 91000000-…).
--   docker cp infrastructure/postgres/seed-dev-support.sql smartcattle-db:/tmp/seed-dev-support.sql
--   docker exec smartcattle-db psql -v ON_ERROR_STOP=1 -U smartcattle -d smartcattle_db -f /tmp/seed-dev-support.sql
--
-- Rows are written the way the Core Service writes them (support ticket workflow): every command bumps
-- `version` and adds an audit row with {fromStatus,toStatus,…}; a message takes sequence = version + 1;
-- a "Chưa ổn" reason uses the reserved `reopen:` command key. Times are relative to now(), so the desk
-- shows live waiting times; RESOLVED tickets stay inside the 72h auto-close window.
--
-- Cases (desk):   OPEN ×2 (one waiting > 1h and HIGH) · IN_PROGRESS ×4 (customer replied last, waiting for
--                 the customer, reopened with the reason as the last word, reopened twice then answered)
--                 · RESOLVED ×2 (auto-close in ~2 days, and in < 12h)
-- Cases (history): accepted ★5 with comment, ★4 after one reopen, accepted without rating, ★2 with comment,
--                 auto-closed, closed by admin, closed by a member who has since left the farm, and two
--                 older tickets (45 and 80 days) for the 30/90-day period filter.

BEGIN;

-- A former worker: kept as a user, no membership, so their ticket shows "Không còn trong trại".
INSERT INTO users (id, username, email, password, display_name, platform_role, enabled, created_at)
VALUES ('10000000-0000-0000-0000-000000000005', 'demo.former', 'former@example.test',
        '$2b$10$DjJBoYw/LiB1bwHlkaYTdetAdDPl17ZBjow.jdOIIGq/CLJwNXfMe', 'Phạm Văn Lợi', NULL, TRUE,
        now() - interval '200 days')
ON CONFLICT (id) DO UPDATE SET username = EXCLUDED.username, email = EXCLUDED.email,
    display_name = EXCLUDED.display_name, platform_role = EXCLUDED.platform_role, enabled = EXCLUDED.enabled;
DELETE FROM farm_memberships WHERE user_id = '10000000-0000-0000-0000-000000000005';

DELETE FROM support_ticket_messages WHERE ticket_id::text LIKE '%-0000-0000-0000-9000000000__';
DELETE FROM support_ticket_audit_logs WHERE ticket_id::text LIKE '%-0000-0000-0000-9000000000__';
DELETE FROM support_tickets WHERE id::text LIKE '%-0000-0000-0000-9000000000__';
DELETE FROM support_messages WHERE conversation_id::text LIKE '91000000-%';
DELETE FROM support_conversations WHERE id::text LIKE '91000000-%';

-- ---------------------------------------------------------------- helpers (session-local, dropped at exit)

CREATE FUNCTION pg_temp.t_create(p_id uuid, p_member uuid, p_title text, p_content text,
        p_category text, p_priority text, p_at timestamptz) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO support_tickets(id, farm_id, created_by, title, content, category, priority, created_at, updated_at)
    VALUES (p_id, '20000000-0000-0000-0000-000000000001', p_member, p_title, p_content, p_category, p_priority, p_at, p_at);
    INSERT INTO support_ticket_audit_logs(id, ticket_id, farm_id, actor_id, action, created_at)
    VALUES (gen_random_uuid(), p_id, '20000000-0000-0000-0000-000000000001', p_member, 'CREATE', p_at);
END $$;

-- Mirrors SupportTicketWorkflowRepository.updateAndAudit, with an explicit time.
CREATE FUNCTION pg_temp.t_update(p_id uuid, p_actor uuid, p_action text, p_to text, p_assignee uuid,
        p_at timestamptz, p_close_reason text DEFAULT NULL, p_rating int DEFAULT NULL,
        p_comment text DEFAULT NULL) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    t support_tickets%ROWTYPE;
    closing boolean;
BEGIN
    SELECT * INTO t FROM support_tickets WHERE id = p_id FOR UPDATE;
    closing := p_to = 'CLOSED' AND t.status <> 'CLOSED';
    UPDATE support_tickets SET status = p_to, assigned_admin_id = p_assignee, version = version + 1, updated_at = p_at,
        resolved_at = CASE WHEN p_to = 'RESOLVED' THEN COALESCE(CASE WHEN status = 'RESOLVED' THEN resolved_at END, p_at)
                           WHEN p_to = 'CLOSED' THEN resolved_at END,
        closed_at = CASE WHEN closing THEN p_at ELSE closed_at END,
        close_reason = CASE WHEN closing THEN p_close_reason ELSE close_reason END,
        rating = CASE WHEN closing THEN p_rating ELSE rating END,
        rating_comment = CASE WHEN closing THEN p_comment ELSE rating_comment END
    WHERE id = p_id;
    INSERT INTO support_ticket_audit_logs(id, ticket_id, farm_id, actor_id, action, from_version, to_version, detail, created_at)
    VALUES (gen_random_uuid(), p_id, t.farm_id, p_actor, p_action, t.version, t.version + 1,
            jsonb_build_object('fromStatus', t.status, 'toStatus', p_to,
                               'fromAssignedAdminId', t.assigned_admin_id, 'toAssignedAdminId', p_assignee), p_at);
END $$;

CREATE FUNCTION pg_temp.t_message(p_id uuid, p_sender uuid, p_key text, p_content text, p_at timestamptz)
        RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO support_ticket_messages(id, ticket_id, sender_user_id, command_key, content, sequence, created_at)
    SELECT gen_random_uuid(), p_id, p_sender, p_key, p_content, version + 1, p_at FROM support_tickets WHERE id = p_id;
END $$;

-- A reply from the member or the admin (REPLY audit, status unchanged).
CREATE FUNCTION pg_temp.t_reply(p_id uuid, p_sender uuid, p_content text, p_at timestamptz)
        RETURNS void LANGUAGE plpgsql AS $$
DECLARE t support_tickets%ROWTYPE;
BEGIN
    SELECT * INTO t FROM support_tickets WHERE id = p_id;
    PERFORM pg_temp.t_message(p_id, p_sender, 'seed:' || gen_random_uuid(), p_content, p_at);
    PERFORM pg_temp.t_update(p_id, p_sender, 'REPLY', t.status, t.assigned_admin_id, p_at);
END $$;

-- "Nhận xử lý": assign the Super Admin, then OPEN → IN_PROGRESS.
CREATE FUNCTION pg_temp.t_take(p_id uuid, p_at timestamptz) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    admin uuid := '10000000-0000-0000-0000-000000000001';
    t support_tickets%ROWTYPE;
BEGIN
    SELECT * INTO t FROM support_tickets WHERE id = p_id;
    IF t.assigned_admin_id IS DISTINCT FROM admin THEN
        PERFORM pg_temp.t_update(p_id, admin, 'ASSIGN', t.status, admin, p_at);
    END IF;
    PERFORM pg_temp.t_update(p_id, admin, 'CHANGE_STATUS', 'IN_PROGRESS', admin, p_at + interval '1 second');
END $$;

CREATE FUNCTION pg_temp.t_resolve(p_id uuid, p_at timestamptz) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_temp.t_update(p_id, '10000000-0000-0000-0000-000000000001', 'CHANGE_STATUS', 'RESOLVED',
                             '10000000-0000-0000-0000-000000000001', p_at);
END $$;

-- "Chưa ổn": the reason message (reserved key) and RESOLVED → IN_PROGRESS by the creator, together.
CREATE FUNCTION pg_temp.t_reopen(p_id uuid, p_reason text, p_at timestamptz) RETURNS void LANGUAGE plpgsql AS $$
DECLARE t support_tickets%ROWTYPE;
BEGIN
    SELECT * INTO t FROM support_tickets WHERE id = p_id;
    PERFORM pg_temp.t_message(p_id, t.created_by, 'reopen:' || gen_random_uuid(), p_reason, p_at);
    PERFORM pg_temp.t_update(p_id, t.created_by, 'CHANGE_STATUS', 'IN_PROGRESS', t.assigned_admin_id, p_at);
END $$;

CREATE FUNCTION pg_temp.t_accept(p_id uuid, p_at timestamptz, p_rating int DEFAULT NULL, p_comment text DEFAULT NULL)
        RETURNS void LANGUAGE plpgsql AS $$
DECLARE t support_tickets%ROWTYPE;
BEGIN
    SELECT * INTO t FROM support_tickets WHERE id = p_id;
    PERFORM pg_temp.t_update(p_id, t.created_by, 'CHANGE_STATUS', 'CLOSED', t.assigned_admin_id, p_at,
                             'MEMBER_ACCEPTED', p_rating, p_comment);
END $$;

CREATE FUNCTION pg_temp.t_auto_close(p_id uuid, p_at timestamptz) RETURNS void LANGUAGE plpgsql AS $$
DECLARE t support_tickets%ROWTYPE;
BEGIN
    SELECT * INTO t FROM support_tickets WHERE id = p_id;
    PERFORM pg_temp.t_update(p_id, NULL, 'AUTO_CLOSE', 'CLOSED', t.assigned_admin_id, p_at, 'AUTO');
END $$;

CREATE FUNCTION pg_temp.t_admin_close(p_id uuid, p_at timestamptz) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_temp.t_update(p_id, '10000000-0000-0000-0000-000000000001', 'CHANGE_STATUS', 'CLOSED',
                             '10000000-0000-0000-0000-000000000001', p_at, 'ADMIN');
END $$;

CREATE FUNCTION pg_temp.t_classify(p_id uuid, p_category text, p_priority text, p_at timestamptz)
        RETURNS void LANGUAGE plpgsql AS $$
DECLARE t support_tickets%ROWTYPE;
BEGIN
    SELECT * INTO t FROM support_tickets WHERE id = p_id FOR UPDATE;
    UPDATE support_tickets SET category = p_category, priority = p_priority, version = version + 1, updated_at = p_at
    WHERE id = p_id;
    INSERT INTO support_ticket_audit_logs(id, ticket_id, farm_id, actor_id, action, from_version, to_version, detail, created_at)
    VALUES (gen_random_uuid(), p_id, t.farm_id, '10000000-0000-0000-0000-000000000001', 'UPDATE_CLASSIFICATION',
            t.version, t.version + 1, jsonb_build_object('fromCategory', t.category, 'toCategory', p_category,
                                                         'fromPriority', t.priority, 'toPriority', p_priority), p_at);
END $$;

-- ---------------------------------------------------------------- tickets
-- Members: owner ...02 Nguyễn Minh An (FARM_OWNER), worker1 ...03 Trần Quốc Bảo, worker2 ...04 Lê Thị Mai
-- (FIELD_WORKER), former ...05 Phạm Văn Lợi (left the farm). At most 3 active tickets each (the quota).

DO $$
DECLARE
    admin  uuid := '10000000-0000-0000-0000-000000000001';
    owner  uuid := '10000000-0000-0000-0000-000000000002';
    w1     uuid := '10000000-0000-0000-0000-000000000003';
    w2     uuid := '10000000-0000-0000-0000-000000000004';
    former uuid := '10000000-0000-0000-0000-000000000005';
    n      timestamptz := now();
    id     uuid;
BEGIN
    -- 01 OPEN · HIGH · waiting 3 hours (the "Chờ …" chip turns amber after 1h)
    id := 'e81c4b00-0000-0000-0000-900000000001';
    PERFORM pg_temp.t_create(id, w1, 'Không đăng nhập được app trên điện thoại',
        'Sáng nay em mở app thì báo "Phiên đăng nhập hết hạn", nhập lại mật khẩu vẫn không vào được. Cả trại đang cần ghi cân nặng cho lô mới.',
        'ACCOUNT', 'HIGH', n - interval '3 hours');

    -- 02 OPEN · LOW · just sent
    id := '2af6d100-0000-0000-0000-900000000002';
    PERFORM pg_temp.t_create(id, owner, 'Hỏi cách xuất danh sách đàn ra Excel',
        'Tôi muốn xuất toàn bộ danh sách bò đang nuôi kèm cân nặng gần nhất ra file Excel để gửi thú y. Làm ở đâu vậy?',
        'OTHER', 'LOW', n - interval '12 minutes');

    -- 03 IN_PROGRESS · customer replied last · reclassified to HIGH
    id := '7c0b9300-0000-0000-0000-900000000003';
    PERFORM pg_temp.t_create(id, owner, 'Không đồng bộ được cân nặng từ app mobile',
        'Nhân viên ghi cân nặng trên app lúc không có mạng, lúc có mạng lại thì dữ liệu không lên web. Đã thử đăng xuất rồi vào lại.',
        'TECHNICAL', 'NORMAL', n - interval '26 hours');
    PERFORM pg_temp.t_reply(id, admin, 'Chào anh An, em đã nhận yêu cầu. Anh cho em biết máy của nhân viên dùng Android hay iPhone, và app đang ở phiên bản nào ạ?', n - interval '25 hours');
    PERFORM pg_temp.t_take(id, n - interval '25 hours' + interval '5 seconds');
    PERFORM pg_temp.t_classify(id, 'TECHNICAL', 'HIGH', n - interval '24 hours');
    PERFORM pg_temp.t_reply(id, owner, 'Android, bản 1.4.2. Có khoảng 12 lần cân chưa lên.', n - interval '23 hours');
    PERFORM pg_temp.t_reply(id, admin, 'Anh nhờ nhân viên vào Cài đặt → Đồng bộ → "Gửi lại dữ liệu chờ" giúp em, rồi chụp màn hình số bản ghi còn chờ nhé.', n - interval '22 hours');
    PERFORM pg_temp.t_reply(id, owner, 'Đã bấm gửi lại, vẫn còn 12 bản ghi chờ, báo lỗi "Xung đột phiên bản".', n - interval '40 minutes');

    -- 04 IN_PROGRESS · admin replied last, waiting for the customer
    id := '0d55ee00-0000-0000-0000-900000000004';
    PERFORM pg_temp.t_create(id, w2, 'Sai múi giờ trong lịch tiêm phòng',
        'Lịch tiêm vaccine lở mồm long móng hiện 01:00 sáng thay vì 08:00. Em sợ mọi người đến sai giờ.',
        'TECHNICAL', 'NORMAL', n - interval '2 days');
    PERFORM pg_temp.t_take(id, n - interval '2 days' + interval '30 minutes');
    PERFORM pg_temp.t_reply(id, admin, 'Chào chị Mai, lịch đang lưu theo giờ UTC. Chị kiểm tra giúp em mục Cài đặt → Múi giờ của trại có phải "Asia/Ho_Chi_Minh" không ạ?', n - interval '5 hours');

    -- 05 IN_PROGRESS · reopened once, the reason is the last word (banner "Khách báo chưa ổn")
    id := 'b7a1e000-0000-0000-0000-900000000005';
    PERFORM pg_temp.t_create(id, w1, 'Không mở được ảnh chẩn đoán cũ',
        'Các ảnh chẩn đoán bệnh da trước tháng 8 bấm vào chỉ hiện ô xám, ảnh mới thì vẫn xem được.',
        'TECHNICAL', 'NORMAL', n - interval '3 days');
    PERFORM pg_temp.t_take(id, n - interval '3 days' + interval '1 hour');
    PERFORM pg_temp.t_reply(id, admin, 'Em đã khôi phục đường dẫn ảnh cho các ca trước tháng 8. Anh tải lại trang Chẩn đoán giúp em nhé.', n - interval '2 days');
    PERFORM pg_temp.t_resolve(id, n - interval '2 days' + interval '1 minute');
    PERFORM pg_temp.t_reopen(id, 'Ảnh tháng 7 đã xem được nhưng ảnh tháng 6 vẫn còn ô xám, khoảng 20 ca.', n - interval '90 minutes');

    -- 06 IN_PROGRESS · reopened twice, admin answered after the second reopen ("Mở lại ×2")
    id := '4c9d2100-0000-0000-0000-900000000006';
    PERFORM pg_temp.t_create(id, w2, 'Báo cáo tháng in sai tên trại',
        'File PDF báo cáo tháng 9 in tên "Trang trại mẫu" thay vì "Trang trại Đồng Xanh".',
        'TECHNICAL', 'LOW', n - interval '6 days');
    PERFORM pg_temp.t_take(id, n - interval '6 days' + interval '2 hours');
    PERFORM pg_temp.t_reply(id, admin, 'Em đã sửa mẫu báo cáo, chị xuất lại giúp em nhé.', n - interval '5 days');
    PERFORM pg_temp.t_resolve(id, n - interval '5 days' + interval '1 minute');
    PERFORM pg_temp.t_reopen(id, 'Xuất lại vẫn sai tên ở trang 2.', n - interval '4 days');
    PERFORM pg_temp.t_reply(id, admin, 'Trang 2 dùng mẫu riêng, em đã sửa cả phần này.', n - interval '3 days');
    PERFORM pg_temp.t_resolve(id, n - interval '3 days' + interval '1 minute');
    PERFORM pg_temp.t_reopen(id, 'Tên đúng rồi nhưng logo trại lại bị mất.', n - interval '30 hours');
    PERFORM pg_temp.t_reply(id, admin, 'Logo lấy từ ảnh đại diện trại, hiện đang trống. Chị tải logo lên ở Cài đặt → Trang trại, em sẽ kiểm tra lại ngay sau đó.', n - interval '20 hours');

    -- 07 RESOLVED · auto-closes in about two days
    id := '9e3f7a00-0000-0000-0000-900000000007';
    PERFORM pg_temp.t_create(id, owner, 'Gia hạn gói nhưng chưa nhận hoá đơn',
        'Tôi đã chuyển khoản gia hạn gói Chuyên nghiệp hôm qua, tài khoản báo thành công nhưng chưa thấy hoá đơn điện tử.',
        'BILLING', 'NORMAL', n - interval '30 hours');
    PERFORM pg_temp.t_take(id, n - interval '29 hours');
    PERFORM pg_temp.t_reply(id, admin, 'Hoá đơn đã được xuất và gửi về email owner@example.test. Anh kiểm tra cả hộp thư rác giúp em nhé.', n - interval '20 hours');
    PERFORM pg_temp.t_resolve(id, n - interval '20 hours' + interval '1 minute');

    -- 08 RESOLVED · auto-closes in under 12 hours (amber countdown)
    id := '1f8c5500-0000-0000-0000-900000000008';
    PERFORM pg_temp.t_create(id, w2, 'Thêm chuồng mới báo trùng mã chuồng',
        'Tạo chuồng "Chuồng C" báo mã C đã tồn tại, nhưng trong danh sách không có chuồng nào mã C.',
        'TECHNICAL', 'NORMAL', n - interval '4 days');
    PERFORM pg_temp.t_take(id, n - interval '4 days' + interval '20 minutes');
    PERFORM pg_temp.t_reply(id, admin, 'Chuồng C cũ đã ngừng dùng nên bị ẩn. Em đã giải phóng mã, chị tạo lại được rồi ạ.', n - interval '64 hours');
    PERFORM pg_temp.t_resolve(id, n - interval '64 hours' + interval '1 minute');

    -- 09 CLOSED · accepted ★5 with a comment
    id := 'c3a90d00-0000-0000-0000-900000000009';
    PERFORM pg_temp.t_create(id, owner, 'Không nhận được mã OTP khi đăng nhập',
        'Đăng nhập trên máy mới không nhận được mã OTP qua email.',
        'ACCOUNT', 'HIGH', n - interval '4 days');
    PERFORM pg_temp.t_take(id, n - interval '4 days' + interval '10 minutes');
    PERFORM pg_temp.t_reply(id, admin, 'Email OTP bị nhà mạng chặn tạm thời, em đã gửi lại qua kênh dự phòng. Anh thử đăng nhập lại nhé.', n - interval '4 days' + interval '40 minutes');
    PERFORM pg_temp.t_resolve(id, n - interval '4 days' + interval '41 minutes');
    PERFORM pg_temp.t_accept(id, n - interval '4 days' + interval '2 hours', 5, 'Hỗ trợ nhanh, dễ hiểu.');

    -- 10 CLOSED · reopened once, then accepted ★4
    id := '5b17f200-0000-0000-0000-90000000000a';
    PERFORM pg_temp.t_create(id, w1, 'App không đăng nhập được bằng vân tay',
        'Bật đăng nhập vân tay xong thì lần sau app vẫn bắt nhập mật khẩu.',
        'ACCOUNT', 'NORMAL', n - interval '9 days');
    PERFORM pg_temp.t_take(id, n - interval '9 days' + interval '1 hour');
    PERFORM pg_temp.t_reply(id, admin, 'Anh cập nhật app lên bản 1.4.2 giúp em, bản cũ chưa lưu khoá vân tay.', n - interval '9 days' + interval '3 hours');
    PERFORM pg_temp.t_resolve(id, n - interval '9 days' + interval '3 hours' + interval '1 minute');
    PERFORM pg_temp.t_reopen(id, 'Đã cập nhật nhưng máy Samsung vẫn bị.', n - interval '8 days');
    PERFORM pg_temp.t_reply(id, admin, 'Máy Samsung cần bật thêm "Sinh trắc học mạnh" trong cài đặt máy. Em gửi anh hướng dẫn từng bước ở trên.', n - interval '8 days' + interval '2 hours');
    PERFORM pg_temp.t_resolve(id, n - interval '8 days' + interval '2 hours' + interval '1 minute');
    PERFORM pg_temp.t_accept(id, n - interval '8 days' + interval '5 hours', 4, NULL);

    -- 11 CLOSED · accepted without a rating
    id := '8d42c600-0000-0000-0000-90000000000b';
    PERFORM pg_temp.t_create(id, w2, 'Hỏi cách đổi ca vắt sữa',
        'Em muốn đổi ca chiều từ 16:00 sang 16:30 cho cả tuần.',
        'OTHER', 'LOW', n - interval '11 days');
    PERFORM pg_temp.t_take(id, n - interval '11 days' + interval '15 minutes');
    PERFORM pg_temp.t_reply(id, admin, 'Chị vào Lịch chăm sóc → Ca làm → chọn "Áp dụng cho cả tuần" rồi sửa giờ nhé.', n - interval '11 days' + interval '35 minutes');
    PERFORM pg_temp.t_resolve(id, n - interval '11 days' + interval '36 minutes');
    PERFORM pg_temp.t_accept(id, n - interval '11 days' + interval '1 hour');

    -- 12 CLOSED · accepted ★2 with a comment (slow handling)
    id := 'f06e1900-0000-0000-0000-90000000000c';
    PERFORM pg_temp.t_create(id, owner, 'Biểu đồ tăng trọng không hiện dữ liệu tháng trước',
        'Biểu đồ tăng trọng của lô L-2608 trống toàn bộ tháng 8.',
        'TECHNICAL', 'NORMAL', n - interval '16 days');
    PERFORM pg_temp.t_take(id, n - interval '15 days');
    PERFORM pg_temp.t_reply(id, admin, 'Dữ liệu tháng 8 bị gán nhầm lô, em đã chuyển lại về L-2608.', n - interval '13 days');
    PERFORM pg_temp.t_resolve(id, n - interval '13 days' + interval '1 minute');
    PERFORM pg_temp.t_accept(id, n - interval '12 days', 2, 'Được nhưng phải chờ gần 3 ngày.');

    -- 13 CLOSED · no answer from the customer, auto-closed after 72h
    id := '3a7b8400-0000-0000-0000-90000000000d';
    PERFORM pg_temp.t_create(id, w1, 'Không in được phiếu xuất bán',
        'Bấm In phiếu xuất bán thì trình duyệt tải về file rỗng.',
        'TECHNICAL', 'NORMAL', n - interval '10 days');
    PERFORM pg_temp.t_take(id, n - interval '10 days' + interval '2 hours');
    PERFORM pg_temp.t_reply(id, admin, 'Em đã sửa lỗi tạo PDF, anh thử in lại giúp em nhé.', n - interval '9 days');
    PERFORM pg_temp.t_resolve(id, n - interval '9 days' + interval '1 minute');
    PERFORM pg_temp.t_auto_close(id, n - interval '6 days' + interval '1 minute');

    -- 14 CLOSED · closed by the admin while waiting for confirmation
    id := '6e2d0f00-0000-0000-0000-90000000000e';
    PERFORM pg_temp.t_create(id, owner, 'Trùng hai tài khoản nhân viên',
        'Nhân viên Bảo có hai tài khoản trong trại, nhờ gộp lại.',
        'ACCOUNT', 'LOW', n - interval '21 days');
    PERFORM pg_temp.t_take(id, n - interval '21 days' + interval '1 hour');
    PERFORM pg_temp.t_reply(id, admin, 'Em đã gộp lịch sử công việc vào tài khoản demo.worker1 và khoá tài khoản thừa.', n - interval '20 days');
    PERFORM pg_temp.t_resolve(id, n - interval '20 days' + interval '1 minute');
    PERFORM pg_temp.t_admin_close(id, n - interval '19 days');

    -- 15 CLOSED · sent by a worker who has since left the farm (role null)
    id := 'a4f85100-0000-0000-0000-90000000000f';
    PERFORM pg_temp.t_create(id, former, 'Không thấy công việc được giao hôm nay',
        'Danh sách công việc của em trống dù quản lý nói đã giao việc cho chuồng B.',
        'TECHNICAL', 'NORMAL', n - interval '25 days');
    PERFORM pg_temp.t_take(id, n - interval '25 days' + interval '30 minutes');
    PERFORM pg_temp.t_reply(id, admin, 'Công việc được giao cho ca sáng, anh kéo xuống mục "Ca sáng" sẽ thấy ạ.', n - interval '25 days' + interval '2 hours');
    PERFORM pg_temp.t_resolve(id, n - interval '25 days' + interval '2 hours' + interval '1 minute');
    PERFORM pg_temp.t_accept(id, n - interval '24 days', 3, NULL);

    -- 16 CLOSED · auto-closed 45 days ago (outside "30 ngày gần nhất")
    id := 'd91b3700-0000-0000-0000-900000000010';
    PERFORM pg_temp.t_create(id, w2, 'Hỏi về giới hạn số con bò của gói Miễn phí',
        'Gói Miễn phí được quản lý tối đa bao nhiêu con?',
        'BILLING', 'LOW', n - interval '49 days');
    PERFORM pg_temp.t_take(id, n - interval '49 days' + interval '1 hour');
    PERFORM pg_temp.t_reply(id, admin, 'Gói Miễn phí quản lý tối đa 50 con, chị nâng gói khi cần thêm nhé.', n - interval '48 days');
    PERFORM pg_temp.t_resolve(id, n - interval '48 days' + interval '1 minute');
    PERFORM pg_temp.t_auto_close(id, n - interval '45 days');

    -- 17 CLOSED · accepted ★5, 80 days ago (inside "90 ngày gần nhất" only)
    id := '17c6ea00-0000-0000-0000-900000000011';
    PERFORM pg_temp.t_create(id, owner, 'Nhờ hướng dẫn nhập đàn từ file Excel',
        'Tôi có danh sách 120 con trong Excel, nhập vào hệ thống thế nào cho nhanh?',
        'OTHER', 'NORMAL', n - interval '81 days');
    PERFORM pg_temp.t_take(id, n - interval '81 days' + interval '20 minutes');
    PERFORM pg_temp.t_reply(id, admin, 'Anh tải file mẫu ở Đàn bò → Nhập từ Excel, điền theo cột rồi tải lên là xong ạ.', n - interval '81 days' + interval '1 hour');
    PERFORM pg_temp.t_resolve(id, n - interval '81 days' + interval '1 hour' + interval '1 minute');
    PERFORM pg_temp.t_accept(id, n - interval '80 days', 5, 'Rất chi tiết.');
END $$;

-- ---------------------------------------------------------------- support conversations ("Tin nhắn")

INSERT INTO support_conversations (id, farm_id, opened_by, last_sequence, created_at, updated_at)
VALUES
    ('91000000-0000-0000-0000-000000000001', '20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 4, now() - interval '2 days', now() - interval '35 minutes'),
    ('91000000-0000-0000-0000-000000000002', '20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000003', 1, now() - interval '3 hours', now() - interval '3 hours'),
    ('91000000-0000-0000-0000-000000000003', '20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000005', 2, now() - interval '30 days', now() - interval '29 days');

INSERT INTO support_messages (id, conversation_id, sender_user_id, command_scope, command_key, content, sequence, created_at)
VALUES
    (gen_random_uuid(), '91000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 'CREATE', 'seed:c1-1', 'Cho tôi hỏi gói Chuyên nghiệp có dùng được cho 2 trại không?', 1, now() - interval '2 days'),
    (gen_random_uuid(), '91000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 'MESSAGE', 'seed:c1-2', 'Chào anh An, mỗi gói áp dụng cho một trại. Trại thứ hai cần đăng ký gói riêng ạ.', 2, now() - interval '2 days' + interval '20 minutes'),
    (gen_random_uuid(), '91000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 'MESSAGE', 'seed:c1-3', 'Vậy có giảm giá khi đăng ký 2 gói không?', 3, now() - interval '1 hour'),
    (gen_random_uuid(), '91000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 'MESSAGE', 'seed:c1-4', 'Tôi định đăng ký trong tuần này.', 4, now() - interval '35 minutes'),
    (gen_random_uuid(), '91000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000003', 'CREATE', 'seed:c2-1', 'Em quên mật khẩu, nhờ admin đặt lại giúp em được không ạ?', 1, now() - interval '3 hours'),
    (gen_random_uuid(), '91000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000005', 'CREATE', 'seed:c3-1', 'Em nghỉ làm ở trại từ tháng sau, dữ liệu công việc của em có bị xoá không?', 1, now() - interval '30 days'),
    (gen_random_uuid(), '91000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', 'MESSAGE', 'seed:c3-2', 'Không ạ, lịch sử công việc vẫn được trại giữ lại sau khi tài khoản rời trại.', 2, now() - interval '29 days');

COMMIT;
