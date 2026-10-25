# Chốt tích hợp Backend ↔ Web/Mobile

Ngày lập: 23/10/2026. Baseline Git: `40b421e` trên nhánh
`refactor/backend-module-boundaries`; tài liệu này chưa phải biên bản nghiệm thu FE.
Ghi thêm SHA/image digest thực tế của mỗi lượt test, không chỉ tên nhánh.

## Nguồn contract và trách nhiệm

- [OpenAPI tổng hợp](openapi-core-v1.yaml) là đầu mối request/response; giữ các
  file contract miền bên cạnh để giải được relative refs. Không đưa một file
  đơn lẻ sang công cụ rồi bỏ mất các file được tham chiếu.
- [README API](README.md) là điểm vào; [bàn giao module](backend-module-boundaries-handoff.md)
  ghi baseline kiểm chứng BE và [hardening](backend-architecture-hardening-handoff.md)
  ghi migration/worker/recovery. Các ghi chú có ngày cũ là checkpoint lịch sử,
  không tự chứng minh trạng thái deployment hiện tại.
- BE chịu trách nhiệm contract, validation, authorization, consistency và regression.
  FE chịu trách nhiệm binding dữ liệu, cache, queue, hiển thị và thao tác.
  Hai bên cùng nghiệm thu qua Gateway trên cùng môi trường.
- [Ma trận vòng đời nghiệp vụ BE](backend-business-lifecycle-evidence.md) nối UC,
  bất biến liên domain và test hiện có; phân biệt đọc source, regression cũ và
  kiểm chứng mới, không chỉ kiểm từng API rời rạc.
- B01–B04 đã bổ sung source/contract: tìm lại đơn, liệt kê hội thoại Agent,
  hoàn tất điều trị cùng ID và đính chính/void actual có lịch sử. Xem
  [bàn giao vòng đời](clinical-record-lifecycle-handoff.md) và checkpoint test
  trong ma trận; full Core và đóng gói đã đạt trên snapshot BE ngày 24/10,
  chưa nghiệm thu UI hoặc môi trường triển khai.
  FE không tự suy dữ liệu hoặc POST lại một actual mới thay cho đính chính.
- Không dùng UI demo trong repo làm chuẩn thay cho contract. Nếu UI cần dữ liệu
  contract chưa có, ghi nhận yêu cầu với BE; không suy từ tên cột DB hay tự sửa schema.

## Chuẩn bị một lượt tích hợp

1. Ghi Git SHA, image digest, migration/schema version và URL Gateway được chọn.
2. Ghi trạng thái feature thực tế: attachment/scanner, diagnosis/scope, Agent/actions,
   MCP/delegation/BYOK, multi-farm, entitlement mode và payment/email.
   Giá trị mặc định trong Compose không chứng minh deployment đã bật.
3. Dùng fixture riêng: owner, worker cùng trại; actor ở trại khác; SUPER_ADMIN.
   Không dùng tài khoản/ảnh/dữ liệu khách hàng thật. Operator cấp fixture qua kênh riêng;
   không ghi mật khẩu/token vào tài liệu, ảnh chụp, HAR hoặc repository.
4. Xác nhận Gateway liveness và Core readiness riêng; với Vision, kiểm readiness
   của artifact thật trước test inference. Health UP không chứng minh mọi feature hoạt động.
5. Chọn các hàng bên dưới phù hợp feature được giao. Feature chưa bật được ghi
   BLOCKED/NOT_IN_SCOPE kèm lý do, không đánh dấu PASS.

## Quy tắc phía consumer

