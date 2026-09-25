# Super Admin console (`admin.*`)

Design: https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW · Design system: https://claude.ai/artifact/VJz5MGZmgN33jbLrwEo1np

## Adding or building a tab

1. Menu: add the item to `src/layouts/platformNav.ts`.
2. Route: add the lazy page to `tabs` in `src/routes/platformRouter.tsx`.
3. Page: `modules/platform/<tab>/pages/<Tab>Page.tsx` (default export). Blocks used only by this
   tab go in `modules/platform/<tab>/components/`.

## Data flow

Page → hook in `src/hooks/queries/admin/` (TanStack Query) → function in `src/api/admin/` →
`apiRequest()` in `src/api/http.ts`. Pages never call `fetch` directly.

- Types: `src/api/generated/` from the backend OpenAPI (`pnpm --filter web-admin gen:api`).
  Admin farms and audit logs: `platform-admin.ts`; tickets and support conversations: `support.ts`.
  Re-export the schema types you need from `src/api/admin/*.ts`; pages never import generated files.
- API not shipped yet: add a flag in `src/config/features.ts`; show "Chưa khả dụng", never fake numbers.

## UI rules

- Build from `src/components/ui` (Button, Card, Badge, Avatar, PageHeader, PageContainer,
  EmptyState, QueryState, SideSheet) and design-system colour tokens — no hex values in components.
- Every data block handles loading, error, empty and data (`QueryState`).
- Components used by two or more tabs move to `src/components/ui` or `src/components/domain`.
- Format money and dates with `src/utils/format.ts`.
- Inbox-style tabs (Tin nhắn, Ticket): one pane below `lg`, list + detail from `lg`, the
  attributes panel docks from 1400px and opens in a `SideSheet` below that. Chat threads and
  reply boxes come from `components/domain/ChatThread` and `ChatComposer`.
