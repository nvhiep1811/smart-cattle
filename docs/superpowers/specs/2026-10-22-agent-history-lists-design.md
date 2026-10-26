# Agent history lists (conversations + action proposals)

Date: 2026-10-22 · Scope: `services/core-service` `domain/agent` · Status: implemented with tests

## Why

The web Trợ lý AI screen needs a conversation sidebar, a "pending proposal" marker per conversation and an
activity log (who/when a proposal was created, decided and executed). Core already stores everything:
`agent_conversations`, `agent_messages`, `agent_action_proposals` (+ `created_at`, `decided_at`, `executed_at`).
Only single-row reads exist today (`GET /agent/conversations/{id}`, `GET /agent/action-proposals/{id}`).
AI quota is already readable from `GET /farms/{farmId}/subscription/entitlements` (`aiUsage.meters[AGENT|VISION]`),
so no quota endpoint is added.

## Endpoints (servlet context `/api/v1`)

### `GET /agent/conversations?page=0&size=20`

- Header `X-Farm-Id` required (400 when missing), active membership (`TenantAccessPolicy.require(farm,false)`).
- Returns only conversations with `created_by = actor` in that farm, newest `updated_at` first (`id` tie-break),
  using the existing index `idx_agent_conversations_owner (farm_id, created_by, updated_at DESC)`.
- `ApiResponse<PageResponse<ConversationSummary>>`; `PageResponse.validate` (size 1..50).
- `ConversationSummary { id, farmId, title, messageCount, createdAt, updatedAt }`.
  `title` = first USER message clipped to 80 characters, `null` for an empty conversation. User text is already
  screened by `AgentPromptPrivacyPolicy` before storage; assistant text, tool results and sources are never listed.
- Does not require `AI_AGENT` capability (same as `GET /agent/conversations/{id}`).
- `@RateLimit(limit = 60, keyPrefix = "agent_conversation_list:")`.

### `GET /agent/action-proposals?conversationId=&status=&page=0&size=20`

- Same lifecycle switch as every proposal route: `APP_AGENT_ACTIONS_ENABLED=false` → 503.
- Agent-origin proposals only (joined to the actor's own conversation, like `findOwned`); MCP-origin rows
  (no conversation) stay on the MCP approval surface.
- Tool visibility mirrors `requireToolRole`: a `FIELD_WORKER` sees only `feeding_log.create`,
  `care_record.create`, `vaccination_record.create`; owner-only tools are filtered out instead of failing the page.
- `status` (optional) uses the public lifecycle, matching `ProposalResponse` mapping:
  `PENDING` = stored PENDING and not past `expires_at`; `EXPIRED` = stored EXPIRED or PENDING past `expires_at`;
  `CONFIRMED_PENDING_EXECUTION`; `REJECTED`. Unknown value → 400.
- Newest `created_at` first (`id` tie-break) on the existing `(farm_id, created_by, created_at DESC)` index.
- `ApiResponse<PageResponse<ProposalSummary>>`, `ProposalSummary { proposal: ProposalResponse, createdAt, decidedAt }`.
  `ProposalResponse` is reused unchanged so MCP/agent contracts keep one shape.
- `@RateLimit(limit = 60, keyPrefix = "agent_action_proposal_list:")`.

## Code layout

- New `AgentHistoryDtos`, `AgentHistoryService`, `AgentHistoryController` (read-only, no change to existing
  controllers/services or to `AgentDtos` / `AgentActionProposalDtos`, which GitNexus rates HIGH impact).
- Additive repository methods: `AgentConversationRepository.listOwned/countOwned`,
  `AgentActionProposalRepository.listOwned/countOwned` (reuse `mapProposal`).
- No Flyway migration.

## Tests

`AgentHistoryListIntegrationTest` (actions enabled): ordering + title + count, other user/farm isolation, missing
`X-Farm-Id`, page size bounds, proposal list with status filters (pending → rejected), conversation filter,
worker cannot see owner-only tools. `AgentHistoryListDisabledIntegrationTest`: proposal list 503, conversation list 200.
