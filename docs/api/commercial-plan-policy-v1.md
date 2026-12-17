# Quota thương mại SmartCattle v1

> **Tài liệu lịch sử.** Không dùng các bước cấu hình hoặc URL đời cũ để tích hợp mới. Xem [API hiện hành](README.md) và [OpenAPI Core](openapi-core-v1.yaml) cho gói tháng/năm, báo giá và hạn mức.

Ma trận được chủ dự án duyệt ngày 02/10/2026. Đây là cấu hình thương mại đã
chọn, không phải số fixture hay hạn mức miễn phí của nhà cung cấp AI.
Triển khai bằng cơ chế [policy Admin hiện có](subscription-entitlements-handoff.md#admin-cấu-hình).
Không thêm endpoint, migration, provider, giá bán hay biến môi trường.

## Ma trận đã duyệt

| Nhãn gói | Bò ACTIVE | Nhân viên | Agent/tháng | Vision/tháng | Policy |
| --- | ---: | ---: | ---: | ---: | --- |
| Miễn phí | 100 | 2 | 150 | 30 | [free.json](../../infrastructure/subscriptions/policies/free.json) |
| Tiêu chuẩn | 300 | 5 | 1.000 | 150 | [standard.json](../../infrastructure/subscriptions/policies/standard.json) |
| Nâng cao | 500 | 10 | 3.000 | 400 | [advanced.json](../../infrastructure/subscriptions/policies/advanced.json) |

Nhãn Tiêu chuẩn/Nâng cao là tên tier của ma trận, **không** tự suy ra UUID/code
gói trong DB. Operator ánh xạ từng file vào đúng gói của catalog thực tế. Gói
miễn phí tương ứng default miễn phí đang ACTIVE; không tạo thêm default.
Không tự sửa catalog/giá/marketing hoặc tạo gói trả phí khi thiếu mapping.

- Owner không chiếm worker seat. Worker ACTIVE đã có tài khoản enabled hoặc
  lời mời còn hiệu lực được giữ seat theo contract hiện có.
- Bò đã bán/xuất trại/xóa mềm không chiếm dung lượng ACTIVE; không giới hạn
  tổng số hồ sơ lịch sử bằng con số trong bảng.
- Cả ba gói cấp `AI_AGENT` và `AI_VISION`. Hai pool riêng dùng chung toàn trại,
  không chia đều theo người, không nhân quota theo số bò/nhân viên/thiết bị.
- Agent message và action draft dùng một pool. Một kết quả usable tính một
  lượt; clarification/unsupported hợp lệ cũng tính. Replay, history/status,
  save preview và confirm/execute không tính thêm inference.
- Chu kỳ là tháng lịch UTC, không phải kỳ hóa đơn. Không rollover, top-up,
  phí vượt mức hay tự prorate. Đổi gói không reset counter tháng đang có.
- Hết AI không chặn đọc dữ liệu hay nghiệp vụ chăn nuôi thông thường. Vượt
  capacity/hạ gói không xóa dữ liệu; chặn tăng dung lượng khi ENFORCE theo
  [contract entitlement](subscription-entitlements-handoff.md).

## Cơ sở sizing và giới hạn chi phí

Các scenario dưới đây là **giả định thiết kế**, chưa phải telemetry sử dụng
đại diện hay dự báo bệnh:

| Scenario | Workload Agent giả định | So với quota được đề xuất |
| --- | --- | --- |
| Trại 100 bò, ba người dùng AI thường xuyên | 3 người × 26 ngày × 8 intentional messages/drafts = 624 lượt | Gói Tiêu chuẩn có khoảng 60% headroom |
| Trại 500 bò, sáu người dùng AI thường xuyên | 6 người × 26 ngày × 12 intentional messages/drafts = 1.872 lượt | Gói Nâng cao có khoảng 60% headroom |

Free là trải nghiệm lặp lại mỗi tháng, không hứa đủ cho toàn bộ workload AI
của trại 100 bò. Vision 30/150/400 là ngân sách sàng lọc ban đầu có dư địa cho
ảnh mới/follow-up chủ động, không suy từ tỷ lệ mắc bệnh và không thay đánh giá
thú y. Transport retry không được xem là ảnh mới.

Tham khảo chính thức kiểm tra ngày 02/10/2026:

- [Farmbrite](https://www.farmbrite.com/pricing) có tier theo active animals
  và quy mô đội ngũ. Đây chỉ là tham khảo cách chia capacity, không phải nguồn
  quota AI hoặc giá SmartCattle.
- [Gemini pricing](https://ai.google.dev/gemini-api/docs/pricing): tham chiếu
  Gemini 3.5 Flash-Lite standard, USD 0,30/1M input và 2,50/1M output gồm
  thinking. Giả định **tổng trên mọi provider call của một lượt** là 4.000
  input + 1.000 output/thinking: 150/1.000/3.000 lượt tương ứng khoảng USD
  0,555/3,70/11,10 tiền token. Không phải số đã đo hoặc trần chi phí.
- [Gemini rate limits](https://ai.google.dev/gemini-api/docs/rate-limits)
  áp dụng theo project/model/tier, không theo farm hay mỗi API key. Không hứa
  free provider tier đủ phục vụ nhiều farm thương mại. Xác nhận quota thực
  trong AI Studio trước khi bán/activation.
- [R2 pricing](https://developers.cloudflare.com/r2/pricing/) còn tính storage
  và operations. Vision hiện chạy ONNX riêng, không định giá bằng token Gemini.
  Ảnh được giữ qua nhiều tháng tiếp tục tốn storage; số lượt tháng không phải
  giới hạn tổng storage/compute.

Trước khi công bố SLA/lợi nhuận, cần đo toàn bộ input/output/thinking, failed
và uncertain provider calls, peak concurrency, compute Vision, storage và
cleanup lag. Thiếu token metadata không có nghĩa là chi phí bằng không.
Giá bán, billing/provider tier và ENFORCE vẫn là quyết định vận hành riêng.

## Áp dụng có kiểm soát

**Commit/build/restart không tự nạp các file này.** Chúng không nằm trong
classpath production, seed hay Flyway. Lượt này không sửa `.env`, catalog dev/
production, snapshot đã mua hoặc bật ENFORCE. Backend tiếp tục sử dụng policy
của DB; số FE hiển thị phải lấy từ API entitlement/catalog, không hardcode bảng.

Operator thực hiện cho từng UUID đã xác nhận bằng SUPER_ADMIN:

1. Kiểm kê default/offered plans, capacity hiện có và legacy coverage. Nếu
   catalog có hơn hai paid tier, ánh xạ/quota của các tier còn lại cần duyệt
   riêng; không tự áp cùng một policy cho mọi gói trả phí.
2. GET `/api/v1/admin/service-plans/{id}/policy`, lấy `data.planVersion`.
3. PUT cùng route với `{"expectedVersion":<version vừa GET>,"policy":<nội dung file>}`.
   Backend tăng version/revision và ghi audit, không publish/đổi giá. Nếu 409,
   dừng và review thay đổi cạnh tranh, không tự retry ghi đè bằng version mới.
4. GET lại policy/catalog và entitlement bằng tài khoản fixture. Default
   rights dùng policy mới ngay; đây là thay đổi quyền cần operator kiểm soát.
   Kỳ đã mua và order đã snapshot giữ quyền đã mua, không tự backfill bằng bảng.
5. OBSERVE/readiness/legacy review đạt yêu cầu mới cân nhắc ENFORCE. Không xóa
   usage/reservation hay sửa snapshot để qua readiness. Rollback mode không
   hoàn lại lượt hoặc thay đổi quyền đã mua.

Ví dụ PowerShell từ root repo, **chỉ chạy khi chủ động áp dụng**; access token
đã nằm trong process env local `SMARTCATTLE_ADMIN_ACCESS_TOKEN`, không commit
token hoặc đặt token vào dòng lệnh/log:

```powershell
$apiBase = 'http://localhost:8080/api/v1'
$planId = [guid]'UUID-GOI-DA-XAC-NHAN'
$policyFile = 'infrastructure/subscriptions/policies/free.json'
if ([string]::IsNullOrWhiteSpace($env:SMARTCATTLE_ADMIN_ACCESS_TOKEN)) {
    throw 'Cần access token SUPER_ADMIN hợp lệ trong process env local.'
}
$headers = @{ Authorization = 'Bearer ' + $env:SMARTCATTLE_ADMIN_ACCESS_TOKEN }
try {
    $uri = "$apiBase/admin/service-plans/$planId/policy"
    $current = Invoke-RestMethod -Method Get -Uri $uri -Headers $headers
    $policy = Get-Content -Raw -LiteralPath $policyFile
    $body = '{"expectedVersion":' + $current.data.planVersion + ',"policy":' + $policy + '}'
    $updated = Invoke-RestMethod -Method Put -Uri $uri -Headers $headers `
        -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($body))
    $updated.data | Select-Object planId, planVersion, policyRevision, state
} finally {
    $headers.Clear()
}
```

Thay UUID và policy file đúng mapping; production dùng HTTPS/origin thực đã
xác nhận. Không dùng ví dụ này để đổi `SUBSCRIPTION_ENTITLEMENTS_MODE`.

## Kiểm chứng

`CommercialPlanPolicyIntegrationTest` đọc chính ba file operator, áp dụng qua
codec/update repository dùng transaction và audit thật trong schema test riêng.
Bao phủ policy round-trip, version cạnh tranh không ghi đè, capacity boundary/
owner không chiếm seat, last unit chung message/draft, hai meter độc lập,
replay/pending không reserve thêm, tháng UTC mới và snapshot kỳ đã mua.
Không gọi provider hay thanh toán thật. API Admin/auth vẫn được hồi quy bằng
`PlanPolicyAdminIntegrationTest`; không đồng nghĩa đã áp policy lên DB thực
hoặc nghiệm thu FE/mobile.

Checkpoint kiểm chứng ngày 02/10/2026: full Core **248 suites / 1.777 tests,
0 failure/error, 13 opt-in skips**, exit 0 lúc `08:02:01Z` (receipt local
`commercial-policy-full-20261002.log.exit.json`). Bao gồm 15 case đọc chính
ba policy file trên; các số quota không được tự nạp lên catalog ngoài schema test.
Sau các sửa guard runner, lượt tập trung **42 tests, 0 failure/error/skip**
exit 0 lúc `08:20:06Z` (`commercial-policy-ready-focused-20261002.log.exit.json`)
kiểm tra lại policy,
Admin version/audit, monthly metering, JDBC pool nhỏ và an toàn runner. Test
runner được bổ sung sau full run nên không cộng vào số 1.777 ở trên.
