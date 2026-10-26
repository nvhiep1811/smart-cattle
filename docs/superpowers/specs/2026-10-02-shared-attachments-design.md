# SmartCattle — Tệp đính kèm dùng chung trong Core

Ngày thiết kế: 02/10/2026. Cập nhật tiến độ: 03/10/2026.
Trạng thái: **spec đã duyệt; A1–A7 source/fixture BE đã kiểm chứng; chưa activation deployment**.
Full Core snapshot48h cuối:1996 thực thi PASS/23 opt-in skip/0 lỗi; cleanup fixture/reservation sạch,
không còn JVM test/parser/bridge/gateway fixture; scanner test đã dừng.
R2/ClamAV thật7/7 PASS, gateway dev/prod2/2 PASS; final reviewer đã đóng, recovered-read
đã sửa với regression RED/GREEN. Activation deployment vẫn cần budgets/resource/image mới;
FE/mobile device acceptance kiểm thử sau. Xem handoff và ledger cho snapshot/evidence mới.

Chủ dự án đã duyệt spec sau lượt review: attachment trước, sau đó đối soát/
kiểm chứng tiêm phòng, rồi cảnh báo bổ sung. Các ngưỡng bên dưới là baseline
triển khai đã duyệt, không quota thương mại. Tiến độ và bằng chứng A1–A5 nằm ở
[implementation plan](../plans/2026-10-02-shared-attachments-implementation.md).
Có port upload/recovery, validation/scan và binding farm chat, hội thoại hỗ trợ và ticket nội bộ;
A5.1/A5.2 đã kiểm chứng (Core 1.932 tổng/0 failure/0 error/14 opt-in skip =1.918 thực thi PASS).
Đã bổ sung API upload/download ở A6.1 (focused64/64 PASS; Core1.941 thực thi PASS/14 opt-in skip),
link hydration và CORS/expose filename đã bổ sung ở A6.2 (focused65/65 PASS,
gồm2 test Core HTTP loopback thật; full Core snapshot mới1.952 thực thi PASS/14 opt-in skip,
0 failure/0 error; fixture đã sạch và các JVM test đã dừng).
Đã bổ sung A6.3 watchdog đóng nguồn đọc thật, giữ permit đến khi I/O thoát;
native HTTP kiểm stalled socket/reset và blocked abort;17 test mới và full Core
1.969 thực thi PASS/14 opt-in skip,0 failure/error. Fixture sạch, JVM test đã dừng.
Gateway dev/prod có giới hạn
riêng và dev `nginx -t` PASS; chưa chốt HTTP gateway deployment mới hoặc private R2/ClamAV thật;
ngân sách storage BOUND thực tế vẫn là gate vận hành riêng. Không bật attachment/worker.
Đã nối runtime/Compose ở A6.4: scanner profile opt-in, private scan network, cấu hình
fail-closed và health chữ ký48h (chủ dự án duyệt03/10; kiểm chứng mới ghi ledger).
Core3GiB/scanner4GiB là budget nguồn, chưa đo runtime. Readiness attachment riêng của
Core và private R2/ClamAV engine thật còn cần kiểm chứng; full Core snapshot mới
1.973 thực thi PASS/14 opt-in skip,0 failure/error. Cleanup fixture0, JVM test đã thoát.

## 1. Mục tiêu và phạm vi

Cho người dùng trao đổi ảnh/tài liệu trong chat trang trại, hội thoại hỗ trợ và
ticket; có upload, đọc/tải, retry và cleanup an toàn để FE tích hợp. Sau đó tái
sử dụng nền attachment cho [kiểm chứng tiêm phòng](2026-10-02-vaccination-verification-design.md).

- Module nội bộ Core, PostgreSQL + R2 private hiện có; không tạo email/file
  microservice, message broker hoặc đưa file vào AI Agent.
