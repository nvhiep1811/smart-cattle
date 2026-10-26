# Auth và hạ tầng dev — kiểm chứng 26/10/2026

Phạm vi tiếp nối việc đối chiếu `CODEBASE_SCAN_REPORT.md` và
`DEPENDENCY_FINDINGS.md` với source thực tế. Không coi mọi khuyến nghị trong hai
báo cáo là lỗ hổng đã xác nhận hoặc tự động áp dụng bản vá của công cụ.

## Thay đổi

1. `PasswordResetRedisService`: Redis key dùng SHA-256 của reset token thay vì
   chứa token gốc. Save, lookup và atomic `GETDEL` cùng dùng cách dẫn xuất key.
   Giữ TTL 15 phút, giá trị gắn credential hiện tại và single-use; không thêm
   fallback về raw key, quét hoặc xóa Redis hàng loạt.
2. `JwtAuthenticationFilter`: xác minh chữ ký/hạn dùng và đọc claims từ một lần
   `parseSignedClaims`. Mỗi request vẫn đọc user từ DB để kiểm trạng thái,
   tokenVersion và platform role hiện tại. Không cache quyền hoặc kéo dài cửa sổ
   thu hồi token. Credentials hỏng được xử lý như chưa xác thực; authentication
   đã có không bị thay thế hoặc parse lại.
3. `docker-compose.dev.yml`: PostgreSQL/Redis chỉ publish trên `127.0.0.1`.
   Giữ `POSTGRES_PORT`/`REDIS_PORT`, cổng và DNS nội bộ giữa container. Không đổi
   cổng HTTP của ứng dụng hoặc chặn mobile truy cập API qua LAN.
4. Regression bổ sung cho security patch trước: các test browser MCP dùng chung
   loopback IP đã chạm LOGIN 5/phút khi chạy cùng suite. `NativeBrowserFixture`
   cấp một IP loopback thực cho mỗi test case, giữ nguyên IP trong mọi request
   của case đó và đóng HTTP browser client bằng JUnit `@AutoClose`. Không giả
   `X-Real-IP`, xóa bucket Redis, mock limiter, đổi ngưỡng hoặc bỏ assertion.
   Test socket thật xác nhận địa chỉ nguồn và lifecycle của client.

Không đổi REST payload, dependency, schema, `.env`, frontend hoặc dữ liệu dev.

## Tương thích và triển khai

- Link reset cấp theo raw-key trước bản sửa sẽ không còn dùng được. FE tiếp tục
  xử lý `INVALID_RESET_TOKEN` và cho xin link mới. Raw key tự hết TTL, không cần
  migrate/xóa Redis. Không chạy lẫn Core cũ/mới khi chuyển định dạng key; rollback
  cũng có thể làm link đang lưu theo định dạng mới mất hiệu lực. Dừng/thay toàn bộ
  instance cũ trong cửa sổ bảo trì và yêu cầu link mới nếu cần.
- Đây mới là sửa source/config, **chưa build/deploy hoặc recreate container dev**.
  Bind loopback chỉ có hiệu lực sau khi người vận hành recreate PostgreSQL/Redis;
  thao tác đó gây gián đoạn kết nối ngắn. Giữ volume hiện có, không dùng `down -v`.
- Tool DB/Redis trên máy Windows vẫn dùng `localhost`; máy khác không còn kết nối
  trực tiếp hai cổng này. Container Core tiếp tục dùng tên service trong Compose.
- Hash Redis key hạn chế khả năng lấy token sử dụng được từ key listing/backup;
  không thay thế ACL, bảo mật Redis, TTL hoặc bảo vệ link reset trên trình duyệt.

## Bằng chứng kiểm thử

- RED trước sửa Java: 7 test chạy, 3 assertion failure, 0 error; phát hiện raw-key,
  parse JWT lặp và parse khi đã có authentication. Không thay production code
  trước khi quan sát các failure này.
- GREEN tập trung: **76 test pass**, 0 failure/error/skip. Bao gồm reset credential
  race với PostgreSQL, Redis TTL và tranh chấp single-use thực, raw-key không được
  fallback, mật khẩu nhân viên, trạng thái/tokenVersion/role mới từ DB, chữ ký sai,
  hết hạn, thiếu version, subject hỏng và auth/browser throttle.
- Compose config: **6 test pass**, bao gồm loopback cho cổng mặc định và cổng tùy
  chỉnh. Đã thấy assertion thất bại ở cả hai trường hợp trước khi sửa Compose.
  Render bằng biến giả và `--env-file NUL`, không đọc `.env` hoặc khởi động service.
- Kiến trúc source: **12 pass**; CI isolation/runner: **25 pass**.
- Reviewer độc lập đọc ba sửa đổi và test liên quan: không báo defect có thể hành
  động; không coi source review là kiểm chứng runtime.
