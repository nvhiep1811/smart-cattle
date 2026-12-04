# Agent & Stock Evolution Handoff (`feature/agent-stock-evolution`)

This document summarizes the contracts, runtime flags, invariants, and verification entrypoints introduced across the Agent Evolution, Operations Stock/Fattening/Clinical hardening, and CoArena evaluation workstreams on this branch.

---

## 1. Agent Multi-Turn Dialogue & Typed Draft Guardrails

- **Routes & Contract:** [openapi-agent-v1.yaml](./openapi-agent-v1.yaml), [openapi-delegated-proposals-v1.yaml](./openapi-delegated-proposals-v1.yaml), [openapi-mcp-approval-v1.yaml](./openapi-mcp-approval-v1.yaml).
- **Multi-Turn Context Persistence (`V221__agent_draft_contexts.sql`):**
  - `AgentDraftContextRepository` stores bounded active clarification turns (`MAX_CONTEXT_TURNS = 4`) and merges newer `USER` turns posted to `POST /agent/conversations/{id}/messages` after `agent_draft_contexts.updated_at` so follow-up `/action-drafts` resolution never reads stale reference history.
  - Stale `OPEN` contexts older than 24 hours (DB `clock_timestamp()`) or superseded by newer `/messages` user turns reset `activeTurns` while preserving bounded `recentHistory`.
- **Single-Cattle Ambiguity Guard (`AgentDraftContext.supportsSingleCattleUuid`):**
  - Single-animal typed drafts (`growth_record.create`, `cattle_movement.create`, `care_record.create` when `cattleId != null`, and `vaccination_record.create`) reject ambiguous multi-cattle resolution and require user clarification instead of picking a candidate.
  - Multi-cattle targets (`vaccination_schedule.create` and `sale_plan.create`) continue supporting multi-animal selection with entity grounding checks.
- **Unit- & Segment-Aware Sale Plan Validation (`AgentDraftSourcePolicy`):**
  - `sale_plan.create` extracts weight candidates (`kg` / weight cues) separately from per-kg price candidates (`/kg` rates / price cues) and scopes them per cattle identifier segment so `expectedWeightKg` and `expectedPricePerKg` cannot be swapped with each other or across animals.
- **Runtime Flags (`application.yaml`):**
  - `APP_AGENT_ACTIONS_ENABLED`
  - `AI_GATEWAY_ENABLED`, `AI_GATEWAY_FAILOVER_ENABLED`, `AI_GATEWAY_OVERALL_TIMEOUT`
  - Per-capability routes (`INTENT`, `ACTION_DRAFT`, `ADVICE`): `AI_GATEWAY_*_PROVIDER`, `AI_GATEWAY_*_MODEL`, `AI_GATEWAY_*_TIMEOUT`, `AI_GATEWAY_MAX_CONCURRENT_CALLS`

---

## 2. Stock Ledger, Fattening Summary & Clinical Guardrails

- **Stock Contracts & Navigation:** [openapi-stock-v1.yaml](./openapi-stock-v1.yaml) (referenced from [openapi-core-v1.yaml](./openapi-core-v1.yaml)).
  - Catalog item lookup & ledger routes: `/stock-items/{itemKind}/{itemId}` and `/stock-items/{itemKind}/{itemId}/ledger`.
  - Direct notification/stock-item ID routes: `GET /stock-items/{idOrItemId}` and `GET /stock-items/{idOrItemId}/ledger` (annotated with actor-scoped `@RateLimit`).
  - `StockQuantityRequest` supports optional `sourceType` (`DAILY_FEED_LOG` for `FEED`, `TREATMENT_RECORD` for `MEDICATION`) and `sourceId` on `POST /stock-items/{itemKind}/{itemId}/physical-return`, validating against the remaining unreturned issued balance (`409 Conflict` when exceeded or untracked).
- **Feed Replacement Delta (`FeedService.replaceLog` & `StockRepository`):**
  - Replacing a cancelled feed occurrence only issues positive excess quantities beyond prior net issued stock (`ISSUE_FEED - linked PHYSICAL_RETURN`) across the `daily_feed_logs` ancestor chain.
  - Pre-cutover feed logs created before `stock_items.activated_at` remain untracked during replacement.
