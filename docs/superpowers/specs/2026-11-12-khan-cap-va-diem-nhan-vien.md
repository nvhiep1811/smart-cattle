2# Cập nhật thông số khẩn cấp và sổ điểm nhân viên

Ngày: 12/11/2026 · Trạng thái: đã làm (chưa commit), câu hỏi chốt tạm ở mục 10 · Phạm vi: core-service, app hiện trường, web chủ trại

## 1. Mục tiêu

Nhân viên tự cập nhật thông số một con bò: nhiệt, cân, ảnh da có AI xem, dấu hiệu, ghi chú. Hệ thống tự xét các
con số. Có dấu hiệu bệnh thì phiếu thành **khẩn**, và nhân viên chọn ngay một trong hai nút:

- **Gửi**: bò vào chuồng cách ly ngay, hồ sơ báo đỏ, chủ trại duyệt sau.
- **Không gửi**: nhân viên cho rằng bò không sao. Bắt buộc ghi lý do, chủ trại phân xử.

Mỗi kết quả được ghi vào **sổ điểm** theo tháng của nhân viên. Mục đích là ghi công người chủ động, giữ trách nhiệm
khi bỏ qua cảnh báo, và **không bao giờ phạt báo nhầm**, vì phạt báo nhầm thì nhân viên sẽ giấu bệnh.

Nguyên tắc nền: **server quyết** khẩn hay không và cộng trừ điểm. App chỉ hiển thị. Nếu app tự quyết thì có thể bị
lách bằng cách gọi thẳng API.

## 2. Thuật ngữ

| Từ | Nghĩa |
|---|---|
| Phiếu thông số | Một lần "Cập nhật thông số" của một nhân viên cho một con bò (việc tự làm, `type = readings`) |
| Tín hiệu mạnh / yếu | Một chỉ số bất thường; mạnh thì một cái đã khẩn, yếu thì phải hai cái |
| Khẩn · Gửi | Phiếu khẩn nhân viên gửi đi: làm ngay, duyệt sau |
| Khẩn · Không gửi | Phiếu khẩn nhân viên phản đối: không làm gì với bò, chờ chủ trại phân xử |
| Kiểm tra lại | Việc khẩn do hệ thống tạo khi chủ trại bác hoặc không đồng ý, giao cho người khác đo lại |
| Ảnh AI | Tối đa 4 ảnh mỗi phiếu được AI quét da xem (tốn lượt "Quét bệnh" của gói) |
| Ảnh đính kèm | Ảnh thường làm bằng chứng, không tốn lượt, tối đa 10 tấm |

## 3. Đã làm (UI, chưa commit) và còn thiếu

Đã có trên app hiện trường:

- Menu "Làm việc" trên một con bò được thay bằng hai nút ở đáy hồ sơ bò: **Việc khác** và **Thông số**. Đã bỏ Báo bất
  thường, Đã khám, Xin chuyển chuồng, Xin cách ly. Ở chuồng đã bỏ Đo nhiệt cả chuồng và Cân cả chuồng.
- Hồ sơ bò: xấp ảnh da (chạm để lật), ba ô Nhiệt · Cân · Tình trạng, lịch sử thành dòng thời gian. Một lần gửi là một
  mốc; ghi theo giờ:phút và gom theo ngày.
- Cập nhật thông số: xấp ảnh nhỏ, chạm vào thì xoè thành dải. Camera có hai chế độ **Thường / AI** và chọn ảnh từ thư
  viện. AI xem lần lượt từng ảnh, vì server AI từ chối khi nhận nhiều ảnh cùng lúc.

Còn thiếu (chính là kế hoạch này): server chỉ nhận **một** ảnh AI mỗi phiếu và chưa nhận ảnh đính kèm. Chưa có chấm
khẩn, luồng Gửi / Không gửi, kiểm tra lại, sổ điểm và trừ điểm trễ hạn. "Việc khác" trên con bò chưa gắn vào hồ sơ bò.

## 4. Luồng nghiệp vụ

### 4.1 Phiếu bình thường (đang chạy)

1. Nhân viên nhập thông số và ảnh, bấm "Gửi chủ trại duyệt".
2. Phiếu chờ duyệt. Hồ sơ bò **chưa** ghi gì.
3. Chủ trại bấm **Đạt**: nhiệt, dấu hiệu, cân và ảnh vào hồ sơ bò, nhân viên **+1**.
4. Chủ trại bấm **Không đạt**: phiếu bị loại, nhân viên sửa và gửi lại trên cùng việc đó.

### 4.2 Chấm khẩn (server)

Server xét phiếu theo **tín hiệu** (ngưỡng ở mục 10 còn chờ chốt):

| Loại | Tín hiệu |
|---|---|
| Mạnh, một cái là khẩn | Nhiệt ≥ 39,5 °C · AI nghi viêm da nổi cục với độ tin cậy ≥ 80% · dấu hiệu nặng (nổi cục trên da, khó thở, nằm không dậy) |
| Yếu, hai cái là khẩn | Sụt cân so với lần cân trước vượt ngưỡng · nhiệt 39,2 – 39,4 °C · AI nghi nhưng < 80% · dấu hiệu nhẹ (ăn ít, ủ rũ) |