- V1: JPEG, PNG và PDF. Không nhận HTML, SVG, executable, archive, Office hoặc
  video. Bổ sung định dạng khác phải có nhu cầu và validation phù hợp.
- Chat text hiện có tiếp tục hoạt động; attachment không bắt buộc.
- Hỗ trợ tin chỉ có file trong conversation/ticket đã tồn tại. Giữ yêu cầu text
  hiện tại khi mở support conversation/ticket; có thể đính kèm file vào chính
  message mở đầu qua upload draft, không buộc tạo thêm một tin nhắn giả.
- Không sửa realtime/presence, auth, metering AI hay policy thương mại.

## 2. Bằng chứng từ source và lựa chọn kiến trúc

Source tham chiếu tại thời điểm thiết kế:

- `FarmChatDtos.MessageRequest`, `SupportConversationDtos.Content` và
  `SupportTicketWorkflowDtos.Reply` hiện chỉ có `content` bắt buộc.
- Chat trang trại đọc theo participant membership; support conversation/ticket
  đọc theo người mở/tạo và đường admin. Cùng farm không đủ quyền đọc tất cả chat.
- Các service gửi tin hiện có receipt/replay, khóa parent và transaction để cấp
  sequence; không gọi mạng trong transaction đó.
- `CloudflareR2DiagnosisImageStorage` chỉ nhận namespace/media type của diagnosis;
  không sử dụng adapter/cleanup đó để lưu/xóa attachment tùy ý.
- `R2Properties` mô tả private bucket; source không chứng minh cấu hình bucket
  triển khai thực tế đã tắt public access. Đó là gate vận hành cần kiểm tra.

Các cách đã cân nhắc:

| Cách | Quyết định |
| --- | --- |
| Lưu file vào DB/base64 trong message | Không chọn: tăng kích thước payload/backup và khó retry riêng |
| Upload trực tiếp R2 bằng signed URL | Chưa chọn v1: cần thêm finalize, kiểm tra content và upload-size boundary tại storage |
| Upload qua Core, R2 private, metadata PostgreSQL | Chọn: tái sử dụng auth/guard, có một validation boundary kiểm chứng được |

Tạo adapter attachment riêng dùng cấu hình/S3 client theo lifecycle hiện có.
Không mở rộng regex diagnosis hoặc refactor toàn bộ storage chỉ để tái sử dụng.

## 3. Quyền theo ngữ cảnh

Server xác định farm, actor và quyền từ parent; không tin UUID do client gửi.
Tenant endpoint vẫn tuân thủ `X-Farm-Id`/guard hiện có; admin không được dùng
tenant header để tự nâng quyền. Kiểm tra lại khi tạo intent, upload, bind,
poll và download, kể cả trước replay.

| Purpose | Parent | Người được thao tác |
| --- | --- | --- |
| `FARM_CHAT_MESSAGE` | Farm chat conversation | Participant ACTIVE có quyền hiện hành; không mặc định mọi owner trong farm |
| `SUPPORT_CONVERSATION_MESSAGE` | Support conversation | Chính người mở còn quyền tenant; SUPER_ADMIN qua API admin hiện hành |
| `SUPPORT_TICKET_MESSAGE` | Support ticket | Chính người tạo còn quyền tenant; SUPER_ADMIN, theo trạng thái ticket hiện hành |
| `SUPPORT_CONVERSATION_CREATE` / `SUPPORT_TICKET_CREATE` | Draft do server cấp | Người tạo draft ACTIVE, cùng farm; chỉ được tiêu thụ ở đúng create command |
| `VACCINATION_EVIDENCE` | Hồ sơ/đợt kiểm chứng tiêm | Đăng ký ở lát cắt tiêm phòng sau; chưa mở một purpose không có authorizer |

- SUPER_ADMIN chỉ đọc file support mà quyền support cho phép; không được đọc
  farm chat hoặc bằng chứng chăn nuôi nhờ biết attachment ID.