- MCP/HTTPS/browser isolation: **102 pass**, 0 failure/error/skip; bốn suite MCP
  cũ được chạy lại đầy đủ, thêm test socket/client lifecycle, hai case throttle
  Redis thật và chín case browser boundary. Các failure 429 của lượt full được
  giữ trong log RED, không dùng việc giảm kiểm tra bảo mật để làm suite xanh.
- Gateway offline: **244 assertion pass**, 0 failure; `nginx -t` đạt cho cả dev
  và prod, private AI upstream nhận 0 request, fixture đã dọn.
- Full Core `mvn test`: lượt đầu dừng với `unable to create native thread` sau
  155 test (2 skip), chưa có assertion failure/error. Sandbox lúc đó giới hạn
  128 PID. Lượt bổ sung phát hiện runner thiếu credential DB giả cho các test tự
  tạo kết nối. Lượt sau bị PostgreSQL fixture OOM (`memory.events: oom_kill > 0`):
  tmpfs cũng tính vào trần RAM 256 MiB. Các lượt lỗi này được giữ trong log và không
  tính là full pass. Runner cuối có đúng cấu trúc repo/config/policy/Git, credential
  DB giả đầy đủ, Maven 2 CPU/2 GiB/512 PID và PostgreSQL 2 GiB RAM/1 GiB tmpfs.
  Mạng ngoài tắt, không thay cấu hình ứng dụng hoặc assertion để né lỗi.
  Full-run sau đó hết ngân sách 20 phút, với 273 suite đã có kết quả; còn 62
  failure và một error trong bốn suite MCP (429 và ngân sách file descriptor).
  Các suite đó đã pass trong lượt 102 test nói trên với fixture đã sửa và trần
  file descriptor 4.096. Phần chưa chạy được tiếp tục bằng `-Dtest=*,!<FQCN>,...`,
  loại đúng các suite đã có kết quả từ log, không đoán danh sách theo tên file.
  Chưa mô tả lượt full timeout/thất bại này là một full-run xanh.

### Kết quả chốt sau các lượt chạy tiếp

- Đối chiếu **569 suite / 3.667 case** theo FQCN, lấy kết quả mới nhất của từng
  suite: **3.640 pass, 27 skip, 0 failure, 0 error còn tồn đọng**. Đây là coverage
  hợp nhất qua các partition, **không phải một lệnh full Core chạy xanh liên tục**.
  Bộ lọc chạy tiếp loại đúng suite đã hoàn tất; tên ngắn chỉ dùng khi không trùng.
- 27 skip gồm các gate provider/scanner/gateway/vision, demo/benchmark, artifact
  validator, backup fixture và một suite chỉ dành cho Windows. Không gọi chung
  toàn bộ các skip là kiểm thử provider hoặc coi chúng là đã nghiệm thu.
- Hai case lỗi attachment đã chốt: `AttachmentParserProcessTest` **7 pass**,
  `AttachmentCrashRecoveryIntegrationTest` **1 pass**. Thêm
  `AttachmentParserEnvironmentTest` **2 pass**: chỉ chấp nhận chính xác đường dẫn
  thư viện do JDK musl tự sinh; vẫn từ chối app credential và override không tin cậy.
  Probe chạy với `env -i` xác nhận JDK tự thêm `LD_LIBRARY_PATH`, không phải guard
  production làm rò env. Runner có `/tmp` tmpfs riêng cho JVM child; guard không đổi.
- Lượt chạy tiếp có **1.093 case, 0 assertion failure/error, 27 skip**, nhưng fork
  sau đó OOM heap 512 MiB khi import ArchUnit. Ba suite chưa hoàn tất được chạy
  riêng với heap test 1 GiB: **9 pass**, Maven `BUILD SUCCESS`. Không đổi heap hoặc
  thread của ứng dụng để làm test xanh. Log OOM vẫn giữ nguyên.
- Chạy mới lúc chốt: kiến trúc source **12 pass**, CI isolation **25 pass**,
  Compose **6 pass**, Nginx offline **244 assertion pass**. Source hash của chín
  file thuộc lát cắt auth/reset/Compose không đổi giữa lúc kiểm chứng và lúc chốt.
- Hai reviewer độc lập đã đóng sau review các delta được giao (auth/reset/Compose,
  rồi fixture browser). Đây không phải hai lần chứng nhận toàn bộ codebase.

Receipt có từng suite, số case và run nguồn:
`tmp/security-audit-toolchain-20261025/core-verification-receipt.json`.
Không commit receipt/log/scratch hoặc credential. Compile production/test source
đã đạt trong các lượt Maven; **chưa package/deploy lại ứng dụng hoặc image**.

