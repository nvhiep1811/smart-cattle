<!-- gitnexus:start -->
# GitNexus — Code Intelligence

This project is indexed by GitNexus as **smart-cattle** (23737 symbols, 61431 relationships, 300 execution flows). Use the GitNexus MCP tools to understand code, assess impact, and navigate safely.

> Index stale? Run `node .gitnexus/run.cjs analyze --index-only` from the project root — it auto-selects an available runner. No `.gitnexus/run.cjs` yet? Bootstrap with `npx`, `bunx`, or `pnpm dlx` — e.g. `bunx gitnexus@latest analyze` (npm 11 npx crash; #1939).

## Always Do

- **MUST run impact before editing.** Use `impact({target: "symbolName", direction: "upstream"})` or `node .gitnexus/run.cjs impact "symbolName" --direction upstream --repo .`; report callers, processes, and risk. Never substitute grep for graph analysis.
- **MUST analyze graph changes before committing.** Use `detect_changes({scope: "all"})` (MCP) or `node .gitnexus/run.cjs detect-changes --scope all --repo .` (CLI fallback). `partial: true` or `truncated: true` is not a clean check — a zero means unseen, not unaffected; re-run it. For regression review: `detect_changes({scope: "compare", base_ref: "main"})` or `node .gitnexus/run.cjs detect-changes --scope compare --base-ref "main" --repo .`.
- MUST warn on HIGH/CRITICAL `risk` pre-edit; never use `riskSharedAxes` to waive a HIGH/CRITICAL `risk` warning. Compare File/symbol: MCP File omits axes; Graph-RAG expands File.
- **MUST treat `risk: UNKNOWN` as unresolved, not as low.** An empty caller set is not evidence the symbol is unused — it can also mean the callers are not resolvable by the index (plain-object property access, dynamic dispatch, cross-language calls). `impact` pairs `UNKNOWN` with a `riskNote` saying so. Confirm with a text search before treating the symbol as safe to change or delete; do not proceed on the strength of a zero.
- **MUST use `query({search_query: "concept"})` for concepts/flows, `context({name: "symbolName"})` for a named symbol, or `impact` for blast radius, on read-only callers, dependencies, imports, or execution flow.** Graph first; text search only for empty/`UNKNOWN`/literals.
- For security review, `explain({target: "fileOrSymbol"})` lists taint findings (source→sink flows; needs `analyze --pdg`).

## Never Do

- NEVER edit a function, class, or method before MCP/CLI impact analysis.
- NEVER ignore HIGH or CRITICAL risk warnings from impact analysis, and never read `UNKNOWN` as an all-clear — it means the walk could not answer, which is the one verdict that requires confirming by other means.
- NEVER rename symbols with find-and-replace — use `rename` which understands the call graph.
- NEVER commit before MCP/CLI graph change analysis.

## Resources

| Resource | Use for |
| --- | --- |
| `gitnexus://repo/smart-cattle/context` | Codebase overview, check index freshness |
| `gitnexus://repo/smart-cattle/clusters` | All functional areas |
| `gitnexus://repo/smart-cattle/processes` | All execution flows |
| `gitnexus://repo/smart-cattle/process/{name}` | Step-by-step execution trace |

## CLI

| Task | Read this skill file |
| --- | --- |
| Understand architecture / "How does X work?" | `.claude/skills/gitnexus-exploring/SKILL.md` |
| Blast radius / "What breaks if I change X?" | `.claude/skills/gitnexus-impact-analysis/SKILL.md` |
| Trace bugs / "Why is X failing?" | `.claude/skills/gitnexus-debugging/SKILL.md` |
| Rename / extract / split / refactor | `.claude/skills/gitnexus-refactoring/SKILL.md` |
| Tools, resources, schema reference | `.claude/skills/gitnexus-guide/SKILL.md` |
| Index, status, clean, wiki CLI commands | `.claude/skills/gitnexus-cli/SKILL.md` |

<!-- gitnexus:end -->

# SmartCattle Architectural & Engineering Standards

## 🕒 Date & Time Standard (java.time)
- **System Audit & Tokens (`createdAt`, `updatedAt`, `expiryDate`, `issuedAt`)**: Always use `java.time.Instant` (UTC timestamp).
- **User / Business Events (Vaccination dates, medical events, insemination)**: Use `java.time.LocalDateTime`.
- **Daily Recurring Schedules (Feeding time, milking shifts)**: Use `java.time.LocalTime`.
- **Pure Dates (Birth date, entry date, lactation start)**: Use `java.time.LocalDate`.

## 🌐 API Response & i18n Standard
- Always wrap controller outputs in `ApiResponse<T>` with `code` (Machine-readable ErrorCode), `message` (Default English/Vietnamese text), and `data`.
- Handle exceptions centrally via `GlobalExceptionHandler` with unified error payload structure.

## ☕ Backend Spring Boot Standard
- Detailed in [.agents/skills/spring-boot-best-practices/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/spring-boot-best-practices/SKILL.md).
- Use constructor injection (`private final` + `@RequiredArgsConstructor`).
- Preserve versioned business REST (`/api/v1/...`), stateless application JWT and existing Redis policies. OAuth/MCP and human approval retain their protocol-specific contracts, sessions and CSRF protections.
- Organize by feature and cohesive responsibility; preserve package-private encapsulation and producer-owned API/SPI boundaries. Do not mechanically add layer folders. Keep business logic out of controllers and never expose JPA entities as public response DTOs.

## 🐍 AI Computer Vision & FastAPI Standard (Cattle Skin Disease)
- Detailed in [.agents/skills/fastapi-pytorch-vision-best-practices/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/fastapi-pytorch-vision-best-practices/SKILL.md).
- Runtime: Python 3.12+ with FastAPI, ONNX Runtime, NumPy and Pillow; use pyproject.toml/uv.lock as the dependency source of truth. PyTorch/TorchVision are training/export concerns, not required runtime dependencies.
- Single model load on container startup via FastAPI `lifespan` pattern.
- Preserve the typed contracts in vision-service schemas.py and the Core Vision client, including assessment, input assessment and screening guidance. Classification is limited to LSD/HEALTHY; confidence is not a clinical probability and HEALTHY does not exclude other diseases.
- Keep stack lean: Avoid bloated dependencies (MediaPipe, DeepStream, heavy YOLO tracking) unless explicitly required.

## ⚛️ Frontend React & Performance Standard
- Detailed in [.agents/skills/react-best-practices/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/react-best-practices/SKILL.md).
- Minimize re-renders with local state and `useCallback`/`useMemo`.
- Avoid data fetching waterfalls; use parallel `Promise.all` or SWR/React Query.
- Responsive design supporting mobile viewfinders and desktop management dashboards.

## 🛡️ Security Standard (OWASP API Security Top 10)
- Detailed in [.agents/skills/owasp-api-security/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/owasp-api-security/SKILL.md).
- Enforce strict multi-tenant BOLA checks (`farmId` validation) on every domain query.
- Protect endpoints with Redis `@RateLimit` sliding window throttling.
- Isolate S3 / Cloudflare R2 bucket access perimeters to prevent SSRF.

## 🎨 UI/UX & Design System Standards
- UI/UX Intelligence: [.agents/skills/ui-ux-pro-max/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/ui-ux-pro-max/SKILL.md) & [.agents/skills/ui-styling/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/ui-styling/SKILL.md).
- Token Architecture & Brand: [.agents/skills/design-system/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/design-system/SKILL.md) & [.agents/skills/brand/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/brand/SKILL.md).
- Never use raw emojis as icons (use clean SVGs: Lucide / Heroicons).
- Ensure minimum contrast ratio 4.5:1 (WCAG 2.2 AA) and clear focus rings for accessibility.

---

## 📚 Project Skills Registry (`.agents/skills/`)

| Skill Name | Purpose | Location |
| :--- | :--- | :--- |
| **`fastapi-pytorch-vision-best-practices`** | Vision inference (FastAPI/ONNX Runtime) | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/fastapi-pytorch-vision-best-practices/SKILL.md) |
| **`spring-boot-best-practices`** | Spring Boot 4.x, Java 21 & module boundaries | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/spring-boot-best-practices/SKILL.md) |
| **`react-best-practices`** | React, Next.js & Frontend Performance (Vercel Rules) | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/react-best-practices/SKILL.md) |
| **`owasp-api-security`** | OWASP Top 10 API Security & Multi-Tenant BOLA Rules | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/owasp-api-security/SKILL.md) |
| **`ui-ux-pro-max`** | UI/UX Design Intelligence (BM25 search, 84 styles) | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/ui-ux-pro-max/SKILL.md) |
| **`ui-styling`** | Shadcn/UI, Tailwind CSS & Accessible Component Specs | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/ui-styling/SKILL.md) |
| **`design-system`** | 3-Layer Design Tokens (Primitive -> Semantic -> Component) | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/design-system/SKILL.md) |
| **`brand`** | Brand Identity, Voice, Colors & Visual Guidelines | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/brand/SKILL.md) |
| **`design`** | Comprehensive Graphic, Logo, Mockup & Presentation Specs | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/design/SKILL.md) |
| **`banner-design`** | Creative Social, Display & Hero Banner Design | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/banner-design/SKILL.md) |
| **`slides`** | Strategic Presentation Slides (Chart.js & Layout Tokens) | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/slides/SKILL.md) |

---

## ⚡ Project Plugins (`.agents/plugins/`)

| Plugin Name | Purpose & Capabilities | Location |
| :--- | :--- | :--- |
| **`superpowers`** (obra) | Full Engineering Methodology: TDD, Brainstorming, Planning, Systematic Debugging, Worktrees, Verification | [.agents/plugins/superpowers/](file:///d:/KLTN/smart-cattle/.agents/plugins/superpowers/) |
