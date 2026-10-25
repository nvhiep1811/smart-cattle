# MCP session, Apps và điều hướng phê duyệt

Ngày cập nhật: 18/10/2026. Đây là phần mở rộng tùy chọn của [MCP/Gateway](ai-gateway-mcp-handoff.md), không thay thế đăng nhập hoặc phân quyền SmartCattle.

## Contract

- Endpoint `/api/v1/mcp` giữ nguyên. Mặc định vẫn stateless; session mode dùng native Streamable HTTP, không mở endpoint SSE cũ.
- Session mode trả header `MCP-Session-Id` khi initialize. Client gửi lại header cùng OAuth bearer và revision đã negotiate trên các POST/GET/DELETE tiếp theo. ID không phải credential. Session lạ, sai node hoặc sai binding trả 404; initialize lại thay vì đoán ID.
- Binding bất biến gồm grant, user, farm, OAuth client, scopes và token version. Mỗi request/reply vẫn kiểm quyền hiện tại. Deadline không gia hạn theo activity hoặc token mới: lấy sớm nhất của token gốc, grant và TTL cấu hình.
- CORS chỉ cho origin operator đăng ký; expose session header và cho DELETE trong session mode, không cho browser credentials. GET/DELETE không nhận body; POST giữ giới hạn 64 KiB.
- Read/propose/status hiện có không đổi nghiệp vụ, quota hoặc quyền. MCP không gọi LLM và không trừ inference quota.

## UI và URL navigation

Khi Apps bật, server công bố extension `io.modelcontextprotocol/ui`, MIME `text/html;profile=mcp-app`, resource `ui://smartcattle/proposal.html` và `_meta.ui.resourceUri` trên các proposal/status tools. HTML đóng gói không nhúng tenant, bearer, secret, tài nguyên CDN hoặc login page.

View chỉ hiển thị projection đã lọc, kiểm tra trạng thái bằng `proposal.get_status` và yêu cầu host mở canonical `approvalUrl`. Các trạng thái hiển thị không thay thế kiểm quyền/expiry của backend. Host phải sandbox view; không tắt CSP/anti-framing của trang đăng nhập và duyệt Core.

Tool tùy chọn `proposal.open_approval` chỉ nhận `{ "proposalId": "<UUID>" }`, cần `mcp.propose` và quyền đọc proposal gốc. Nếu client có URL-mode elicitation và proposal còn pending, server yêu cầu mở link Core. Form-only/không hỗ trợ/bận/timeout vẫn trả link/status. Client Accept, Decline, Cancel hoặc notification **không** approve, reject hay execute.

SELF vẫn cần đúng người khởi tạo. OWNER vẫn cần Owner cùng trại, đăng nhập phiên SmartCattle riêng và CSRF. Không gửi cookie/JWT/key qua host hoặc query string. Sau quyết định thật, poll `proposal.get_status`; mất ACK không được tạo proposal mới để thực thi lại.

## Cấu hình và giới hạn

Trong cấu hình operator được bảo vệ, dưới `app.mcp`:

```yaml
session:
  enabled: false
  max-sessions: 64
  max-streams: 128
  absolute-ttl: PT5M
  idle-timeout: PT30S
ui:
  enabled: false
  url-navigation-enabled: false
```

Hai UI flag yêu cầu session mode; cấu hình không tương thích bị từ chối khi startup. Apps và URL navigation bật độc lập. Không cần đổi `.env` để dùng fixture. Mỗi session tối đa bốn request HTTP đang xử lý, chỉ một GET listening stream; toàn node tối đa bốn URL popup chờ, timeout 10 giây. Khi đã lấy slot popup, tác vụ nhả slot HTTP để native reply không bị chính các popup chặn. Slot chờ popup riêng vẫn hữu hạn; không bỏ authentication, binding hoặc body limit. Quá tải từ chối hoặc trả link fallback, không thực thi ngầm.

Chỉ hỗ trợ **một node sở hữu MCP session**. REST có thể scale riêng; nếu dùng nhiều MCP node phải có affinity thực cho initialize và mọi request sau đó. Redis hiện có không chia sẻ native protocol session. Mất node/GET stream yêu cầu reinitialize; proposal/link/receipt bền vững không bị xóa. Không công bố transparent failover hoặc durable SSE resume.

Registry đóng quyền/stream ngay khi phát hiện expiry/revocation; job kiểm lại mỗi 5 giây. Client HTTP tiếp theo bị chặn ngay theo kiểm quyền hiện tại. Native provider thu hồi slot riêng theo idle scheduler; sau registry-only closure, slot native có thể còn chiếm tối đa khoảng hai chu kỳ idle. Đây là giới hạn hữu hạn, không phải giữ session có quyền sử dụng. DELETE bình thường giải phóng slot native ngay.

