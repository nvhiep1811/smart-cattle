# Nhập bò: chủ trại tự nhập, thiếu chỗ, nhiều chuyến xe

Ngày: 2026-12-06 · Trạng thái: **bản thiết kế, chờ chủ dự án duyệt** · Phạm vi: `apps/web-admin` (trang Chuồng, khung Nhập bò, Duyệt việc, lô), `services/core-service` (intake, catalog/barns, lot documents, health readings), `apps/mobile-field` (chỉ đợt 1c: nhận theo chuyến) · Dự án 2 (gói tính theo phần tử) có tài liệu riêng, không thuộc bản này.

## 1. Vì sao

Hôm nay mọi lần nhập bò đều là **một việc giao cho nhân viên** làm trên app: nhân viên ghi từng con, nộp, chủ trại duyệt Đạt thì bò mới vào đàn. Ba chỗ vướng khi dùng thật:

1. **Chủ trại không tự nhập được.** Trại nhỏ, hoặc lúc chủ trại cầm sẵn giấy mua bò của bên bán, vẫn phải giao cho ai đó. Cách lách là tự tạo một tài khoản nhân viên cho mình rồi giao cho chính mình, nhưng như vậy chủ bị tính điểm, chiếm một suất nhân viên và phải tự duyệt việc của mình.
2. **Thiếu chỗ phải thoát ra ngoài.** Phiếu đã chặn nhập quá sức chứa và có "Thêm chuồng" cho phần còn lại, nhưng chỉ chọn được chuồng **đang trống**. Muốn chuồng mới thì phải đóng phiếu, sang trang Chuồng tạo, rồi làm lại.
3. **Một lần mua chở nhiều chuyến xe.** Một xe thường chở 10–20 con. Hôm nay nhân viên phải ghi **đủ mọi con** mới nộp được, nên bò chuyến đầu không vào đàn, không có khẩu phần cho tới khi chuyến cuối về.

## 2. Mục tiêu, không mục tiêu, phản mục tiêu

Mục tiêu:
- Chủ trại **tự nhập** trên web: nhìn giấy mua của bên bán rồi gõ (hoặc dán, hoặc nhập CSV) từng con; bò vào đàn và vào lô ngay.
- Thiếu chỗ thì chọn chuồng trống **hoặc tạo chuồng mới ngay trong khung nhập**.
- Thẻ tai chọn **theo từng con** (thẻ kho hay thẻ bò mang sẵn).
- Một lần mua nhận **theo từng chuyến xe**; phiếu giữ thẻ và chỗ cho phần chưa về; kết thúc sớm khi bên bán giao thiếu.
- Chủ trại **được ghi thông số** (cân, nhiệt, tình trạng) cho bò bất kỳ, **không có ảnh**.
- Gắn **file giấy mua / giấy bán** vào khung bằng một biểu tượng file.

Không mục tiêu:
- Hệ thống **không đọc** giấy của bên bán (không OCR, không đọc chữ trên ảnh). File chỉ để lưu đối chiếu.
- Không đọc file `.xlsx` (không thêm thư viện); chỉ dán từ bảng tính và CSV.
- Không đổi luật **1 chuồng = 1 lô đang nuôi**, **1 lô có thể trải nhiều chuồng**, **1 lô = 1 lần nhập** (đã chốt 2026-11-29).
- Không đổi app nhân viên ngoài phần nhận theo chuyến (đợt 1c).
- Không làm "nhập thêm vào lô đang nuôi" cho một lần mua khác (xem mục 9).

Phản mục tiêu (làm đúng kỹ thuật mà vẫn là thất bại):
- Có **bất kỳ đường nào nhét quá sức chứa** chuồng.
- Giao diện gợi ý hệ thống đọc được giấy (nút "quét giấy", chữ "theo phiếu"…), làm chủ trại tưởng không cần gõ.
- Một dòng sai làm **hỏng cả lần nhập** hoặc bị bỏ qua lặng lẽ.
- Chủ trại ghi được **ảnh** bò (quét da vẫn là việc của nhân viên).

## 3. Ràng buộc

