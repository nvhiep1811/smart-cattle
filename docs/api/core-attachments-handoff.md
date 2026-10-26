# Shared attachments — bàn giao Core cho FE

Ngày cập nhật: 03/10/2026. A1–A7 hoàn tất BE theo phạm vi đã duyệt; chưa nghiệm thu deployment/FE.
Attachment và worker vẫn **tắt**. Chat/support text-only tiếp tục hoạt động bình thường.
A1–A7 BE đã có bằng chứng fixture: R2/ClamAV thật 7/7 và gateway dev/prod 2/2 PASS.
Đó không phải activation hay nghiệm thu deployment/FE; không tự bật attachment/worker.
V1–V6 cũng đã hoàn tất BE; xem [bàn giao kiểm chứng tiêm phòng](core-vaccination-verification-handoff.md).
Purpose `VACCINATION_EVIDENCE` chỉ nhận JPEG/PNG, `parentId` là execution session đã OPEN.
Sau READY, POST `/vaccination-execution-sessions/{id}/evidence` để bind bất biến;
không dùng route tin nhắn chat/support. Chủ trại, uploader còn quyền và reviewer được chỉ định
có quyền đọc theo phạm vi; SUPER_ADMIN không được đọc ảnh/GPS đợt tiêm.
Review/acceptance/amendment và contract 23 API nằm trong bàn giao V; kiểm chứng thực địa vẫn là gate riêng.

Contract máy đọc: [OpenAPI attachment](openapi-attachments-v1.yaml),
[chat](openapi-farm-chat-v1.yaml), [support](openapi-support-v1.yaml).
Root [Core](openapi-core-v1.yaml) đã tham chiếu các route mới.

## 1. Quy tắc tích hợp

- JWT bắt buộc. Tenant gửi `X-Farm-Id`; header không cấp quyền. Admin chỉ dùng alias
  `/admin/attachments/...` cho support, không được đọc chat nội bộ trang trại.
- Định dạng PNG/JPEG tối đa 5 MiB; PDF tối đa 10 MiB; byte count là số byte thực.
  Filename là basename NFC, tối đa 180 ký tự, không path/control/format character;
  đuôi phải khớp MIME. File bị đổi tên không qua được parser/magic-byte checks.
- Tối đa 5 file một tin nhắn, không trùng ID. Giữ thứ tự ID khi retry.
- JSON metadata tối đa 16 KiB. PUT là **raw bytes**, không multipart, Base64 hay JSON.
- Key riêng cho draft, mỗi intent và message/create. Mất response thì giữ nguyên key,
  payload và danh sách ID có thứ tự; đổi payload/key cũ trả 409. PUT retry giữ ID và byte
  gốc; không gửi Idempotency-Key cho PUT. Không tạo intent mới chỉ vì upload timeout.
- Sau PUT 202, file QUARANTINED, **chưa được bind hoặc download**. Poll statusPath,
  chỉ gửi tin nhắn khi tất cả file READY. Retry PUT thành công trả 200, không PUT trùng.
- BOUND mới có downloadPath. Không dùng uploadPath để preview READY; không có public
  hoặc signed R2 URL trả về FE. Hủy chỉ dành cho file chưa bind thuộc người upload.
- `attachments` luôn là array: dữ liệu cũ/text-only trả `[]`. File-only reply lưu content
  rỗng. Opening support/ticket vẫn phải có nội dung text.

## 2. Luồng chat/reply trên parent đã tồn tại

1. `POST /attachments/uploads` với JWT, X-Farm-Id và key intent:

   ```json
   {"purpose":"FARM_CHAT_MESSAGE","parentId":"<conversation UUID>","fileName":"anh.png","declaredMediaType":"image/png","expectedBytes":12345}
   ```

