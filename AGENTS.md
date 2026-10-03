<!-- gitnexus:start -->
# GitNexus — Code Intelligence

This project is indexed by GitNexus as **smart-cattle** (13546 symbols, 37341 relationships, 300 execution flows). Use the GitNexus MCP tools to understand code, assess impact, and navigate safely.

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

# SmartCattle Architectural & Engineering Standards

## 🕒 Date & Time Standard (java.time)
- **System Audit & Tokens (`createdAt`, `updatedAt`, `expiryDate`, `issuedAt`)**: Always use `java.time.Instant` (UTC timestamp).
- **User / Business Events (Vaccination dates, medical events, insemination)**: Use `java.time.LocalDateTime`.
- **Daily Recurring Schedules (Feeding time, milking shifts)**: Use `java.time.LocalTime`.
- **Pure Dates (Birth date, entry date, lactation start)**: Use `java.time.LocalDate`.

## 🌐 API Response & i18n Standard
- Always wrap controller outputs in `ApiResponse<T>` with `code` (Machine-readable ErrorCode), `message` (Default English/Vietnamese text), and `data`.
- Handle exceptions centrally via `GlobalExceptionHandler` with unified error payload structure.

## ☕ Backend Spring Boot 4x & 3x Standard
- Detailed in [.agents/skills/spring-boot-best-practices/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/spring-boot-best-practices/SKILL.md).
- Use constructor injection (`private final` + `@RequiredArgsConstructor`).
- Enforce API versioning (`/api/v1/...`) and stateless JWT & Redis TTL caching.
- Separate domain layers strictly: `Controller` -> `Service` -> `Repository` -> `DTO`. Never expose JPA `@Entity` directly.

## 🐍 AI Computer Vision & FastAPI Standard (Cattle Skin Disease)
- Detailed in [.agents/skills/fastapi-pytorch-vision-best-practices/SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/fastapi-pytorch-vision-best-practices/SKILL.md).
- Lightweight Python 3.12 + FastAPI + PyTorch 2.5 + TorchVision + OpenCV stack.
- Single model load on container startup via FastAPI `lifespan` pattern.
- Output contract format: `disease_name`, `confidence` (%), `description`, `is_healthy`.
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
| **`fastapi-pytorch-vision-best-practices`** | AI Skin Disease Classification (PyTorch/OpenCV) | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/fastapi-pytorch-vision-best-practices/SKILL.md) |
| **`spring-boot-best-practices`** | Enterprise Spring Boot 3x, Java 21 & REST Standards | [SKILL.md](file:///d:/KLTN/smart-cattle/.agents/skills/spring-boot-best-practices/SKILL.md) |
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