- Kết luận ảnh theo **ảnh xấu nhất**: một ảnh nghi là cả phiếu nghi, lấy % cao nhất.
- Độ tin cậy của AI chỉ dùng để phân loại, không phải xác suất bệnh. "Không thấy nốt" không có nghĩa là không mắc bệnh
  khác.
- App gọi một bước **chấm thử** (không lưu gì) để biết có hiện màn đỏ không. Khi nộp, server **chấm lại**, và kết quả
  của server là kết quả cuối.

### 4.3 Khẩn · Gửi

1. Màn đổi sang đỏ, ghi chỉ số nào không ổn, kèm hai nút Gửi / Không gửi.
2. Bấm **Gửi**:
   - bò chuyển sang chuồng cách ly (nếu đang ở sẵn chuồng cách ly thì bỏ qua);
   - mở ca bệnh "Nghi bệnh";
   - hồ sơ bò và chuồng báo đỏ;
   - số đo vào hồ sơ ngay, đánh dấu "chờ chủ trại";
   - chủ trại nhận thông báo ưu tiên cao.
3. Chủ trại **Đạt**: số đo thành chính thức, nhân viên **+2**.
4. Chủ trại **Bác**:
   - bò về chuồng cũ;
   - số đo bị **gạch** (không xoá, không tính vào biểu đồ);
   - ca bệnh đóng với lý do "Chủ trại bác";
   - hệ thống tạo **việc kiểm tra lại khẩn**.
5. Kết quả kiểm tra lại:
   - vẫn bệnh: nhân viên **+2**, bò quay lại luồng khẩn (bước 2);
   - khoẻ: **0** (Nhầm, không phạt).

### 4.4 Khẩn · Không gửi

1. Bấm **Không gửi** thì bắt buộc nhập lý do. Phiếu và ảnh vào tủ duyệt. Bò **không** bị chuyển, hồ sơ **không** ghi gì.
2. Chủ trại **đồng ý**: lưu "Nhầm", điểm **0**.
3. Chủ trại **không đồng ý**:
   - nhân viên **−2 ngay**;
   - hệ thống tạo **việc kiểm tra lại khẩn**.
4. Kết quả kiểm tra lại:
   - khoẻ: ghi một dòng hoàn điểm, tổng về **0** (Xấu đổi thành Nhầm);
   - vẫn bệnh: giữ **−2**, bò vào luồng khẩn như đã Gửi (mục 4.3 bước 2).

### 4.5 Việc kiểm tra lại

- Giao cho **người giữ chuồng còn lại** (`lot_keepers`). Không có người thứ hai thì giao **chủ trại**.
- Người kiểm tra lại không được là người vừa nộp phiếu.
- Nếu chuồng chỉ có một người và chủ trại giao lại cho chính người đó: bắt buộc **ảnh chụp trực tiếp** nhiệt kế, mặt
  cân và vùng da. Tắt chọn từ thư viện.
- Là việc **khẩn**: có hạn ngắn (mục 10), quá hạn thì người được giao −2.
- Nội dung giống phiếu thông số. Kết quả kiểm tra lại là trọng tài cho mục 4.3 bước 5 và mục 4.4 bước 4.

### 4.6 Ảnh trong một phiếu

- Camera có hai chế độ: **AI** (khung ngắm cận da, 4 chấm đếm lượt) và **Thường** (ảnh đính kèm). Chọn ảnh từ thư
  viện thì tính theo chế độ đang bật.
- Tối đa **4 ảnh AI và 10 ảnh đính kèm**.
- AI xem **lần lượt từng ảnh**. Ảnh nào AI không dùng được thì tự thành ảnh đính kèm và trả lại lượt AI:
  - 422 ảnh không phải da bò;
  - 403 gói không có tính năng;
  - `AI_USAGE_LIMIT_EXCEEDED`.
- Gặp 429 hoặc 503 thì hiện nút thử lại.
- Phiếu khẩn: cần đủ **4 ảnh AI theo 4 góc** (trước, sau, nghiêng trái, nghiêng phải) trước khi Gửi hoặc Không gửi.
  Đây là đề xuất, còn chờ chốt (mục 10).

### 4.7 Việc khác trên một con bò

- Ảnh minh chứng và một dòng ghi đã làm gì, gửi duyệt. **Không cộng điểm.**
- Phải gắn `cattleId` để hiện trong lịch sử hồ sơ bò. Hiện loại `other` gắn với khu vực, nên cần sửa ở server.

## 5. Luật điểm

| Trường hợp | Điểm | Lúc ghi |
|---|---:|---|
| Thông số bình thường, chủ trại Đạt | +1 | Khi Đạt |
| Khẩn · Gửi, chủ trại Đạt | +2 | Khi Đạt |
| Khẩn · Gửi, chủ trại bác, kiểm tra lại: vẫn bệnh | +2 | Khi kiểm tra lại được Đạt |
| Khẩn · Gửi, chủ trại bác, kiểm tra lại: khoẻ | 0 | — |
| Khẩn · Không gửi, chủ trại đồng ý | 0 | — |
| Khẩn · Không gửi, chủ trại không đồng ý | −2 | Ngay khi chủ trại chọn |
| … rồi kiểm tra lại: khoẻ | +2 (hoàn) | Khi kiểm tra lại được Đạt |
| … rồi kiểm tra lại: vẫn bệnh | 0 (giữ −2) | — |
| Việc khẩn quá hạn | −2 | Khi job quét thấy |
| Việc thường quá hạn | −1 | Khi job quét thấy |
| Việc được giao làm đúng hạn · Việc khác | 0 | — |

