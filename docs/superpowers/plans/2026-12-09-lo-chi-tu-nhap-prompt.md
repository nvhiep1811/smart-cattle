# Prompt gửi Codex · Lô chỉ sinh ra từ nhập bò · 2026-12-09

Chủ dự án chốt (2026-12-09): **lô chỉ sinh ra khi nhập bò**, đúng luật "1 lô = 1 lần nhập" ở spec nhập bò (`docs/superpowers/specs/2026-12-06-nhap-bo-tu-nhap-design.md`). Không còn tạo lô tay.

- Giao nhân viên nhập → chủ trại duyệt Đạt → bò vào đàn, mở lô mới.
- Chủ trại Tự nhập → Lưu → bò vào đàn, mở lô mới.

## Vì sao
Nút "Nhập lô mới" ở tab Lô nuôi (`POST /production-batches`) mở lô **rỗng** trên chuồng trống. Chuồng đó có `lot_barns` nên `IntakeOrderRepository.empty` coi là không trống: chuồng **không nhập bò được nữa** và lô rỗng nằm đó mãi.

## FE đã làm (chưa commit)
- Bỏ nút và menu "Nhập lô mới" ở Lô nuôi, xoá `CreateLotDialog`, `useCreateLot`, `createProductionBatch`.
- Ô trống ở Lô nuôi và Hồ sơ đàn: "Lô tự mở khi bạn nhập bò vào chuồng." kèm nút "Đến Chuồng".
- Giữ nút xoá lô rỗng (`DELETE /production-batches/{id}`) để dọn lô tạo nhầm trước đây.

## Việc BE
1. **Bỏ đường tạo lô công khai** `POST /production-batches` (`CatalogController.createBatch`). Giữ việc mở lô bên trong luồng intake (`CatalogService.open(...)` và nơi gọi). Giữ `DELETE` lô rỗng, kết thúc lô, thêm/bớt chuồng của lô, `/documents`, `/keepers`. Cập nhật OpenAPI Core (bỏ `CreateProductionBatchRequest` nếu không còn dùng).
2. Kiểm Trợ lý AI/MCP: nếu có công cụ hay intent tạo lô thì bỏ, hoặc trả lời "lô mở khi nhập bò". Chỉ đọc lô thì giữ.
3. **Seed dev:** hiện có 80 con `ACTIVE` không thuộc lô nào (Trang trại Đồng Xanh 29 con ở 4 chuồng; Trại vượt hạn mức 51 con không có chuồng). Hai lô seed tên "Lứa vỗ béo tháng này", "Lứa bò tơ đầu năm" dùng chữ "lứa" đã cấm. Sửa seed để:
   - Mọi con bò đang nuôi đều thuộc một lô như đã đi qua nhập bò: phiếu nhập đã duyệt, tên lô "loại · ngày nhập" (ví dụ "Vỗ béo · 07/11/2026"), cân lúc mua trong lịch sử.
   - Giữ luật: 1 chuồng đúng 1 lô, 1 lô có thể trải nhiều chuồng, 1 lô do 1–2 người quản lý.
   - `demo.overlimit` vẫn 51 con trên hạn mức Free 50, nhưng ở chuồng và lô hợp lệ.
   - Không dùng chữ "lứa" ở đâu cả.
   - Reset dev và nạp lại theo thứ tự trong báo cáo #19 (chủ dự án đã đồng ý xoá dữ liệu dev cho bản mới). **Lưu ý:** công thức gói Cơ bản trên dev đang tạm `perCowVnd=200` (thử PayOS); seed giữ công thức gốc (10.000 ₫ mỗi con vượt 50).
4. **Bổ sung (chủ dự án dặn 2026-12-09): có bò thì phải có chuồng.** Mọi con `ACTIVE` luôn có `barn_id` và lô. Seed không được để con nào "Chưa xếp chuồng" hay "Chưa vào lô" (dev hiện: Đồng Xanh có 3 con chưa xếp chuồng; Chuồng C 12 con, Chuồng D 9 con, cách ly 2, F 3 con chưa vào lô). Kiểm các đường còn tạo hoặc chuyển bò mà bỏ trống chuồng (nhập bò, chuyển chuồng, API cattle): nếu có thì chặn, hoặc báo lại ở #21.
5. Không làm: gom bò lẻ ngoài lô trên dữ liệu thật (bản mới không có dữ liệu thật cũ).

## Ràng buộc
- GitNexus impact trước mỗi symbol sửa/xoá; báo callers/processes/risk. HIGH/CRITICAL trong phạm vi trên coi như đã duyệt; ngoài phạm vi → dừng hỏi.
- TDD trên PostgreSQL test :55432. Test chỉ kiểm tạo lô tay → xoá cùng code; test intake mở lô phải còn xanh.
- Không commit/push/stash.

## Bàn giao
- Ghi vào `goi-giao-tiep.md` mục **#21 · Lô chỉ sinh ra từ nhập bò**: API bỏ/đổi, seed mới, lệnh reset, kết quả test. Cập nhật Core dev :8090, rồi dừng chờ FE review.
