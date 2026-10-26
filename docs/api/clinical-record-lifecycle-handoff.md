# Vòng đời hồ sơ thực tế và khả năng tìm lại dữ liệu

Phạm vi B01–B04: bổ sung các luồng phục hồi, hoàn tất và sửa sai đã được duyệt.
Không thay đổi kiến trúc, mở quyền MCP/Agent mới hoặc tự bật provider.
Contract: [clinical](openapi-clinical-records-v1.yaml), [orders](openapi-subscription-orders-v1.yaml),
[Agent](openapi-agent-v1.yaml), [Sync bootstrap](openapi-sync-bootstrap-v1.yaml),
[Sync changes](openapi-sync-changes-v1.yaml).

## API mới

| API | Quyền và ý nghĩa |
|---|---|
| `GET /farms/{farmId}/subscription/orders` | Owner hiện tại; tìm lại đơn của trại, không tạo checkout hoặc gọi provider |
| `GET /agent/conversations` | Người dùng hiện tại + trại đang chọn; chỉ ID và thời điểm, không nội dung hội thoại của người khác |
| `POST /treatment-records/{id}/complete` | Owner; hoàn tất bản ghi đang ACTIVE, chưa có ngày kết thúc, trên cùng ID |
| `POST /{collection}/{id}/corrections` | Owner; đính chính bộ giá trị cho phép; không đổi danh tính/nguồn của bản ghi |
| `POST /{collection}/{id}/void` | Owner; đánh dấu ghi nhầm, không xóa bản gốc hoặc phục hồi ngầm |
| `GET /{collection}/{id}/corrections` | Owner; lịch sử COMPLETE/CORRECT/VOID, phiên bản mới nhất trước |

`collection` chỉ gồm `care-records`, `health-records`, `treatment-records`,
`vaccination-records`; không phải đường dẫn tùy ý. Các trang dùng `page` từ 0,
`size` mặc định 20, tối đa 50. Business REST dùng tiền tố `/api/v1` qua Gateway,
JWT ứng dụng và `X-Farm-Id`; danh sách đơn dùng farm trong path theo contract hiện có.

## FE gửi và hiển thị thế nào

Đọc chi tiết mới nhất trước khi sửa. Hồ sơ có `recordStatus` (`ACTIVE`/`VOIDED`),
`recordVersion` và `updatedAt`. Bản cũ bắt đầu phiên bản 0; audit dùng UTC Instant,
các thời điểm thực hiện/kết thúc giữ local business date-time như API tạo.
`recordStatus` chỉ nói bản ghi còn hiệu lực hay đã void, không phải trạng thái
đang điều trị hoặc trạng thái công việc. Xem `endedAt` và lịch/công việc tương
ứng cho vòng đời đó. FE phải nhận biết trường này trước khi mở các nút sửa/void.

Mỗi command cần `Idempotency-Key`, `expectedVersion` nguyên không âm và `reason`
không rỗng (tối đa 2.000 ký tự). Sửa dùng `values` là **bộ giá trị đầy đủ của các
trường được sửa**, không phải PATCH: gửi lại giá trị muốn giữ; text tùy chọn bị bỏ
qua/null sẽ được xóa. Riêng `endedAt` bị bỏ qua/null giữ ngày kết thúc đã ghi.
Body command tối đa **64 KiB**, có chặn trước JSON parsing cả khi gửi chunked;
quá giới hạn trả `413 REQUEST_TOO_LARGE`, không thực thi hoặc ghi receipt.

Ví dụ đính chính sức khỏe:

```json
{
  "expectedVersion": 0,
  "reason": "Nhập nhầm mô tả triệu chứng",
  "values": {"symptoms": "Mô tả đã đối chiếu", "severity": "MILD", "temperature": null, "followUp": null, "note": null}
}
```

- Không cho đổi farm, bò, chuồng, lịch/target, thuốc/vắc xin hoặc thời điểm thực
  hiện/bắt đầu bằng correction. Nhập sai danh tính thì void và ghi mới đúng nguồn.
- Hoàn tất điều trị cần `endedAt` và `result`; bò còn ACTIVE, kết thúc không trước
  bắt đầu và không vượt clock nghiệp vụ. Command không tạo thêm chi phí.
- Đính chính điều trị có thuốc cần cả `quantityUsed` và `unitPrice`; không lấy lại
  giá catalog mới. Sửa mô tả lịch sử vẫn được với bò đã xuất trại nếu không đổi
  ngày kết thúc; sửa/void không tự chuyển bò về ACTIVE.
- Sức khỏe có điều trị ACTIVE liên kết thì không void được. Owner phải xử lý từng
  điều trị trước; không tự void dây chuyền. Bản sức khỏe đã void không nhận thêm
  điều trị mới.
- `409` do phiên bản cũ hoặc bản đã void: đọc lại, hiển thị cho người dùng đối
  chiếu; không tự ghi đè/rekey. Cùng key cùng payload trả kết quả gốc, có thể khác
  chi tiết hiện tại. Replay vẫn kiểm quyền hiện tại; hết cửa sổ replay theo policy
  receipt hiện có không được tự thực thi lại.
- Đọc/list giữ bản VOIDED để xem lịch sử. Không tính chúng là actual còn hiệu lực.
  Thông báo sức khỏe cũ là sự kiện lịch sử, không bị viết lại; khi mở phải đọc chi
  tiết mới. Không hiển thị snapshot cũ thành kết luận hiện tại.

## Các dữ liệu liên quan