- Intent chưa bind: chỉ uploader được poll/xem metadata, không thể chia sẻ URL.
- File đã bind: quyền download kế thừa **resource thực sự chứa file**, không chỉ
  `farm_id`. Worker nghỉ việc hoặc bị thu hồi quyền không tiếp tục tải bằng ID cũ.
- Attachment bị từ chối/hết hạn/chờ scan không thể tải hoặc gắn vào message.
- File không được tái sử dụng sang conversation, purpose, người gửi hay farm khác.
  Cùng một attachment chỉ bind một resource; retry cùng resource là idempotent.

## 4. Contract dự kiến

Base `/api/v1`. Endpoint metadata trả `ApiResponse<T>`; lỗi theo
`GlobalExceptionHandler`. Binary download là ngoại lệ có tài liệu riêng,
không bọc byte/base64 vào JSON.

| Method/route | Input/output chính |
| --- | --- |
| POST `/attachments/uploads` | JSON `purpose`, `parentId` hoặc `draftId`, `fileName`, `declaredMediaType`, `expectedBytes`; tenant header khi cần; `Idempotency-Key`. Trả 201: `id`, `state`, `expiresAt`, `uploadPath`, `statusPath` |
| PUT `/attachments/{id}/content` | Một binary body, không multipart/base64; media type đã khai báo. Trả 202 khi đã lưu và cần xử lý, 200 khi replay upload đã hoàn tất; kiểm tra bytes/hash thực |
| GET `/attachments/{id}` | Uploader đọc trạng thái chưa bind; resource reader đọc metadata sau bind; không trả object key/hash nội bộ |
| GET `/attachments/{id}/content` | Chỉ file `BOUND`, sau auth resource; streamed download, `Content-Disposition: attachment`, `nosniff`, `no-store` |
| DELETE `/attachments/{id}` | Uploader hủy file chưa bind; không xóa file trong tin nhắn bất biến. Trả 200 với trạng thái cleanup; không khẳng định R2 đã xóa nếu còn retry |
| POST `/attachment-drafts` | Purpose create support + tenant scope + key; cấp draft UUID của actor. Không có draft farm chat chung hoặc anonymous upload |

Mọi endpoint mới có JWT, body/byte limit, throttling IP + actor và bounded
concurrency. Không nhận URL, bucket, object key, actor ID hoặc trạng thái server
từ client. Unknown purpose/parent mismatch bị từ chối trước upload.

Message/reply request thêm `attachmentIds` optional, mặc định `[]`; `content`
giữ tên/type cũ nhưng có thể vắng ở **send/reply** nếu có ít nhất một file READY.
Create support vẫn có text hợp lệ và có thể gửi `attachmentDraftId` +
`attachmentIds`. Farm chat create không có initial message thì tạo conversation
trước, upload rồi gửi; không tự tạo message mở đầu rỗng.

Response message thêm `attachments: []`, metadata gồm `id`, tên file đã xử lý
an toàn, media type được server xác minh, `sizeBytes`, `state`, `downloadPath`.
`content` của tin chỉ-file chuẩn hóa thành `""`; FE cũ vẫn nhận string, không null.
Không đổi sequence, actor hay timestamp hiện có.

Fingerprint receipt gồm content chuẩn hóa + danh sách attachment ID có thứ tự.
Đổi content/ID/thứ tự với cùng key trả 409. Khi attachmentIds rỗng, giữ canonical
payload/fingerprint text-only hiện hành; không thêm field rỗng vào hash cũ.
Receipt đã lưu vẫn replay bằng payload cũ qua nhánh tương thích nếu cần;
migration không làm receipt cũ thành có attachment.

Create có draft được khóa và tiêu thụ cùng transaction tạo parent/message,
bind attachment và receipt; rollback không làm mất file READY trong draft.

