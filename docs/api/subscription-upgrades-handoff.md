# Nâng gói tức thời — bàn giao tích hợp

> **Tài liệu lịch sử.** Không dùng các bước cấu hình hoặc URL đời cũ để tích hợp mới. Xem [API hiện hành](README.md) và [OpenAPI Core](openapi-core-v1.yaml) cho gói tháng/năm, báo giá và hạn mức.

Backend đã triển khai nâng gói tức thời theo báo giá bất biến và tín dụng riêng từng trại. `app.subscription.upgrades.enabled` mặc định `false`. Kết quả kiểm chứng BE không tự cho phép bật provider hoặc triển khai trên dữ liệu đang dùng; cần operator duyệt cấu hình, canary và nghiệm thu tích hợp trước rollout.

## Hành vi đã triển khai

- `openapi-subscription-upgrades-v1.yaml` (đã bỏ): Owner lấy báo giá, xác nhận nhánh không cần tiền mặt hoặc tạo đơn gắn với báo giá có tiền mặt; có API đọc biên nhận đã áp dụng cho cả hai. Dùng JWT ứng dụng, không dùng MCP token. `quoteId` là phiên bản báo giá bất biến; replay không tạo thêm đơn, cấp quyền hoặc thu tiền lần nữa.
- Xem báo giá chỉ giữ chỗ phần tín dụng đang có sẽ dùng; chưa thu tín dụng, chuyển đổi kỳ đã mua hoặc cấp quyền. Hạn mặc định 15 phút; báo giá giữ nguyên ngày kết thúc không vượt ngày đó.
- Khi chuẩn bị báo giá mới, backend giải phóng giữ chỗ của báo giá cũ hết hạn nếu chưa tạo checkout, hoặc đơn gắn đúng báo giá vẫn chỉ ở trạng thái cục bộ và chưa từng dispatch. Việc hết hạn báo giá, hết hạn đơn và giải phóng tín dụng nằm trong cùng giao dịch. Đơn đã gửi sang cổng thanh toán, chưa rõ kết quả hoặc đã ghi nhận tiền không được giải phóng chỉ vì hết hạn tại backend.
- Với checkout đã gửi, nhánh nội bộ chỉ giải phóng giữ chỗ khi tra cứu provider xác nhận `CANCELLED`, `EXPIRED` hoặc `FAILED`, đã nhận `0` và số còn lại đúng bằng khoản phải trả. Backend đối chiếu đúng danh tính đơn/dispatch/báo giá và kiểm tra không có chứng cứ thanh toán. Bằng chứng đóng checkout được giữ bất biến; báo giá chuyển sang `CANCELLED`, còn đơn và lịch sử provider được giữ nguyên. Đây là trả lại phần tín dụng đang giữ chỗ, không phải phát sinh tín dụng mới hoặc hoàn tiền.
- Một kỳ cùng thời lượng giữ ngày kết thúc; đổi thời lượng hoặc có kỳ mua trước thì chuyển giá trị chưa dùng sang một kỳ mới đầy đủ. Tín dụng dư giữ riêng theo trại, không chuyển nhượng, rút tiền hoặc tự hoàn tiền.
- Xác nhận đủ tín dụng thực hiện cùng một giao dịch: kiểm quyền, kiểm chứng nguồn, ghi sổ tín dụng, chuyển đổi quyền và ghi biên nhận. Không tạo webhook/thanh toán PayOS giả. Các đơn và khoảng thời gian mua cũ được giữ để đối chiếu; `converted_at` là mốc ngừng áp dụng quyền cũ.
- Khi nâng A→B→C, giá gói tiếp theo tính phần còn lại của kỳ giá gốc, không xem lần nâng gần nhất là bắt đầu một kỳ đầy đủ mới. Giá trị nguồn đã mua gồm phần đã trả bằng tín dụng, không chỉ tiền mặt.
- Usage AI theo tháng UTC và các lượt AI đang giữ chỗ không bị đặt lại. Gói vẫn dùng lịch tính tháng Việt Nam hiện có. Thông tin giới hạn/gói lấy từ policy đã mua, không suy từ tên, giá hoặc `features` mô tả.
- Settlement nội bộ cho tiền mặt đã có nhánh riêng: đối chiếu payment event, settlement, đơn, trại, báo giá, số tiền và nguồn đã mua. Chỉ khi hợp lệ, backend mới chuyển tín dụng/quyền và ghi biên nhận trong cùng giao dịch. Thanh toán đúng hạn nhưng worker chạy chậm không bị xem là trả muộn; nhánh giữ hạn trả phần premium bị mất thành tín dụng, nhánh kỳ mới giữ đầy đủ thời lượng đã mua.

