# Giao việc có lặp lại · Phương pháp · Lịch lô · Việc hôm nay — Đặc tả chốt

> Chốt với chủ dự án 2026-11-14. Canvas: https://claude.ai/artifact/L73D2kNupE8Tq12WoS9JtP
> Luật ở server/DB; web và app chỉ hiển thị. Làm theo phase, mỗi phase: test xanh → dev → bấm thử → chủ dự án duyệt.

## 1. Mô hình tam giác

```
        Phương pháp (mẫu, ngày 1…N)
          ┊  áp 1 lần khi nhập bò, chép sang rồi đứt
          ▼
   Lịch lô (bản sống của lô)  ◀━━▶  Việc hôm nay (theo dõi + chỉnh)
```

- Cả ba dùng **một tấm giao việc**, có phần **Lặp lại**.
- **Phương pháp → Lịch lô:** chép một lần (đã có: `production_batch_care_plans` là bản sao). Sửa phương pháp không đổi lô đang nuôi.
- **Lịch lô ⇄ Việc hôm nay:** lịch sinh việc mỗi ngày; Việc hôm nay theo dõi tiến độ, sửa lịch, thêm việc.
- **Bảng "Việc hôm nay · Theo lịch lô"** = một ngày của lô: thanh lô hiện **Ngày N/M** (đã làm), dòng từ lịch có dấu **↻**.

## 2. Tấm giao việc

Một tấm, đầu tấm 3 loại: **Cho ăn · Thuốc · Việc khác**. Form hai cột (nhãn trái 120px, ô phải), ô cao 40, chọn giờ 15 phút một nấc.

Mở từ **lịch lô**: dải xanh, chip lô, ngày thật, người làm thật, nút **Thêm vào lịch lô** (hiệu lực ngay).
Mở từ **phương pháp**: chip mẫu, chỉ "ngày 1…N", không lô/người, nút **Thêm vào phương pháp** (chỉ lô nhập sau).

| Loại | Trường | Lặp lại |
|---|---|---|
| **Cho ăn** | Lô · Cám · Khẩu phần **bao/con/bữa** · các giờ ăn (giờ + thời lượng) · người làm | Mỗi ngày / cách N ngày / một lần · từ ngày – đến ngày |
| **Thuốc** | Thuốc (kho) · liều **ml/con** · Cả lô / Vài con · mũi 1 (ngày + giờ) · nhắc lại sau N ngày | Mũi + nhắc lại |
| **Việc khác** | Tên · **Làm cho: Bò** (Cả lô / Vài con, 1 dòng "Ảnh mỗi con") **hoặc Chuồng** (chuồng + các bước Ảnh/Số/Ghi chú/Xác nhận) · giờ · người làm | Mỗi ngày / cách N ngày / một lần · từ – đến |

**Chỉ từ Sổ bệnh** (không có trong tấm): Điều trị, Tiêu huỷ (đã làm V207/V208).

**Gom theo đối tượng (chốt 2026-11-15):**
- **Bò** — có danh sách con, số con đồng bộ theo lô, sửa lệch làm tách phương pháp: Cho ăn · Thuốc & vắc-xin (tiêm phòng + tẩy giun) · Tắm · Cắt móng (tách từ "Tắm, chải, cắt móng", bằng chứng = ảnh từng con) · Cập nhật thông số · Kiểm tra đàn · Bán bò.
- **Cơ sở vật chất** — checklist tên việc + các bước, không đụng số bò, không làm tách: Dọn chuồng · Máng nước · Vệ sinh, khử trùng · Sửa chữa · Việc khác.
- **Nhập bò** không nằm trên lịch lô và không có trong tấm của một lô: 1 lô = 1 chuồng, lô đã có thì chuồng đã có bò. Nhập bò là việc **giao** (dùng lại phiếu nhập hiện có), chỉ chọn được **chuồng trống** — server từ chối chuồng đang có bò (hiện tại server chỉ kiểm còn chỗ, phải siết lại).
- **Bán bò = bán hết lô** (chốt 2026-11-15, không bán lẻ): giao từ nhóm Bò, mở phiếu xuất bán gồm **mọi con đang ở lô**,
  không chọn con. Lịch hiện dấu mờ **Dự kiến xuất** ở ngày cuối của phương pháp (không kéo, không phải việc); phiếu đã giao hiện ở
  ngày bán. Bán xong → lô tự kết thúc, việc còn lại huỷ, phương pháp riêng dừng. Con đang có ca bệnh mở / còn hạn ngưng thuốc
  (`withdrawal_until`) → không cho lập phiếu, chủ xử lý ở Sổ bệnh trước (khỏi → bán cùng lô; tiêu huỷ → rời lô).
  Server hiện cho chọn từng con và có trạng thái `PARTIALLY_SOLD` → phải siết lại.