| Chủ đề | Cách tích hợp |
|---|---|
| Base URL | Base API là Gateway `/api/v1`; điện thoại thật dùng host truy cập được, không dùng localhost của thiết bị. Không gọi Vision nội bộ từ FE. |
| Quyền | JWT xác thực; `X-Farm-Id` chỉ chọn phạm vi. Dùng `platformRole` và `memberships[].role`; SUPER_ADMIN không tự có quyền tác nghiệp của owner/worker. |
| Chuyển trại | Key cache/queue bao gồm actor + farm. Hủy/bỏ kết quả request cũ khi đổi phạm vi; không gắn header farm mới cho command/queue của farm cũ. Khi thu hồi quyền, dừng retry và dọn dữ liệu offline theo policy hiện có. |
| Response | Business REST dùng `code/message/data`; dùng mã máy để phân nhánh, không parse message. Binary, OAuth/MCP và HTML approval có contract riêng. |
| Null/enum/PATCH | Không đổi null thành 0 hoặc chuỗi rỗng tùy ý. Phân biệt field bị bỏ qua và null theo từng schema; có fallback an toàn cho enum chưa biết. |
| Phân trang | Đọc metadata page từ response và giới hạn của từng endpoint; không áp một max size cho mọi API. |
| Retry | Chỉ tự retry write có cơ chế replay được contract quy định. Một ý định dùng một key ổn định; cùng key giữ nguyên payload. Không tạo key mới chỉ vì mất response, timeout hoặc đổi tháng. |
| Conflict | Phân biệt version conflict, trùng khung giờ và request đang chạy. Với version conflict: đọc lại, cho người dùng xem thay đổi rồi xác nhận; không ghi đè tự động. |
| Hết replay | `409 IDEMPOTENCY_REPLAY_EXPIRED`: đối chiếu bằng read API, không tự rekey/thực thi lại. Không giả định mọi loại receipt có cùng retention. |
| Auth/lỗi | 401 theo luồng refresh/login hiện có; 403 dừng thao tác và cập nhật quyền. 429 tôn trọng Retry-After nếu có; 503 cho phép thử lại có kiểm soát. Lỗi quota không được coi là lỗi mạng. |
| Ngày giờ | Tuân schema từng field. Audit Instant dùng UTC; ngày thuần giữ ngày; lịch nghiệp vụ giữ local date-time. Khung giờ Operations hiện dùng clock chung, chưa có timezone riêng từng farm. |
| Hồ sơ thực tế | Đọc recordStatus/recordVersion trước completion/correction/void; gửi reason + expectedVersion + key, không PATCH tùy ý. VOIDED giữ làm lịch sử nhưng không tính là actual hiệu lực. Sau replay đọc lại detail nếu cần trạng thái hiện tại. |
| File private | Authenticated fetch với JWT/farm, kiểm Content-Type và status rồi mới đọc blob; thu hồi object URL khi thay/unmount. Không đặt JWT trong query hoặc dùng public bucket để né authorization. |
| Feature tắt | Phân biệt chưa bật/chưa cấu hình, chưa có quyền và dữ liệu rỗng. Không dựng kết quả AI/thanh toán giả để lấp UI. |

## Ma trận nghiệm thu xuyên hệ thống

Mọi hàng dưới đây đang **CHỜ FE**. Test BE hoặc fixture provider đã có không tự
chuyển trạng thái này thành PASS. Từng hàng phải kiểm nhánh chính, lỗi và retry
liên quan bằng UI thật trên nền tảng được bàn giao.

