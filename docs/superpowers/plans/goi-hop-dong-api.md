# Giai đoạn 2 · Hợp đồng API giữa backend (Codex) và frontend (Claude)

Kế hoạch gốc: `2026-12-08-goi-theo-tai-khoan-giai-doan-2.md`. File này chốt hình dạng JSON các endpoint **mới**. Hai bên cùng bám theo; muốn đổi thì xem `goi-giao-tiep.md`.

**Quy ước chung**
- Bọc `ApiResponse<T>` như mọi endpoint (`code`, `message`, `data`). Dưới đây chỉ ghi `data`.
- Tiền: số nguyên VND (`long`). Ngày giờ hệ thống: `Instant` ISO-8601. Ngày: `LocalDate`.
- Lỗi theo từng ô: message dạng `<trường>: <câu tiếng Anh>` (đợt 1 dùng `cows[i].field: …`). Bean Validation trả `data` là map trường → thông báo.
- Header `X-Farm-Id` như các endpoint tenant khác. Endpoint của tài khoản chủ trại vẫn nhận header này (trại đang chọn) nhưng kết quả tính theo **cả tài khoản**.
- Số lẻ (ảnh/con, câu/con) là `double` ở JSON, làm tròn nửa lên khi ra số nguyên.

## 1. Công thức gói (Super Admin)

`GET /admin/service-plans` (đã có) thêm vào mỗi phần tử: `formula: PlanFormula | null`, `formulaRevision: long`.

`PUT /admin/service-plans/{id}/formula` — body:

```json
{ "expectedRevision": 3,
  "formula": {
    "baseFeeVnd": 490000, "perCowVnd": 15000, "freeCows": 0,
    "staffBase": 3, "staffPerStep": 1, "farms": 3,
    "scanOn": true, "scanBase": 0, "scanPerCow": 1.5,
    "botOn": true, "botBase": 0, "botPerCow": 1,
    "fcrReport": true, "lotProfit": true, "stepCows": 50 } }
```

Trả: gói đã cập nhật (như `AdminServicePlanDto`, kèm `formulaRevision` mới). Lỗi: 409 `expectedRevision` cũ; 400 theo trường (`formula.perCowVnd`, `formula.stepCows`…).

`POST /admin/service-plans/formula/preview` — body `{ "formula": PlanFormula, "cows": 200 }` → `PlanQuote` (mục 2). Không lưu gì. Web dùng để hiện "Tổng giá cho N con" và thẻ xem trước; hàm tính ở web (`planFormulaModel.ts`) phải ra cùng số, và test web đối chiếu với các ví dụ ở mục 4.

## 2. Báo giá cho chủ trại

`POST /subscription/quote` — body `{ "planId": "uuid", "cows": 250 }` → 

```json
{ "plan": { "id": "uuid", "name": "Tiêu chuẩn" },
  "quote": { "cows": 250, "priceVnd": 4240000, "staffSeats": 8, "farms": 3,
             "aiVisionMonthly": 375, "aiAgentMonthly": 250,
             "fcrReport": true, "lotProfit": true },
  "operation": "UPGRADE",           
  "payableVnd": 725342,             
  "appliesAt": null,                
  "endsAt": "2027-11-24T00:00:00Z",
  "daysLeft": 353 }
```

- `operation`: `NEW` (từ Miễn phí hoặc chưa có gói) | `UPGRADE` | `DOWNGRADE` | `RENEW`.
- `UPGRADE`: `payableVnd` = chênh × ngày còn lại / 365, `appliesAt` = null (áp dụng ngay), `endsAt` giữ nguyên.
- `DOWNGRADE`: `payableVnd` = 0, `appliesAt` = ngày gia hạn.
- `aiVisionMonthly` / `aiAgentMonthly` là `null` khi gói không có chức năng đó.
- Lỗi theo trường: `cows` thấp hơn đang nuôi (làm tròn lên bước), `planId` không đủ chỗ cho nhân viên hoặc số trại đang có, `cows` > 1.000.

## 3. Trang Tài khoản chủ trại

`GET /account/overview` →

```json
{ "profile": { "displayName": "…", "email": "…", "phone": "…", "role": "FARM_OWNER" },
  "isFree": false,
  "plan": { "id": "uuid", "name": "Tiêu chuẩn", "cows": 200, "priceVnd": 3490000,
            "startedAt": "…", "endsAt": "2027-11-24T00:00:00Z", "daysLeft": 353,
            "state": "OK" },
  "meters": [
    { "key": "cows",  "used": 132, "limit": 200 },
    { "key": "staff", "used": 4,   "limit": 7 },
    { "key": "scan",  "used": 38,  "limit": 300, "resets": "MONTHLY" },
    { "key": "bot",   "used": 46,  "limit": 200, "resets": "MONTHLY" },
    { "key": "farms", "used": 2,   "limit": 3 } ],
  "farms": [ { "id": "uuid", "name": "Trại Bình Dương", "cows": 80, "staff": 3, "scan": 22, "bot": 30 } ] }
```

- `state`: `OK` | `NEAR_EXPIRY` (≤ 30 ngày) | `GRACE` (0–7 ngày sau hạn) | `OVER_LIMIT`.
- Gói Miễn phí: `isFree=true`, `endsAt=null`, `daysLeft=null`.
- `limit` null = không giới hạn. Hai mục `scan` và `bot` luôn tách riêng; web không gộp.

## 4. Ví dụ số (cả backend và frontend phải ra đúng)

Công thức mẫu: Cơ bản (cố định 0, 10.000/con, miễn phí 50 con, nhân viên 2 + 1/50, 1 trại, ảnh 1/con, câu 0,4/con); Tiêu chuẩn (490.000 + 15.000/con, nhân viên 3 + 1/50, 3 trại, ảnh 1,5/con, câu 1/con); Chuyên nghiệp (990.000 + 25.000/con, nhân viên 2 + 2/50, 10 trại, ảnh 4/con, câu 2,5/con).

| Gói · số bò | Giá/năm | Nhân viên | Ảnh quét da | Câu trợ lý |
|---|---|---|---|---|
| Cơ bản · 50 | 0 | 3 | 50 | 20 |
| Cơ bản · 200 | 1.500.000 | 6 | 200 | 80 |
| Tiêu chuẩn · 200 | 3.490.000 | 7 | 300 | 200 |
| Tiêu chuẩn · 250 | 4.240.000 | 8 | 375 | 250 |
| Chuyên nghiệp · 200 | 5.990.000 | 10 | 800 | 500 |

Lên gói Tiêu chuẩn 200 → 250 khi còn 353 ngày: (4.240.000 − 3.490.000) × 353 / 365 = **725.342** (`UpgradeProration` làm tròn nửa lên một lần tới đồng, không làm tròn nghìn). Web hiển thị đúng `payableVnd` do API trả, không tự làm tròn lại.