Trong cùng transaction với version/history/audit:

| Nguồn | Cập nhật liên quan |
|---|---|
| Điều trị | Cập nhật đúng một source expense khi chi phí đổi; void expense khi void actual; báo cáo bỏ phần đã void |
| Chăm sóc | Đối chiếu lịch/công việc; không tự mở lại lịch đã hủy hoặc bò đã kết thúc; việc cần làm lại dùng REPLAN_REQUIRED, không giành lại slot đã giải phóng |
| Tiêm phòng | Đối chiếu target, lịch/công việc và phiên kiểm chứng; giữ cohort, ảnh và quyết định cũ |
| Sync | Phát UPSERT cho trạng thái/phiên bản mới; snapshot đã mở và event cũ không bị viết lại; bootstrap mới đọc projection mới |

Đính chính tiêm phòng đã kiểm chứng tạo input/cohort mới cho phần bị ảnh hưởng,
yêu cầu kiểm tra độc lập; session đã đóng băng chuyển DISPUTED. Verification đã
CANCELLED có thể được mở lại để xử lý đính chính được Owner yêu cầu; điều này
không mở lại lịch/công việc đã hủy hoặc bò đã bán/loại thải. Bản VOIDED không còn
VERIFIED/NOT_REQUIRED và không được đưa lại vào cohort hoặc cấp liều mới.

Void đảo phân bổ liều đang hiệu lực, **không** bịa ra thuốc đã trả/hủy/hao hụt.
Con người khai báo và xác nhận đối soát vật tư thật. Cohort rỗng không ACCEPT;
CANCEL vẫn phải đạt điều kiện vật tư/xác nhận hiện có.

Sync không chứa reason riêng, before/after hoặc giá thuốc. Correction/void/
completion là online-only; không thêm Sync push action hoặc tool Agent/MCP mới.

Các tool đọc hồ sơ hiện có phải giữ `recordStatus`, `recordVersion`, `updatedAt`
để không hiển thị bản đã void như actual còn hiệu lực. Tư vấn mới loại bản VOIDED
khỏi tập dữ kiện clinical; hội thoại/kết quả cũ vẫn là snapshot lịch sử, không tự
viết lại hay tự chạy provider để thay thế. Những dữ kiện được sửa vẫn theo chính
sách snapshot/nguồn và kiểm quyền hiện tại của Agent.

## Kiểm chứng BE

Runner không đọc `.env`, không tạo container và chỉ chấp nhận PostgreSQL test
ở 15432/55432, Redis ở 16379/DB15. Gate Core yêu cầu checkout/CI riêng không có
`.env` ở root hoặc `services/core-service/`; runner chỉ kiểm tra sự tồn tại rồi
từ chối chạy nếu có. Không xóa, đổi tên hoặc sao chép `.env` đang dùng để vượt
guard này. Chuẩn bị JDK phù hợp với POM và hai biến
`SMARTCATTLE_TEST_DB_USERNAME` / `SMARTCATTLE_TEST_DB_PASSWORD` bằng credential
test qua cấu hình local an toàn; không đưa giá trị vào tài liệu hoặc commit.
Chạy từ root của checkout test nói trên, chỉ khi hai dịch vụ test riêng đã sẵn sàng:

```powershell
python tools/ci/backend_gates.py core --isolated-services --postgres-port 15432 --test-credentials-from-env
```

`--isolated-services` là xác nhận cho phép ghi fixture test, không phải lệnh
khởi tạo/hủy dịch vụ. Runner chạy test trước, chỉ đóng gói khi test đạt. Provider,
scanner, Gateway live và các opt-in khác không tự được bật; không tính ca bị
skip thành PASS. Checkpoint trong ma trận ghi riêng các ca Redis brute-force
đã được bật và chạy, cùng kết quả full suite, review và đóng gói thực tế.

## Triển khai và rollback

- Flyway V115/V116 thêm trạng thái/phiên bản/lịch sử, đổi uniqueness actual theo
  lịch/target sang partial unique chỉ ACTIVE. Giữ bản VOIDED và các liên kết cũ.
- V117 nới `expense_records.void_reason` lên 2.000 ký tự để khớp reason clinical
  và giữ nguyên lý do khi void treatment có expense. Khi rollback code, giữ cột
  mở rộng; không shrink/truncate hoặc sửa checksum migration cũ.
- Không sửa migration đã áp dụng. Các migration mới chỉ được kiểm trên schema
  test; việc migrate môi trường triển khai cần quy trình riêng.
- Trước khi có command mới, có thể rollback ứng dụng theo quy trình thông thường.
  Sau khi có VOIDED/correction, không chạy reader cũ bỏ qua trạng thái: tắt các
  command mới nếu cần nhưng giữ reader tương thích và toàn bộ dữ liệu lịch sử.
  Không có env flag riêng cho clinical commands trong đợt này: khi cần dừng ghi,
  operator phải chặn đúng các POST mới tại perimeter/gateway và giữ GET/reader
  tương thích, hoặc phát hành bản hotfix tương thích; không rollback về image cũ
  chỉ vì các cột mới là additive. Không tự áp dụng thay đổi vận hành từ tài liệu.
- UI/mobile và provider thật vẫn chờ đội FE/operator kiểm chứng. Kết quả test BE
  cụ thể được ghi trong [ma trận bằng chứng](backend-business-lifecycle-evidence.md),
  không tự chuyển thành nghiệm thu FE hoặc chứng nhận không còn lỗi.