2. PUT byte gốc vào uploadPath với `Content-Type: image/png`, JWT và X-Farm-Id.
3. GET statusPath, chờ READY. Chỉ poll có backoff; status limit 120/phút, không busy-loop.
4. POST `/farm-chat/conversations/{id}/messages` với **key message riêng**:

   ```json
   {"content":"","attachmentIds":["<READY attachment UUID>"]}
   ```

Support conversation/ticket reply dùng cùng flow, đổi purpose tương ứng
SUPPORT_CONVERSATION_MESSAGE / SUPPORT_TICKET_MESSAGE và endpoint nhắn tin hiện có.
SUPER_ADMIN tạo intent/PUT/poll/download qua admin alias, scope được suy từ parent support,
không lấy farmId người dùng cung cấp để vượt quyền. File sender khác không được bind.

## 3. Opening support/ticket trước khi parent tồn tại

1. POST `/attachment-drafts` với key draft, JWT, X-Farm-Id:
   `{"purpose":"SUPPORT_TICKET_CREATE"}` hoặc SUPPORT_CONVERSATION_CREATE.
2. Tạo intent với đúng purpose CREATE, `draftId` và **không parentId**; upload/poll READY.
3. Tạo ticket bằng contract cũ cộng hai field:

   ```json
   {"title":"Yêu cầu hỗ trợ","content":"Mô tả có nội dung","category":"TECHNICAL","priority":"NORMAL","attachmentDraftId":"<draft UUID>","attachmentIds":["<READY attachment UUID>"]}
   ```

   Hội thoại hỗ trợ dùng `content`, `attachmentDraftId`, `attachmentIds` trên route create.
   Có file thì draft bắt buộc; text-only không cần draft.
4. Consume draft + insert parent/message + bind file + receipt trong cùng transaction.
   Retry cùng command trả parent cũ, không consume/bind/tạo thông báo lần hai.
   CREATE của admin không được hỗ trợ.

Ticket có file mở đầu tạo message thực sequence **0**, không tăng version ticket;
replies giữ sequence/version cũ. Detail.attachments là file **mở đầu**, không phải tất cả
file trong lịch sử. Ticket cũ/text-only không được backfill opening message giả.

## 4. Trạng thái, expiry, quyền và lỗi

`PENDING_UPLOAD → UPLOADING → QUARANTINED → READY → BOUND` là đường thành công.
Các trạng thái REJECTED / EXPIRED / CANCELLED / DELETE_PENDING / DELETED không bind được.
Draft/intent chưa bind hết hạn sau 24 giờ; intent CREATE không sống lâu hơn draft.
`expiresAt` còn trên BOUND là thông tin lịch sử, **không phải hạn xóa file đã gắn**.

Download luôn kiểm tra live user/farm/member/participant hoặc quyền đọc support thực.
Khi bị thu hồi quyền, JWT còn TTL không cho phép download lại. Các tin nhắn cũ không
chứng minh người đọc còn quyền. Admin giữ quyền đọc lịch sử support của farm không hoạt
động; không nhờ đó có quyền sửa hay upload vào parent bị khóa.

- 400: field/scope/byte count/filename không hợp lệ; 401/403: session/quyền không đạt.
- 404: không có resource đọc được trong scope; không suy ra file thuộc farm khác.
- 409: payload key khác, trạng thái chưa cho phép, draft hết hạn/đã dùng hoặc storage budget hết.
- 413: body/file quá lớn; 415: MIME không được hỗ trợ; 429: rate limit.
- 503: module tắt, I/O/parser/scanner hoặc slot xử lý không sẵn sàng. Scanner unavailable
  không được biến thành CLEAN/READY; giữ quarantine để retry.

Binary download thành công không có JSON envelope. Dùng Content-Type, Content-Length,
Content-Disposition, no-store, nosniff. Nếu stream ngắt sau khi header đã gửi, không có
JSON lỗi nối vào file; FE phải phát hiện byte thiếu và retry theo quyền hiện tại.
CORS có exposure header tải file; client vẫn cần kiểm thử cách lưu/mở trên browser/mobile thật.