- Mỗi lần nhập tối đa **50 con** (giới hạn hiện có của `IntakeOrderDtos.CreateRequest`); `moreBarnIds` tối đa 4 chuồng phụ.
- Chỉ chuồng **ACTIVE**, không phải chuồng cách ly, và **trống hoàn toàn** (không bò, không lô, không phiếu nhập đang chờ: `IntakeOrderRepository.empty`) mới nhận lô mới.
- Mã thẻ theo regex hiện có `[A-Za-z0-9][A-Za-z0-9-]*`; thẻ kho phải FREE; thẻ mang sẵn không được trùng kho, đàn hay phiếu đang mở.
- Chuẩn form (`form-validation-standard`): lỗi dưới từng ô, chân form "Còn N chỗ cần sửa" theo thứ tự, nhảy tới ô sai; map lỗi 400 của server về đúng ô.
- Chữ placeholder theo chuẩn: "Nhập…", "Chọn…", số chưa có là "—"; không có số mẫu bịa.
- Khung nhập dùng **khung bên dùng chung** (drawer) có dải xanh đầu khung; nút biểu tượng bọc `Tooltip`, không dùng `title`.
- Bò, tiền: tiền chỉ là **số ghi lại** (giá mỗi con), không có cọc/nợ.
- Không dùng chữ "lứa", chỉ "lô".
- Giới hạn số bò của gói (`activeCattle`) áp dụng cho Tự nhập như mọi đường tạo bò; khi vượt (chế độ enforce) báo lỗi đúng ô Số con. Nút "Mua thêm chỗ" trong khung thuộc Dự án 2.

## 4. Cách làm đã cân nhắc

| Cách | Mô tả | Đánh đổi | Chọn |
|---|---|---|---|
| A. Chủ trại tự tạo tài khoản nhân viên rồi giao cho mình | Không sửa code | Bị tính điểm, chiếm suất, tự duyệt mình, báo cáo lẫn người | Không |
| **B. "Tự nhập" trên web (modal từ thẻ chuồng)** | Chủ gõ bảng từng con, bò vào ngay | Không có ảnh da lúc nhập → giao "Cập nhật thông số" sau | **Chọn** (chủ dự án đồng ý) |
| C. Cho chủ trại đăng nhập app hiện trường để làm việc giao cho mình | Có camera, quét AI | Sửa đăng nhập app, quyền nhận việc, điểm, tự duyệt; app vốn chỉ cho nhân viên | Không |

Nhận nhiều chuyến:

| Cách | Đánh đổi | Chọn |
|---|---|---|
| **Một phiếu, nhận theo chuyến, mỗi chuyến duyệt riêng** | Thêm khái niệm chuyến; bò chuyến đầu vào đàn ngay | **Đề xuất** (chờ chốt, mục 9) |
| Tách phiếu cho phần chưa về | Hai phiếu cho một lần mua; sai quy ước 1 lô = 1 lần nhập | Không |

Nhập nhiều dòng:

| Cách | Đánh đổi | Chọn |
|---|---|---|
| **Gõ tay + dán từ bảng tính + nhập CSV theo file mẫu** | Không thêm thư viện; Excel "Lưu thành CSV" | **Chọn** (chủ dự án chốt "csv") |
| Thêm đọc `.xlsx` (exceljs, tải lười) | Thêm thư viện | Không |

## 5. Thiết kế

### 5.0 Ai thấy gì, làm gì (đọc mục này trước)

**Hai lối, hai việc, không trùng nhau:**

| Lối vào | Để làm gì | Màn |
|---|---|---|
| **Việc hôm nay → Giao việc → loại "Nhập bò"** (đã có) | **Giao** cho nhân viên nhập | Khung giao việc hiện có (`NewTaskSheet`), không thêm lựa chọn Tự nhập |
| **Nút Nhập bò trên thẻ chuồng** (mới) | Chủ trại **tự nhập** theo giấy bên bán | Modal Tự nhập mới, không có người làm/giờ/duyệt |

Ba phía:

| | **Chủ trại · Giao** (Việc hôm nay) | **Chủ trại · Tự nhập** (thẻ chuồng) | **Nhân viên** (app hiện trường) |
|---|---|---|---|
| Ai ghi từng con | Nhân viên, tại chuồng | Chủ trại, nhìn giấy bên bán | Chính họ (khi được giao) |
| Chủ trại điền gì | Như hôm nay: giống, phương pháp, tuổi, giới tính, số con, giá, nguồn, chuồng, thẻ, người làm, giờ | Giống, phương pháp, tuổi, giới tính, giá, nguồn, chuồng, cộng **bảng từng con**: thẻ, cân, nhiệt, tình trạng | — |
| Ảnh | Nhân viên chụp da AI + ảnh giấy trên app (như hôm nay) | **Không có ảnh bò.** Chỉ gắn file giấy qua biểu tượng file | Như hôm nay |
| Duyệt | Chủ trại duyệt Đạt / Không đạt trong Duyệt việc | **Không có bước duyệt** | Nộp cho chủ trại |
| Bò vào đàn lúc nào | Khi chủ trại bấm Đạt | Khi chủ trại bấm Lưu | — |
| Sau đó | — | Hỏi "Giao cập nhật thông số cho cả lô" (mở khung giao việc có sẵn) | Nhận việc "Cập nhật thông số" như mọi khi |

**Đợt nào đổi gì:**

| Đợt | Chủ trại · Giao (Việc hôm nay) | Chủ trại · Tự nhập (thẻ chuồng) | Nhân viên |
|---|---|---|---|
| **1a** | Thiếu chỗ + tạo chuồng mới; thẻ chọn theo từng con | Nút trên thẻ chuồng + modal Tự nhập: thông tin chung, bảng từng con (gõ tay), thiếu chỗ, Lưu | **Không đổi gì.** Dòng "thẻ mang sẵn, chưa biết số" thì app vẫn bắt đọc thẻ như hôm nay |
| **1b** | Biểu tượng file (giấy mua) | Dán từ bảng tính, CSV + file mẫu; biểu tượng file; hỏi giao cập nhật thông số | **Không đổi gì** |
| **1c** | Duyệt **theo chuyến**; thẻ chuồng hiện chỗ đang giữ; lịch sử chuyến + Kết thúc phiếu | **Lưu theo chuyến**, dòng chưa về để xám | **Đổi**: nộp được khi xong các con của chuyến vừa về; phiếu vẫn mở cho chuyến sau |
| **1d** | Trang con bò: "Ghi thông số" (không ảnh) | như cột trái | **Không đổi gì** |

Khung **Giao** ở Việc hôm nay: giữ nguyên bố cục hiện có, chỉ thêm khối thiếu chỗ dưới hàng Chuồng (5.3) và "Đổi từng con ›" ở hàng Thẻ tai (5.4).

Modal **Tự nhập** mở từ thẻ chuồng:

```
┌ Nhập bò · Chuồng A ───────────────────────── [📎] [✕] ┐
│ Giống [Brahman lai ▾]   Phương pháp [Vỗ béo 90 ngày ▾]  │
│ Tuổi [18] tháng  Giới tính [Đực ▾]                       │
│ Giá mỗi con [10.800.000] đ   Nguồn [Nhập tên bên bán]    │
│ Chuồng  A · còn 30 · bảng 50 → thiếu 20                  │
│         ○ C (20)   ○ Tạo chuồng mới [Chuồng E] [20]      │
│                                   [⇩ File mẫu] [⇧ CSV]   │
│ #  Thẻ tai        Cân (kg)  Nhiệt (°C)  Tình trạng       │
│ 1  [VN-0101 ▾]    [ 412 ]   [  —  ]     [Khoẻ ▾]         │
│ 2  [Nhập mã thẻ]  [ 398 ]   [  —  ]     [Khoẻ ▾]         │
│ …  [+ Thêm dòng]                                         │
│ Còn 0 chỗ cần sửa              [ Lưu · nhập 50 con ]     │
└─────────────────────────────────────────────────────────┘
```

Số con = số dòng của bảng (không có ô Số con riêng).

Màn **nhân viên**: giữ nguyên màn nhập bò hiện có (`IntakeRunScreen`) ở 1a, 1b, 1d. Đợt 1c chỉ thêm: thanh "Chuyến 1 · 25/50", nút "Nộp chuyến này" khi các con của chuyến đã ghi xong, các con chưa về để xám.