| ID | Luồng cần nghiệm thu | Điều kiện đạt và nhánh bắt buộc | Contract/handoff |
|---|---|---|---|
| FE01 | Đăng ký, xác minh, đăng nhập/refresh/reset | Đăng ký 202 chưa có session; xác minh đúng một lần; link sai/hết hạn có hướng phục hồi; refresh lỗi không lặp vô hạn | [Email/auth](core-email-module-handoff.md) |
| FE02 | Chọn trại, đa trại, thu hồi membership | Không lẫn cache/queue giữa trại; 403 sau thu hồi; giới hạn/tính năng tạo trại hiển thị đúng | [Multi-farm](multi-farm-ownership-handoff.md) |
| FE03 | Mời/quản lý nhân viên | Không cấp mật khẩu tạm; nhận lời mời rồi đăng nhập riêng; duplicate và version conflict không tạo user khác | [UC03](uc03-farm-workers.md) |
| FE04 | Bò, chuồng, đợt nuôi và lịch sử cân | Create/read/update theo quyền; correction có reason/version/key, vẫn giữ lịch sử; cache cập nhật sau command | [Core](openapi-core-v1.yaml), [sửa cân](growth-record-corrections-handoff.md) |
| FE05 | Giao việc, chăm sóc, cho ăn, tiêm phòng | Nhập khung giờ rõ; hai thao tác đồng thời bị kiểm lại; 409 không mất form; legacy thiếu giờ và làm trễ hiển thị đúng | [Khung giờ](work-assignment-occupancy-handoff.md), [lifecycle](uc27-28-work-lifecycle.md) |
| FE06 | Mobile offline/Sync | Queue bền qua restart; replay không nhân dữ liệu; ACK mới đánh dấu synced; hết cursor/bootstrap và mất quyền có phục hồi | [Sync](phase2d-offline-sync-contract.md) |
| FE07 | Chat, support và attachment | Text vẫn hoạt động đúng phạm vi bật; file phải READY trước bind; lỗi/quarantine/scan chậm có trạng thái; download sau thu hồi quyền bị chặn | [Attachment](core-attachments-handoff.md), [Support](openapi-support-v1.yaml) |
| FE08 | Diagnosis preview/save/history | Ảnh qua Core, key tháng UTC; in-progress/poll/retry đúng contract; scope uncertain/rejected yêu cầu chụp lại; warning không đồng nghĩa cấm Save khi canSave=true; không tính quota thêm khi replay/save | [Assessment/ảnh](diagnosis-assessment-image-access-handoff.md), [scope](vision-input-scope-gate-handoff.md), [usage](ai-monthly-usage-handoff.md) |
| FE09 | Agent, hội thoại, proposal và delegated approval | Danh sách chỉ của actor/trại hiện tại, không lộ nội dung; preview không ghi nghiệp vụ; approval kiểm lại quyền, link hết hạn/từ chối/replay không thực thi trùng | [Agent](uc11-agent-completion.md), [OpenAPI](openapi-agent-v1.yaml), [delegation](delegated-proposals-handoff.md) |
| FE10 | MCP/BYOK nếu thuộc đợt bàn giao | Không dùng MCP token làm login/approval; host navigation không thay xác nhận của người dùng; key không đọc lại và fallback đúng policy | [MCP](mcp-session-apps-handoff.md), [BYOK](ai-byok-hybrid-handoff.md) |
| FE11 | Catalog, checkout, đổi/hủy gói và quota | Owner tìm lại đơn qua danh sách đúng trại; return URL không chứng minh đã trả tiền; pending/unknown không mua trùng; entitlement/usage phản ánh policy thực | [Subscription](subscription-lifecycle.md), [checkout](openapi-subscription-orders-v1.yaml), [quota](subscription-entitlements-handoff.md) |
| FE12 | Báo cáo, export và dashboard | Đúng vai trò/phạm vi; worker chỉ FCR tác nghiệp theo contract; Super Admin revenue là doanh thu gói; binary lỗi không tải thành file hỏng | [FCR](worker-profile-fcr-handoff.md), [report](openapi-report-export-v1.yaml), [platform](platform-regional-export.md) |
| FE13 | Kiểm chứng tiêm phòng | Clinical COMPLETED khác VERIFIED; reviewer độc lập; evidence private; không giả lập ảnh/GPS hay đưa chúng vào Sync | [Verification](core-vaccination-verification-handoff.md) |
| FE14 | Công cụ Super Admin/vận hành | Recovery retry đúng version/reason; không đưa API operator lên màn owner; queue/readiness không lộ nội dung riêng | [Recovery](openapi-payment-recovery-v1.yaml), [operations](openapi-operations-health-v1.yaml) |
| FE15 | Hoàn tất/đính chính/void hồ sơ thực tế | Owner dùng cùng ID, reason/version/key; conflict đọc lại, không ghi đè; chi phí/báo cáo/Sync cập nhật đúng; bản void không sửa tiếp; void một mũi mở đúng lịch/công việc và yêu cầu kiểm chứng lại, không mở bò đã kết thúc | [Vòng đời hồ sơ](clinical-record-lifecycle-handoff.md), [OpenAPI](openapi-clinical-records-v1.yaml) |

