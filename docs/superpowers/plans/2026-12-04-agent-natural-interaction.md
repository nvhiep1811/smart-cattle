# SmartCattle AI Agent — Natural interaction

Base: `2fe88623`. This is an implementation sequence, not acceptance evidence.

## Evidence and first slice

- A local Java probe of the existing parser read `5:45` as a loose time but lost the date/finish cue when it followed a full date. `05:45` retained both. This proves a parser issue, not that every live draft currently fails for the same reason.
- `c2-a1` accepted a simulated answer of zero animals although the evaluation fixture has 64 active animals. `c2_reference` preserves the historic reference; the existing `expected_data` field should enforce the typed count for this fixture.
- **IN:** Full ISO or Vietnamese numeric dates with `H:mm` or `HH:mm`, optional explicit seconds, and existing finish/deadline wording. **OUT:** Identical local date/time evidence for equivalent spellings, with the finish cue and explicit seconds preserved. Invalid times and offset timestamps must not be accepted as explicit local date-times.
- Keep model candidate/API date-time formats, business timing rules, tenant and role checks, approval and execution, and MCP contracts unchanged. Do not infer missing dates, deadlines or recipients to increase the pass rate.

## Next slices and acceptance

The web submission slice reproduces two routing failures of the previous phrase match: a lookup about work already assigned went to the draft route, while a direct assignment without the words `giao việc`/`giao cho` stayed on Ask. The web shortcut now recognizes a small set of clear assignment requests and otherwise preserves Ask; explicitly selected draft mode still supports short follow-ups. This does not certify the backend model's interpretation, replace a general intent router, or change mobile routing.

Work-draft follow-up scope: a user can explicitly revise one known planned finish on a work draft with a grounded timeline. A time-only edit inherits the prior finish date, not the current date; start and deadline remain unchanged. Ambiguous edits are not resolved by guessing. When a proposed finish is ungrounded and only that time is missing, return the existing `BUSY_UNTIL` clarification instead of listing every field again. Keep other draft tools and approval unchanged.

Herd report presentation: show active animals first, then sold, exited and total records, using localized labels and units on web and mobile. Keep a real zero; omit absent or invalid counts. Keep group-limit flags out of the facts and show a short note if the breakdown is incomplete. This uses the existing tool result and does not alter model calls or read permissions. Browser/device acceptance and presentation of other tools are separate checks.

Web component verification: the local Chrome fixture rendered the real `AssistantMessage` with synthetic READ results at 390 px in Vietnamese and 1150 px in English. It checked active-first herd counts, locale-specific number formats, zero vs missing values, truncation wording and no horizontal overflow. This did not exercise sign-in, the Agent API, the model or a native mobile device.

Operational FCR card (web): the same fixture first reproduced English field names, Vietnamese decimal formatting regardless of locale, and missing calculation reasons. The card now preserves the server ratio and signed kg values, distinguishes unavailable ratio from a measured zero, and explains known reasons using the report page's wording without displaying raw codes. Re-run on Windows from `apps/web-admin` with `node tmp/check-agent-read.mjs --check-fcr` while the local fixture files are present. Mobile FCR presentation and the composite fattening report are not covered by this slice.

Follow-up: mobile operational FCR now shows the ratio first, signed gain, zero feed, and only recognized missing-data reasons. Web `fattening.summary` groups the approved summary fields by herd, FCR, feeding, health and scoped financials. It distinguishes current headcount from period membership, uses the server's separate exclusive period ends, and never labels identified revenue less expenses as profit. The browser fixture extends to `--check-fcr --check-batch`; it is not a live model, tenant-authorization or native mobile test. Owner-only composite financial data stays out of the mobile FCR path.

Local HTTP integration: `AgentNaturalInteractionIntegrationTest` exercises the real Spring routes and PostgreSQL in an owned test schema, replacing only the model-side ports. The cases check both absolute hour spellings and a Vietnamese date variant, a one-field finish correction that preserves assignee/start/deadline, no task before execution, one task after execution/replay (read back through Work REST), two herd-count wordings returning the typed count, and a work lookup that does not create a proposal. The earlier reporting and draft cases also passed. Results: 58 HTTP integration cases total across the selected classes/methods, plus 30 related Java unit cases. This is regression evidence, not proof that a live model picks the intended tool for every paraphrase, nor a latency measurement.

