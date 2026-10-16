# Sửa lỗi và rà soát backend — 13/10/2026

## Phạm vi

Snapshot Git: `98fea635d62dcf94691de12210a28e2924e34e3b`, nhánh `feature/phase-3a-agent`, cộng các thay đổi local. Không stage, commit hoặc push. Giữ nguyên các thay đổi kiến trúc, tài liệu và ML có từ trước.

Review chia ba phạm vi: Core nghiệp vụ; auth/Agent/subscription/FCR; AI, gateway, Docker, CI và backup. Superpowers TDD và review chéo được dùng để phân biệt lỗi có bằng chứng với lựa chọn thiết kế đã duyệt. Đây không phải chứng nhận hệ thống không còn lỗi.

## Các vấn đề xử lý

| Vấn đề | Hướng sửa và kiểm chứng |
| --- | --- |
| Snapshot READ của Agent giữ dữ liệu sau khi quyền hoặc nguồn thay đổi | Kiểm lại quyền hiện hành khi hoàn tất, replay và đọc lịch sử; bao phủ snapshot cattle cũ. Không gọi lại provider hoặc tính thêm quota. |
| Change subscription đã được renewal dời sang tương lai vẫn bị activation xử lý | Kiểm lại `effectiveAt` của bản ghi đã khóa bằng thời gian DB. |
| FCR dùng giờ cho ăn hiện tại cho kỳ lịch sử | Giải lịch theo từng ngày từ current/history; không tự tạo occurrence trong khoảng trống, không nhân lượng thực tế. |
| Redis throttle có khoảng hở giữa INCR và EXPIRE | Lua atomic, tự khôi phục TTL của khóa cũ bị thiếu; giữ cửa sổ cố định 15 phút. |
| Agent coi số `1` trong “1 lần” là lượng thức ăn | Tách chứng cứ tần suất đã xác nhận khỏi chứng cứ số lượng; vẫn từ chối lượng sai hoặc số dư. |
| Cattle chỉ có diagnosis vẫn bị xóa như hồ sơ nhập nhầm | Thêm diagnosis vào guard nghiệp vụ; regression kiểm tra lịch sử, intake, expense và receipt không bị mất. |
| Care trực tiếp/Sync có thể ghi trước ngày nhập bò | Kiểm tra ngày thực hiện cho cattle scope; giữ hợp lệ cùng ngày và không khóa receipt của request bị từ chối. |
| Timeout test backup không sở hữu tiến trình con | Wrapper test sở hữu cây tiến trình; regression dùng fixture giả, không gọi provider. |
| Settlement và reconciliation khóa order/farm ngược thứ tự | Thống nhất thứ tự farm trước order/journal, kiểm lại bản ghi trong transaction; bổ sung regression. |

## Môi trường kiểm chứng

- PostgreSQL test `smartcattle-phase2c-pg`: localhost **15432**, database `smartcattle_test`.
- Redis test `smartcattle-phase2c-redis`: localhost **16379**, database **15**.
- Credential chỉ lấy trong bộ nhớ từ cấu hình container; không xuất hoặc đưa vào tài liệu. Không nạp `.env`, không dùng DB dev.
- Provider thật, SMTP, PayOS, Gemini và R2 không được gọi trong lượt này. Các live/benchmark/production gates vẫn tách riêng.

## Kết quả đã xác nhận

- Core provider-free: 147 class, 900 test; 897 pass, 3 skipped, 0 failure/error.
- PostgreSQL/Redis focused: 76/76 pass (Agent grounded advice 22, FCR 42, activation race 2, Redis throttle 10).
- AI full suite: 85/85 pass. Architecture: 10/10. CI tooling: 23/23.
- AI lean runtime: 4/4; operations probes: 4/4; Docker config: 6/6; Nginx Compose contract: 3/3. AI ONNX/Uvicorn loopback smoke: pass, tiến trình đã đóng.
- Backup suite trước thay wrapper: 67 test, 66 pass và 1 native opt-in skipped. Không dùng kết quả này thay cho kiểm chứng wrapper mới.
- Hai regression dữ liệu bổ sung đã chạy RED trên PostgreSQL thật: xóa diagnosis-only trả 200 thay vì 409; care trước intake trả 201/APPLIED thay vì INVALID_INPUT. Positive boundary cùng ngày pass.
- Sau sửa, cả bốn class cattle lifecycle, diagnosis persistence, feeding/care và Sync push: **68/68 pass**.
- Backup sau thay wrapper: **72 test, 71 pass, 1 native opt-in skipped**, exit 0. Regression ownership đã chạy RED với runner cũ (3 failure), GREEN với helper mới (5/5 pass); không còn process/thư mục fixture riêng của regression.
- Regression khóa thanh toán đã chạy RED: 4 unit cases fail và test hai transaction PostgreSQL gặp `55P03` khi reconciliation giữ farm cần khóa order. Sau sửa: **4/4 unit + 48/48 settlement integration pass**, gồm replay, provider recovery giả và test hai transaction. Test chờ trạng thái khóa thực bằng `pg_blocking_pids`, không dựa vào sleep để đoán thứ tự.
- Chạy lại architecture 10/10 và CI tooling 23/23 sau các guard mới: pass.
- AI wheel và source distribution build lại bằng `uv build --no-sources --offline`: exit 0. Có warning phiên bản CLI uv mới hơn khoảng version build backend khai báo; không thay dependency chỉ để xóa warning.