- **Clinical Treatment Void & Unknown-Price Corrections (`ClinicalCorrectionService`):**
  - Voiding a `TREATMENT` record is rejected (`409 Conflict`) when tracked medication stock consumption (`ISSUE_TREATMENT`) was posted AND the medication carries an active or unknown withdrawal period (`withdrawalPeriodDays == null || withdrawalPeriodDays > 0`). Zero-day tracked treatments and untracked treatments remain voidable without automatic stock return.
  - Treatments created without a catalog `referencePrice` (`unitPrice == null`) can still correct clinical fields while keeping `unitPrice == null`, or set a newly invoiced `unitPrice`, while blocking attempts to erase an already-known `unitPrice`.
- **Fattening Summary:** `GET /production-batches/{batchId}/fattening` (`FatteningSummaryController`).

---

## 3. Live Gateway Evaluation & Offline Scorer

- **Live Harness (`CoArenaLiveEvaluationIntegrationTest`):**
  - Enabled only with `-Dai.evaluation.live.enabled=true` and a dedicated `COARENA_API_KEY`. The test targets the fixed CoArena HTTPS endpoint; neither an endpoint override nor an OpenAI key fallback is supported. Use synthetic fixtures only, never production data or credentials.
  - Cleans Redis rate-limit keys exclusively for test actor UUIDs and test client IPs via cursor `SCAN` (no global wildcard `KEYS` deletion).
  - Classifies HTTP `>= 400` responses into `RATE_LIMITED`, `CIRCUIT_OPEN`, `UNAVAILABLE`, or `CLIENT_REJECTED`.
- **Offline Validator & Scorer (`tools/ai-evaluation/evaluator.py`):**
  - Validates `tools/ai-evaluation/agent-cases.json` (C2 snapshot SHA-256 & row fidelity, prompt isolation between `dev` and `frozen_acceptance`, stratum minimums).
  - Fails missing case observations (`missing_observation`) by default unless `--allow-partial` / `allow_partial=True` is explicitly supplied.
  - Supports structured `expected_data` field/path assertions alongside token/forbidden-field checks and separates `provider_availability`, `model_evaluated`, `completeness`, and `acceptance_ready` metrics from `split:dev` / `split:frozen_acceptance` / `split:c2_baseline`.

### Legacy CoArena smoke (three cases, four Agent turns)

CoArena is optional and is not the current Agent acceptance path. Use the [native Gemini smoke evidence and staging checklist](../superpowers/plans/2026-12-04-agent-natural-interaction.md) for the current route. The legacy harness still supports offline preflight and replay scoring.

From the repository root, run the preflight without credentials or network access:

```powershell
python -B tools/ai-evaluation/smoke.py
```

The smoke checks a typed herd count of 64 in the synthetic farm, a lookup for unassigned work, and a two-turn draft that must ask for clarification rather than guess. It does not confirm or execute a proposal. Four refers to Agent turns, not a guarantee of four upstream requests. This subset does not validate general paraphrase handling, the `5:45`/`05:45` pair with a live model, the native Gemini SDK, or overall acceptance.

After approving the CoArena endpoint and quota, use a dedicated `COARENA_API_KEY` in the same terminal, with Maven dependencies cached and disposable loopback services (`smartcattle_test` on `15432` or `55432`, Redis on `16379` DB 15). Set `SMARTCATTLE_TEST_DB_USERNAME` and `SMARTCATTLE_TEST_DB_PASSWORD` only if the test instance does not use the CI fixture credentials. Never paste a provider key into chat or put it in a file, command argument or environment for production.

```powershell
python -B tools/ai-evaluation/smoke.py --run --isolated-services --postgres-port 15432 --model gemini-3-8-flash
```

The model ID above is the historical harness ID; confirm it in the test account before running. The runner creates a fresh result directory under Core's `target/ai-evaluation`. It fails on missing cases, provider errors or mismatches. It always reports `acceptance_ready: false`; a green smoke does not certify the full suite. Use `--results` with its `observations.json` to score again without calling the provider.