Java tests chạy trên bản sao source, Maven offline và PostgreSQL/Redis dùng một
lần, không publish cổng, không có mạng ngoài hoặc credential thật. Log/runner
local tại `tmp/security-audit-toolchain-20261025/`; không đưa artifact/log vào Git.
Lượt này không thay test opt-in thành chạy provider thật.

## Những khuyến nghị không áp dụng máy móc

- Không cache tokenVersion/trạng thái tài khoản để loại bỏ DB check xác thực.
- Không tạo index hàng loạt cho mọi khóa ngoại, tăng pool Hikari, thay mọi
  `synchronized`, thêm ShedLock/MQ hoặc đổi tất cả Jackson 2 sang Jackson 3 chỉ
  dựa trên thống kê source. Cần chứng minh query/lock/lease/parser cụ thể trước.
- Batching/index cho các truy vấn có tải lớn và SCA trong CI là các hướng đánh giá
  tiếp, không được tính là đã triển khai trong bản sửa ba mục này.
- Không kết luận CVE của `pdfbox-examples` tự động áp dụng cho luồng parser dùng
  `pdfbox` trong hệ thống. Rà thành phần và đường gọi thực tế trước khi nâng cấp.

## Đối chiếu thêm: SQL, N+1 và tiêu đề hội thoại

- Query cấp quyền đọc ảnh hiện ở `DiagnosisImageReadRepository.findGrantedImage`;
  `DiagnosisImageReadService` chỉ điều phối principal/quyền và kết quả. Không còn
  class `DiagnosisMediaService` theo tên cũ trong checkout hiện tại.
- SQL/row lock của `SaleChronologyPolicy` đã tách sang
  `SaleChronologyRepository`; policy giữ các kiểm tra nghiệp vụ trên typed
  snapshot theo từng yêu cầu. Repository batch bốn SELECT chronology, có tenant
  fence và thứ tự khóa UUID do Java cung cấp; không cache quyền hay trạng thái.
- `SaleTransactionRepository.linkedPlanItems` đọc các item kế hoạch cùng một
  query; service giữ kiểm tra cattle binding, trạng thái và version theo thứ tự
  cũ. Preview/confirm dùng cùng cơ chế batch validation. Các thao tác ghi, audit,
  cập nhật kế hoạch và Sync từng con giữ nguyên, không tính là đã tối ưu hết I/O.
- TDD trên PostgreSQL/Redis fixture riêng đo **JDBC SELECT preparations**, không
  phải network roundtrip hay latency: trước batch chronology, preview không liên
  kết kế hoạch có 10 SELECT cho 1 bò, 406 cho 100 bò; sau batch là 10/10.
  Nhánh liên kết giảm từ 11/110 xuống 11/11 sau batch plan item. Lượt focused
  `SaleTransactionIntegrationTest,SalePlanIntegrationTest,CattleExitIntegrationTest`
  có **39 test pass, 0 fail/error/skip**, gồm tenant/role/creator, version đổi,
  event phát sinh sau preview, rollback audit và xác nhận đồng thời. Log cục bộ:
  `tmp/security-audit-toolchain-20261025/sale-linked-green-1026.log`.
  Contract hiện giới hạn 200 con/lần bán; quy mô trại 100–500 không phải giới hạn
  request 500. Chưa có EXPLAIN/load test để kết luận mức giảm thời gian thực tế.
- Review tĩnh độc lập delta năm file chưa tìm thấy actionable finding; không
  phải chứng nhận toàn backend. Test query-count hiện bảo vệ preview 100 con,
  chưa đo ngưỡng 200 hoặc tách riêng SELECT validation khi confirm khỏi các lần
  đọc phục vụ Sync/audit. Kết quả Full Core mới sau delta được ghi bên dưới.
- Không đổi DTO/OpenAPI/schema/dependency. Rollback delta theo nhóm repository,
  policy, service và test; không cần migration hay thay đổi dữ liệu. Không xóa
  test guard bảo mật hoặc bỏ tenant predicate để tối ưu query.

### Hồi quy đầy đủ sau batch SQL (26/10/2026)

- Chạy một lượt `mvn -o -B -ntp ... test` **không có `-Dtest`**, trên bản sao
  source hiện tại trong Docker fixture riêng, PostgreSQL/Redis riêng, network
  bị cách ly, không đọc `.env`, không dùng credential/provider hoặc dữ liệu dev.
  `Maven test` có compile nguồn và test, không đồng nghĩa đã chạy package/image
  build hay nghiệm thu triển khai production.
- **569 suites, 3.669 test: 3.642 pass, 27 skip, 0 failure/error; BUILD SUCCESS**.
  Thời gian Maven: 32 phút 59 giây. Đây là lượt full mới, không phải cộng các
  partition của snapshot cũ. Hai test query-count mới đều pass trong lượt này:
  không liên kết 10/10 và có liên kết 11/11 SELECT cho 1/100 bò.