**Giới hạn**:

- Điểm cộng chỉ vào sổ khi chủ trại đã Đạt (riêng kiểm tra lại thì khi phiếu kiểm tra lại được Đạt).
- Đo thường **tối đa +1 mỗi con bò mỗi ngày** cho một nhân viên. Đo lại cùng ngày vẫn lưu hồ sơ nhưng không cộng.
- Mỗi việc chỉ bị trừ trễ hạn **một lần**.
- Báo "Không làm được" kèm lý do **trước hạn** thì không trừ.
- Đang nghỉ phép thì việc chuyển người khác, không trừ. Phần này phụ thuộc tính năng nghỉ phép (mục 9).
- Sổ điểm **chỉ ghi thêm**: sửa điểm bằng một dòng hoàn, không sửa hay xoá dòng cũ.

Hiển thị: một con số mỗi tháng, ví dụ "Tháng 11 · 18 điểm". Chạm hoặc rê chuột thì hiện từng dòng (việc, lý do, lúc
nào).

## 6. Trạng thái của phiếu thông số

```
Bình thường:   ĐÃ NỘP ──Đạt──▶ ĐẠT (+1)
                  └──Không đạt──▶ TRẢ LẠI ──nộp lại──▶ ĐÃ NỘP

Khẩn · Gửi:    ĐÃ GỬI (bò cách ly, hồ sơ đỏ) ──Đạt──▶ ĐẠT (+2)
                  └──Bác──▶ BỊ BÁC (bò về, số đo gạch) ──▶ KIỂM TRA LẠI
                                         ├─ vẫn bệnh ─▶ +2, quay lại ĐÃ GỬI
                                         └─ khoẻ ─────▶ NHẦM (0)

Khẩn · Không gửi: CHỜ PHÂN XỬ (có lý do) ──Đồng ý──▶ NHẦM (0)
                  └──Không đồng ý──▶ XẤU (−2) ──▶ KIỂM TRA LẠI
                                         ├─ khoẻ ─────▶ NHẦM (hoàn +2)
                                         └─ vẫn bệnh ─▶ XẤU giữ −2, bò vào ĐÃ GỬI
```

## 7. Đề xuất dữ liệu và API (core-service)

Migration mới bắt đầu từ V170. Không sửa migration đã chạy (dev đang ở V169).

| Thay đổi | Nội dung |
|---|---|
| `work_task_readings` thêm cột | `urgency` (NORMAL / URGENT), `signals` jsonb (tín hiệu server thấy), `choice` (SEND / HOLD, chỉ khi khẩn), `worker_reason` (bắt buộc khi HOLD), `home_barn_id` (để trả bò về) |
| `diagnosis_records` | Một phiếu gắn **nhiều** bản ghi qua `work_task_id` (đã có FK từ V167), tối đa 4; thêm `angle` (FRONT / REAR / LEFT / RIGHT, có thể null) |
| Ảnh đính kèm | Dùng hạ tầng attachments đã có, gắn vào việc (tối đa 10 mỗi phiếu) |
| `work_tasks` | Việc kiểm tra lại: loại `recheck`, cột `origin_task_id` trỏ về phiếu gốc, mức khẩn |
| Bảng mới `worker_points` | `id, farm_id, membership_id, work_task_id, cattle_id, kind, points, reason, created_at, reverses_id`; ràng buộc duy nhất `(work_task_id, kind)` để không cộng hai lần; duy nhất theo ngày cho +1 thường `(membership_id, cattle_id, local_date)` |

`kind` của `worker_points`: `READINGS_OK`, `URGENT_CONFIRMED`, `RECHECK_CONFIRMED`, `HELD_WRONG`, `HELD_REVERSED`,
`LATE_URGENT`, `LATE_NORMAL`.

| API | Ai gọi | Ghi chú |
|---|---|---|
| `POST /work-tasks/readings/triage` | Nhân viên | Chấm thử, không lưu; trả `{ urgency, signals[] }` |
| `POST /work-tasks/readings` | Nhân viên | Thêm `previewIds[]` (≤ 4, mỗi ảnh có `angle`), `attachmentIds[]` (≤ 10), `choice` (bắt buộc khi khẩn), `reason` (bắt buộc khi HOLD); server chấm lại |
| `POST /work-tasks/{id}/review` | Chủ trại | Giữ ACCEPT / RETURN. Với khẩn · Gửi là Đạt / Bác; với khẩn · Không gửi là Đồng ý / Không đồng ý |
| `GET /work-tasks/{id}/readings` | Chủ trại, người làm | Thêm `urgency`, `signals`, `choice`, `reason`, danh sách ảnh AI và ảnh đính kèm |
| `GET /farms/{farmId}/points?month=2026-11` | Chủ trại | Tổng tháng của mọi nhân viên |
| `GET /me/points?month=2026-11` | Nhân viên | Tổng và từng dòng của chính mình |

Job trễ hạn: chạy mỗi 5 phút, khoá theo farm như các job hiện có, ghi `LATE_*` một lần cho mỗi việc.

