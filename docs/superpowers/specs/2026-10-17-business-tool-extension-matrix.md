# Business tool extension — disposition and implementation gates

Updated 18/10/2026. Group B of the approved extension roadmap. **Selected reads and narrow SELF writes implemented and related regression verified.**
550/550 related tests passed; the additional last-place movement concurrency test passed separately (1/1). The later group D backend gate is now complete; use its [final artifact/evidence record](../../api/mcp-session-apps-handoff.md#gate-cuối-nhóm-d--18102026), not this group's historical package hash, for handoff.

## Common policy

- Preserve the 14 existing reads, eight create-proposal tools and separate `proposal.get_status`.
- Farm/actor/scopes come from authenticated context, never arguments. MCP requires current grant/client/farm authorization on discovery and execution. Internal Agent and MCP reuse domain operations, not each other's orchestration.
- Reads are snapshots, not reservations. Closed input, explicit projections and bounded pages/output. New operational/member projections exclude purchase prices, feed costs and personnel secrets; existing Owner-only report aggregates retain their current contract. No clinical inference. Preserve null values and missing-data reasons.
- New writes below are **SELF only**, not implicitly delegated. Current authenticated initiator must approve through SmartCattle session + CSRF. Persist immutable target/basis, recheck current permission/state at execution and retain commit fences.
- Use shared proposal lifecycle and existing domain receipts. A stable proposal-derived command key prevents duplicate domain effects. Preserve audit and Sync already published by the domain; do not invent external delivery.

## INCLUDE: operational reads

| Tool/candidate | Existing source seam | Input/projection and authority | Verification obligations covered by the group B gate |
| --- | --- | --- | --- |
| `work.get` | `WorkService.get`; `AgentOperationsReadTools.getWork` | Resource UUID; Owner/assignee; existing operational projection | Cross-farm/other assignee/revoked access, native MCP discovery/call |
| `care.schedule.get` | `CareService.getSchedule`; existing Agent projection | UUID; Owner/assignee; recorded scope/task/time/status, no evidence claims | Same guards, output cap and source refs |
| `feeding.schedule.get` | `FeedService.getSchedule`; existing Agent projection | UUID; Owner/assignee; scope/feed/quantity/rule/status, no feed prices | Same guards and projection |
| `vaccination.schedule.get` | `VaccinationService.getSchedule`; existing Agent projection | UUID; Owner/assignee; planned vaccine/time/scope only | No reviewer/evidence ACL bypass or physical-completion claim |
| `care.record.get/list` | `CareService.getRecord/records`; existing Agent projection | Same-farm member; UUID or bounded first page; recorded content only | Cross-farm, paging/text cap, no clinical inference |
| `feeding.log.get/list` | `FeedService.getLog/logs`; existing Agent projection | Same-farm member; exclude unit price/cost, actor/void metadata | Projection, cap and revocation |
| `vaccination.record.get/list` | `VaccinationService.getRecord/records`; operational Agent projection | Same-farm member; no images/session proof/reviewer identity or inferred verification | Evidence ACL stays separate; no clinical interpretation |
| `cattle.history` | **`CattleReadService.history`**, not raw history | Required cattle UUID only, first ten mixed events; member; explicit projection removes intake price/source/creator/private note even for Owner. Custom type/page filters remain existing UI/API. | Mixed history types, Worker price redaction, cross-farm, bounded pages |
| `work.availability` | `WorkTimeAvailabilityService.availability` | **Owner only**; selected tool accepts only required from/to local timestamps for an exact positive window ≤24h; query searchUntil=to, no editing source/member selector, first10 members; omit member name, retain IDs/state/counts/truncation | Invalid windows, UNVERIFIED and no-reservation/no-future-search semantics, cross-farm; advanced service options remain UI/API-only |
| `growth.report` | `GrowthReportService.report` | **Owner only**; `[from,to)` 1–366 dates, optional same-farm cattle, bounded page; measurements/ADG without notes | Empty/missing ADG is null, scope, paging |
| `fcr.summary` (existing internal Agent name, not a new alias) | `AgentFarmReportReadTools.fcrSummary` → `FcrService.evaluateOperational` | Same-farm member; batch + bounded historical `[from,to)` timestamps; ratio/feed/gain/reasons, no boundary dump | Worker access without financial read; null/missing boundaries not silently zero |

No new approval basis, write receipt, execution TTL, audit mutation, Sync mutation or notification for reads. Every INCLUDE must be exposed consistently through catalog, validated input, domain projection, grounded Agent and MCP, with contract/tests; a catalog entry alone is not completion.

## INCLUDE: narrow writes

| Command candidate | Domain / typed fields | Basis, preview, effects and tests |
| --- | --- | --- |
| Ghi cân SELF | `CattleService.addGrowth`; cattle UUID + `GrowthRequest(measuredAt,weightKg,note)`; Owner/Worker, active cattle; weight 9 integer/3 fractional digits | Persist cattle identity/status/entry date basis; show supplied timestamp/weight, do not freeze calculated ADG in preview. Existing farm lock/receipt/audit/growth Sync. Test changed target, revoked actor, exact decimal, invalid time/weight, duplicate/lost ACK, rollback/concurrency. |
| Điều chuyển SELF | `CattleService.move`; cattle UUID + `MovementRequest(toBarnId,movedAt,reason)`; **Owner only** | Persist cattle identity/status/entry date, original barn and movement count; detect A→B→A even with equal timestamps; show before→after. Recheck active destination/capacity and movement chronology under farm lock. Existing receipt/audit/cattle Sync. Tests cover stale basis, full destination, simultaneous last-place approvals, retry/replay and rollback. |

Implemented with additive `V110__cattle_self_proposal_basis.sql`, verified free before creation; V61 and V107–V109 remain unchanged. V109→V110 upgrade tests preserve old payloads/fingerprints/provenance. Shared parser/sealed command/registry/executor/MCP policy understand the new names and immutable JSON basis. No generic PATCH dispatcher or `.create` string replacement to infer permissions. Existing SELF TTL is ten minutes and MCP expiry must not exceed grant expiry; replay does not extend it. All proposal readers must support the new commands before creation is enabled. Once any new rows exist, including terminal rows, an old binary is not a safe downgrade; keep compatible readers/data and roll forward or prepare a compatibility release.

## EXCLUDE: deliberate boundaries, not unfinished domain APIs

| Candidate | Disposition and reason / existing seam |
| --- | --- |
| Start work | EXCLUDE tool; `WorkTaskLifecycleService.start` stays explicit operational UI/API with assignee/version. Source-bound tasks need the correct originating workflow. |
| Progress work | EXCLUDE tool; `progress` is real performer reporting, requires version, monotonic progress and note; no Owner approval impersonating Worker. |
| Complete work | EXCLUDE tool; `complete` only handles standalone tasks; source-bound completion/evidence remains in the domain. A tool should not imply physical work was verified. |
| Correct growth | EXCLUDE tool; `GrowthCorrectionService.correct` remains explicit before/after UI, creator/Owner permission, reason/version and immutable journal. Do not obscure correction of historical facts in conversational execution. |
| Patch/reassign/cancel standalone work | EXCLUDE all three; keep `WorkTaskLifecycleService.patch/cancel` UI with version, reassignment reset, occupancy/scope/notifications. Do not export generic PATCH. |
| Patch/reassign/cancel care schedules | EXCLUDE all three; `CareService.patchSchedule` has future/use constraints and time-plan version, not whole-aggregate version; retain reconciliation and scope/Sync semantics in UI. |
| Patch/reassign/cancel feeding schedules | EXCLUDE all three; `FeedService.patchSchedule` requires rule/future/quantity checks and cancellation reconciliation; no generic edit of actuals or finances. |
| Patch/reassign/cancel vaccination schedules | EXCLUDE all three; `VaccinationService.patchSchedule` preserves targets/history and freezes definition/timing after records; avoid expanding clinical/evidence surfaces. |
| Cattle create/update/delete | EXCLUDE additional tools; `CattleService` operations include intake price/expense/void/batch-history effects. Read and the two narrow commands above cover selected conversational needs. |
| Barn/batch create/update/status transitions | EXCLUDE mutation tools; `CatalogService` has capacity/cattle/period invariants and no expectedVersion/idempotency command seam. Read tools already exist; no redundant CRUD export. |
| Verification/evidence/reviewer decisions | EXCLUDE; `VaccinationVerificationReadService` Owner/reviewer ACL is separate from ordinary vaccination record access. No automatic physical confirmation. |
| Identity/secrets/accounts/roles | EXCLUDE; no password/key/permission administration via AI/MCP tools. |
| Payment/settlement/pricing/financial edits or deletion | EXCLUDE; retain explicit protected workflows, not conversational execution. |
| Arbitrary email/chat/support, migrations/backup/retention/operator CLI, clinical diagnosis/treatment | EXCLUDE; unrelated external effects, operator authority and clinical conclusions are not this business-tool surface. |

## Completion ledger

- [x] Every INCLUDE implemented through shared services/projections, internal Agent and native MCP.
- [x] New write commands retain immutable basis, SELF-only decisions and receipt/audit/Sync behavior.
- [x] Tests cover cross-farm/role/assignee/revocation, exact numbers, stale basis, retry/lost ACK and rollback/concurrency.
- [x] Baseline reads/eight writes, SELF/OWNER and BYOK regression verified on new snapshot.
- [x] Contract/discovery/rollback/drain documentation updated; independent read/write scoped reviews addressed.

Evidence: `extensions-b-affected`550/550,0failures/errors/skips (17/10,11:55); `extensions-cattle-capacity`1/1 (18/10,3:58). Includes actual Agent draft/confirmation/execution, official HTTPS SDK, native browser decisions, migration and preserved decimal/replay. Architecture10/10 and runner safety23/23 passed18/10. Earlier overlapping selections are not added to this count. Current catalog:28reads +10proposals +status; Worker never acquires Owner movement rights or delegation for the two new SELF commands. Details and rollback: [cattle proposal handoff](../../api/cattle-action-proposals-handoff.md).

Read-only inventory alone is not an implementation gate. These results do not certify bare full Core, a fresh JAR startup, final whole-system review, actual FE/client/provider integration or production activation. Native Apps/elicitation compatibility is separate group C and cannot substitute for authenticated human authorization.