## Review sau sửa

Ba phạm vi review ban đầu đã đối chiếu source và phát hiện các vấn đề trong bảng trên, thay vì chỉ xem diff extraction. Các lỗi đều có regression; lỗi khóa thanh toán được kiểm chứng lại bằng PostgreSQL thật. Hai reviewer phụ gặp giới hạn sử dụng trước lần cross-check cuối; main agent tiếp tục đọc bản sửa cuối, kiểm tra callsites, farm scope, thứ tự khóa, transaction và cleanup. Không mô tả lượt cuối như một review độc lập đã hoàn tất khi reviewer bị dừng.

GitNexus impact đã được gọi trước sửa; một số lookup báo UNKNOWN và một số class báo HIGH/CRITICAL với callers không khớp source. Các rủi ro đã được thông báo; số liệu index không được dùng thay cho đối chiếu callers thực tế và regression.

## Full-suite cuối và bàn giao

- Một lượt Maven lifecycle `package` cuối cùng trả **exit 0** sau 1.432,1 giây: **412 class, 2.677 test; 2.652 pass, 25 skipped, 0 failure/error**. Đây là một lượt full-suite sạch, không ghép kết quả từ các lần chạy lại.
- Bật `auth.throttle.redis.enabled=true` và `vision.smoke.python` cho Redis regression cùng Core → FastAPI loopback smoke. Smoke này cố ý tắt model để kiểm tra trạng thái `MODEL_NOT_READY`; AI loopback smoke có ONNX thật đã được kiểm chứng riêng ở trên. Giữ các live-provider và benchmark opt-in tắt.
- Core executable JAR và attachment-validator JAR đều build mới thành công; không deploy hoặc thay container ứng dụng.
- Sau package, bật riêng `attachment.validator.artifact` và chạy `AttachmentValidatorArtifactTest`: **1/1 pass**, exit 0. Test dùng chính JAR vừa build để chạy PNG/JPEG/PDF, kiểm tra dependency allowlist, bố cục Boot JAR, không kèm `.env`/application config và không để lại thư mục parser. Vì artifact chưa tồn tại ở đầu lifecycle, case này nằm trong 25 skipped của full-suite và được kiểm chứng riêng sau package; không sửa lại số liệu full-suite thành kết quả tổng hợp.
- OpenAPI JSON đã parse thành công; mô tả delete cattle, care HTTP/Sync và quyền replay/history của Agent được cập nhật mà không đổi endpoint hoặc schema payload.
- Các finding có bằng chứng trong bảng trên đã có bản sửa và regression. Review không xác nhận hệ thống tuyệt đối không còn lỗi; các lựa chọn thiết kế đã duyệt không bị đổi thành finding chỉ vì có thể dùng kiến trúc khác.

Các test provider thật/FE/mobile, image runtime và kích hoạt backup production không nằm trong bằng chứng full-suite này. Native backup opt-in vẫn skipped ở lượt fixture; không dùng các test giả để tuyên bố đã chạy lại restore production/R2 thật. Những gate vận hành đó vẫn tách riêng.

Đối soát cuối: HEAD giữ nguyên, index trống, `git diff --check` pass; không có source Java production thay đổi sau khi full-suite bắt đầu. Không còn Uvicorn/Surefire/fixture process hoặc thư mục ownership regression riêng của lượt này. Các subagent đã được đóng, kể cả hai reviewer bị giới hạn sử dụng.

Không stage, commit hoặc push. Báo cáo, XML Surefire và artifacts được giữ để đối soát; không dọn thay đổi của người dùng hoặc dừng Docker/container/IDE/MCP do người dùng đang sử dụng.
