# UC10 — cảnh báo mềm và ảnh lịch sử private

## Contract mới

Preview/save/history giữ các field kết quả cũ và thêm `result.assessment` (camelCase). AI upstream dùng cùng nội dung snake_case; public AI data nay có thêm field thứ mười `inputAssessment`, tách riêng khỏi warning chất lượng. Không expose internal `quality_metrics` thành field top-level. Xem [gate đối tượng](vision-input-scope-gate-handoff.md); model gate và ENFORCE chưa được nghiệm thu.

```json
{
  "status": "NEEDS_REVIEW",
  "reasonCodes": ["LOW_CONFIDENCE"],
  "policyVersion": "fixture-v1",
  "confidenceWarningThreshold": 80.0,
  "qualityMetrics": {"shortEdgePx": 224, "sharpnessVariance": 500.0, "meanLuminance": 128.0}
}
```

80% trong ví dụ là fixture, **không** policy runtime. Policy candidate đo trên validation dùng 88.83%; xem [bằng chứng và giới hạn](../ai/diagnosis-assessment-policy-v1.md).

- `NO_WARNING`: policy hợp lệ không phát warning, không khẳng định chẩn đoán đúng/bò khỏe.
- `NEEDS_REVIEW`: có reason; **vẫn cho Save** khi `canSave=true`. Hiển thị cảnh báo và disclaimer, không thay nhãn mô hình hay diễn giải confidence thành xác suất lâm sàng.
- `NOT_ASSESSED`: snapshot DB cũ; reasons `["LEGACY_NOT_ASSESSED"]`, policy/threshold/metrics null.
- Upstream cũ hoặc policy absent/mismatch cho phân tích **mới**: `NEEDS_REVIEW`, reasons `["POLICY_UNAVAILABLE"]`; không nhầm với lịch sử cũ. Có thể kèm LOW_RESOLUTION khi metrics hợp lệ.
- Các reasons còn lại: LOW_RESOLUTION, BLUR_SUSPECTED, UNDEREXPOSURE_SUSPECTED, OVEREXPOSURE_SUSPECTED. FE dịch theo mã; danh sách có thứ tự cố định, không trùng.
- Assessment được snapshot khi preview; Save/history/replay không đo lại hoặc đổi theo policy mới. Warning dùng đúng một quota như phân tích thành công; Save/history/đọc ảnh không trừ quota thêm.
- Metric chỉ là proxy chất lượng. Gate đối tượng riêng đã có source nhưng model chưa nghiệm thu và mặc định OFF; ảnh sai đối tượng vẫn có thể trả confidence cao/NO_WARNING trong chế độ này.

## Xem/tải ảnh

Save/history thêm `imagePath`: `/api/v1/diagnoses/{id}/image`. GET cần Bearer JWT và `X-Farm-Id`; `?download=true` trả attachment, mặc định inline. Binary PNG/JPEG, tối đa 10 MiB, no-store/nosniff; lỗi trước commit là ApiResponse JSON. Transfer lỗi sau commit bị đóng, không nối JSON vào ảnh.

Owner/worker đang hoạt động đúng trại được đọc, không chỉ creator; lịch sử bò SOLD/EXITED vẫn đọc được. Không đòi AI entitlement cho đường đọc, không mở farm access nhờ SUPER_ADMIN. Record không có/khác trại hoặc quyền bị thu hồi trả lỗi thống nhất trước R2.

Backend kiểm quyền SQL trước mở R2 và kiểm lại trước byte đầu. Revocation commit trước final grant từ chối và abort stream; sau final grant transfer đang chạy có thể finish, request sau bị từ chối. Không có DB lock/transaction giữ qua I/O.

Final grant giữ nguyên `tokenVersion` của phiên đã xác thực và đối chiếu với `users.token_version` trong cùng query kiểm user/farm/membership. Logout-all, đổi hoặc reset mật khẩu commit trước final grant làm lượt tải đang chờ bị từ chối trước byte ảnh đầu tiên; stream và slot được đóng/giải phóng. Nếu thu hồi phiên xảy ra sau final grant, lượt tải đã được cấp quyền vẫn có thể hoàn tất trong deadline hiện có; request tiếp theo với token cũ bị từ chối. Không có field công khai hoặc migration mới.

FE cần authenticated fetch → blob URL, không dùng plain img với URL protected, không đặt JWT trong query:

```javascript
const response = await fetch(new URL(record.imagePath, backendOrigin), {
  headers: {Authorization: `Bearer ${accessToken}`, 'X-Farm-Id': farmId},
  cache: 'no-store',
});
if (!response.ok) throw await response.json();
const blobUrl = URL.createObjectURL(await response.blob());
// Dùng blobUrl cho img/download; URL.revokeObjectURL(blobUrl) khi thay ảnh/unmount.
```

