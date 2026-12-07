# Core → AI adapter: internal handoff

## Scope

Implemented in `services/core-service/src/main/java/com/smartcattle/core_service/integration/ai`.
`VisionClient.diagnose(byte[], String)` returns `VisionResult` or sanitized `VisionClientException.reason()`.
This is not a public endpoint. No farm authorization, diagnosis persistence, R2 or history API is implemented in this slice. The future application service must perform authorization before invoking the adapter.

One multipart `file` is sent to `/api/v1/ai/diagnose`, using a fixed filename and the configured service token. No cattle/farm metadata, user token or arbitrary URL is forwarded. Input bytes are copied after admission. JPEG/PNG media type and nonempty input up to10MiB are required; actual decoding remains in AI.

## Configuration

Spring prefix `app.ai`; disabled by default. Use external configuration for secrets, never commit real token values.

| Property | Default |
| --- | --- |
| enabled | false |
| base-url | http://vision-service:8000 |
| service-token | empty; required when enabled |
| connect-timeout | 1s |
| request-timeout | 4s |
| max-concurrent-calls | 2 |
| max-response-bytes | 65536 |

Origin must use HTTP(S) without userinfo, query, fragment or non-root path. Redirects are disabled. Token accepts printable ASCII without whitespace and is redacted in the properties string representation. Invalid resource settings fail binding, even when disabled. Disabled invocation makes no HTTP request.

These limits are per Core process; request timeout is not an end-to-end mobile SLA. Response cap counts actual body bytes, including chunked responses, and is configurable up to1MiB.

## Behavior and failures

Only HTTP200, JSON, `code=SUCCESS` and complete strictly typed LSD/HEALTHY data qualify as success. Confidence must be finite0..100; model version nonblank/max100; is_healthy must agree with the label; processing time finite/nonnegative. Duplicate fields, unknown/missing fields and trailing JSON are rejected. HEALTHY is an image label, not a clinical finding.

| Condition | Reason |
| --- | --- |
| Disabled | NOT_CONFIGURED |
| Local invalid input or upstream400/413/415/422 | INVALID_INPUT |
| Upstream401/403 | UPSTREAM_AUTH_FAILED |
| AI503 MODEL_NOT_READY | MODEL_NOT_READY |
| AI503 SERVICE_NOT_CONFIGURED | UPSTREAM_NOT_CONFIGURED |
| AI429, AI503 SERVICE_BUSY or full local bulkhead | BUSY |
| HTTP or TimeLimiter deadline | TIMEOUT |
| Network failure/other5xx/interruption/closed client | UNAVAILABLE |
| Invalid200 response or unexpected status/redirect | INVALID_RESPONSE |
| Circuit rejection | CIRCUIT_OPEN |

Error-body interpretation is size-bounded; malformed error body uses status fallback. Exceptions expose fixed local reason text, not upstream messages or causes. Controller status mapping belongs to the later public API slice.

## Resilience and lifecycle

Resilience4j2.3.0 programmatic circuitbreaker/bulkhead/timelimiter modules, no Boot3 starter and no retry. One invocation makes at most one HTTP request. Circuit defaults: count window10, minimum5, failure threshold50%, open30s and one half-open probe. Upstream invalid-image errors do not count as service failures. Bulkhead has zero wait.

TimeLimiter waits on the actual sendAsync future; timeout/interrupt cancels it. The bounded body subscriber cancels its subscription when response exceeds the cap. Shared HTTP client and bounded executor shut down with the Spring bean. Interrupt status is preserved. Cancelling Core's HTTP work does not prove remote model computation stops, and this test suite is not a production load test.

Official references used: [TimeLimiter](https://resilience4j.readme.io/docs/timeout), [Bulkhead](https://resilience4j.readme.io/docs/bulkhead), [CircuitBreaker](https://resilience4j.readme.io/docs/circuitbreaker), [2.3.0 release](https://github.com/resilience4j/resilience4j/releases/tag/v2.3.0).

## Verification

Run from `services/core-service`:

```powershell
mvn -B -ntp '-Dtest=VisionContractTest,HttpVisionClientTest,VisionConfigurationTest' test
mvn -B -ntp verify
```

16 focused tests passed; full Core verify at2026-09-11T20:26:21+07:00:199tests,0failures,0errors,1intentional demo skip; JAR built. Tests compiled with release21 and ran on locally installed JDK23.0.2, not a verified Java21 runtime. PostgreSQL uses existing isolated test schemas; Redis database15. No public migration was executed.

Optional real FastAPI smoke (separate from default regression):

```powershell
mvn -B -ntp -Dtest=VisionFastApiSmokeTest '-Dvision.smoke.python=D:/KLTN/smart-cattle/services/vision-service/.venv/Scripts/python.exe' test
```

This starts a dedicated loopback FastAPI process with a test token, generates a PNG and expects MODEL_NOT_READY through the Java adapter. Without that property the smoke is skipped. It never changes running container configuration. Record actual execution evidence in the plan checkpoint.

## Remaining boundary

Model training/artifact and public UC10 remain incomplete. Next slice needs a separate design for authorization, idempotency, R2/DB compensation and history. No success prediction may be persisted merely because transport is implemented. Review was performed inline, not by an independent subagent.
