<!-- gitnexus:start -->
# GitNexus — Code Intelligence

This project is indexed by GitNexus as **smart-cattle** (738 symbols, 1346 relationships, 59 execution flows). Use the GitNexus MCP tools to understand code, assess impact, and navigate safely.

> Index stale? Run `node .gitnexus/run.cjs analyze` from the project root — it auto-selects an available runner. No `.gitnexus/run.cjs` yet? `npx gitnexus analyze` (npm 11 crash → `npm i -g gitnexus`; #1939).

## Always Do

- **MUST run impact analysis before editing any symbol.** Before modifying a function, class, or method, run `impact({target: "symbolName", direction: "upstream"})` and report the blast radius (direct callers, affected processes, risk level) to the user.
- **MUST run `detect_changes()` before committing** to verify your changes only affect expected symbols and execution flows. For regression review, compare against the default branch: `detect_changes({scope: "compare", base_ref: "main"})`.
- **MUST warn the user** if impact analysis returns HIGH or CRITICAL risk before proceeding with edits.
- When exploring unfamiliar code, use `query({search_query: "concept"})` to find execution flows instead of grepping. It returns process-grouped results ranked by relevance.
- When you need full context on a specific symbol — callers, callees, which execution flows it participates in — use `context({name: "symbolName"})`.
- For security review, `explain({target: "fileOrSymbol"})` lists taint findings (source→sink flows; needs `analyze --pdg`).

## Never Do

- NEVER edit a function, class, or method without first running `impact` on it.
- NEVER ignore HIGH or CRITICAL risk warnings from impact analysis.
- NEVER rename symbols with find-and-replace — use `rename` which understands the call graph.
- NEVER commit changes without running `detect_changes()` to check affected scope.

## Resources

| Resource | Use for |
|----------|---------|
| `gitnexus://repo/smart-cattle/context` | Codebase overview, check index freshness |
| `gitnexus://repo/smart-cattle/clusters` | All functional areas |
| `gitnexus://repo/smart-cattle/processes` | All execution flows |
| `gitnexus://repo/smart-cattle/process/{name}` | Step-by-step execution trace |

## CLI

| Task | Read this skill file |
|------|---------------------|
| Understand architecture / "How does X work?" | `.claude/skills/gitnexus/gitnexus-exploring/SKILL.md` |
| Blast radius / "What breaks if I change X?" | `.claude/skills/gitnexus/gitnexus-impact-analysis/SKILL.md` |
| Trace bugs / "Why is X failing?" | `.claude/skills/gitnexus/gitnexus-debugging/SKILL.md` |
| Rename / extract / split / refactor | `.claude/skills/gitnexus/gitnexus-refactoring/SKILL.md` |
| Tools, resources, schema reference | `.claude/skills/gitnexus/gitnexus-guide/SKILL.md` |
| Index, status, clean, wiki CLI commands | `.claude/skills/gitnexus/gitnexus-cli/SKILL.md` |

<!-- gitnexus:end -->

# SmartCattle Architectural Standards

## 🕒 Date & Time Standard (java.time)
- **System Audit & Tokens (`createdAt`, `updatedAt`, `expiryDate`, `issuedAt`)**: Always use `java.time.Instant` (UTC timestamp).
- **User / Business Events (Vaccination dates, medical events)**: Use `java.time.LocalDateTime`.
- **Daily Recurring Schedules (Feeding time, milking time)**: Use `java.time.LocalTime`.
- **Pure Dates (Birth date, entry date)**: Use `java.time.LocalDate`.

## 🌐 API Response & i18n Standard
- Always use `ApiResponse<T>` with `code` (Machine-readable ErrorCode), `message` (Default English text), and `data`.
- Handle exceptions centrally via `GlobalExceptionHandler`.

## ☕ Backend Spring Boot 3x Standard
- Follow Spring Boot Best Practices detailed in [.agents/skills/spring-boot-best-practices/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/spring-boot-best-practices/SKILL.md).
- Use constructor injection (`private final` + `@RequiredArgsConstructor`).
- Enforce API versioning (`/api/v1/...`) and stateless JWT & Redis TTL caching.

## ⚛️ Frontend React & Performance Standard
- Follow Vercel React Best Practices detailed in [.agents/skills/react-best-practices/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/react-best-practices/SKILL.md).
- Minimize re-renders with local state and `useCallback`/`useMemo`.
- Avoid data fetching waterfalls; use parallel `Promise.all` or SWR/React Query.

## 🛡️ Security Standard (OWASP API Security Top 10)
- Follow OWASP API Security Top 10 standards detailed in [.agents/skills/owasp-api-security/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/owasp-api-security/SKILL.md).
- Enforce strict multi-tenant BOLA checks (`farmId` validation) on every domain query.
- Use explicit DTOs for all request/response mapping; never expose JPA `@Entity` or SQLModel objects directly.
- Protect endpoints with Redis `@RateLimit` sliding window throttling and enforce internal S3 perimeters to prevent SSRF.

