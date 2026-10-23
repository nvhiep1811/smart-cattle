---
name: react-best-practices
description: Official Vercel Engineering React and Next.js performance optimization guidelines. Contains 70 prioritized rules across 8 categories (Waterfalls, Bundle Size, Server Performance, Client Fetching, Re-renders, Rendering, JS Performance, Advanced Patterns). Use when writing, reviewing, or refactoring React/Next.js frontend code.
license: MIT
metadata:
  author: vercel
  version: "1.0.0"
---

# Vercel React Best Practices

Apply these guidelines to the installed framework/version, not as a mandate to add Next.js or another library. Read `.agents/skills/README.md` before running tooling.

Comprehensive performance optimization guide for React and Next.js applications, maintained by Vercel Engineering. Contains 70 rules across 8 categories, prioritized by impact to guide automated refactoring and code generation.

## Rule Categories by Priority

| Priority | Category | Impact | Prefix |
|----------|----------|--------|--------|
| 1 | Eliminating Waterfalls | CRITICAL | `async-` |
| 2 | Bundle Size Optimization | CRITICAL | `bundle-` |
| 3 | Server-Side Performance | HIGH | `server-` |
| 4 | Client-Side Data Fetching | MEDIUM-HIGH | `client-` |
| 5 | Re-render Optimization | MEDIUM | `rerender-` |
| 6 | Rendering Performance | MEDIUM | `rendering-` |
| 7 | JavaScript Performance | LOW-MEDIUM | `js-` |
| 8 | Advanced Patterns | LOW | `advanced-` |

## Core Principles & Actionable Rules

### 1. Eliminating Waterfalls (CRITICAL - `async-`)
- **`async-parallel`**: Use `Promise.all()` for independent asynchronous operations instead of sequential `await`s.
- **`async-cheap-condition-before-await`**: Check synchronous conditions (e.g. `if (!id) return;`) before issuing network/await calls.
- **`async-defer-await`**: Defer `await` calls into conditional branches where the resolved data is actually consumed.
- **`async-suspense-boundaries`**: Wrap slow components in `<Suspense>` to enable non-blocking UI streaming.

### 2. Bundle Size Optimization (CRITICAL - `bundle-`)
- **`bundle-barrel-imports`**: Use supported package exports and measure bundle impact. Do not invent deep import paths; preserve the installed icon library's documented import API.
- **`bundle-dynamic-imports`**: Use dynamic `import()` or `React.lazy()` for large/optional modals, dialogs, and route components.
- **`bundle-defer-third-party`**: Defer non-critical third-party analytics, logging, and heavy scripts until after initial page hydration.

### 3. Server-Side Performance (HIGH - `server-`)
- **`server-auth-actions`**: Always authenticate and validate inputs inside Server Actions and API routes.
- **`server-cache-react`**: Use `React.cache()` for per-request data deduplication.
- **`server-hoist-static-io`**: Hoist static configuration, asset declarations, and static fonts outside component render functions to module scope.

### 4. Client-Side Data Fetching (MEDIUM-HIGH - `client-`)
- **`client-swr-react-query`**: Use SWR or TanStack Query for client-side state caching, optimistic updates, and background revalidation.
- **`client-dedup-requests`**: Deduplicate duplicate network requests made across multiple components within the same render cycle.

### 5. Re-render Optimization (MEDIUM - `rerender-`)
- **`rerender-local-state`**: Keep state localized to the smallest sub-tree that consumes it.
- **`rerender-functional-updates`**: Use functional state updates (`setCount(prev => prev + 1)`) to avoid adding state variables into `useEffect` dependency arrays.
- **`rerender-memo-callbacks`**: Wrap callbacks passed to memoized children in `useCallback` and wrap expensive calculations in `useMemo`.

### 6. Rendering Performance (MEDIUM - `rendering-`)
- **`rendering-content-visibility`**: Apply `content-visibility: auto` to off-screen elements in long lists for instant scroll rendering.
- **`rendering-image-dimensions`**: Set explicit `width`/`height` or `aspect-ratio` on all images to eliminate Cumulative Layout Shift (CLS).

### 7. JavaScript Performance (LOW-MEDIUM - `js-`)
- **`js-event-debouncing`**: Debounce or throttle high-frequency events (input typing, scroll, resize handlers).
- **`js-set-map-lookups`**: Use `Set` or `Map` for $O(1)$ fast lookups instead of doing array `.includes()` or `.find()` inside loops.

### 8. Advanced Patterns (LOW - `advanced-`)
- **`advanced-transitions`**: Use `useTransition` for non-urgent UI updates to maintain 60 FPS input responsiveness.
