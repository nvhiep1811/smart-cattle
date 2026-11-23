# Delegated approval — vận hành và rollback

Mặc định tắt; không bật production bằng việc thêm ví dụ cấu hình.
Contract/handoff: [delegated-proposals-handoff.md](../api/delegated-proposals-handoff.md).

## Điều kiện bật

- Binary hiểu V109; Flyway additive được kiểm tra trên DB test/backup trước rollout.
  Không rollback migration bằng xóa bảng/cột; không chạy writer cũ/mới lẫn nhau.
- `APP_AGENT_ACTIONS_ENABLED` và nguồn liên quan vẫn theo policy hiện có. MCP còn
  cần operator allowlist, client `mcp.propose`, consent/grant và quyền hiện tại.
- `HUMAN_APPROVAL_ENABLED=true`, `HUMAN_APPROVAL_ORIGIN=https://<canonical-host>`;
  `DELEGATED_PROPOSALS_CREATION_ENABLED` và `DELEGATED_PROPOSALS_DECISIONS_ENABLED`
  chỉ bật sau khi TLS/session/CSRF/source isolation được xác minh ở môi trường đích.
- Redis phải khả dụng; throttle fail closed. Kiểm tra NTP, DNS, tài khoản Owner,
  cấu hình trusted proxy IP hiện có. Không tin `Forwarded` để biến HTTP thành HTTPS.

## TLS không phụ thuộc OAuth

Human-only không cần bật MCP, OAuth issuer, signing key hoặc client. Core phải thực
sự nhận HTTPS. Có hai topology khác nhau, không trộn lẫn:

1. MCP đã được duyệt bật: connector TLS bổ sung hiện có ở 8443 giữ REST 8080.
   Dùng `mcp-operator.yaml.example`, cùng canonical origin cho hai luồng human.
2. MCP OFF: có thể dùng **native primary server SSL** của Boot như ví dụ
   `infrastructure/mcp/human-approval-operator.yaml.example`. Đây không phải bản
   drop-in cho Compose mặc định: khi primary port chuyển sang HTTPS 8443, phải
   đổi REST upstream/probes/healthcheck và trust CA tương ứng, hoặc dùng một
   connector HTTPS bổ sung do operator cung cấp đã được kiểm chứng. Không bật MCP
   chỉ để lấy connector; không gửi REST/plain HTTP vào cổng TLS.

Nginx mặc định chặn HTTP native login/logout/delegated/MCP bằng 426. Opt-in TLS
virtual host proxy HTTPS→HTTPS, kiểm tra CA/SNI upstream và giữ Host gồm port,
Origin gốc. Native form tối đa 8 KiB. `server.forward-headers-strategy=NONE`;
không `ForwardedHeaderFilter`/`RemoteIpValve`, không trust scheme từ proxy.
Thay leaf/chain/key và upstream CA giả trong mẫu bằng cấu hình operator riêng.
Không log URL/query, cookie, body, token hay payload đề xuất; TLS access log tắt.

Phiên dùng tên tương thích `SMARTCATTLE_MCP_SESSION`, Secure/HttpOnly/SameSite=Lax,
idle và absolute TTL tối đa 15 phút; logout-all/token-version vô hiệu phiên.
Đăng nhập xoay session, mọi quyết định cần CSRF và current Owner. Link UUID không
phải credential. Không dùng app JWT hoặc OAuth bearer để xác thực trang human.

## Drain, tắt và rollback

1. Tắt **creation** trước; giữ quyết định/nguồn/human ON nếu muốn xử lý pending.
   Quan sát queue/cap và lỗi 409/429/503; không vô hiệu grant chỉ để dọn queue.
2. Xử lý pending bằng Owner hoặc để hết hạn gốc; Worker có thể rút nếu nguồn còn
   hiệu lực. `CONFIRMED_PENDING_EXECUTION` chỉ retry bởi Owner đã gắn, không chọn
   Owner khác/đổi requester/đổi grant hay gia hạn TTL bằng SQL.
3. Tắt decisions rồi đóng ingress khi drain xong. Các flag không tự thực thi/hủy
   pending, không hoàn tác bản ghi đã thành công. Giữ audit và idempotency receipts.
4. Rollback sang **aware binary** đã tương thích V109: giữ dữ liệu, tắt tạo, kiểm
   chứng lại đọc/replay/expiry; không đảo migration.
5. Trước **unaware-binary rollback**, chặn **toàn bộ Agent và MCP write entry points**
   ở ingress và application kill switches trên mọi instance, kể cả background/
   internal writers. Dừng writer mới rồi mới thay binary; không mixed-version
   writers. Binary cũ có thể bỏ qua approval_mode; không coi tắt delegated flags
   là đủ. Nếu không chứng minh được writer đã ngừng, không rollback binary cũ.

## Kiểm chứng

- Unit/integration: role/farm/source/client/grant revoke, token-version, quota/BYOK
  revoke, deferred DB invariants, decision/withdraw races, retry/expiry, body caps.
- `python tools/ci/backend_gates.py provider-free` (fake provider, dữ liệu giả).
- `python infrastructure/nginx/tests/gateway_smoke.py` và
  `python -m unittest infrastructure.nginx.tests.mcp_tls_smoke.McpTlsGateway` dùng fixture riêng/cache image.
- Đúng JAR vừa package, Java 21: MCP OFF + human ON không OAuth secrets; TLS/CSRF,
  secure cookie, bearer denial, flag OFF và MCP ON regression. Startup smoke không
  thay thế domain E2E/concurrency tests.
- FE/mobile thật, live provider, secret rotation, deployment certificates và bật
  backup production là gate riêng; không được suy ra từ provider-free tests.

Không tự bật provider/email/thanh toán thật hay ghi DB dev/prod trong các lệnh này.