Tương thích ticket: source cũ chỉ lưu text mở đầu ở `support_tickets.content`,
không có row message mở đầu. Create **có file** vật thể hóa đúng text đó thành
message `OPENING`, sequence `0`, không tăng version ticket hoặc dịch sequence
reply cũ. Create text-only và lịch sử cũ không bị bổ sung message/backfill giả.
`Detail.attachments` chỉ chứa file của opening; message paging có opening này
nếu hiện hữu. Opening và reply có scope key riêng, nên dùng lại key create cho
reply không trả nhầm opening. Các response Detail của workflow giữ opening files.

Lỗi dự kiến: 400 `INVALID_INPUT`; 401/403/404 theo auth và che foreign resource;
409 `CONFLICT` hoặc `ATTACHMENT_NOT_READY`; 413 `PAYLOAD_TOO_LARGE`;
415 `UNSUPPORTED_MEDIA_TYPE`; 429 `TOO_MANY_REQUESTS`; 503 `SERVICE_UNAVAILABLE`.
Các ErrorCode attachment mới sẽ được định nghĩa cùng OpenAPI khi triển khai.

## 5. Dữ liệu, lifecycle và failure semantics

Metadata attachment lưu: UUID, uploader, farm server-derived, purpose/parent
hoặc draft binding, sanitized filename, expected/actual bytes, verified media
type, digest server tính, trạng thái, lease/expiry/version và UTC audit times.
Không lưu byte file trong DB. Link tới message dùng FK/unique/composite tenant
binding tương ứng từng domain; không dùng một `resourceId` tự do thiếu validation.

```text
PENDING_UPLOAD -> UPLOADING -> QUARANTINED -> READY -> BOUND
         |             |           |
         +-------------+-----------+-> REJECTED / EXPIRED / CANCELLED
                                         -> DELETE_PENDING -> DELETED
```

- Commit intent/manifest và reservation dung lượng **trước** PUT R2. DB không
  ghi được intent thì không upload. Object key là UUID server-owned, immutable.
- Một intent chỉ có một writer đang có lease. Không overwrite object đã upload;
  conflicting bytes/hash trả 409, không biến file đang scan/bound thành file khác.
- Upload stream giới hạn thực, không giữ nguyên file trong RAM. Nếu cần spool
  validation thì dùng temp riêng có giới hạn và cleanup trong `finally`.
- R2 PUT thành công nhưng DB finalize lỗi: giữ manifest đã commit. Recovery HEAD
  đúng key/version, kiểm chứng digest/size, rồi scan hoặc delete; không blind PUT
  lại khi số phận upload chưa rõ.
- Worker không xóa key khi writer cũ vẫn còn quyền hoàn tất PUT. Trước reap phải
  fence upload, qua bounded I/O deadline + grace và reconcile object. Không coi
  lease hết hạn đơn thuần là bằng chứng object sẽ không xuất hiện muộn.
- Scan async có lease/batch/timeout; process restart không mất việc đang chờ.
  Chỉ file đã đạt validation và scan policy được chuyển READY.
- Bind lấy lock theo thứ tự thống nhất: farm -> parent/draft -> attachment IDs
  đã sort -> domain rows/receipt. Kiểm tra bytes/expiry/owner/scope trong cùng
  transaction. Bind và cleanup tranh chấp thì chỉ một bên được commit.
- Không giữ transaction DB khi gọi R2 hoặc scanner. Không dùng `@Async` fire-and-
  forget làm nguồn sự thật cho scan hoặc cleanup.
- Cleanup có row bền vững, retry/backoff, không vứt task vì quá số lần thử.
  DELETE timeout không giải phóng dung lượng hoặc đánh dấu DELETED khi chưa
  xác nhận absent. Chỉ xử lý namespace attachment của intent đã ghi, không list/
  delete cả bucket hay đụng ảnh diagnosis.
- Metadata/tombstone và receipt tồn tại đủ để retry không hồi sinh intent đã
  hết hạn. Đề xuất tombstone 30 ngày; không tự GC receipt/tombstone trước chuỗi
  retry của client; cần policy riêng nếu FE queue lâu hơn.