## 5. Readiness riêng, không thay thế gate vận hành

SUPER_ADMIN: GET `/admin/attachments/readiness`, tối đa 6/phút theo actor/IP policy có sẵn,
Cache-Control no-store. Mỗi Core instance chỉ có một probe đang chạy, request khác trả BUSY/503.

| state | HTTP | Ý nghĩa |
| --- | --- | --- |
| DISABLED | 200 | Không gọi storage/parser/scanner, không tạo file probe |
| DEPENDENCIES_READY | 200 | HeadBucket, parser PNG nhỏ và scanner đều đạt tại thời điểm check |
| UNAVAILABLE | 503 | Dependency/spool/cleanup không đạt |
| BUSY | 503 | Đang có probe khác; không xếp hàng |

`storage/parser/scanner`: NOT_CHECKED / AVAILABLE / UNAVAILABLE. Probe chỉ đọc bucket,
không PUT/GET/DELETE object, không ghi DB/tin nhắn hoặc bật worker. File PNG local riêng
được dọn theo exact path, không xóa thư mục/user data. Không trả key/hostname/path/exception.

`privateAccess` **luôn** là REQUIRES_OPERATOR_VERIFICATION: HeadBucket thành công không chứng
minh r2.dev/custom domain đã tắt. Cloudflare hỗ trợ HeadBucket nhưng không hỗ trợ S3
GetPublicAccessBlock; kiểm tra public access ở dashboard/config quản trị riêng.
Nguồn: [S3 API compatibility](https://developers.cloudflare.com/r2/api/s3/api/),
[Public buckets](https://developers.cloudflare.com/r2/buckets/public-buckets/).
Không dùng một checkbox hoặc env attestation làm bằng chứng kỹ thuật.

Không đưa scanner vào health tổng của chat text. `/actuator/health/readiness` vẫn chỉ là
health nền ứng dụng; PASS ở đó không chứng minh attachment sẵn sàng.

## 6. Activation dev/prod — operator gate còn mở

Không tự copy giá trị fixture test thành cấu hình production; không ghi đè `.env`.

1. Bucket attachment riêng được chỉ định qua ATTACHMENTS_PRIVATE_BUCKET, private (r2.dev
   và custom domains tắt), credentials đúng phạm vi. Không fallback bucket diagnosis.
2. Chốt storage budgets dương ATTACHMENTS_STORAGE_MAX_BYTES/FARM_STORAGE_MAX_BYTES;
   đủ dung lượng local spool/tmpfs, RAM/PID và resource budget scanner/Core.
3. ClamAV profile `attachments` dùng image pinned, chỉ private network, không publish3310;
   update signature có egress riêng. Fixture riêng `smartcattle-attachments-a7` đã chạy
   scanner pinned với cap4GiB và không publish3310; resource ceiling không phải RAM cấp sẵn.
   Healthy container không thay bằng chứng adapter clean/PDF/limit/freshness.
4. Validator classpath đúng packaged helper JAR; Docker mặc định `/app/attachment-validator.jar`.
   Local chỉ định helper JAR tuyệt đối đã package. Parser tách JVM với memory/time limits.
5. Chạy opt-in fixture riêng với R2/ClamAV thật: clean/malware/incomplete/freshness,
   upload→scan→bind→download/replay, mất PUT response, revoke và exact cleanup.
   Đã có evidence provider thật cho fixture ở mục9; không coi fixture là activation deployment.
6. Kiểm thử gateway Core đã build mới, body/deadline/CORS/native transport; full Core regression
   và một final independent review. Bật module/worker deployment chỉ sau các gate có bằng chứng.

Các nguồn cấu hình: infrastructure/docker/docker-compose.dev.yml và .prod.yml,
infrastructure/clamav/{clamd.conf,freshclam.conf,healthcheck.sh}; variables trong `.env.example`.
Không build/recreate deployment, đổi RAM WSL/Docker hoặc tắt process của người dùng.

## 7. Unknown write và dọn an toàn

Nếu PUT timeout/DB finalize lỗi, không xóa manifest/task để “dọn sạch”. Giữ attempt UUID,
reservation và trạng thái writer-closure cho recovery. Worker phải HEAD/GET kiểm tra
exact owned namespace, không chỉ tin metadata checksum; chỉ nhả capacity sau khi remote
absence và writer đã kết thúc được xác nhận. Không broad-delete bucket hoặc queue diagnosis.
Nếu scanner/parser unavailable, giữ QUARANTINED và durable retry; malware/invalid không bind.
BOUND không nằm trong cancel/expiry cleanup thông thường.
File đã recovery, kiểm tra hash/parser/scanner và BOUND có thể tải dù ACK trước đó bị mất;
không giả lập `writer_closed_at`. Bằng chứng writer closure vẫn bắt buộc khi xóa/nhả reservation.

## 8. Test BE và phần FE/mobile còn phải nghiệm thu

Runner isolated, không đọc `.env` thực, dùng container test hiện có55432/16379:

```powershell
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run `
  -Tests 'AttachmentContractTest,AttachmentReadinessServiceTest,AttachmentReadinessIntegrationTest,AttachmentReadinessUnavailableIntegrationTest,R2AttachmentObjectStorageTest'
```

Live runner yêu cầu `-LiveProviders -PrivateBucketConfirmed`, bucket riêng đúng
`smartcattle-attachments`, scanner fixture healthy/private/cap4GiB và chỉ selector được allowlist.
Chỉ nạp bốn biến storage cần thiết từ `.env` trong bộ nhớ; không xuất hoặc sửa `.env`.
Phải xác nhận cả r2.dev và custom domain công khai đều tắt; HeadBucket không chứng minh privacy.

```powershell
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run `
  -LiveProviders -PrivateBucketConfirmed
# Kiểm chứng scanner thật riêng khi quyền bucket chưa sẵn sàng:
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run `
  -LiveProviders -PrivateBucketConfirmed -Tests AttachmentLiveScannerTest
# Gateway fixture riêng: không đọc .env, không gọi R2/ClamAV thật.
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run -Gateway
```

Test provider giữ manifest/reservation khi cleanup remote chưa xác nhận hoặc writer chưa
đóng; không xóa DB trước để che object mồ côi. Bridge scanner chỉ nghe loopback ngẫu nhiên,
forward qua `docker exec` vào scanner private, dọn exact CLI/thread khi context đóng.
Gateway fixture dùng nginx thật + native Core hiện tại, chỉ remap upstream của dev/prod;
storage/parser/scanner là fixture, không thay bằng chứng provider thật hoặc build deployment.
Gateway 413 sớm có thể là response nginx, không bảo đảm cùng JSON/CORS của Core.
Các test opt-in mặc định skipped; không coi skip hay R2 403 là provider PASS.
Hồi quy đầy đủ ở mốc chốt: cùng runner `-Tests '*'`; skipped opt-in không tính PASS live.

FE/mobile: text-only không regression; progress/quarantine/rejected/retry/expiry rõ ràng;
file-only reply, opening draft, ordered replay, duplicate keys, live revoked membership,
content-disposition filename Việt/Anh và lưu/mở file trên thiết bị thật; network loss không
tạo tin nhắn trùng. Provider failure không làm chat text hoặc health nền ứng dụng bị tắt.

Evidence theo từng lượt ở `.superpowers/attachments/<run-id>/exit.json` và XML fresh;
không commit log có fixture token/credential. Gateway/review có bằng chứng ở mục9;
A7 live đã kiểm chứng; activation deployment vẫn là gate riêng.

## 9. Bằng chứng BE và gate deployment còn lại (03/10/2026)

- Recovered download: regression thực RED503 thay vì200 ở `c196931cc8c84dbf97637549a0f34b5b`;
  sửa predicate đọc, focused GREEN `ebac482f149a42c79cdb21ad8c864e49`29 test/0 lỗi/0 skip.
  Không sửa chính sách writer closure để delete/release; closure vẫn NULL sau recovery/read.
- Gateway fixture thật GREEN `fbfe74ca6409400fb8324ecfc0c203bf`2 test/0 lỗi/0 skip:
  dev/prod ingress limit + CORS, native Core binary/replay/revocation. Provider trong fixture này là doubles.
- Reviewer độc lập hoàn tất và đã đóng: Important recovered-read được xử lý bằng regression;
  chưa coi source review là live provider/activation proof. Hai Minor ghi lại: nginx metadata30s
  có thể timeout trước enabled readiness dependency probe; Maven helper trên Windows PowerShell5
  vẫn có thể bị warning stderr chặn (runner bàn giao dùng `pwsh`). Chưa silently bỏ các giới hạn này.
- R2:403 ban đầu đã hết sau khi chủ dự án bổ sung quyền token cho bucket riêng.
  Private-domain được chủ dự án xác nhận; HeadBucket chỉ chứng minh truy cập, không chứng minh privacy.
- Live GREEN `b2394eda3af94649be6351a794686da2`:7 test/0 lỗi/0 skip, gồm4 ca R2/Core
  và3 ca engine ClamAV thật. Kiểm chứng upload→scan→bind→download chính xác/no-store,
  replay không thêm object/message, recovery khi mất PUT response, thu hồi quyền chặn lượt đọc kế,
  PDF chứa EICAR bị từ chối trước bind, capability decompression-limit và stale signature fail-closed.
  Fixture xóa đúng object rồi HEAD xác nhận không còn trước khi xóa manifest DB;13 check DB cleanup đều0.
- Chính sách chữ ký **48 giờ** đã duyệt03/10, đồng bộ Java/healthcheck. Test thực RED ở25h,
  sau đó GREEN6 test Java +51 check Compose/health; đúng48h được nhận,48h+1s và tương lai bị từ chối.
  Freshclam vẫn tự cập nhật. TTL upload intent/draft vẫn **24 giờ**, không liên quan cửa sổ chữ ký.
  Scanner test đã dừng để trả RAM; giữ image/signature cache, không để bridge/nginx test chạy ngầm.
- Full Core snapshot48h cuối `177bf069ae694ec6803edd08e30aeee4`:2019 tổng,
  **1996 thực thi PASS/23 opt-in skip**,0 failure/0 error,exit0. Live7/7 được kiểm chứng
  riêng, không suy từ các ca bị skip. Sau hồi quy13 check DB cleanup đều0; không còn
  JVM test/parser/bridge hoặc gateway fixture; scanner test đã dừng.

Hồi quy bàn giao A/V mới nhất03/10/2026: Core2097 tổng/2074 thực thi PASS/23 opt-in skip,
0 failure/0 error/exit0; kết thúc13:08:58 UTC trên schema test `attachment_a1_verify`.
Kiểm tra Compose dev/prod và healthcheck qua PowerShell7 PASS51 mục; không đọc `.env` thật hoặc bật deployment.
Maven package và opt-in `AttachmentValidatorArtifactTest` PASS1/1: kiểm tra Boot JAR, parser classifier
và chạy parser JPEG/PNG/PDF thực; build output không được commit.
Provider A7 có bằng chứng riêng ở trên, không được suy từ các test opt-in bị skip.

Gate source/fixture BE A1–A7 đã đạt. Chưa bật attachment/worker deployment: cần budgets/spool/RAM/PID
phù hợp môi trường, Core/helper image mới và gateway deployed được kiểm chứng.
FE/mobile device acceptance vẫn bàn giao kiểm thử sau, không được suy từ MockMvc/nginx fixture.
