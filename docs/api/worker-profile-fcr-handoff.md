# Hồ sơ nhân viên theo trại và FCR tác nghiệp

Trạng thái 06/10/2026: đang triển khai và kiểm thử BE; chưa nghiệm thu FE/mobile.
Contract: [workers](openapi-farm-workers-v1.yaml), [FCR](openapi-fcr-v1.json).

## Tên nhân viên

Owner dùng `PATCH /api/v1/farms/{farmId}/workers/{membershipId}/profile`;
JWT và `X-Farm-Id` khớp path. Body chỉ có hai trường bắt buộc:

```json
{"farmDisplayName":"Nguyễn Văn A","expectedVersion":3}
```

Reset bằng `farmDisplayName: null`; không bỏ trường. Tên được strip, không rỗng,
tối đa 150 theo giới hạn tên tài khoản hiện có, không ISO control bên trong.
`expectedVersion` là integer 0..Long.MAX_VALUE, không string/decimal.
Unknown/duplicate fields bị từ chối, không dùng endpoint để sửa role/email/password.

Response `ApiResponse<WorkerView>` thêm `farmDisplayName` nullable; `displayName`
vẫn là tên tài khoản chung. FE roster dùng `farmDisplayName ?? displayName ?? username`.
Alias chỉ thuộc membership đang sửa, không đổi tên chat/email hoặc trại khác.
Nhân viên còn chờ lời mời/disabled cũng có thể được đặt tên; không kích hoạt,
tính thêm seat hay gửi lại lời mời. Đổi tên tài khoản tự phục vụ không ghi đè alias.

Thay đổi thực: audit `UPDATE_PROFILE` cùng transaction, version tăng một lần.
No-op đúng version trả 200, không audit/version. Stale version luôn 409, kể cả no-op.
Alias và status dùng chung version. Nếu mất response rồi retry nhận 409, GET lại
membership và đối chiếu, không tự tăng version. Không có receipt Idempotency-Key.
Rate limit 30/phút/actor, kèm cửa sổ IP của helper hiện có; 429 theo payload lỗi chuẩn. 404 `USER_NOT_FOUND` cho
target ngoài trại/owner/missing sau khi actor được kiểm quyền. Worker, SUPER_ADMIN
không có owner membership và owner disabled không được sửa. Alias online-only,
không tăng sync_scope_version hoặc đưa vào offline change feed.

## FCR

GET `/api/v1/production-batches/{batchId}/fcr?from=...&to=...` và Agent
`fcr.summary` READ/grounded ADVICE dùng cùng quyền owner/worker trong trại.
Đợt ngoài trại/missing trả 404; actor disabled, mất membership hoặc farm inactive trả 403.
SUPER_ADMIN không tự có quyền farm. Period lịch sử `[from,to)`, tối đa 366 ngày,
không vượt server clock. Công thức, boundary samples và reasons giữ nguyên.
Thiếu evidence trả 200 với `fcr: null`, không phải 0; đọc không xác nhận feed hoặc tính quota trực tiếp.
Agent giữ admission/quota/replay hiện có. Role downgrade owner→worker cho đọc lại snapshot FCR,
nhưng finance vẫn 403; revoke trước save/replay/history vẫn bị chặn.

Feed completeness confirmation và mọi PDF/XLSX export vẫn **owner-only**.
Nhánh service `evaluateOperational` phục vụ GET/Agent, `evaluate` cũ giữ owner-only cho export;
cả hai read-only REPEATABLE_READ và dùng chung phép tính.

Focused/linked regression đã chạy exit0 ngày 06/10: profile migration/strict JSON/BOLA,
audit rollback/lock race, invitation/scope/entitlement, HTTP/Agent FCR, formula và export.
Final combined review hoàn thành, không có actionable finding trong alias/FCR; 5 tooling findings
được sửa theo TDD và kiểm chứng riêng. Full Core 2273 cases ban đầu có 3 fixture RED
(timestamp thiếu giây, worker403 cũ, copy V92 -> V88 SELECT *); đã sửa fixture và chạy lại
12 linked suites/109 cases EXIT0, 0 failure/error/skip. Production Core không đổi sau snapshot full run;
không gọi lần full RED là PASS hoặc cộng trùng test counts. Package EXIT0.
Xem [bằng chứng tổng hợp](../operations/postgresql-restore-verification.md) để phân biệt các gate.

## Kiểm chứng còn lại

- BE đã kiểm: migration, input strict, BOLA, audit rollback/concurrency, linked regression,
  final review, full run + targeted fixture recheck và package; không có full invocation GREEN thứ hai.
- FE/mobile: set/reset alias, fallback, 409/refetch khi status/profile cùng đổi;
  hiển thị FCR và lý do chưa đủ dữ liệu; kiểm quyền worker và owner-only export.
- Không claim backup/restore hoặc phục hồi toàn hệ thống đã đạt ở handoff này.