Mọi API theo chuẩn dự án: bọc trong `ApiResponse`, kiểm `farmId` mọi truy vấn (BOLA), `Idempotency-Key` cho lệnh ghi,
`@RateLimit` cho chấm thử. Thời điểm hệ thống dùng `Instant`, giờ đo của nhân viên dùng `LocalDateTime`.

## 8. Kế hoạch và checklist đầu ra

Trạng thái ngày 12/11 (sáng sớm): đã làm và kiểm chứng như dưới đây, **chưa commit**. `[ ]` là chưa làm, có ghi lý do.

### Bước 0 · Chốt câu hỏi

- [x] Chốt tạm 9 câu theo phương án đề xuất, ghi ở mục 10 (bạn bảo cứ làm, không cần hỏi)

### Bước 1 · Nhiều ảnh cho một phiếu

- [ ] Migration thêm `angle` cho `diagnosis_records`: **chưa làm**, vì camera chưa có bước chọn góc; để làm cùng phần gợi ý 4 góc
- [x] `ReadingsRequest` nhận `previewIds[]` (≤ 4) và `photos` (số ảnh thường sẽ gửi); vẫn nhận `previewId` cũ
- [x] Giữ (held) và gắn cả xấp ảnh AI vào việc; Đạt hay Không đạt áp cho cả xấp
- [x] `GET /work-tasks/{id}/readings` trả `scans[]` (và `scan` là ảnh xấu nhất)
- [x] Ảnh thường: loại readings có một bước ảnh không bắt buộc. Phiếu có ảnh thường chưa nộp ngay; app tải ảnh, gắn vào bước 0 (`evidence-files`) rồi nộp (`hand-in`)
- [x] App gửi đủ xấp ảnh AI; web tủ duyệt hiện lưới ảnh AI và các ảnh thường đã gắn
- [x] Test: T-B1, T-B2, T-B4 (tích hợp); T-B7 chạy tay trên dev (AI xem lần lượt, ảnh không phải da bò thành đính kèm)

### Bước 2 · Chấm khẩn

- [x] `ReadingsTriage` thuần, ngưỡng cấu hình được (`app.readings.*`)
- [x] `POST /work-tasks/readings/triage` (giới hạn 60 lần/phút) và chấm lại khi nộp
- [x] Lưu `urgency` và `signals` vào phiếu (V170)
- [x] Test: T-A1 đến T-A9 (9 test unit), T-A10 (tích hợp)

### Bước 3 · Khẩn · Gửi và khẩn · Không gửi

- [x] Nộp phiếu khẩn bắt buộc `choice`; HOLD bắt buộc `reason` (400 nếu thiếu)
- [x] SEND:
  - [x] chuyển vào chuồng cách ly còn chỗ (ghi `home_barn_id`); hết chỗ thì tách tại chỗ; đang ở cách ly thì thôi;
  - [x] mở ca bệnh, ghi nhiệt và dấu hiệu vào sổ sức khoẻ ngay ("Cập nhật thông số khẩn: …");
  - [x] báo chủ trại HIGH ngay, kể cả khi còn chờ ảnh thường.
- [x] Duyệt: Đạt / Bác cho SEND, Đồng ý / Không đồng ý cho HOLD (dùng lại ACCEPT / RETURN)
- [x] Bác: bò về chuồng cũ, ca đóng "Không bệnh", số đo không vào hồ sơ; phiếu khẩn không gửi lại được (409)
- [x] Nhắc chủ trại một lần nếu phiếu khẩn chờ duyệt quá 2 giờ
- [x] Test: T-C1, T-C3, T-C4, T-D1 đến T-D6 (tích hợp)

### Bước 4 · Việc kiểm tra lại

- [x] Tạo việc khẩn "Kiểm tra lại · <mã>", hạn 2 giờ, sau khi quyết định của chủ trại đã lưu (người bận thì thử 15 phút sau, rồi tới người khác)
- [x] Chọn người: người giữ lô trừ người bị kiểm tra, không có thì chủ trại
- [ ] Bắt buộc ảnh chụp trực tiếp khi người kiểm tra lại là người nộp phiếu gốc: **chưa làm** (server không phân biệt được ảnh chụp và ảnh thư viện; cần khoá thư viện trong app)
- [x] Kết quả kiểm tra lại cập nhật phiếu gốc và điểm; vẫn bệnh thì tách bò ngay
- [x] App: việc kiểm tra lại hiện trong tab Việc với nút "Đo lại con này"
- [x] Test: T-E2, T-E4, T-E5 (tích hợp); T-E1 (giao cho người giữ chuồng khác) chưa có test riêng

### Bước 5 · Sổ điểm

- [x] Bảng `worker_points` chỉ ghi thêm, sửa bằng dòng hoàn (`reverses_id`)
- [x] Giới hạn +1 mỗi con mỗi ngày (chỉ mục duy nhất), mỗi loại một lần mỗi việc
- [x] `GET /worker-points?month=` (chủ trại thấy mọi người, nhân viên thấy mình)
- [x] Test: T-F1 đến T-F4, T-F6 (theo tháng), T-F8 (không có API sửa); quyền xem có test riêng

### Bước 6 · Trễ hạn

- [x] Job 5 phút: −2 việc khẩn (URGENT hoặc kiểm tra lại), −1 việc khác, một lần mỗi việc; chỉ việc tạo sau V170; không tính việc tự làm
- [x] Không trừ khi đã báo "Không làm được"
- [x] Test: T-G1 đến T-G4