- Log local: `tmp/security-audit-toolchain-20261025/sale-full-core-1026.log`.
  Runner tái hiện:

  ```powershell
  pwsh -NoProfile -File tmp/security-audit-toolchain-20261025/run-core-unit.ps1 `
    -Name sale-full-core-1026 -Selection ALL -WithPrivateRedis -WithPrivatePostgres
  ```

  Runner/log thuộc tooling tạm cục bộ, không phải script vận hành production.
- 27 skip phân bố: Sync retention (2 ca), workload opt-in (1), restore tool (2),
  demo seed (1), diagnosis scope live (1), validator artifact (1), attachment
  provider (4), live scanner (3), attachment gateway (2), FastAPI smoke (1),
  provider runner isolation theo nền tảng (1), provider end-to-end (2), Gemini
  live (6). Không biến skip thành pass; các kiểm chứng bên ngoài/khác nền tảng
  này chưa được chạy lại trong lượt batch SQL.
- Các cảnh báo deprecation Spring AI/SDK và fixture Spring đã có vẫn xuất hiện;
  không được gọi đây là build không có warning. Không thay dependency để dập
  warning trong lát cắt này.
- Runner đã dọn các container fixture riêng; reviewer đã đóng. Index Git trống,
  chưa stage/commit/push. Không cần thay schema, cấu hình production hay contract FE.
- Snapshot hardening ban đầu chưa có `title`; test lúc đó khớp contract chứ
  không chứng minh title là thứ bị cấm vì bảo mật. Sau khi người dùng duyệt,
  lát cắt riêng đã bổ sung tên hội thoại với migration/DTO/OpenAPI/test, vẫn
  kiểm quyền creator/farm và không lấy tool result để tạo tên. Xem phần bàn giao
  [tên hội thoại AI](uc11-agent-completion.md#tên-hội-thoại-ai-26102026).
  Kết quả full Core ở dưới thuộc snapshot batch SQL **trước** tính năng title;
  không dùng số liệu đó để chứng nhận tính năng mới.

## Checklist cần giữ cho các thay đổi tiếp theo

1. Xác định domain sở hữu trước khi thêm file; tên class/interface/hàm/biến phải
   thể hiện đúng đối tượng và trách nhiệm, không chỉ thêm hậu tố để qua kiểm tra.
2. Service/policy điều phối nghiệp vụ; SQL/mapping ở nơi sở hữu persistence.
   Guard/lease/journal SQL được đánh giá theo trách nhiệm thực, không cấm vì tên
   file không kết thúc bằng `Repository`. Không dùng kiểm tra tên `*Service` làm
   bằng chứng rằng toàn bộ backend đã sạch SQL sai tầng.
3. Trước vòng lặp có I/O: đếm query, xác định khả năng batch/join; không bỏ kiểm
   quyền, thứ tự khóa, audit hoặc tính nguyên tử để giảm số câu SQL.
4. Kiểm tra contract theo nhu cầu nghiệp vụ/FE. Strict validation bảo vệ payload
   không hợp lệ, không biến một hạn chế hiện tại như thiếu title thành cấm vĩnh viễn.
5. Test phải giữ guard production; cách ly fixture và đóng tài nguyên. Lỗi môi
   trường và lỗi nghiệp vụ phải có bằng chứng phân biệt, không bỏ assertion để xanh.
6. Dependency mới cần lý do, nguồn/maintainer/provenance/license và đánh giá cả
   transitive graph. Dùng lockfile, theo dõi advisory/SCA/SBOM và base image; đọc
   changelog, nâng có kiểm soát và hồi quy. Không tự `audit fix --force`, cập nhật
   hàng loạt hoặc coi công nghệ phổ biến/AI review là chứng nhận an toàn.

Nguồn đối chiếu: [Hibernate — tuning/fetching](https://github.com/hibernate/hibernate-orm/blob/main/documentation/src/main/asciidoc/introduction/Tuning.adoc),
[OWASP — software supply chain](https://cheatsheetseries.owasp.org/cheatsheets/Software_Supply_Chain_Security_Cheat_Sheet.html),
[OWASP — dependency inventory/SBOM](https://cheatsheetseries.owasp.org/cheatsheets/Dependency_Graph_SBOM_Cheat_Sheet.html).

Đây là kiểm chứng phạm vi sửa cụ thể, không phải chứng nhận toàn hệ thống không
còn lỗ hổng, SCA đầy đủ hoặc nghiệm thu production/FE/provider. Các giới hạn của
lượt security audit trước vẫn giữ nguyên; không dùng snapshot cũ để xác nhận
source vừa thay đổi. Chưa stage, commit hoặc push.

Tham chiếu cơ chế: [OWASP — Forgot Password Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html),
[JJWT — signed claims parsing](https://github.com/jwtk/jjwt#reading-a-jws).