## 6. Validation, PDF và giới hạn đề xuất

Các số dưới đây là **baseline kỹ thuật đã duyệt**, không quota thương mại:

| Giới hạn | Giá trị ban đầu |
| --- | --- |
| Attachment mỗi message/create | 5 file khác ID, tổng tối đa 20 MiB |
| JPEG/PNG | 5 MiB/file, tối đa 20 triệu pixel, chỉ ảnh tĩnh |
| PDF | 10 MiB/file; không encrypted, embedded file, JavaScript hoặc launch action |
| Upload intent/draft chưa bind | 24 giờ; offline quá hạn tạo intent mới, không tự gửi lại message bằng key mới |
| Uploader chưa bind | Tối đa 20 intent và 100 MiB đang reserve/lưu |
| Farm chưa bind | Tối đa 100 intent và 500 MiB đang reserve/lưu |
| Rate kỹ thuật ban đầu | Tạo intent 20/phút, upload 10/phút, download 60/phút, status 120/phút; cả IP + actor |
| I/O concurrency | 2 upload/actor, 4 upload/Core instance; 2 download/actor, 8 download/Core instance |
| Xử lý file | 2 job/Core instance; parse tối đa 5 giây, scan tối đa 30 giây/job |
| PDF structural budget | Tối đa 200 trang; parser có trần bộ nhớ/decompression, không chỉ giới hạn số trang |

Kiểm tra extension allowlist, media type, signature **và parse nội dung**; không
tin Content-Length/EXIF hoặc tên file. Reject truncated/polyglot/trailing data
không phù hợp định dạng, vượt pixel/decompression/parse-time budget. Ảnh preview
nếu có là derivative đã decode/re-encode; không dùng decoder ảnh AI cho file
PDF/chat. Original được giữ private để phục vụ bằng chứng, không render inline.

Đề xuất `AttachmentScanner` adapter với ClamAV qua mạng nội bộ làm scanner đầu
tiên. Không gửi file người dùng lên dịch vụ scan công khai. Cả JPEG/PNG/PDF phải
qua bounded parser và scanner; PDF thêm structural policy. Scanner không cấu
hình, signature database cũ hơn 48 giờ, timeout hoặc lỗi: file vẫn QUARANTINED,
không READY. Các timeout/độ mới signature ở đây là baseline kỹ thuật đã duyệt.
Scan không chứng nhận file tuyệt đối an toàn; download-only là lớp bảo vệ thêm.
Lát triển khai phải chọn parser và cơ chế cưỡng chế budget CPU/bộ nhớ phù hợp;
timeout Future đơn thuần không chứng minh parser đã dừng. Không tắt scan âm thầm
để test xanh.

Ngân sách tổng file BOUND cần operator đặt theo dung lượng R2/deployment trước
activation; không suy từ `features`/`limits` hoặc quota AI. Cần counter reserve +
stored bao gồm QUARANTINED/DELETE_PENDING và enforce atomically để không bypass
bằng nhiều request song song. Không tự xóa file BOUND khi hết ngân sách hoặc
ticket đóng; từ chối upload mới và báo vận hành. Retention file nghiệp vụ là quyết
định riêng, không dùng TTL temp để xóa chứng cứ.

## 7. Vận hành và rollout

- Xác minh private bucket ở runtime. Nếu bucket hiện có public, dùng bucket
  attachment private khác; không thay policy/xóa public objects ngoài phạm vi.
- Dev/prod cần mapping attachment config, body limits trước authentication/body
  parsing, upload/download timeout, scanner và private networking. Không tăng
  giới hạn của auth, PayOS hoặc diagnosis để nhận attachment.
- R2/scanner không sẵn sàng thì chức năng attachment trả trạng thái/lỗi rõ ràng;
  chat text vẫn hoạt động. Activation attachment phải có probe scanner thật và thử file
  vô hại/EICAR giả lập trong fixture được kiểm soát; không thử trên dữ liệu thật.