### Bước 7 · App hiện trường

- [x] Màn đỏ trong Cập nhật thông số: thẻ "Khẩn" ghi chỉ số không ổn, đáy màn [Không gửi] [Gửi · tách bò], sheet hỏi lý do
- [x] Tab Nhận diện AI: ảnh AI ≥ 80% nghi viêm da cũng hỏi Gửi / Không gửi
- [ ] Gợi ý 4 góc trong camera chế độ AI khi phiếu khẩn: **chưa làm**
- [x] Việc kiểm tra lại trong tab Việc; phiếu khẩn đã bị trả hiện "Chờ kiểm tra lại"
- [x] Điểm tháng ở trang Tôi
- [x] Việc khác gắn vào lịch sử hồ sơ bò (twin trả `works`)
- [x] Đổi tên nhóm menu: Báo ngay · Tự làm, gửi duyệt · Xin phép trước

### Bước 8 · Web chủ trại

- [x] Tủ duyệt: phiếu khẩn có chip đỏ, mục "Khẩn" (đã tách ngay / không gửi + lý do), lưới ảnh AI, ảnh đính kèm
- [x] Nút Đạt / Bác hoặc Đồng ý / Không đồng ý theo loại phiếu, câu hỏi lý do theo nhánh
- [x] Điểm tháng ở hồ sơ nhân viên, từng dòng có ngày, lý do, việc, ±điểm

### Bước 9 · Tài liệu và kiểm tra chung

- [x] Cập nhật `docs/api/openapi-task-acceptance-v1.yaml`, chạy `pnpm gen:api`
- [x] Dịch EN cho chuỗi mới trên web (Lingui, `i18n:check` PASS); app hiện trường vẫn tiếng Việt như phần còn lại của app
- [x] Kiểm tra chung (xem "Kết quả kiểm chứng")
- [x] Chạy E2E T-E2E-1 đến T-E2E-3 trên dev, có ảnh chụp màn hình, rồi dọn sạch dữ liệu thử

### Kết quả kiểm chứng (12/11)

- **Backend, toàn bộ:** 4.186 test, 1 hỏng và 18 lỗi, đều ở 4 lớp hỏng vì môi trường (đọc file đính kèm, browser fixture, 2 lớp MCP HTTPS "Can't assign requested address"). Trước khi sửa cũng đúng 4 lớp này với cùng số lỗi.
- **Backend sau các sửa cuối:** TaskAcceptanceIntegrationTest 38/38, CattleTwinIntegrationTest 8/8, ReadingsTriageTest 9/9, toàn bộ test kiến trúc và ranh giới module đều qua.
- **Web:** `tsc` 0 lỗi, `eslint` 0 lỗi, `i18n:check` PASS.
- **App hiện trường:** `tsc` 0 lỗi, `expo lint` 0 lỗi (2 cảnh báo cũ), `node --test` 138/138.
- **Dev:** core build lại với V170. E2E:
  - T-E2E-1: bò vào cách ly, ca Nghi bệnh, Đạt, +2.
  - T-E2E-2: Không gửi, chủ trại không đồng ý (−2), giao kiểm tra lại cho chủ trại, vẫn bệnh, bò được tách.
  - T-E2E-3: Gửi, chủ trại bác, bò về chuồng A, ca Không bệnh, kiểm tra lại khoẻ (0).
  - Sổ của demo.worker1 = 0, khớp với web và app.
  - Đã dọn hết dữ liệu thử, 3 con về chuồng A.

## 9. Ngoài phạm vi và phụ thuộc

- **Nghỉ phép / bàn giao** (người giữ chuồng giai đoạn 2): luật "đang nghỉ thì không trừ" cần tính năng này. Chưa có
  thì job trễ hạn vẫn trừ, và chủ trại phải tự giao lại việc.
- **Mốc đổi trạng thái trong lịch sử bò** (chủ trại Đạt, chuyển cách ly, khỏi bệnh): cần API hồ sơ bò trả thêm sự
  kiện. Làm riêng.
- **Gọn menu chuồng** (Báo hỏng chuồng, Đã sửa chữa, Việc khác đã làm, Xin vật tư) và đổi tên nhóm: làm riêng ở UI.

## 10. Câu hỏi đã chốt tạm (12/11, bạn bảo cứ làm, không cần hỏi)

Mình đã làm theo phương án dưới đây. Câu nào bạn muốn khác thì sửa ở đây, mình chỉnh code theo.

1. **Tín hiệu mạnh / yếu**: như bảng mục 4.2.
   - "Dấu hiệu nặng" là dấu hiệu làm bò phải tách ngay, hoặc đáng ≥ 2 điểm trong danh mục: Bỏ ăn, Thở gấp, Chướng bụng, Nằm không dậy, Nốt da, Loét miệng, Loét móng.
   - "Dấu hiệu nhẹ" là dấu hiệu 1 điểm: Ủ rũ, Ăn giảm, Ho, Tiêu chảy, Què.
   - Dấu hiệu gõ tay tính chung là **một** tín hiệu yếu.