### 5.1 Lối vào

- **Nút "Nhập bò" trên dải xanh mỗi thẻ chuồng** (trang Chuồng, `BarnCard`): biểu tượng trắng trơn cạnh nút Thiết lập ⚙, `Tooltip` "Nhập bò vào {chuồng}". Chỉ hiện ở chuồng nhận được lô mới (mục 3). Bấm → **mở modal Tự nhập ngay trên trang Chuồng**, chuồng điền sẵn. *(chủ dự án chốt)*
- **Giao cho nhân viên** chỉ đi qua Việc hôm nay → Giao việc → "Nhập bò" như hôm nay. Modal Tự nhập không có lối giao, khung Giao không có lối tự nhập.

### 5.2 Modal Tự nhập

Dải xanh: "Nhập bò · {chuồng}", **biểu tượng file** (5.6), nút đóng.

Thông tin chung (cùng ý nghĩa với khung Giao): Giống, Phương pháp, Tuổi (tháng), Giới tính, Giá mỗi con, Nguồn (tên bên bán), Chuồng. Phần dưới là **bảng từng con** (5.5). Không có người làm, giờ, bước duyệt.

### 5.3 Thiếu chỗ

Ngay dưới hàng Chuồng, khi số con > chỗ trống:

```
Chuồng A · còn 30 chỗ · nhập 50  →  thiếu 20 chỗ
  ○ Chuồng trống:  C (20)   D (12)
  ○ Tạo chuồng mới: [ Chuồng E ]  sức chứa [ 20 ]
```

- Không gửi được khung khi còn con chưa có chỗ (chặn cứng, không nút vượt).
- Ba cách gỡ: chọn thêm chuồng trống (như "Thêm chuồng" hôm nay), **tạo chuồng mới** (tên + sức chứa, mặc định = số con thiếu), hoặc giảm Số con.
- Chuồng mới được tạo **cùng giao dịch** với lần nhập (không để lại chuồng rỗng nếu lần nhập lỗi). Trong bảng/thanh chuồng nó mang nhãn "mới".
- Cả lần nhập vẫn là **một lô** trải trên các chuồng đã chọn.

### 5.4 Thẻ tai theo từng con

- Mỗi con: **thẻ kho** (chọn trong các thẻ FREE, mặc định lấy liên tiếp) hoặc **thẻ mang sẵn** (gõ mã; với chế độ Giao có thể để "chưa biết số", nhân viên đọc lúc nhận như hôm nay).
- Kho thiếu thẻ → thêm dải thẻ ngay trong khung (cùng hộp thoại "Thêm dải mã" của Kho › Mã tai).
- Kiểm tra như hiện có: thẻ kho phải còn trống; thẻ mang sẵn không trùng kho/đàn/phiếu đang mở; không trùng trong cùng khung.

### 5.5 Bảng Tự nhập

Mỗi con một dòng, đúng thứ tự giấy:

```
#   Thẻ tai          Cân (kg)  Nhiệt (°C)  Tình trạng
1   [VN-0101 ▾]      [ 412 ]   [  —  ]     [Khoẻ ▾]
2   [Nhập mã thẻ]    [ 398 ]   [  —  ]     [Khoẻ ▾]
…
Còn 2 chỗ cần sửa: dòng 2 · dòng 3      [ Lưu chuyến 1 · 25 con ]
```

- **Cân** bắt buộc; **Nhiệt** và **Tình trạng** không bắt buộc (để trống = chưa đo).
- Tình trạng dùng **bộ chọn Tình trạng dùng chung** (Khoẻ xoá triệu chứng; có triệu chứng thì khoá Khoẻ). Triệu chứng dễ lây → hỏi chuyển con đó sang Chuồng cách ly (vẫn ở lô).
- Ba cách đổ số vào bảng, **đều chỉ điền bảng, chưa lưu**:
  1. Gõ tay.
  2. **Dán** (Ctrl+V) các cột chép từ Excel / Google Sheets / bảng trên Zalo: tách theo tab, bắt đầu từ ô đang chọn.
  3. **Nhập CSV** theo **file mẫu** tải trong khung: cột `Mã thẻ tai | Cân (kg) | Nhiệt (°C) | Tình trạng`, một trang hướng dẫn riêng (đơn vị, cách viết); không có số mẫu bịa. Đọc được dấu phân cách `,` hoặc `;`, BOM UTF-8, số thập phân dấu phẩy.