- Log/metric chỉ tổng hợp reason/purpose/bytes/cleanup lag. Không log byte,
  filename nhạy cảm, object key, URL/token hay nội dung chat.
- File download kiểm quyền qua Core, không trả permanent/public/signed URL cho FE.
  Không cache proxy/CDN file private. Cần kiểm chứng revocation trước request tải
  tiếp theo; không hứa ngắt byte đã truyền trong một response đang chạy.
- Download watchdog mặc định120s (cấu hình dương<=120s); socket inactivity tối đa20s
  khi attachment enabled, giữ timeout dương nhỏ hơn và không dùng upload-read timeout
  dài hơn. Giới hạn này áp dụng chung connector; attachment disabled không đổi connector.
  Permit chỉ trả khi stream/watchdog/servlet I/O thật sự thoát, không hứa tổng response<=120s.
  Gateway raw binary không buffer/cache; metadata16KiB, raw10MiB và idle20s riêng,
  proxy read150s dành headroom cleanup. Scanner/provider thật và gateway HTTP parity
  vẫn phải qua gate runtime trước activation.
- Không có API xóa message/file BOUND mới trong phạm vi này. Nếu có yêu cầu xóa
  pháp lý/vận hành, thiết kế tombstone/audit/retention riêng rồi duyệt.

## 8. Kiểm chứng và bàn giao

Backend phải kiểm chứng:

1. BOLA cross-farm/cross-conversation, worker khác/opener khác, owner không phải
   participant, SUPER_ADMIN không đọc farm chat, user/membership/farm bị disable.
2. MIME giả, double extension, SVG/polyglot, oversized/chunked upload, pixel bomb,
   encrypted/active PDF, malware fixture, parser/scan timeout; không READY nhầm.
3. Replay upload/send/create, payload conflict; concurrent bind, reserve cuối,
   scanner retry, cleanup-vs-bind và PUT hoàn tất muộn sau crash/lease expiry.
4. DB lỗi trước PUT; R2 thành công rồi DB lỗi; đồng thời finalize và DELETE lỗi:
   vẫn còn manifest để retry, không mất bằng chứng hoặc release quota sai.
5. Atomic message/sequence/receipt/link + rollback; text-only migration/replay;
   file-only reply và file trong message mở đầu; trạng thái ticket không bị bypass.
6. R2 private/ClamAV opt-in trên fixture riêng, streaming memory bounded; cleanup
   chính xác key/schema/Redis fixture và đóng worker sau test.
7. OpenAPI canonical/runtime, body limits direct Core và gateway, dev/prod Compose
   cùng các regression chat/support/sync/diagnosis hiện có.

FE/mobile cần nghiệm thu riêng: picker/camera, progress/cancel, poll scan, preview/
download, lost-response retry, revoked access, expired draft và reconnect queue.
Chưa hứa offline chat nếu client hiện chưa triển khai queue; backend hỗ trợ retry
an toàn, không tự thêm chat command vào SyncPushWorker trong lát cắt này.

## 9. Gate review

Review đặc biệt: ngưỡng mục 6; scanner nội bộ và fail-closed cho mọi định dạng; attachment trong
tin mở đầu; binary download exception; ngân sách BOUND/retention là gate activation.
Kế hoạch triển khai: [shared attachments](../plans/2026-10-02-shared-attachments-implementation.md).
Không thay canonical OpenAPI như thể route đã tồn tại, không commit/push hoặc
deploy bằng việc viết spec/plan. Gate runtime vẫn cần bằng chứng kiểm thử riêng.

Nguồn chính thức tham khảo 02/10/2026: [OWASP File Upload Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html).
OWASP khuyến nghị nhiều lớp validation/auth/storage/limits; không bảo đảm magic
bytes hoặc antivirus đơn lẻ làm file an toàn.
