# Diagnosis preview performance

`smartcattle.diagnosis.preview.stage.duration` measures server-side preview stages in Core.
It changes no HTTP contract, permissions, retries, quota accounting or storage lifecycle.

Fixed tags:

- `stage`: `admission`, `dispatch`, `ai`, `db_insert`, `r2_put`, `db_finalize`, `replay`, `total`.
- `outcome`: `success` or `error` for that stage.
- `path`: `unclassified` before admission is resolved, then `fresh` or `replay`.

`ai` includes Core-to-AI HTTP transfer, AI decoding/scope/disease processing and response decoding.
`r2_put` measures the synchronous temporary-object PUT, including SDK retries, connection setup and transfer.
`db_insert` measures durable upload-intent insertion. `db_finalize` includes final permission/lock checks,
READY transition, quota settlement and transaction completion. `total` starts at service invocation;
it includes authorization/validation, but excludes mobile preparation, ingress multipart parsing and
HTTP response transmission. Stages nest inside total; do not add total to its stages.

Replay records only admission, replay and total: no new AI dispatch or R2 upload.
Failures record completed/failed stages only; missing stages in the summary did not run.
Durations use monotonic time. A registry/logging failure cannot replace an operation exception or
convert a completed preview into a retry. No identifiers, images, notes, request keys, tokens or
exception messages are used as labels or written by this recorder.

One metadata-only INFO summary per service call has the prefix `Diagnosis preview timing` and
numeric `stage_ms` values. This permits local operator diagnostics without exposing a new public
metrics endpoint or broadening Actuator access. Keep fresh and replay samples separate and compare
multiple measurements under comparable conditions; one request is not a p95 or a throughput test.