- Muốn nuôi lâu hơn: kéo việc Bò qua ngày cuối → sửa lệch → tách phương pháp (một lần, §3); Dự kiến xuất đi theo phương pháp mới.
- Kho, Chuyển chuồng không thuộc lịch lô, để như cũ.

**Lịch lô khoá ngày đã qua:** chỉ kéo / sửa từ hôm nay; ngày bắt đầu không lùi trước hôm nay, ngày kết thúc tăng tuỳ ý. Phương pháp kéo tự do (sửa chỉ áp lô nhập sau, không bao giờ tách).

**Hai cách nhập lặp lại, một dữ liệu** (`fromDay` / `toDay` / `everyDays`):
- Từ **lịch** (lô hoặc phương pháp): kéo chọn các ngày trên lịch → tấm mở với Từ – đến điền sẵn + "mỗi N ngày". Không có nút Một lần | Lặp lại.
- Từ **Việc hôm nay**: tấm có **Một lần | Lặp lại**; Lặp lại mở Từ – đến + "mỗi N ngày".

**Mỗi N ngày + khoảng kéo:** việc là các **lần** (điểm), không phải đoạn. Lần đầu = Từ; lần cuối = bước N cuối còn lọt
trong khoảng; **Đến tự lùi về lần cuối** (vd. kéo Ngày 2–40, mỗi 7 ngày → 2, 9, 16, 23, 30, 37; Đến = Ngày 37). Nút −/+ của
Đến nhảy từng N ngày nên luôn trúng một lần. Lịch tô đậm ngày có việc, tô nhạt ngày giữa. Server lưu `toDay` đã làm tròn.
Không có chế độ riêng: **một ngày** = Từ trùng Đến (bấm một ô; ẩn dòng Lặp); **cách ngày** = mỗi 2 ngày. Ô tổng kết
(ngày · lần · bữa · bao) + thanh có chấm từng lần, vạch Hôm nay, đoạn vượt trần vẽ chấm chấm.

**Vượt số ngày của phương pháp = một kiểu sửa lệch.** Ngày kết thúc tăng tuỳ ý; vượt ngày cuối của phương pháp, đổi khẩu phần,
đổi giờ, đổi liều hay đổi số lượng của một việc Bò đều là sửa lệch. **Thêm một việc Bò mà phương pháp chưa có** (vd. Tắm
mỗi 7 ngày, một mũi tiêm ngoài lịch) cũng là sửa lệch — chốt 2026-11-15: chăm đều đặn là một phần của cách nuôi.
Bán bò không tính (là sự kiện, không thuộc phương pháp). Lần sửa lệch đầu tiên của lô → hộp **đặt tên phương pháp mới**
(xem §3); không có hộp chọn "giữ / đổi phương pháp khác".

## 3. Sửa một việc lặp lại → tách phương pháp

Bấm dòng ↻ (Việc hôm nay hoặc lịch lô) → cùng tấm, hỏi **Áp cho**:
- **Chỉ hôm nay** (ngoại lệ 1 ngày) · **Vài ngày** (ngoại lệ khoảng ngày) · **Từ nay trở đi** (sửa dòng lặp từ ngày N).

Lần sửa **đầu tiên** của lô đang theo phương pháp gốc: lô **tách sang phương pháp riêng**, tên mặc định
"<tên gốc> · <tên lô>" (sửa được, hộp xanh nhạt viền nét đứt). Từ đó mọi lần sửa sau sửa thẳng phương pháp riêng này,
không tách thêm. Phương pháp gốc không bao giờ đổi vì một lô. Phương pháp riêng hiện trong danh sách Phương pháp,
lô nhập sau chọn được. Lô dùng phương pháp riêng này tới khi bán hết. Việc **Cơ sở vật chất** không làm tách.

