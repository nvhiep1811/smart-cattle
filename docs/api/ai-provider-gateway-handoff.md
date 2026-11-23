# Multi-provider AI Gateway — cấu hình và giới hạn

## Phạm vi

Gateway dùng Spring AI 2.0.1 với bốn adapter chính thức: OpenAI, Anthropic, Google GenAI và DeepSeek. Nó chỉ suy luận intent, action draft và nội dung tư vấn; không cấp quyền, không xác nhận proposal và không ghi nghiệp vụ.

Các interface Agent và REST contract hiện có được giữ nguyên. Prompt, schema và strict decoder vẫn được giữ lại khi thay transport; domain validators, source policy, approval và quota vẫn do các service hiện hữu quyết định. Vision không thay đổi.

## Bật và quay lui

Agent luôn dùng chung Gateway/Spring AI. `AI_GATEWAY_ENABLED=false` giữ cách cấu hình mặc định bằng `GEMINI_API_KEY` và `GEMINI_MODEL`, không còn chọn transport HTTP cũ. Thiếu key không chặn khởi động Core, nhưng lời gọi AI bị từ chối trước khi dispatch. Khi bật cờ, cả ba capability phải có provider/model hợp lệ và key của provider được chọn. Không cần key của provider không dùng. Tên model phải do operator cấu hình và kiểm tra trên tài khoản provider; tài liệu này không khẳng định một model ID còn khả dụng hoặc đủ quota.

`GEMINI_REQUEST_TIMEOUT` và `GEMINI_MAX_CONCURRENT_CALLS` tiếp tục giới hạn route mặc định; `GEMINI_CONNECT_TIMEOUT` đã được bỏ khỏi cấu hình được hỗ trợ. Không tự chỉnh `.env` local. Các lớp transport cũ chỉ còn trong test source để characterization lịch sử, không nằm trong JAR production và không phải bằng chứng nghiệm thu provider hiện hành.

Các biến primary nằm trong `.env.example`: `AI_GATEWAY_INTENT_*`, `AI_GATEWAY_DRAFT_*`, `AI_GATEWAY_ADVICE_*`; key platform là `OPENAI_API_KEY`, `ANTHROPIC_API_KEY`, `GEMINI_API_KEY`, `DEEPSEEK_API_KEY`. Không có key do farm/người dùng cung cấp.

**Relay OpenAI-compatible chỉ cho dev (cần đồng đội duyệt):** `AI_GATEWAY_OPENAI_BASE_URL` (`app.ai.gateway.openai-base-url`) thay endpoint của provider `OPENAI` bằng một relay trong allowlist (hiện chỉ `coarena.ai`), ví dụ `https://coarena.ai/api/v1`. Bỏ trống thì giữ `api.openai.com`. Giá trị chỉ đến từ cấu hình operator, không bao giờ từ người dùng hay farm; khác `https`, khác host trong allowlist, có userinfo/port lạ/query thì Core dừng khởi động (`OpenAiEndpointOverride`). Các provider khác giữ endpoint của mình. Không bật ở production.

`AI_GATEWAY_FAILOVER_ENABLED=false` chỉ gọi primary. Muốn fallback, operator cấu hình thêm các phần tử trong `app.ai.gateway.routes` qua một cấu hình Spring được bảo vệ, rồi bật flag. Ví dụ cấu trúc — không phải cấu hình đã triển khai:

```yaml
app:
  ai:
    gateway:
      enabled: true
      failover-enabled: true
      overall-timeout: PT12S
      routes:
        INTENT:
          - provider: OPENAI
            model: ${AI_GATEWAY_INTENT_MODEL}
            timeout: PT8S
            max-concurrent-calls: 4
          - provider: GEMINI
            model: ${AI_GATEWAY_INTENT_FALLBACK_MODEL}
            timeout: PT8S
            max-concurrent-calls: 4
        # ACTION_DRAFT và ADVICE cũng phải được cấu hình.
```

Mỗi capability có tối đa bốn provider khác nhau; không quay vòng lại một provider hay retry ngầm trong SDK. Timeout từng route tối đa 30 giây; overall deadline tối đa 60 giây; concurrency 1–16. Model ID chỉ nhận ký tự cho phép và dài tối đa 128 ký tự. Các API endpoint là cố định của adapter, không nhận URL từ farm/model/client.

Quay lui bằng flag OFF và restart/redeploy cấu hình ứng dụng theo quy trình operator. Không có migration gateway để rollback. Tài liệu này không cấp phép thay `.env`, triển khai production hoặc tạo provider call thật.

## Lỗi, quota và dữ liệu