2. **Ngưỡng sụt cân: 10 kg** (đúng con số bạn nêu), so với lần cân trước; đổi được bằng `app.readings.weight-drop-kg`.
3. **Ngưỡng AI tin cậy cao: 80%** (`app.readings.ai-sure-percent`).
4. **Không bắt buộc đủ 4 góc ở server.** Lý do: nút Gửi là để tách bò ngay, nếu phải chụp đủ ảnh mới được tách thì chậm. Gợi ý 4 góc trong camera **chưa làm**.
5. **Hạn việc kiểm tra lại: 2 giờ.** Việc khẩn khác là việc có mức ưu tiên URGENT.
6. **Chủ trại chưa duyệt:** báo HIGH ngay khi gửi; sau 2 giờ chưa duyệt thì nhắc lại **một lần** ("Khẩn chờ duyệt · …"). Bò cứ ở cách ly chờ.
7. **Việc khác: 0 điểm.**
8. **Tên ba nhóm menu:** Báo ngay · Tự làm, gửi duyệt · Xin phép trước (đã đổi).
9. **Điểm chỉ để xem**, chưa gắn lương thưởng, không khoá sổ cuối tháng.

Quyết định thêm trong lúc làm:

- **Không gửi mà chủ trại đồng ý (báo nhầm):** ghi cân và ảnh vào hồ sơ, **không** ghi nhiệt và dấu hiệu (con số đó là nhầm).
- **Gửi mà chuồng cách ly hết chỗ:** tách tại chỗ (đánh dấu trên ca bệnh), chủ trại xử lý tiếp.
- **Việc kiểm tra lại:** không hỏi Gửi / Không gửi. Nếu vẫn bệnh, bò được tách ngay khi chủ trại Đạt việc kiểm tra lại.
- **Việc kiểm tra lại giao cho ai:** người giữ lô của con bò, trừ người vừa bị kiểm tra; không có thì chủ trại. Người đang bận thì thử 15 phút sau, tối đa 2 giờ, rồi tới người tiếp theo.
- **Job trễ hạn:** chỉ tính việc tạo **sau khi V170 chạy**, không tính việc tự làm, không tính việc đã báo "Không làm được".
- **Ảnh đính kèm:** phiếu có ảnh thường thì chưa nộp ngay. App tải ảnh lên, gắn vào bước ảnh, rồi mới nộp. Nếu app tắt giữa chừng, việc nằm ở tab Việc để nộp tiếp. Phiếu Gửi vẫn báo chủ trại ngay lúc gửi.
- **Tab Nhận diện AI:** ảnh AI nghi viêm da nổi cục ≥ 80% cũng hỏi Gửi / Không gửi như form thông số.
- **Dấu hiệu bệnh vào sổ ngay (14/11, V202):** phiếu "Cập nhật thông số" có từ một tín hiệu trở lên (mạnh hay yếu, như
  bảng 4.2) mở hoặc nối ca của con bò **ngay lúc nộp**, ca ở "Chờ duyệt phiếu"; hồ sơ bò vẫn chưa ghi gì cho tới khi Đạt.
  Gửi giữ nguyên (tách bò, ghi ngay). Đạt phiếu thường → ca sang Đang xử lý. Đạt phiếu Không gửi (đồng ý báo nhầm) → đóng
  ca "không bệnh". Bác phiếu thường → đóng ca "không bệnh" với lý do của chủ trại. Bác phiếu Không gửi → ca vẫn mở, kiểm
  tra lại thấy khoẻ thì đóng "không bệnh". Phần Bác sẽ bàn lại cho chuẩn.
- **Một chỗ cho một quyết định (14/11):** ca đang chờ phiếu thì trong Sổ bệnh bấm **Xử lý** (hoặc Theo dõi) chính là
  **Đạt** phiếu đó (vào hồ sơ, +1 điểm). "Không bệnh" và các quyết định khác bị chặn khi phiếu còn chờ (bác thì bác trên
  phiếu). Phiếu "Không gửi" chỉ trả lời trên phiếu: Sổ bệnh chỉ có nút "Xem phiếu".
- **Mọi phiếu đều đủ bộ (V203):** bỏ chỗ chừa cho phiếu kiểu cũ (`full_check`, `healthy` rỗng); nhiệt, cân, tình trạng
  bắt buộc ở DB. Code và test cho phiếu cũ đã gỡ.

## 11. Kịch bản test

Ký hiệu loại: **U** unit (lớp thuần), **I** integration (Spring + Postgres test :55432), **E** E2E trên dev (Playwright,
app hiện trường :8081 và web :5174). Bối cảnh mặc định: trại demo, bò SC-26003 ở Chuồng A, Bảo và Hùng là người giữ
chuồng, chủ trại là demo.owner.