## 4. Đồng bộ số bò

- **Cả lô** không chốt danh sách lúc giao: mỗi lần việc đến hạn lấy **đúng các con đang ở lô**.
- Việc đã sinh, **chưa nộp**: con mới vào lô → thêm; con rời lô → bỏ, trừ con **đã ghi** (giữ làm bằng chứng). Nộp xong thì chốt.
- **Vài con:** giữ các con đã chọn, con rời trại tự bỏ.
- Áp cho: số bao (cho ăn) = số con × khẩu phần; số ml (thuốc) = số con × liều; danh sách con (thuốc, kiểm tra đàn, cập nhật thông số, việc khác cho bò).
- Việc cho **chuồng** không dùng số bò.

## 5. App nhân viên

| Việc | Màn |
|---|---|
| Cho ăn | **Hướng C**, 3 bước toàn màn: chụp máng + **Còn/Hết** → số bao điền sẵn (− / +, đổi thì ghi chú) → ảnh các bao (nhiều tấm, đánh số bằng bút) → Nộp |
| Thuốc | Màn bước hiện có: quét thẻ từng con → ảnh nhãn lọ (video sau) |
| Việc khác cho Bò | Bố cục **Kiểm tra đàn**: thẻ con hiện tại + **1 ảnh chụp ngay** (Chụp → Lưu →), danh sách Còn / Đã chụp, chạm hoặc quét để chọn con bất kỳ |
| Việc khác cho Chuồng | Màn bước hiện có (Ảnh/Số/Ghi chú/Xác nhận) |

Ảnh luôn chụp trực tiếp, xem lại / gỡ / chụp lại được, không chọn từ thư viện.

## 6. Cho ăn: luật server
- Chỉ **bao nguyên**; số bao lấy = số bao đổ.
- **Đúng gợi ý** → tự xong, trừ kho ngay. **Khác gợi ý** → bắt buộc ghi chú, sang chủ trại xem nhanh; Đạt mới trừ kho.
- Gợi ý = số con hiện có × khẩu phần.

## 7. Để sau (đã thống nhất)
- Tự ±1 bao theo Còn/Hết trong khung trần/sàn; chuông khi Hết ở trần / Còn ở sàn 3 bữa liền.
- Bữa phụ ngoài giờ.
- Báo bất thường "Bò đã chết" / "Không tìm thấy", trạng thái Vắng.
- Video bằng chứng.
- Máng nước thành một dòng của Kiểm tra đàn.
- Việc chung của trại (không thuộc lô) trong ô chọn lô.

## 8. Dữ liệu cần thêm (dự kiến)
- Mục lịch (`tasks` JSON của lô/phương pháp): thêm `everyDays` (cách N ngày), `target` (`COWS`/`BARN`), `cows` (danh sách khi "vài con"), `steps` (các bước của việc chuồng), `perCowPhoto` (nhãn ảnh mỗi con), `booster` (nhắc lại sau N ngày).
- Ngoại lệ theo ngày của lịch lô: bảng `production_batch_plan_overrides` (lô, slot, từ ngày, đến ngày, thay đổi).
- Tách phương pháp: tạo `care_templates` mới từ lịch lô, cập nhật `template_id`/`template_name` của lô; cột `forked_from` để biết bản gốc.
- Đồng bộ số bò: làm mới `work_task_targets` của việc chưa nộp khi lô đổi bò.
- Dữ liệu cũ: migration chuyển `kind`/`quantity`/`unit` sang trường mới, không mất lịch đang chạy.

## 9. Thứ tự làm
1. **Server:** trường lặp lại mới + ngoại lệ ngày + tách phương pháp + đồng bộ số bò + cho ăn 3 bước + việc khác Bò/Chuồng + ảnh từng con. Test, migration, áp dev (sao lưu trước).
2. **Web:** tấm giao việc (3 loại, lô/phương pháp), hộp sửa có phạm vi và tách, dấu ↻.
3. **App:** cho ăn hướng C, màn ảnh từng con (dùng lại Kiểm tra đàn), việc chuồng theo bước.