- Các adapter luôn tắt HTTP redirect (`followRedirects(false)` / `Redirect.NEVER`), không retry ngầm và bảo toàn tùy chọn model/token/privacy mặc định qua `defaults.mutate()` trên mọi lượt gọi. Response 3xx bị từ chối như lỗi `NETWORK` (`COMPLETE_NO_RESULT`) với 0 request sang host đích.
- 429, 5xx, timeout/network, busy, circuit open và output sai có thể thử route kế tiếp trong cùng deadline.
- Khi hết fallback hoặc lỗi không cho phép fallback trong lượt gọi route, phản hồi HTTP `503` được chuẩn hóa bản địa hóa (`vi`/`en`) không lộ body/endpoint/key: `AI_PROVIDER_RATE_LIMITED` cho route cuối gặp 429, `AI_PROVIDER_CIRCUIT_OPEN` cho route cuối bị circuit `OPEN` chặn (`NO_DISPATCH`), và `SERVICE_UNAVAILABLE` cho các nguyên nhân còn lại (kể cả khi `overall-timeout` hết trước route kế tiếp, đồng thời vẫn giữ `evidence` đã dispatch trước đó).
- Header HTTP `Retry-After` (delta seconds, kẹp `[1..300]` giây) chỉ phát khi có gợi ý hợp lệ từ 429 (`delta-seconds` hoặc `HTTP-date` tương lai chưa hết hạn) hoặc thời gian chờ còn lại `[1..30]` giây của circuit đang `OPEN` (tính theo đồng hồ breaker, không phát khi `HALF_OPEN`/đã hết hạn/thiếu trạng thái, không phát trên `SERVICE_UNAVAILABLE`, và không phát lại deadline cũ khi terminal replay).
- 401/403, key/model/config không hợp lệ, input sai và lỗi phân quyền/nghiệp vụ không được che bằng fallback.
- Một yêu cầu nghiệp vụ vẫn chỉ một admission quota `AGENT`; provider attempts được đo riêng. Replay không gọi provider lần nữa. UNKNOWN không biến thành NO_DISPATCH và không được hoàn reservation như một lỗi đã biết chắc chưa dispatch.
- Caller timeout không trả bulkhead slot trước khi physical call kết thúc. Circuit ghi nhận logical timeout/strict decoding failure; late success không đảo kết quả.
- Native tool calls chỉ là draft. Callback và execution loop của model không được phép thực thi domain.
- Không log prompt, response, header hay key. Prompt dùng trong SDK được redact ở `toString()` để tránh WARN của library lộ input.

## Quan sát

Metrics chỉ gắn provider/model/capability đã cấu hình, outcome đóng và metadata giới hạn. Không có user/farm/client/prompt trong tag. `attempts` đếm đánh giá route; `invocations` đếm lúc vào adapter, không chứng minh HTTP đã gửi hoặc được tính phí; `fallbacks` đếm route dự phòng được xét, kể cả khi bị circuit/bulkhead chặn; `terminal.failures` đếm thất bại cuối cùng sau failover theo `capability`, `error_code` (`SERVICE_UNAVAILABLE`/`AI_PROVIDER_RATE_LIMITED`/`AI_PROVIDER_CIRCUIT_OPEN`/`INVALID_INPUT`), `evidence` và `credential_source` (khi có context). `latency` có histogram; `circuit.state` phản ánh trạng thái circuit.

`usage` phân biệt KNOWN/UNKNOWN cho input/output. Chỉ cộng `tokens.input`/`.output` khi provider thực sự trả token hợp lệ. `cost.estimates` phân biệt usage thiếu, giá thiếu/hết hiệu lực và ước tính có căn cứ; `cost.usd` chỉ cộng giá đã kiểm chứng đúng provider/model. Giá mặc định rỗng, không lấy tự động hoặc suy từ tên model. Operator cấu hình `app.ai.gateway.pricing.prices` trong file bảo vệ; hướng dẫn và các trường bắt buộc ở runbook. Đây là ước tính theo token được báo cáo, không phải hóa đơn, quota thương mại hay trần chi phí chắc chắn.

## Kiểm chứng và phần chưa nghiệm thu

Mở rộng hiện tại: [BYOK/Hybrid](ai-byok-hybrid-handoff.md), mặc định OFF. Context
được tạo từ actor/farm đã xác thực; cache/circuit tách credential, quota nghiệp vụ giữ nguyên.
HYBRID chỉ fallback nền tảng khi Owner consent và lỗi đủ điều kiện. Metrics contextual có
label đóng `credential_source`, không tenant ID; circuit gauge cũ chỉ phản ánh platform circuit.
Kết quả lịch sử bên dưới không thay thế bằng chứng kiểm chứng của lượt BYOK hiện tại.

Test adapter dùng HTTP fixture loopback và key giả; test quota dùng PostgreSQL/Redis test cùng schema riêng. Không chứng minh khả dụng model/key thật, billing, provider latency thực tế hoặc FE/mobile integration. Lệnh hồi quy và kết quả tổng hợp được ghi ở `docs/api/ai-gateway-mcp-handoff.md`; nhật ký phát triển từng lượt giữ riêng local.

MCP/OAuth/approval là các phase riêng; thêm Gateway không tự mở chúng. SDK hiện thương lượng MCP 2025-11-25, không phải 2026-07-28. Core OAuth/Read có bằng chứng riêng ở Phase 3; shared approval ở Phase 4. Hồi quy cuối có 708 test chạy đạt, 6 live skip; package và JAR Java21 đạt, lỗi usage từ review đã sửa và test wire. Kết quả tổng hợp: `docs/api/ai-gateway-mcp-handoff.md`. Client/public deployment chưa được nghiệm thu. Vận hành/quay lui: `docs/operations/ai-gateway-mcp-runbook.md`.