### A. Chấm khẩn

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-A1 | Nhiệt 38,6, không ảnh, không dấu hiệu | Chấm | NORMAL, không tín hiệu | U |
| T-A2 | Nhiệt 39,5 | Chấm | URGENT, tín hiệu mạnh "sốt" | U |
| T-A3 | Nhiệt 39,3 | Chấm | NORMAL, một tín hiệu yếu | U |
| T-A4 | Nhiệt 39,3 và dấu hiệu "ăn ít" | Chấm | URGENT, hai tín hiệu yếu | U |
| T-A5 | Sụt cân vượt ngưỡng, còn lại ổn | Chấm | NORMAL, tủ duyệt vẫn hiện số âm màu đỏ | U |
| T-A6 | Sụt cân vượt ngưỡng và dấu hiệu "ủ rũ" | Chấm | URGENT | U |
| T-A7 | Bốn ảnh, một ảnh LSD 87%, ba ảnh khoẻ | Chấm | URGENT, kết luận ảnh "Nghi 87%" | U |
| T-A8 | Một ảnh LSD 62% | Chấm | Tín hiệu yếu, NORMAL nếu không có gì khác | U |
| T-A9 | Ngưỡng sát biên: 39,49 / 39,50, sụt đúng bằng ngưỡng | Chấm | Biên đúng như bảng đã chốt | U |
| T-A10 | App gửi phiếu NORMAL nhưng số đo là khẩn | Nộp | Server chấm lại thành URGENT và đòi `choice` (400) | I |

### B. Ảnh

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-B1 | Bốn ảnh AI, hai ảnh đính kèm | Nộp | Cả 4 bản ghi gắn việc ở trạng thái chờ; 2 ảnh đính kèm gắn việc | I |
| T-B2 | Năm ảnh AI | Nộp | 400, quá 4 ảnh AI | I |
| T-B3 | Mười một ảnh đính kèm | Nộp | 400, quá 10 ảnh | I |
| T-B4 | Phiếu có 4 ảnh AI | Chủ trại Đạt | Cả 4 bản ghi ACCEPTED, hiện trong hồ sơ bò | I |
| T-B5 | Phiếu có 4 ảnh AI | Chủ trại Không đạt | Cả 4 bản ghi REJECTED, không hiện trong hồ sơ | I |
| T-B6 | Ảnh AI của bò khác | Nộp | 400 | I |
| T-B7 | Chọn 5 ảnh ở chế độ AI, ảnh 2 không phải da bò | Trong app | AI xem lần lượt; ảnh 2 thành đính kèm, trả lượt; ảnh 5 thành đính kèm | E |
| T-B8 | Hết lượt quét tháng | Chụp ở chế độ AI | Ảnh thành đính kèm, phiếu vẫn gửi được | E |

### C. Khẩn · Gửi

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-C1 | Phiếu khẩn | Gửi | Bò sang chuồng cách ly, ca "Nghi bệnh", thông báo HIGH, `home_barn_id` lưu chuồng cũ | I |
| T-C2 | Bò đang ở chuồng cách ly | Gửi | Không chuyển chuồng lần nữa, các bước khác như T-C1 | I |
| T-C3 | Đã Gửi | Chủ trại Đạt | Số đo chính thức, Bảo +2 (`URGENT_CONFIRMED`) | I |
| T-C4 | Đã Gửi | Chủ trại Bác | Bò về chuồng cũ, số đo gạch (không tính biểu đồ), ca đóng, việc kiểm tra lại được tạo | I |
| T-C5 | Đã Gửi | Gửi lại cùng Idempotency-Key | Không chuyển chuồng hay tạo ca lần hai | I |
| T-C6 | Đã Gửi | Hai yêu cầu duyệt cùng lúc | Chỉ một yêu cầu có hiệu lực, không cộng điểm hai lần | I |

### D. Khẩn · Không gửi

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-D1 | Phiếu khẩn | Không gửi, không lý do | 400 | I |
| T-D2 | Phiếu khẩn | Không gửi kèm lý do | Bò không chuyển, hồ sơ không đổi, phiếu chờ phân xử | I |
| T-D3 | Chờ phân xử | Chủ trại đồng ý | "Nhầm", không có dòng điểm nào | I |
| T-D4 | Chờ phân xử | Chủ trại không đồng ý | Bảo −2 (`HELD_WRONG`) ngay, việc kiểm tra lại khẩn được tạo | I |
| T-D5 | Sau T-D4 | Kiểm tra lại: khoẻ, được Đạt | Thêm dòng +2 (`HELD_REVERSED`), tổng của phiếu là 0 | I |
| T-D6 | Sau T-D4 | Kiểm tra lại: vẫn bệnh, được Đạt | Giữ −2, bò vào luồng khẩn · Gửi | I |

### E. Kiểm tra lại

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-E1 | Chuồng có Bảo và Hùng, Bảo nộp phiếu | Tạo kiểm tra lại | Giao cho Hùng | I |
| T-E2 | Chuồng chỉ có Bảo | Tạo kiểm tra lại | Giao cho chủ trại | I |
| T-E3 | Chủ trại giao lại cho Bảo | Bảo nộp kiểm tra lại có ảnh từ thư viện | 400, phải chụp trực tiếp | I |
| T-E4 | Sau T-C4, Hùng kiểm tra lại thấy vẫn sốt | Được Đạt | Bảo +2 (`RECHECK_CONFIRMED`), bò lại cách ly | I |
| T-E5 | Sau T-C4, Hùng kiểm tra lại thấy khoẻ | Được Đạt | Bảo 0, không có dòng điểm | I |

