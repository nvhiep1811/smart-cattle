# Backend handoff — 2026-10-08

Branch bàn giao: `feature/phase-3a-agent`. Đây là bổ sung backend và tài liệu
cho FE tích hợp; không phải tuyên bố nghiệm thu toàn hệ thống hoặc production.

## Phần mới cần FE tích hợp

- **Sửa số liệu cân:** GET/PATCH chi tiết và lịch sử correction; version, reason,
  idempotency, audit và sync. Đọc [contract sửa cân](growth-record-corrections-handoff.md).
- **Nhân viên/FCR:** alias tên trong từng trang trại, không thay tên tài khoản
  toàn hệ thống hoặc mở gán role tùy ý. Worker được đọc FCR tác nghiệp, không
  được xem finance/export. Đọc [worker/FCR](worker-profile-fcr-handoff.md).
- **AI Agent:** thêm tra cứu barn/batch và tư vấn grounded có GENERATED/FALLBACK,
  facts, sources, giới hạn và quyền đọc hiện tại. Đọc [Agent advice](uc11-grounded-advice-handoff.md).
- **Chẩn đoán:** snapshot assessment, inputAssessment và screeningGuidance;
  ảnh lịch sử private cần authenticated fetch; save/replay/history cùng snapshot;
  upload vượt transport cap trả 413. Đọc [ảnh/assessment](diagnosis-assessment-image-access-handoff.md),
  [scope gate](vision-input-scope-gate-handoff.md) và [screening](vision-controlled-screening-handoff.md).
- **Email:** Thymeleaf HTML + plain text, tiếng Việt/Anh, nhãn trạng thái và ngày,
  CTA/fallback links, Reply-To; Resend qua SMTP. Múi giờ hiển thị dùng
  `EMAIL_DEFAULT_TIME_ZONE`, chưa tự chọn theo từng người nhận. Đọc [email](core-email-module-handoff.md).
- **Vận hành:** tooling backup PostgreSQL mã hóa bằng age, restore vào target riêng,
  verification/ownership/cleanup. Đọc [runbook](../operations/postgresql-backup-restore-runbook.md).

Danh mục route và schema chuẩn: [API index](README.md), [OpenAPI Core](openapi-core-v1.yaml).
Migrations additive V89–V94 đi cùng source; không bỏ qua hoặc chỉnh migration đã chạy.
Không triển khai FE demo cũ như thể đó là UI hoàn chỉnh.

## Model và cấu hình

Không đưa `.env`, credential, ảnh dataset, ONNX/checkpoint, backup hoặc log vào
commit này. Operator phân phối artifact riêng đã xác minh hash; notebook/tooling
và hồ sơ dữ liệu/evaluation được version hóa để tái lập.

Scope candidate mới nhất là **EfficientNet-B0 recovery**, không phải bản V3/V6
cũ. Đọc [checkpoint runtime](../ai/vision-scope-recovery-runtime-candidate-20261008.md)
trước khi chọn notebook hoặc artifact. Kết quả development không thay holdout mới.
Compose cơ sở giữ gate OFF. Hai override `ai-scope-candidate` và
`ai-scope-enforce.dev` chỉ dùng opt-in dev với artifact local đầy đủ;
override ENFORCE hiện tạm tắt attachments và dùng image local có tag riêng.
Không áp dụng override này lên production hoặc coi tag local có sẵn trên máy FE.
Muốn bật attachments lại phải cấu hình ngân sách storage hợp lệ và bỏ các dòng
tắt trong override; `.env` không thắng precedence của override.

## Kiểm chứng và phần còn lại

Hồi quy trước commit ngày 08/10/2026, trên source của lượt bàn giao:

- Core: một lượt đầy đủ, Maven exit 0; 355 lớp, 2.333 test,
  0 failures/errors, 26 skipped. PostgreSQL test 55432/Redis test 16379;
  runner cô lập SMTP/outbox/R2/Gemini/PayOS và dùng đúng schema fixture.
- AI Service: 85 test, 0 failures/errors/skips.
- ML tooling offline: 261 test, 0 failures/errors, 1 skip cần Torch.
- Docker configuration tooling: 6/6; backup tooling: 18/18 (CLI stub,
  không thay bằng chứng restore drill thật đã ghi trong runbook).
- 38 OpenAPI parse và 2.224 local references hợp lệ; notebook không có output.
  Kiểm tra whitespace và các mẫu credential phổ biến không phát hiện vấn đề.
- Core package `-DskipTests package` exit 0 sau regression; ba resource email
  trong JAR khớp SHA256 với source. Build này không được tính như một lượt test.

Lượt `mvn test` mặc định ban đầu đã được dừng và không được tính PASS;
chỉ lượt hoàn tất với runner cô lập ở trên là bằng chứng regression cuối.

Các checkpoint có ngày trong handoff từng miền tách rõ test fixture, provider thật
và UI. Resend smoke đã được provider xác nhận delivered và operator xác nhận
nhận thư; không ghi địa chỉ hoặc credential trong tài liệu.

FE/mobile cần nghiệm thu login/Passkey, invitation/verification/reset links,
quyền theo role, correction conflict/replay, ảnh private, cảnh báo AI và ba nhánh
scope ACCEPTED/OUT_OF_SCOPE/UNCERTAIN; offline queue/reconnect/ACK vẫn là gate
trên thiết bị thật. Skip opt-in/provider tests không được xem là đã chạy.

Scope gate cần fresh holdout độc lập và nghiệm thu production; confidence không
phải xác suất chẩn đoán lâm sàng. Không kết luận “hết mọi việc backend” chỉ từ
commit/push hoặc suite xanh: lỗi do tích hợp, cấu hình triển khai và dữ liệu thực
vẫn cần xử lý khi có bằng chứng.