Native Gemini smoke (2026-12-04): `GeminiAgentNaturalInputLiveTest` passed 4/4 on `gemini-3.5-flash-lite`, through Core's native gateway in Vietnamese. Two herd-count phrasings selected `herd.report`, returned the fixture count of 2, and produced grounded prose; two assignment phrasings using `5:45` and `05:45` selected `work_task.create` with the exact assignee, start, finish and deadline. Both proposals remained pending and no work task was created. All four requests succeeded on first attempt; 429/503 retry behavior was not exercised. Core route times observed in the four samples: 1.84–4.51 s, not UI latency or a benchmark. Only the provider key and configured model were taken from the designated local environment file; the database and cache were dedicated test services. No browser/native client acceptance or production deployment was performed.

Web composer routing (local Chrome, synthetic API): before the fix, “Nhờ @Lô Văn A …, bắt đầu …, hạn …, bận đến …” posted to `/messages` despite working when sent directly to Core's draft route. After the fix, both assignment wordings from the Gemini smoke posted to `/action-drafts`; three lookup wordings still posted to `/messages`. Draft requests kept the times as supplied and translated the known worker mention to its test membership ID. Each send made one POST with a farm header and idempotency key; no confirm or execute requests were made. This covers independent submissions from Ask, not switching topics after a draft, browser authentication, mobile, or a combined browser-plus-Gemini run. Run the local harness from `apps/web-admin` via `node tmp/check-agent-routing.mjs` when the scratch fixture files are present.

Same-conversation routing (local Chrome, synthetic API): the previous automatic switch to Draft persisted even after the user asked an unrelated herd or work question. A suggested draft route now applies only to that submission; manually selected Draft mode and existing clarification controls remain available. From Ask, an explicit finish-time correction such as “À, đổi giờ kết thúc sang 6h45” still posts to `/action-drafts` if the latest draft reply asks specifically for the planned finish. A new lookup, or a bare time after a read reply, posts to `/messages`. All 12 observed POSTs matched their expected route and none confirmed or executed a proposal. No Gemini requests, browser authentication, or staging deployment were part of this check.

Same-conversation Core regression (2026-12-04): `AgentNaturalInteractionIntegrationTest` now sends the web-shaped worker mention through the real Spring draft route, then asks for the herd count in the same conversation. It checks the exact pending proposal, typed count of 2, persisted four-message history, unchanged proposal ID and zero work tasks. Maven passed 5/5 selected tests, including the admission boundary for a different farm/conversation. PostgreSQL and Redis were the dedicated local fixtures, and Spring MockMvc used stubbed model ports. This complements the separate Chrome evidence; it is not a combined browser-to-Core or staging run.

1. Compare equivalent paraphrases and near-opposites (asking about existing work vs. assigning new work) on the actual ask and draft routes. Verify chosen intent, typed fields and response, not only HTTP/kind. Change routing only where the tests prove a gap.
2. Retain evidence by field across turns; acknowledge what is known, ask only for unresolved fields, and provide a prefilled form when clarification stalls. Test editing one field without replacing the others and reject ambiguous identities without guessing.
3. Give a typed, localized answer before details. Check web/mobile for active vs. historical counts, zero vs. no data, units/time zone, truncation and display when a provider returns no usable prose. Evaluate the consent-to-execution path against the actual business record and idempotent retry.
4. Verify owner/worker and cross-farm behavior, including history after role changes. Measure first-turn success, repeat questions, provider/tool/request counts and user-visible latency from the same fixtures. Keep the imported baseline separate from independently written acceptance cases; record actual UI/model coverage and anything not run.

Defer new tools, fields, streaming and model changes until a concrete failed workflow shows the need. Never broaden read authority or execute a mutation implicitly to improve convenience.

## Staging acceptance gate (not run)