Giới hạn ban đầu: 30 request/phút/actor (kèm IP rate limit hiện có), 2 download đồng thời/actor qua Redis, 8/process; deadline 30s bắt đầu trước provider open. SDK GET lấy budget còn lại, watchdog abort read/output, slot giữ đến khi I/O/watchdog thoát. Giới hạn chưa phải kết quả load test. Không Range/conditional caching hay external presigned/public redirect.

## Rollout và dữ liệu cũ

1. Tạm ngừng UC10 preview/save hoặc chỉ route tới Core tương thích trong lúc nâng cấp; drain các request đang chạy ở replica cũ. Migrate V90 thêm `diagnosis_records.assessment JSONB NULL` + object constraint, rồi V91 bảo vệ INSERT từ writer cũ; không backfill hoặc sửa migration đã áp dụng.
2. Chỉ mở lại UC10 writes sau khi migrations hoàn tất và **mọi replica nhận preview/save đều là Core tương thích**. V91 sao chép assessment sẵn có từ đúng farm/preview khi writer cũ bỏ cột này, không đo lại và không đổi legacy NULL; đây là bảo vệ history, không thay rollout barrier cho contract trả về ở replica cũ.
3. Sau khi toàn bộ Core đã tương thích, mới deploy AI public response chín field. Core cũ strict tám field sẽ từ chối AI mới; không đảo thứ tự. Khi rollback Core cũ, phải đưa AI về contract tám field trước; giữ migrations/snapshot trong DB.
4. File policy sibling `<metadata-stem>.assessment.json` chỉ nạp khi SHA model/metadata khớp. Không cần biến môi trường mới; không tự chọn candidate thay model đang cấu hình. Bản 1.0.0 không tự thừa kế policy.
5. Bucket diagnosis phải private: tắt cả r2.dev và public custom domain. Chưa được kiểm chứng trên bucket thực trong lượt này; HeadBucket/credential thành công không chứng minh privacy. Không tự di chuyển ảnh/đổi settings.

## Kiểm chứng và phần còn lại

BE: decoder old/new strict, legacy migration V89→V91, warning save/replay/one quota, native validation 277 ảnh, tensor parity, proxy quality/threshold equality, actor/tenant image access, revocation trước/sau final grant, terminal cattle, SDK timeout/abort, truncation/oversize, CORS/framing, disconnect và slot lifecycle.

FE/mobile cần kiểm riêng: i18n/status/warnings/disclaimer luôn hiển thị, Save confirmation, authenticated image/blob/download và cleanup blob, session expiry/revocation, ảnh camera thực tế và tải đồng thời. Queue ảnh offline vẫn chưa thuộc Sync push; UC11 generated advice là nhóm kế tiếp, không được gộp vào UC10. Live Core→AI/R2 opt-in không được bật trong lượt này.

## Nghiệm thu BE — 05/10/2026

- Core focused old/new/legacy/quota/history/image hồi quy: exit0. Task1: 89 tests; Task3: 46 tests, đều không failure/error/skip.
- AI unit: 60 passed; policy-selector: 6 passed, với ResourceWarning nâng thành error. Không đổi bytes ONNX/metadata hoặc tensor preprocessing.
- Review độc lập chỉ đọc UC10: 0 Critical, 1 Important đã sửa, 1 Minor coverage hoãn. Reviewer đã đóng; không review lại hoặc mở thêm reviewer.
- Important mixed-version Save tái hiện RED: writer tám-field/seventeen-column làm mất cả warning hợp lệ lẫn POLICY_UNAVAILABLE (3 tests, 2 failures). V91 bảo vệ snapshot; GREEN 7 tests gồm rolling writer, legacy upgrade và save/replay. Không backfill/UPDATE history cũ.
- Full Core **sau sửa review**: 330 suites, 2.185 tests = **2.162 passed + 23 opt-in skipped**, 0 failure/error, exit0. Chỉ đếm XML mới của lượt này, không cộng reports cũ. Lượt full trước sửa cũng đạt nhưng không thay thế bằng chứng sau sửa.
- `mvn -q -DskipTests package`: exit0. JAR target Java21; Spring4.1.1/POM và `.env` không thay đổi trong lượt này.
- OpenAPI: 189 aggregate paths; 644 references qua 38 files resolve. Assertions UC10 JWT/farm, binary/JSON error, required assessment/imagePath và nullability đạt. `git diff --check` đạt.
- Docker packaging được kiểm tra tĩnh: `COPY src` gồm helper và policy sibling, `.dockerignore` không loại policy JSON. **Chưa rebuild hoặc nghiệm thu container/live provider** trong lượt này.

Minor còn lại: unit disconnect hiện commit response rỗng rồi lỗi output; chưa có test MVC lỗi sau khi đã gửi một phần binary. Đường pre/postcommit hiện đã có unit coverage, nhưng không coi đó là kiểm chứng đầy đủ connector/device thực.

Giữ nguyên nhánh `feature/phase-3a-agent` và các thay đổi có trước; chưa stage/commit/push. Evidence local của lượt UC10 giữ tới lần lọc commit riêng. Không xóa containers/data/evidence của người dùng.