### F. Điểm và giới hạn

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-F1 | Phiếu thường | Đạt | +1 (`READINGS_OK`) | I |
| T-F2 | Đã có +1 cho SC-26003 hôm nay | Phiếu thường thứ hai trong ngày được Đạt | Không thêm điểm, số đo vẫn vào hồ sơ | I |
| T-F3 | Phiếu thường của SC-26004 cùng ngày | Đạt | +1 (giới hạn tính theo từng con) | I |
| T-F4 | Phiếu chưa duyệt | Xem sổ điểm | Chưa có dòng nào | I |
| T-F5 | Một phiếu được duyệt hai lần (gọi lặp) | Duyệt | Chỉ một dòng (ràng buộc `(work_task_id, kind)`) | I |
| T-F6 | Các dòng của tháng 11 và tháng 12 | Gọi tổng tháng 11 | Chỉ cộng dòng tháng 11, theo giờ trại | I |
| T-F7 | Nhân viên trại A | Gọi `/farms/{B}/points` | 403 hoặc 404 (BOLA) | I |
| T-F8 | Một dòng điểm đã có | Thử sửa hoặc xoá qua API | Không có API làm việc đó; sửa chỉ bằng dòng hoàn | I |

### G. Trễ hạn

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-G1 | Việc khẩn quá hạn chưa nộp | Job chạy | Người được giao −2 (`LATE_URGENT`) | I |
| T-G2 | Việc thường quá hạn | Job chạy | −1 (`LATE_NORMAL`) | I |
| T-G3 | Sau T-G1 | Job chạy lần nữa | Không trừ thêm | I |
| T-G4 | Đã báo "Không làm được" trước hạn | Job chạy | Không trừ | I |
| T-G5 | Nộp đúng hạn, chủ trại duyệt sau hạn | Job chạy | Không trừ (tính theo lúc nộp) | I |

### H. Bảo mật và toàn vẹn

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-H1 | Nhân viên | Gọi API duyệt | 403 | I |
| T-H2 | Nhân viên trại A | Nộp phiếu cho bò trại B | 404, không lộ thông tin bò | I |
| T-H3 | Gọi chấm thử liên tục | Quá giới hạn tần suất | 429 | I |
| T-H4 | Phiếu đã Đạt | Nộp lại cùng việc | 409 | I |
| T-H5 | Người nộp phiếu gốc | Tự Đạt việc kiểm tra lại của mình | 403 | I |
| T-H6 | Phiếu khẩn | Lỗi giữa chừng khi chuyển chuồng | Rollback toàn bộ: bò không chuyển, không có ca, không có điểm | I |

### I. Giao diện

| ID | Cho trước | Khi | Thì | Loại |
|---|---|---|---|---|
| T-I1 | App: nhập nhiệt 40,1 | Rời ô nhiệt | Màn đỏ, ghi "Sốt 40,1 °C", hai nút Gửi / Không gửi | E |
| T-I2 | Màn đỏ | Bấm Không gửi khi chưa ghi lý do | Nút nộp bị khoá, ô lý do được chọn sẵn | E |
| T-I3 | Camera chế độ AI | Chụp đủ 4 tấm | 4 chấm sáng, chữ AI mờ, camera tự sang Thường | E |
| T-I4 | Hồ sơ bò có 3 ảnh | Chạm xấp ảnh | Tấm trên văng sang bên rồi xuống dưới cùng, chấm trang đổi | E |
| T-I5 | Việc kiểm tra lại được giao cho Hùng | Mở tab Việc của Hùng | Việc hiện ở đầu với nhãn khẩn | E |
| T-I6 | Web: tủ duyệt có một phiếu khẩn · Gửi và một phiếu thường | Mở tủ duyệt | Phiếu khẩn lên đầu, chip đỏ, có xấp ảnh và tín hiệu | E |
| T-I7 | Phiếu khẩn · Không gửi | Chủ trại mở | Thấy lý do của nhân viên, hai nút Đồng ý / Không đồng ý | E |
| T-I8 | Bảo có các dòng điểm tháng 11 | Trang Nhân viên | Hiện "18 điểm", chạm thì ra từng dòng có giờ và lý do | E |

### E2E trọn luồng

- **T-E2E-1 Gửi đúng**:
  1. Bảo cập nhật SC-26003: sốt 40,1, ảnh AI nghi LSD.
  2. Màn đỏ, Bảo bấm Gửi. Bò sang cách ly, hồ sơ và chuồng đỏ.
  3. Chủ trại Đạt. Sổ của Bảo +2.
  4. Hồ sơ bò: mốc "Cập nhật thông số" đỏ, xấp ảnh mới ở trên cùng.
- **T-E2E-2 Không gửi sai**:
  1. Bảo cập nhật SC-26004: ăn ít, nhiệt 39,3. Phiếu khẩn.
  2. Bảo bấm Không gửi, lý do "mới ăn xong".
  3. Chủ trại không đồng ý. Bảo −2.
  4. Hùng nhận việc kiểm tra lại khẩn, đo 39,8, gửi. Chủ trại Đạt.
  5. Bảo giữ −2, bò vào cách ly.
- **T-E2E-3 Bác rồi kiểm tra lại**:
  1. Bảo Gửi khẩn SC-26005.
  2. Chủ trại Bác. Bò về Chuồng A, số đo gạch.
  3. Hùng kiểm tra lại thấy khoẻ. Bảo 0 điểm.
  4. Lịch sử bò còn mốc bị gạch, có ghi "Chủ trại bác".

Sau mỗi kịch bản E2E: xoá dữ liệu thử của chính mình (việc, phiếu, ảnh, dòng điểm), không đụng dữ liệu khác trên dev.