- Cột Tình trạng trong dán/CSV chỉ nhận "Khoẻ" hoặc trống; triệu chứng chọn trong bảng.
- Lỗi **theo từng dòng, từng ô** (cân ngoài 30–1.500 kg, nhiệt ngoài khoảng hợp lệ, trùng thẻ trong bảng, thẻ đã có trên con khác, thẻ kho không trống…). Không từ chối cả lần nhập vì một dòng. Dòng thừa so với chỗ trống được tô riêng và dẫn về mục 5.3.
- Bấm **Lưu** → bò vào đàn, vào lô (mở lô mới "giống · ngày" nếu chuồng trống, kèm kế hoạch phương pháp như lúc duyệt nhập hôm nay), cân ghi vào lịch sử là **"Cân lúc mua · chủ trại nhập"**, giá ghi vào từng con.
- Sau khi lưu: một khung xác nhận ngắn

```
Đã nhập 25 con vào lô Brahman lai · 06/12
Chưa đo: nhiệt 25 · quét da 25
[ Giao cập nhật thông số cho cả lô → ]   Để sau
```

  "Giao…" mở đúng khung giao việc "Cập nhật thông số · cả lô" đang có (chọn người, giờ). Con chưa đo hiện "Chờ đo lần đầu" ở chỗ nhiệt/da.

### 5.6 Biểu tượng file (giấy mua / giấy bán)

- Một **biểu tượng file** trên dải xanh khung Nhập bò; có file thì hiện số nhỏ. `Tooltip` "Giấy mua bò".
- Bấm → danh sách gọn các file đã gắn (bấm để xem) + dòng "+ Thêm file" (ảnh hoặc PDF; điện thoại mở camera).
- File lưu vào **Giấy tờ lô** (attachment purpose `LOT_DOCUMENT`, loại Hoá đơn) và gắn theo **chuyến** (mỗi chuyến có thể có giấy cân riêng).
- Khung **Bán bò** có cùng biểu tượng cho **giấy bán**.
- Thư mục Giấy tờ lô trên thẻ lô có thêm "+ Thêm file" cho chủ trại.
- Thay đổi kỹ thuật: giấy tờ lô hôm nay gắn vào **việc nhập của nhân viên** (`/work-tasks/{task}/intake/documents`); Tự nhập không có việc → giấy gắn vào **phiếu nhập / chuyến**, rồi về lô như hiện tại.

### 5.7 Nhiều chuyến xe (một phiếu, nhận theo chuyến)

- Phiếu nhập giữ **số con dự kiến**; mỗi lần nhận là một **chuyến** (giờ về, số con, người ghi, giấy kèm).
- **Giao**: nhân viên mở phiếu, ghi các con của chuyến vừa về, **nộp chuyến** (không cần đủ cả phiếu). Mỗi chuyến là **một mục trong Duyệt việc** ("Nhập bò · Brahman · chuyến 1 · 25/50"), màn đối soát như hiện có cộng một thanh tiến độ; Đạt → các con đó vào đàn và vào lô ngay. *(chờ chốt, mục 9)*
- **Tự nhập**: "Lưu chuyến N · x con"; các dòng còn lại để xám "chưa về"; mở lại khung để nhập chuyến sau.
- Phiếu **giữ** thẻ tai và chỗ trong chuồng cho phần chưa về; thẻ chuồng hiện "giữ x chỗ cho chuyến sau" (khúc gạch chéo trên thanh sức chứa).
- **Kết thúc phiếu · chỉ về x con**: trả thẻ chưa dùng về kho, nhả chỗ giữ, đóng phiếu. **Huỷ phần chưa về** tương tự khi chưa chuyến nào về.
- Lô giữ ngày mở lô của chuyến đầu; **mỗi con có giờ về riêng** để lời lỗ/FCR theo con đúng.
- Bảng bên của lô có lịch sử chuyến: giờ, số con, ai nhập, trạng thái duyệt, "Còn x con chưa về", và Thao tác Kết thúc/Huỷ.