## Rollout / rollback

1. Giữ nguyên binary đã hiểu command/V110, khóa OAuth/TLS và allowlist. Kiểm chứng stateless trước.
2. Trên môi trường kiểm thử, bật session rồi kiểm initialize/GET/reply/DELETE, expiry/revocation, wrong-node và reconnect. Định tuyến `/mcp` vào đúng owning node.
3. Bật Apps/URL từng flag sau khi client hỗ trợ đã kiểm chứng. Không buộc client phải dùng view để đọc link hoặc duyệt.
4. Muốn rollback UI: tắt hai UI flag, restart/drain owning node. Muốn rollback transport: tắt session mode rồi reinitialize client stateless. Không xóa proposal, grant, receipt, audit hoặc migration. Không chuyển mode giữa chừng rồi giữ ID cũ như vẫn hợp lệ.
5. Incident quyền: tắt MCP/Write/Approval theo [runbook](../operations/ai-gateway-mcp-runbook.md), không chỉ ẩn nút.

## Bằng chứng và phần chưa nghiệm thu

Đã kiểm chứng trên SDK core/JSON 2.1.0 stable + Spring WebMVC transport 2.0.1; Boot 4.1.1 và Spring AI/provider adapters 2.0.1 giữ nguyên. Regression MCP liên quan 163/163 đạt; HTTPS session + Apps 14/14 đạt sau sửa đúng link delegated OWNER. Chrome fixture thật dùng iframe opaque `sandbox="allow-scripts"`: initialize, render, open-link và status refresh đạt, không lỗi console hoặc network ngoài loopback. Node bridge behavior tests 10/10 đạt, gồm execution đã hết hạn và receipt đã thực thi; Chrome cũng xác nhận nhãn hết hạn đúng. Các lượt có giao nhau, không cộng thành tổng.

Lifecycle/fix gate đã đạt **39/39**, không lỗi/skip, gồm: native SELF/OWNER browser+CSRF+duplicate decision, ba URL popup đồng thời với GET không làm đói reply, SSE đóng khi revoke hoặc bearer hết hạn, deadline không trượt, shutdown/disconnect, duplicate/unknown session, CORS và native capacity fill/delete/idle reclaim. Malformed-body logging fixture thêm sau đó đạt riêng **1/1**; SDK mapper trả lỗi parse tổng quát, không lộ marker hoặc ID ở fixture. Đây là characterization đạt, không phải một bug RED→GREEN được dựng lên. Hai namespace native SDK/Spring transport đều tắt logging; audit an toàn vẫn hoạt động.

### Gate cuối nhóm D — 18/10/2026

Đã chốt phần BE của roadmap trên snapshot nguồn cuối, không phải quyền commit hoặc triển khai production.

| Kiểm chứng | Kết quả thực tế | Giới hạn |
| --- | --- | --- |
| Full Core và `package` | 495 lớp báo cáo; 3.260 ca, 3.234 thực thi đạt, 26 bỏ qua; 0 failure/error. Kết thúc 16:15:06 +07, thời gian 33:07 | Không lọc tên test; Redis throttle dùng test Redis thật. Các ca opt-in được liệt kê bên dưới |
| Đúng Core JAR trên Java 21 | Cả bốn chế độ đạt: MCP OFF, stateless, session/Apps/URL và BYOK/Hybrid | Cấu hình/khóa giả, schema test riêng; kiểm startup/TLS/metadata/CSRF/denial, không thay thế toàn bộ protocol tests |
| Core ↔ FastAPI và classifier JAR | 2/2 đạt, 0 lỗi/skip; kết thúc 16:21:23 +07 | FastAPI local cố ý không nạp model để kiểm `MODEL_NOT_READY`; classifier thật xử lý PNG/JPEG/PDF và kiểm giới hạn dependency |
| AI service | 85/85; lean runtime 4/4; smoke ONNX thật qua loopback đạt | Không gọi LLM vendor |
| Kiến trúc, CI runner, Compose | Lần lượt 10/10, 23/23, 4/4 đạt | Kiểm ranh giới source, runner cô lập và contract cấu hình |
| Gateway dev/prod và TLS | Lần lượt 22/22 và 14/14 đạt | Container/khóa fixture riêng, không phải public ingress của operator |
| Backup provider-free | 41/41 đạt | Không kích hoạt lịch backup hoặc remote retention production |