## Lưu ý tích hợp

Các đường dẫn OpenAPI tính sau prefix `/api/v1`. Xem `mode`, `targetCostVnd`, `generatedCreditVnd`, `existingCreditReservedVnd`, `cashDueVnd`, `creditBalanceAfterVnd` và ngày kết thúc trước khi hỏi Owner xác nhận. Không tự tính lại giá ở FE hoặc gửi số tiền lên endpoint xác nhận.

`offer.price` trong lịch sử đơn vẫn là giá toàn kỳ của offer đã chụp. `payableVnd` là phần tiền mặt phải trả cho đơn nâng gói; đơn hoàn tất bằng tín dụng có giá trị `0`, operation `UPGRADE`, status `CREDIT_APPLIED`. Các trường mới không xuất hiện ở lịch sử đơn cũ. `creditBalanceVnd` trong biên nhận là ảnh chụp tại thời điểm áp dụng, không phải API truy vấn số dư hiện tại.

`409 CONFLICT` chưa bao giờ là bằng chứng đã trừ tiền hoặc được cấp quyền. Luồng xác nhận từ chối báo giá cần trả tiền mặt, hết hạn, đổi nguồn, sai phần giữ chỗ hoặc mất quyền. Xem lại báo giá/quyền hiện tại; không lặp lệnh xác nhận mù. Chỉ replay cùng `quoteId` khi cần khôi phục biên nhận của lần xác nhận đã gửi.

### Trình tự API

1. Owner tạo báo giá bằng `POST /farms/{farmId}/subscription/upgrade-quotes`, dùng một `Idempotency-Key` ổn định cho cùng yêu cầu.
2. Với `cashDueVnd = 0`, Owner xác nhận bằng `POST .../upgrade-quotes/{quoteId}/accept`. Endpoint này chỉ nhận nhánh tín dụng, kể cả khi replay; không dùng nó để đọc biên nhận tiền mặt.
3. Với `cashDueVnd > 0`, gọi `POST .../upgrade-quotes/{quoteId}/checkout`. Kết quả là `SubscriptionOrderDto` với `orderId` tại trường `id`, `upgradeQuoteId` và `payableVnd`. Bước này chưa gọi provider hoặc cấp quyền; cùng báo giá luôn gắn với cùng một đơn. Không gửi lại giá tính ở FE.
4. Dùng `orderId` đó với endpoint checkout đơn hiện có: `POST /farms/{farmId}/subscription/orders/{orderId}/checkout`, giữ đúng request callback của contract đơn. Không tạo một đơn `PURCHASE`/`CHANGE` khác để trả phần chênh lệch. Provider nhận `payableVnd`, không phải `offer.price`.
5. Sau thanh toán, đọc lại báo giá; redirect/thông báo từ trình duyệt chưa chứng minh đã áp dụng. Khi báo giá `APPLIED`, gọi `GET .../upgrade-quotes/{quoteId}/application` để lấy biên nhận `CREDIT` hoặc `CASH`. Chưa có biên nhận đã áp dụng trả `409`, không trả thành công giả.
6. Biên nhận là lịch sử bất biến tại lúc áp dụng, không phải số dư tín dụng hay quyền hiện tại. Các GET vẫn kiểm quyền Owner hiện tại; không mở cho Worker hoặc dùng MCP token. Báo giá đã hủy/hết hạn cần báo giá mới; replay không làm sống lại checkout cũ.

Cả hai endpoint POST theo ID không cần body; nếu có body, backend và gateway giới hạn 16 KiB, không lấy số tiền từ đó. `X-Farm-Id`, nếu gửi, phải khớp farm trên URL. Không đổi `.env` để bật các route này trên dữ liệu đang dùng trước khi các gate dưới đây được nghiệm thu.

## Kiểm chứng và điều kiện rollout