### 5.8 Chủ trại ghi thông số (ngoài lúc nhập)

- Trang con bò, mục Thao tác: **"Ghi thông số"** → cân, nhiệt, tình trạng (bộ chọn dùng chung). **Không có ô ảnh.**
- Có hiệu lực ngay (không chờ duyệt); lịch sử ghi "Chủ trại ghi · không ảnh · giờ".
- Có triệu chứng → mở hồ sơ trong Sổ bệnh như khi chủ trại duyệt Đạt số của nhân viên; dễ lây → hỏi chuyển Cách ly.
- Quét da chỉ nhân viên làm: ô Da hiện "Chưa quét" + "Giao quét da".
- Hành động giao việc vẫn là mặc định; "Ghi thông số" nằm trong Thao tác, không làm nút chính.

## 6. Thứ tự làm

| Đợt | Gồm | Ghi chú |
|---|---|---|
| **1a** | 5.1 nút trên thẻ chuồng · 5.2 modal Tự nhập (gõ tay) · 5.3 thiếu chỗ + tạo chuồng mới (cả khung Giao) · 5.4 thẻ theo từng con (cả khung Giao) | Endpoint mới tạo bò trực tiếp, dùng lại `IntakeAcceptance` |
| **1b** | 5.5 dán từ bảng tính + CSV + file mẫu · 5.6 biểu tượng file (Tự nhập và Giao) · hỏi giao Cập nhật thông số | Không đổi app nhân viên |
| **1c** | 5.7 nhiều chuyến (web + app nhân viên + migration chuyến) | Đổi luật nộp/duyệt việc nhập |
| **1d** | 5.8 chủ trại ghi thông số | Nối vào đường ghi số đang có của Cập nhật thông số |

Mỗi đợt: test backend tích hợp, `typecheck`/`lint`/`test` web (và app ở 1c), cập nhật OpenAPI + bản dịch vi/en, `detect_changes` trước khi commit.

## 7. Đã quyết

- Hướng B (Tự nhập trên web). Chủ trại nhìn giấy rồi gõ; hệ thống không đọc giấy.
- Hai lối tách hẳn: Giao chỉ ở Việc hôm nay; Tự nhập chỉ ở nút trên thẻ chuồng.
- Chặn cứng khi thiếu chỗ; gỡ bằng chuồng trống, chuồng mới trong khung, hoặc giảm số con.
- Nút trên thẻ chuồng mở khung tại chỗ.
- Dán từ bảng tính + CSV, không `.xlsx`.
- Chủ trại ghi cân/nhiệt/tình trạng, không ảnh; quét da vẫn giao.
- Giấy mua/giấy bán gắn bằng một biểu tượng file trên dải xanh, lưu vào Giấy tờ lô.
- Tên trên giao diện: "Giấy bên bán" (tờ giấy), "Nhập bò" (khung), "Cân (kg)" (cột), "Cân lúc mua · chủ trại nhập" (lịch sử).

## 8. Để người làm tự quyết

- Tên endpoint và hình dạng DTO cho Tự nhập và cho chuyến; tên bảng migration chuyến.
- Biểu tượng lucide cho nút Nhập bò và biểu tượng file.
- Cách tô dòng lỗi và ô lỗi trong bảng (theo chuẩn form hiện có).
- Khoảng hợp lệ của nhiệt độ (dùng khoảng đang có ở Cập nhật thông số).

## 9. Còn chờ chủ dự án

1. **Duyệt từng chuyến** (chế độ Giao): mỗi chuyến chủ trại duyệt Đạt riêng để bò vào đàn ngay? Đề xuất: **có**.
2. **Khoẻ khi nhiệt ≥ 39,5 °C** (cả chủ trại lẫn nhân viên): chặn hẳn, hay hỏi lại? Đề xuất: **hỏi lại** ("Nhiệt 39,8 °C mà chọn Khoẻ?").
3. **Mua thêm một lần khác** rồi gộp vào lô đang nuôi: có cần không? Đề xuất: **không**, lần mua khác mở lô mới.