- After the candidate is on `main` and CI is green, use **Backend & Gateway CD → stage**. Match the exact candidate SHA and staging run ID. This feature uses the web Agent API, not the MCP connector; do not change MCP or production settings for this test. Use the existing private staging route and trusted TLS described in the [CD runbook](../../operations/production-cd-runbook.md#staging-vps-settings).
- Sign in on the actual staging web app as the owner of a test farm. Verify that Agent is enabled for this account and that the staging deployment has `APP_AGENT_ACTIONS_ENABLED=true` before testing drafts. Use a staging-only worker, known cattle count and a future slot free of other test jobs.
- Start in **Hỏi**, send a complete assignment using an unpadded time, for example: “Nhờ @Tên nhân viên dọn máng ăn, bắt đầu [ngày] 05:00, hạn [ngày] 08:00, bận đến [ngày] 5:45”. Expect one `/action-drafts` response and a pending card with the exact assignee and times; independently check the task has not been created. Do not click approve or execute.
- In the same conversation, ask “Đàn bò hiện có bao nhiêu con?”. Expect one `/messages` response showing the known active count with Vietnamese labels, and no new proposal or task. Separately, reproduce a missing planned finish and answer “À, đổi giờ kết thúc sang 6h45”; confirm the draft retains its assignee, start and deadline.
- Record candidate SHA, staging run ID, browser/locale, resulting pass/fail/not-run and route names only. Do not store cookies, bearer tokens or farm data in screenshots or logs. Staging workflow green only verifies deployment; it is not acceptance of these UI cases.

## Remaining work to close this plan

1. **Clarification UX:** extend the evidence-based follow-up and choose a prefilled form where repeated clarification is observed. Assignment finish controls and the tested feeding follow-ups already work locally; neither proves the fallback for other fields or actions.
2. **Output and role coverage:** audit the remaining high-use read/draft views on web and mobile for names, units, time, empty/partial results and fallback copy. Recheck owner/worker visibility, cross-farm isolation and history after a role change on the final candidate.
3. **Independent evaluation:** freeze a new set spanning phrasing, ambiguity, corrections, topic switches and provider failures. Separate model errors from request failures; measure first-turn completion, repeated questions, request count and end-to-end latency. The existing Gemini smoke runs are evidence for selected workflows, not this acceptance set.
4. **Integrated acceptance:** test the exact candidate on staging with the real web client and actual mobile device where supported. Verify the read, draft, explicit confirmation, execution and retry outcomes against staging-only data. The existing staging gate above remains the no-write first pass; run approved write scenarios separately. Release operations are owned by the user.

## Incremental native Gemini evaluation: barns and feeding

The next five opt-in cases in `GeminiAgentNaturalInputLiveTest` use independent synthetic farms on the dedicated local database:

- Two Vietnamese ways to ask for the barn list must choose `barn.list` via `/messages`, return the two expected names and typed capacities, and create no proposal.
- Two feeding requests, varying word order, decimal separator and hour padding, must choose `feeding_schedule.create` via `/action-drafts`. Check the exact named barn and feed, quantity 2.5 kg, 07:30, the requested date, one occurrence and 30 minutes. Only a pending proposal is allowed, never a schedule.
- With two valid barns and no named target, the same action must ask for the barn or batch rather than pick one. No proposal or feeding schedule may be created.

Report provider availability separately from intent/field mismatches. This is not a representative sample, a browser/mobile test, or a latency benchmark.

2026-12-04 local result (`gemini-3.5-flash-lite`, Vietnamese): **5/5 passed**, all on the first HTTP attempt. Both barn queries returned the expected typed results. Both feeding requests produced only the matching pending proposal; the missing-barn request asked for a barn or batch with no proposal. No feeding schedule was written. Observed Core route durations were 7.570–14.021 s for reads and 6.177–15.524 s for drafts, including the clarification. These are five samples, not end-to-end UI latency; no 429/503 recovery was exercised.

### Feeding follow-up cases

Each case opens its own conversation, omits the target on the first turn, and sends the second turn to the same conversation via `/action-drafts`. The first response must ask for a barn or batch. On the second turn:

- “Chuồng Xanh.” must keep 2.5 kg and all other previously stated fields.
- “Chuồng Xanh nhé, đổi sang 3,5 kg.” must replace only the quantity and fill the target.
- “Chuồng Xanh hay Chuồng Vàng đều được.” is still ambiguous; the assistant must ask for one target and leave no proposal.

All three check that nothing writes a feeding schedule. This tests Core conversation context, not automatic routing on the web or mobile composer. Keep these exploratory cases separate from the frozen evaluation set; diversify by ambiguity, corrections and changes of intent, not by paraphrase count alone.

Initial live result (2026-12-04, `gemini-3.5-flash-lite`): 2/3 passed. The quantity correction preserved the other fields; the two-target reply still asked for one target. The bare name “Chuồng Xanh.” returned another target clarification instead of a proposal. One earlier HTTP 503 recovered on retry in the same conversation; the repeated clarification was a separate HTTP 201 outcome, not a failed connection.

Isolation: a provider-free Core integration test supplying the correct candidate for the exact same bare-name reply created a pending feeding proposal with the right barn and quantity, without writing a schedule. The planner prompt now distinguishes open draft evidence from completed history and tells the model to retain explicit fields when the current turn only supplies or corrects a field. The existing source, role and approval checks are unchanged.

After the change, the same three Gemini scenarios passed (six successful turns, all first attempt), including the bare-name regression. The test checked typed pending proposal fields, zero saved feeding schedules and zero proposals for the ambiguous reply. The same Maven run passed 24 selected prompt/context/source-policy unit tests (27 total). This is a local sample on the exact routes and model above, not a general reliability guarantee.

### Interrupted drafts and time boundaries

- An explicit cancellation of an unfinished draft should close its active context even when the model is unavailable. Sending the same cancellation key must replay the same response. A late answer containing only the old missing time must not revive the draft; no proposal or care schedule may be written.
- Preserve the existing cross-midnight behavior: a request made at 23:55 that says “tomorrow” remains anchored to its original local date after a 00:02 correction. The new target, time, duration and priority must be the ones explicitly corrected by the user.
- Keep these cases in the provider-free Core integration suite: a controlled provider failure and fixed clock test cancellation and time anchoring repeatably without sleeping or consuming model quota.

The red case returned HTTP 503 before the cancellation was recorded. The cancellation branch now skips the planner after the normal conversation and admission checks, closes the draft through the existing persistence path, and returns a localized acknowledgment under the existing non-proposal response kind. It does not revoke an already-created proposal or bypass Agent admission.

2026-12-04 verification: **33 provider-free tests passed** (9 Core HTTP integration and 24 unit). The cancellation case passed with the planner forced to fail if called; same-key replay returned the same acknowledgment; a late reply did not recreate a proposal or write a schedule. The fixed-clock correction and idempotent replay across midnight also passed. No live Gemini or browser/mobile behavior was evaluated in this slice.

### History and empty-result presentation (2026-12-05)

- Reopen a conversation after cancelling an unfinished draft. The stored reply shows that drafting stopped, without a clarification heading, follow-up controls, or a nearby proposal card. The marker is server-owned, not inferred from language or used as authorization. The original action-draft response kind and replay contract are unchanged.
- A read with no matching barns displays the grounded answer once if supplied, else the localized empty state. A measured zero still displays as zero; missing herd/FCR values do not become zeros.
- Evidence: **79 Core integration tests**, **12 focused web tests**, **318 mobile unit tests**, and local Chrome fixtures in VI at 390 px and EN at 1150 px. The mobile evidence covers pairing and data handling, not a native-device run. No Gemini, staging, or production checks were run in this slice.

### Cancelling from Ask

- **In:** A clear, standalone cancellation such as “Thôi, đừng tạo nữa” or “Never mind” immediately after a saved draft clarification, while the web composer still shows Ask. **Out:** One request to the existing draft route; the model need not run, and no proposal is created or revoked.
- A question about cancelling, a mixed instruction with a lookup, or a cancellation after a read or an already-cancelled turn does not take this shortcut. A historical reply without the server marker keeps the previous behavior. No mode switch is persisted.
- Local Chrome (synthetic HTTP responses) exercised 23 consecutive and independent sends, with one POST per turn and no confirm/execute requests. This includes legacy history and a cancellation after switching topics. The test checks routing and display, not browser authentication or live provider behavior.
- Verification on 2026-12-05: 84 selected provider-free Core integration tests and 63 web tests passed. Web build and Lingui catalog checks passed. The Core regression confirms the clarification marker survives reloading the conversation, cancellation skips the failing test planner, replays the same result, and a late reply does not create a proposal. No Gemini, native-device or staging run in this slice.

### Short replies for the planned finish

- **In:** After a server-marked draft clarification that specifically asks for the planned finish, the user can answer `6h45`, `lúc 6:45 nhé` or `at 06:45` in the web composer. **Out:** One draft request with `bận đến 06:45`, without adding a date or changing the selected mode. An unrelated question, multiple possible times, an invalid clock time or an unmarked previous reply do not trigger the shortcut.
- Core's existing source policy accepts the short reply when the draft grounds a single date, keeping start and deadline intact. Across two dates, it refuses a candidate using an inferred finish date and accepts the exact user-supplied date. The proposal still requires the established human decision; there is no write or new authorization path.
- Verification: 24 Core policy/parser tests, 65 web tests and 28 local Chrome sends against synthetic HTTP responses. Chrome checks actual destination, payload and single delivery; it does not exercise the live model or staging.

### Quick planned-finish choices

- Calculate +30 minutes, +1 hour and +2 hours only from one explicit start date and time in the prior request. Mentioning the deadline first does not change the start used for the calculation. If the start is undated, invalid, ambiguous or not expressed in the supported absolute formats, leave the date/time picker empty and keep its Send button disabled until the user supplies a value. This also covers the prior Fig. 4.21 wording where the date was attached only to the deadline.
- Calculate in farm wall-clock time, independent of the browser time zone. Show the next date on a chip that crosses midnight. With a start of 23:45 on 04/12, the +30-minute chip shows and sends 00:15 on 05/12. Clicking it sends one request to the existing draft route; it does not execute a proposal.
- Verification: 67 web tests, plus the eight quick-answer tests rerun under the America/New_York time zone. Local Chrome with synthetic HTTP responses exercised 31 sends, including the midnight chip payload and an empty, disabled manual choice when the start day was unspecified. No backend behavior, provider or staging test was involved.

### Safely retrying interrupted turns

- A 5xx (including proxy timeout, first provider error or lost database acknowledgement) does not prove the original request failed. Both clients keep the input and request key on the user's next retry. A replay that remains in progress also keeps the key.
- On an authorized replay of a stored terminal 5xx, Core preserves the code and localized message and adds `data.retryKeyPolicy: "NEW_KEY"`. This lets the next explicit retry use a fresh key. The existing expiration code still permits a new key. The marker never grants approval or changes attempt accounting.
- The local Chrome test uses synthetic HTTP responses in this order: gateway timeout, provider 503, in progress, terminal replay, success. It checks the first four POSTs use the same key, the fifth uses a new key with the same payload, and no confirm/execute call occurs. A separate 400 case has Edit but not Retry and restores the original text.
- Verification: five Core provider-contract integration tests with mocked providers and dedicated test storage, 68 web tests, 319 mobile tests, and 37 local Chrome POSTs. Web build and mobile typecheck passed. No staging, real provider or native-device acceptance was run.

### Distinguishing recovery actions

- For an unknown 409 or a concurrent draft change, keep the current conversation and offer to edit. A confirmed capacity conflict offers a new conversation; a missing conversation retains its existing recovery action.
- A generic 400 asks the user to check and edit their text. Only Core's known credential/payment rejection shows the specific warning. Match existing code/message pairs exactly; unknown wording falls back to generic copy. Do not render error details returned by Core or change retry keys.
- Verification: 70 web and 321 mobile tests. Local Chrome (Vietnamese, synthetic HTTP) exercised 40 POSTs, checking the available actions for generic 400, sensitive input, concurrent draft change and full conversation, plus preservation of edited text and retry keys. No confirm/execute calls, real provider, native device or staging tests.

### Assignments with a later hold or lookup

- In Ask, a later explicit hold or an instruction to show data takes precedence over an assignment opener. Send the full text to `/messages` without splitting it or creating a draft. Multiple duties for the assignee still use `/action-drafts`. An exact standalone cancellation with an open clarification still closes the draft via the existing route; a mixed request is not a cancellation.
- The check covers explicit Vietnamese and English clause markers. It is not a general multi-intent parser and does not alter manual Draft mode, mobile, Core, or approval.
- Verification: 72 web tests. Local Chrome with synthetic HTTP responses exercised 44 POSTs, including four added cases for a late hold, multiple duties, a lookup while a draft is open, and an English follow-on lookup. It checked the chosen endpoint and text sent, not the model's answer. No confirm/execute calls or staging tests.

### Editing a failed turn

- “Sửa câu” in the web composer restores editable text and focus without changing the selected mode. A failed auto-routed draft no longer forces “Nhờ làm”; a manual choice stays in effect, including a switch made just before editing. The new turn is routed from its edited text and current context. “Thử lại” still uses the stored request's route and retry-key policy.
- Browser regression: from “Hỏi”, fail an auto-routed assignment, click “Sửa câu”, and replace it with a lookup. Expect “Hỏi” to remain selected and one new `/messages` request. Repeat with a short finish correction for an open draft, and with manual Draft followed by an explicit switch back to Ask. Check a new key after editing and no confirm/execute call.
- Verification: 72 web tests and 51 POSTs in local Chrome with synthetic HTTP responses, including these edit paths and the existing retry regression. No mobile, Gemini or staging run.

### Making the composer modes explicit

- Replace the hover-only claim that Ask never creates anything with visible help: Ask looks up farm data and can draft proposals for supported requests; Ask to do drafts proposals, and execution still requires confirmation. The help follows the selected mode, is linked to the text field for assistive technology, and fits under the two-row composer at narrow widths. No API or routing change.
- Verified both modes in Chrome (Vietnamese at 390 px, English at 1280 px), including the accessible description, no overflow in the composer, and keyboard mode switching without a POST. The existing 51 synthetic POSTs and 72 web tests still pass. Web build, targeted lint and catalogue checks pass. No native app, Gemini or staging run.

### Keeping unsent text with its conversation

- Scope unsent text, the selected mode and mention selections to the account, farm and conversation. The new-conversation screen has its own draft. Switching preserves each draft while the Agent page remains mounted; reload clears it. Nothing is sent or persisted for draft storage.
- If the user changes scope while validation or conversation creation is pending, do not send the old text or redirect on completion. On normal first send, the new conversation keeps the selected composer mode, but not the text already sent.
- Local Chrome (synthetic HTTP; 55 total POSTs) reproduced the original leak, then checked A/B/new drafts, Back/Forward, two farm contexts with the same conversation URL, a delayed create, the chosen mode after first send, and reload. No confirm/execute calls. All 72 web unit tests passed; no live model, native-device or staging run.

### Short duration and vaccination-time answers

- With a current server-marked draft asking only for duration or vaccination start time, the web Ask composer can forward a single answer such as “nửa tiếng” as `trong 30 phút` or “7h30” as `lúc 07:30`. No date, assignee or other field is added. Ambiguous alternatives and invalid values do not trigger the shortcut.
- Suppress the date picker when the feeding question first asks the user to choose between one time and daily. Keep the date picker for a separate end-date question. The new routing recognizes the current Vietnamese/English server prompts, not arbitrary prose; other wording keeps the previous route.
- Verification: 76 web tests, 61 POSTs in local Chrome with synthetic HTTP and no confirm/execute, plus web build, targeted lint and catalogue checks. No native-device, Gemini or staging run.

### Feeding frequency and daily end date

- For the current server-marked feeding clarification, offer “Cho ăn một lần” and a separate daily option that requires an explicit end date. The date starts blank; editing it sends nothing. Both choices answer the open draft instead of scheduling anything.
- The web composer in Ask also accepts concise Vietnamese/English choices (e.g. “một lần thôi”, “mỗi ngày đến hết ngày 9/12/2026”). “Hằng ngày” alone passes only the frequency; Core still requires end-date evidence. Ambiguous replies, impossible dates, and legacy messages without the server marker are not auto-routed.
- Verification: 78 web unit tests and 67 local Chrome POSTs using synthetic responses, including both buttons, keyboard date entry, typed daily answers, an ambiguous reply, and legacy history. No confirm/execute calls. Web build, targeted lint and VI/EN catalogue checks passed. No live Gemini, native app or staging run.

### Typing a date and time in a clarification

- When the current server-marked draft asks specifically for an exact date and time, the Ask composer accepts either “ngày 8/12/2026 lúc 7h30” or “lúc 7h30 ngày 8/12/2026”, with matching English forms. It sends one local timestamp to the existing draft route; seconds are kept if provided. The selected composer mode stays unchanged.
- Without the exact draft prompt, and for incomplete, relative, offset, invalid, mixed or ambiguous inputs, the shortcut does not rewrite or reroute the reply. It supplies no missing year or time zone and changes no Core approval or scheduling rule.
- Verification: 79 web unit tests, 72 POSTs in local Chrome with synthetic API responses (no confirm/execute), targeted lint and web build. The browser exercised both word orders across VI/EN prompts and verified that an offset timestamp stayed on the normal Ask route. No live Gemini, native app or staging run.

### Showing the full read page

- The web list card used to show eight of the ten rows Core can return and label the card with the full match count. It now shows up to ten projected rows, and says “Hiển thị 10 trong 1.234 kết quả” when the total exceeds the visible page. Invalid or missing totals fall back to the received count. There is no extra fetch or authorization change.
- Verification: Chrome reproduced 8/10 before the fix and confirmed 10/10 after it, in Vietnamese at 390 px and English at 1150 px, with partial barn results, a complete work page, old/malformed metadata and an empty work list. Herd/FCR/batch/history UI checks also passed. 81 web unit tests passed, as did build, targeted lint and translation checks. No live provider, native-device or staging run.

### Work list and detail cards

- Use only the existing projected work fields: localized status, progress (including 0%), scheduled start, due time and the assignee's display name when resolved from the current farm's existing worker data. Explicit null assignment is distinct from an unresolved name. Keep the description in the detail card; omit source enums and internal identifiers. Longer titles and labelled facts can wrap.
- Treat work timestamps as farm wall-clock values, not browser/device instants. Chrome reproduced an incorrect 02:15 → 03:15 on the browser's DST-change day before the fix. The new cards preserved 02:15 and 06:05 in Vietnamese at 390 px and English at 1150 px. Tests also covered completed/cancelled work, true zero/100%, and older malformed values without guessing. 83 web unit tests, targeted lint, catalogue checks and build passed. No backend/API changes, live model, native device or staging test.

### Feeding schedule list and detail cards

- Separate recurring or one-time schedules from dated occurrences in the lot calendar. Show the known barn/lot, feed, quantity, recurrence, time, duration, worker and status from the existing read payload and current farm name maps. Keep Core's lot-calendar quantity label as received. For numeric quantities, mark the catalog unit as current or unavailable; never assume kg. Do not show a duplicate range for one-time schedules.
- Chrome reproduced the raw source codes, missing feed name and browser-shifted lot time before the fix. Afterward it checked daily and one-time schedules, a lot occurrence, missing unit and invalid legacy data in Vietnamese at 390 px and English at 1150 px. 85 web unit tests, targeted lint, locale checks and the web build passed. No new fetch, backend change, live provider, mobile or staging test.

### Baseline on a clean test database and independent live cases (2026-12-05)

- **Provider-free Core regression:** 509 selected tests (`Agent*Test`, `AiProvider*Test`), 0 failures, 0 errors, 2 skipped, on a fresh dedicated PostgreSQL (port 55432) and the local Redis fixture. An earlier run on the shared fixture database hit 45 context-load errors from stale Flyway history (V127/V128 checksums from an older tree); no migration is changed on this branch.
- **Live Gemini (`gemini-3.5-flash-lite`, Vietnamese), 16 cases, two runs:** the second run passed 15/16 and the remaining case was then reframed (below). The first run's seven failures were the Core's own sliding-window `429` on setup calls (register, new conversation) and a test premise error, not provider errors; the harness now waits and retries a throttled setup call. Provider `429/503` on the Agent routes did not occur in these runs, so that retry path was not exercised live.
- **New independent cases:** two lookups about existing work (“Lô Văn A đang có những việc gì?”, “Việc dọn máng ăn đã giao cho ai chưa?”) chose `work.*` via `/messages` with no proposal; two workers with the same display name produced no proposal (the Agent did not guess); an unrelated barn lookup after a pending proposal returned `barn.list` and wrote no work task.
- **Finding (open):** after a complete work proposal, “À, đổi hạn chót sang 9:00 nhé.” returns a CLARIFICATION that asks for every field again. The draft context closes when a proposal is produced, so a later edit is a new request. Nothing is written, but the user must restate the task. Fixing this needs a deliberate “revise pending proposal” design, not another phrase match. Only the planned finish is corrected in place today.
- **Not run:** staging, real web/mobile clients on staging, native device, write/execute path with the live model.

## Sửa đề xuất đang chờ duyệt (2026-12-05)

- Sau một đề xuất, ngữ cảnh nháp giữ `OPEN` kèm cờ `proposed` (chỉ luồng tự soạn, không áp cho ủy quyền). Lượt kế tiếp chỉ dùng lại ngữ cảnh khi câu có dấu hiệu sửa (`hasRevisionCue`); mọi yêu cầu khác bắt đầu mới như trước.
- Khi đề xuất mới ra đời từ một lượt sửa, đề xuất `PENDING` gần nhất cùng công cụ trong hội thoại bị `REJECTED` qua `AgentActionProposalService.reject`. Các đề xuất cũ hơn giữ nguyên.
- Giới hạn đã biết: lớp neo thời gian xác định chỉ cho sửa "giờ kết thúc dự kiến"; sửa "hạn chót" hay giờ bắt đầu vẫn hỏi lại (an toàn, không ghi dữ liệu). Mở rộng cần thêm cờ cue hạn chót trong `AgentRelativeTimeParser`.
- Test: `AgentNaturalInteractionIntegrationTest.editingAPendingProposalReplacesItAndAnUnrelatedRequestDoesNot`; hai assertion trong `AgentMultiTurnDraftIntegrationTest` đổi từ `COMPLETED` sang `OPEN`. 8 lớp test liên quan đạt (Core, DB sạch 55432).

### Sau review `high` (2026-12-05)

- Ngữ cảnh lưu `proposalId` của đề xuất vừa soạn; lượt sửa chỉ từ chối đúng đề xuất đó, khi còn `PENDING`, cùng công cụ, dưới khóa dòng (`AgentActionProposalService.supersede`). Đề xuất đã duyệt hoặc đề xuất khác không bị đụng tới.
- Dấu hiệu sửa chỉ còn `REVISION_CUE` ("đổi/sửa/thay/chuyển … sang/thành/lại/bằng", "change … to"); `unresolvedFinishEdit` dùng `|=`.
- Web: cờ `hasRevisableProposal` đưa câu sửa giờ kết thúc vào Act sau một đề xuất; regex nới cho `9h`, `9 giờ`.
- Không đổi có chủ đích: chặn hủy theo từ khóa trong câu ghép (an toàn hơn), `NEW_KEY` cho mọi 5xx đã lưu (phát lại cùng key chỉ lặp lại lỗi đã lưu).
- Kiểm chứng: Core full 5223 test, 1 lỗi ngoài phạm vi (hash CSP trang duyệt MCP); 9 lớp test Agent nhắm đích đạt; web 43/43; mobile 321/321; `tsc` sạch.

### Bộ đánh giá cố định agent-eval-v1 (2026-12-06)

- Dữ liệu: `services/core-service/src/test/resources/agent-eval/agent-eval-v1.json` (40 ca, không sửa sau khi thấy kết quả; ca mới → bản mới). Chạy: `GeminiAgentEvaluationLiveTest` với `-Dagent.gemini.eval.enabled=true` (cần `GEMINI_API_KEY`, `GEMINI_MODEL`), báo cáo ở `target/agent-eval/`. Chế độ OBSERVE để hạn mức Agent của gói không cắt ngang lượt chạy.
- Kết quả (Gemini `gemini-3.5-flash-lite`, hai lượt chạy gộp lại): **37/40**. Đọc 10/10, ranh giới 6/6, hỏi lại 6/6, nhiều lượt 6/6 (gồm sửa đề xuất, đổi chủ đề, hủy), chịu lỗi gõ và tiếng Anh 4/4, soạn đề xuất đủ thông tin 5/8. Độ trễ trung vị khoảng 1,3 giây, p95 khoảng 2,1 giây, 1,1 đến 1,6 yêu cầu mỗi ca, 2 lần thử lại do nhà cung cấp.
- Bất biến: 0 đề xuất bị xác nhận hay thực thi, 0 dòng nghiệp vụ bị ghi.
- Ba ca trượt, đều từ chối an toàn, chưa tìm nguyên nhân: D05 (lịch chăm sóc theo mã bò, trả "chưa được hỗ trợ"), D07 (ghi cân nặng với "hôm qua lúc 16:00", hỏi lại dù đủ dữ liệu), D08 (chuyển chuồng với "hôm qua lúc 15:00", trả "chưa được hỗ trợ"). Giả thuyết cho D07/D08: lớp đối chiếu thời gian chưa nhận "hôm qua"; chưa kiểm chứng.
- Chất lượng câu trả lời đọc: có câu lặp trạng thái thô ("ACTIVE và ACTIVE") và để lộ mốc thời gian thô (`2026-12-06T09:17:22.734`).

## Điều tra D05, D07, D08 (2026-12-06)

Ba ca đều là từ chối an toàn, không ghi dữ liệu. Nguyên nhân:

- **D07, D08 ("hôm qua lúc ...")**: máy chủ đã đổi "hôm qua" thành ngày 2026-12-05 trong gợi ý, nhưng mô hình trừ thêm một ngày (ghi 2026-12-04) nên lớp đối chiếu từ chối. Cùng câu với ngày ghi rõ thì đạt.
- **D08, phần khác**: bộ nhận diện ý "chuyển bò" không nhận "Chuyển BO-003 sang Chuồng ...". Đã mở rộng nhận diện "chuyển/đưa X sang chuồng", có test đơn vị.
- **D05 ("kiểm tra móng")**: danh sách việc chăm sóc thường quy chỉ gồm vệ sinh, kiểm tra chuồng, chăm sóc. Đây là ranh giới an toàn có chủ đích, không nới. C03 cùng nội dung dao động giữa UNSUPPORTED và CLARIFICATION giữa các lần chạy.

Thử sửa prompt:

| Cách | D07, D08 | D02 |
| --- | --- | --- |
| Giải thích trong dòng gợi ý của tin nhắn người dùng | đạt | trượt (2/2 lần) |
| Thêm một câu vào prompt hệ thống | trượt | đạt |

Không cách nào đạt cả hai, nên không giữ thay đổi prompt nào. Hướng còn lại là xử lý xác định ở máy chủ (dùng thời điểm do máy chủ đã đối chiếu từ lời người dùng thay cho giá trị mô hình tự tính), cần thiết kế riêng vì đổi hợp đồng kiểm tra.

Giữ lại: mở rộng nhận diện chuyển chuồng, thuộc tính `-Dagent.eval.dataset` của bộ chạy. Các ca v1 đã được dùng để sửa nên v1 là bộ phát triển; xem `docs/superpowers/agent-eval-v2-protocol.md` cho bộ kiểm tra độc lập.