## Ghi nhận kết quả và điều kiện chốt

Mỗi dòng kết quả cần: ID ở trên, Web/Android/iOS cụ thể, phiên bản FE, SHA/image BE,
feature mode, role/farm fixture, bước tái hiện, expected/actual, thời gian và người kiểm.
Trạng thái: NOT_RUN, PASS, FAIL, BLOCKED, NOT_IN_SCOPE. Ghi lý do cho hai trạng thái cuối.
Chỉ lưu bằng chứng đã loại token, email cá nhân, nội dung riêng và URL có secret.

- FAIL về phân quyền, mất/nhân dữ liệu, approval, thanh toán hoặc rò rỉ file là
  blocker của luồng; BE/FE tái hiện, sửa và chạy lại cả nhánh lỗi lẫn nhánh chính.
- Chỉ kết luận đạt trên nền tảng/feature thực sự đã kiểm. Không đổi NOT_RUN thành
  PASS vì test backend xanh, demo UI hoạt động hoặc provider fixture đã đạt trước đó.
- Giữ pending production riêng: holdout Vision độc lập, mapping/activation quota
  thương mại, backup schedule/alert/restore và remote retention an toàn.
  Không tự bật production, chạy migration, tạo thanh toán thật hay gửi email test.

## Kiểm chứng BE của lượt chuẩn bị này

Từ repository root:

```powershell
python tools/ci/backend_gates.py api-contract --dry-run
python tools/ci/backend_gates.py api-contract
python -m unittest discover -s tools/ci/tests -v
```

`api-contract` chọn các test contract/serialization không khởi tạo Spring
application; kiểm reference graph OpenAPI, một số mapping controller/DTO và wire
projection. Không dùng DB, provider hay model, không nạp dotenv local. Cần JDK/Maven
đúng cấu hình máy. Đây không phải full schema conformance cho mọi response,
kiểm thử HTTP xuyên Gateway hay type-generation/build ở repo FE.

Không nhầm với gate `contract`: gate đó chạy Core ↔ FastAPI thật trên loopback
với model cố ý unavailable và yêu cầu clean checkout không chứa dotenv.
Gate `core` chạy full suite/package với dịch vụ test riêng; `all` đã bao gồm các
test Java trên qua full Core, không cần chạy lặp `api-contract`.

Kết quả ngày 23/10/2026 trên source của lượt này:

- Gate `api-contract`: 10 suite, 24 test, 0 failure/error/skip, BUILD SUCCESS.
  Gồm reference graph OpenAPI, email/onboarding, multi-farm, delegated proposal,
  farm AI, work-time, typed reads, wire projections, advice và attachment.
- Runner/CI regression: 25/25; hai test mới đã fail trước khi thêm gate rồi pass.
  Architecture source: 12/12.
- 121 liên kết local trong checklist và README đã được kiểm tra tồn tại.
- Lượt Maven sandbox đầu bị dừng vì Mockito không attach được JVM; không tính là
  PASS. Chạy lại đúng gate ngoài sandbox đạt kết quả ở trên. JDK 23 compile release
  21; warning deprecated/unchecked và dynamic agent hiện có vẫn được báo, không
  coi build này là warning-free hoặc thay thế kiểm chứng artifact Java 21.

Không chạy lại full Core, provider thật, DB migration, FE/mobile hoặc load test
trong lượt này. Không thay thế bằng chứng full regression trong bàn giao module,
không cộng số test chồng lặp và không tuyên bố mọi route đều đã có runtime
schema-conformance test.