Core JAR SHA256: `8aaf67cfa6afc0bcfb32036455df84a206ea0067157481a8539e7ce2e6bbbcec`.
Classifier SHA256: `081d3c091b72c31108ae7ed378eabfbbda94f8eaccaac3f63addaeec18c81983`.
Hai artifact giữ nguyên hash suốt gate; HTML/JS trong JAR khớp source cuối. Compiler dùng release 21; kiểm runtime Java 21 bằng chính JAR này, không dùng JAR cũ trong image. Sau full gate, 1.388 file Core trong snapshot được đối chiếu byte với checkout; 22 file source/lock AI cũng khớp. Không có `.env` trong snapshot.

26 ca bỏ qua gồm: workload 1; provider E2E 2; attachment gateway 2, scanner 3 và R2 4; scope live 1; Gemini live 6; FastAPI wire 1; classifier artifact 1; demo seed 1; restore-tool fixture 2; Sync benchmark 2. Hai ca wire/classifier đã chạy riêng sau package như bảng trên; không sửa số skip của lượt full hoặc cộng các lượt có giao nhau. Không phải tất cả ca bỏ qua đều là test live. Chưa đo coverage phần trăm hoặc chạy một CVE scanner được cấu hình cho snapshot này.

Review độc lập cuối phát hiện một P2 về ba URL popup giữ hết HTTP slot; đã có native HTTPS RED → GREEN và hồi quy full đạt. Nhãn trạng thái execution hết hạn cũng được kiểm bằng Node/Chrome. Không có quyết định duyệt bằng MCP hoặc client Accept. Fixture/container/key do gate tạo đã dọn; schema test mồ côi từ lượt bị ngắt cũng đã xóa đúng phạm vi. Giữ nguyên test services, cấu hình local và dữ liệu khác.

Chưa nghiệm thu mọi phiên bản ChatGPT/Claude/Cursor, live provider, production topology hoặc FE/mobile thật. Những phần đó cần kiểm thử trên client/cấu hình thực, không sửa BE để bỏ bảo vệ. Vấn đề cấu hình attachment của Docker dev được người dùng hoãn riêng; gate này không xác nhận Docker dev đã healthy.

Điều kiện tái hiện: dùng checkout/snapshot nguồn không có `.env` ở root hoặc Core, cùng PostgreSQL/Redis test riêng và môi trường đã scrub. Chỉ đặt `spring.config.import=` rỗng không đủ ngăn một tài liệu YAML khác khai báo import. Runner CI kiểm tra sự tồn tại và từ chối checkout có `.env`; không đọc, di chuyển hoặc xóa file cấu hình local để vượt gate. Giữ nguyên source/config sản phẩm khi tạo snapshot test.

## Checklist tích hợp client/FE

- Hoàn tất OAuth bằng client/redirect URI thực, PKCE S256 và consent đúng farm; kiểm tra thiếu scope hoặc thu hồi quyền bị từ chối.
- Giữ bearer/session header/revision khi reconnect. Sai node hoặc session hết hạn phải initialize lại, không tạo lại proposal chỉ vì mất kết nối.
- Trên host có Apps, kiểm tra nội dung và nút mở trang Core; trên host không có Apps, kiểm tra link/status fallback vẫn dùng được.
- Với URL elicitation, thử Accept/Decline/Cancel và timeout: không trường hợp nào được tự chuyển proposal sang đã duyệt hoặc đã thực thi.
- Mở link bằng trình duyệt/mobile thực: đăng nhập Core riêng, đúng SELF hoặc Owner cùng farm, CSRF và trạng thái hết hạn. Không đưa bearer/cookie vào URL hoặc iframe trang duyệt.
- Sau quyết định, refresh status và thử mất ACK/gửi lại cùng yêu cầu: chỉ một tác động nghiệp vụ. Kiểm tra receipt đã thực thi vẫn hiển thị đúng sau TTL gốc.

Checklist này chưa được đánh dấu đạt cho client/FE thật. Không cần thay quota, bật production hoặc nới CSP để thực hiện các ca tích hợp.

Chuẩn tham chiếu: [MCP Apps 2026-01-26](https://github.com/modelcontextprotocol/ext-apps/blob/main/specification/2026-01-26/apps.mdx), [MCP URL elicitation](https://modelcontextprotocol.io/specification/2025-11-25/client/elicitation), [Java SDK 2.1.0](https://github.com/modelcontextprotocol/java-sdk/releases/tag/v2.1.0).