Ngày 11-11-2026, Full Core ghi nhận 4.450 test đạt, không failure/error; 26 test opt-in được bỏ qua và không tính là đã kiểm chứng. Core executable và attachment-validator đóng gói thành công. Các ca thanh toán dùng chứng cứ giả lập trên PostgreSQL/Redis test, không phải nghiệm thu PayOS, ngân hàng, FE hoặc môi trường production. Trước rollout cần canary provider được duyệt và đối chiếu UI với số tiền, thời hạn, trạng thái chờ/đối soát. Plain order vẫn chỉ nhận `PURCHASE`, `RENEW`, `CHANGE`; nhánh nâng gói tạo đơn từ báo giá đã chụp, không nhận giá do client tính.

Tạo đơn từ báo giá khóa và kiểm lại nguồn cùng phần tín dụng giữ chỗ, gắn duy nhất một đơn với báo giá, giữ nguyên offer và truyền riêng `payableVnd` cho dispatch. Bước tạo đơn chưa thu tín dụng, chuyển đổi quyền hay ghi thanh toán. Chỉ người tạo báo giá đang còn quyền Owner mới tạo/replay checkout; đọc lịch sử biên nhận dùng quyền Owner hiện tại của trại.

Thời điểm trả tiền không được lấy từ lúc nhận webhook hoặc trình duyệt. [Mẫu webhook chính thức của payOS](https://payos.vn/docs/du-lieu-tra-ve/webhook/) có `transactionDateTime` nhưng ví dụ không kèm offset. Timestamp có offset được đọc trực tiếp. Chuỗi giờ địa phương chỉ được dùng nếu operator đã xác nhận và cấu hình đúng kênh tại `app.subscription.upgrades.payment-time.local-zones`; mặc định map rỗng. Khóa map phải khớp `app.payos.channel` của merchant đã tạo đơn, không phải API key. Không tự mặc định UTC, giờ máy chủ hoặc giờ Việt Nam. Giờ không tồn tại/trùng do DST, ngày không hợp lệ, thiếu chứng cứ hoặc thanh toán ngoài cửa sổ đều không được tự cấp quyền.

V139 giữ chứng cứ thời gian, raw time, zone, event và settlement cùng biên nhận bất biến. Replay không được thay thời gian của lần áp dụng trước. Khi recovery ghi nhận đã trả tiền nhưng chưa có thời điểm hoàn thành, V154 lưu riêng các quan sát có xác thực; chỉ chứng cứ đầu tiên vượt kiểm tra định dạng, thời hạn và binding mới được đưa vào proof V140. Quan sát sai đầu tiên không chiếm chỗ của proof hợp lệ đến sau. Bản ghi provider ban đầu không bị sửa.

Chỉ trường hợp đang giữ vì `TIME_UNPROVEN` mới được xếp lại khi có proof mới hợp lệ và trại/khung thời gian còn cho phép; không mở lại nếu Owner đã gửi lựa chọn xử lý khoản tiền. Backend hủy hiệu lực lease cũ, giữ tổng số lần thử và không reset retry khi replay. Proof hợp lệ vẫn được giữ khi tính năng tắt, không cần provider gửi lại khi mở. Việc xếp lại chưa cấp quyền; worker vẫn kiểm lại nguồn đã mua, tín dụng và các điều kiện tài chính. Thời gian có sẵn, kể cả thời gian trả muộn, không được đổi bằng một webhook đến sau. Chứng cứ và quan sát bổ sung không được sửa hoặc xóa. Các trường hợp đối soát khác vẫn cần đường xử lý có kiểm soát; requeue không phải lệnh bỏ qua kiểm tra tài chính.

Tắt `SUBSCRIPTION_UPGRADES_ENABLED` là tạm dừng nhận claim/áp dụng nâng gói, không phải đưa khoản đã nhận tiền vào lỗi `CONFIGURATION`. Giữ quote, dự trữ tín dụng, proof và trạng thái chờ; mở lại thì tiếp tục kiểm chứng và áp dụng theo điều kiện hiện tại. Claim cũ vượt qua lúc tắt không được cấp quyền hay tiêu thêm lượt thử trong thời gian dừng; lease vẫn tự hết hạn. Mua/gia hạn/chuyển gói thông thường và việc tiếp nhận chứng cứ provider không bị tắt theo cờ này.

Một khoản chuyển tiền thật khác cho cùng đơn giữ event ID/reference riêng, trạng thái `REQUIRES_RECONCILIATION`, không nhận lại settlement ID của khoản đầu và không cấp quyền/tín dụng lần hai. SUPER_ADMIN hiện hành xem hàng đợi chỉ đọc tại `GET /admin/payments/recovery/events` (limit1–100, offset0–10000; [contract](openapi-payment-recovery-v1.yaml)). Mở hồ sơ đối soát riêng theo event; không tái dùng biên nhận xử lý khoản đầu để hợp thức hóa khoản bổ sung. Đường đọc này không tự hoàn tiền, không ghi có và không giả định khách đã đồng ý cách xử lý.

V141 lưu riêng chứng cứ đóng checkout chưa thu tiền. `CANCELLED` của báo giá không khẳng định tiền không thể đến sau đó: backend vẫn giữ các lượt tra cứu muộn có giới hạn. Khoản đến sau hoặc chứng cứ mâu thuẫn phải được giữ để đối soát, không tự mở lại báo giá hoặc trừ phần tín dụng đã giải phóng. Lỗi khi giải phóng phải rollback cả quan sát provider, bằng chứng đóng và trạng thái tín dụng; lần thử sau không được dựa vào một giao dịch đã ghi dở.

## Đã thu tiền nhưng không áp dụng được gói

Xem contract cũ `openapi-paid-upgrade-resolution-v1.yaml` (đã bỏ). Chủ trại xem trạng thái ở `GET /farms/{farmId}/subscription/orders/{orderId}/payment-resolution`. Nếu đủ điều kiện, `POST` cùng đường dẫn ghi lựa chọn với phiên bản hiện tại và một `Idempotency-Key` ổn định. Biên nhận lựa chọn chưa phải biên nhận ghi có/hoàn tiền. Sau khi có lựa chọn, không trả lại link checkout hoặc mở lại tác vụ tự áp dụng; chứng cứ đến muộn vẫn được giữ khi khoản đang chờ xử lý.

- `FARM_CREDIT`: sau khi SUPER_ADMIN đối soát và xác nhận khoản không tranh chấp, chỉ số tiền mặt đã nhận được ghi có một lần vào trại. Không cộng giá trị gói cũ chưa sử dụng và không cấp quyền nâng gói.
- `MANUAL_REFUND`: SUPER_ADMIN trước hết xác nhận lựa chọn, đưa hồ sơ sang `REFUND_APPROVED` để chủ trại không thể đổi sang nhận tín dụng giữa lúc xử lý. Sau khi xác minh khoản đã hoàn bên ngoài, người vận hành ghi nhận bằng mã tham chiếu duy nhất. Backend không tự chuyển tiền hay kiểm chứng thay cho ngân hàng.
- Kết thúc chuyển đơn sang `PAYMENT_RESOLVED` và báo giá sang `RESOLVED`, không ghi `settlement_applied_at` và không tạo biên nhận áp dụng gói. Phần tín dụng giữ chỗ của chính báo giá được giải phóng; số dư và kỳ của các đơn khác không bị ghi đè. Trại tạm ngưng/đóng vẫn cho Owner có tư cách hợp lệ chọn cách xử lý khoản cũ, không mở lại mua gói hay nghiệp vụ trại.

V149/V150 lưu lựa chọn và hành động theo từng phiên bản, ràng buộc với chính chứng cứ thanh toán. Mốc billing trước review đã qua **332/332**, gồm 18 ca xử lý tiền, hai quyết định cạnh tranh, tham chiếu hoàn trùng, JWT và OpenAPI. Sau sửa findings, nhóm cash-upgrade/recovery/settlement/contract qua **110/110** ngày 11-11-2026, không lỗi hoặc bỏ qua; gồm 45 ca nâng gói và kiểm quyền đường đọc ngoại lệ thanh toán. Các ca này nằm trong kiểm chứng BE; không thay thế nghiệm thu PayOS hoặc giao dịch thật.

Migrations đến V154 chỉ áp dụng trong phạm vi kiểm thử của lượt này. Tắt `SUBSCRIPTION_UPGRADES_ENABLED` dừng lựa chọn/quyết định mới và áp dụng nâng gói, giữ lịch sử/chứng cứ và cho phép đọc/replay chính xác biên nhận đã có. Không xóa sổ tiền hoặc đổi lại báo giá đã bán. Sau khi có `UPGRADE`, `CREDIT_APPLIED`, `PAYMENT_RESOLVED`, trạng thái event đối soát hoặc dữ liệu schema mới, không coi chạy binary cũ là rollback an toàn nếu chưa kiểm chứng tương thích.
