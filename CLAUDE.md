# Project notes for Claude

Spring Boot 3 + PostgreSQL 16 server (`server/`), React SPA (`web/`), Playwright suite (`e2e/`), all run by `docker compose`. Requirements: `docs/SPEC.md`; design: `docs/ARCHITECTURE.md`; plans: `docs/plans/`.

## Flyway migration ranges

Each track numbers its migrations only inside its own range, so parallel branches never collide on a version.

| Range | Owner |
|---|---|
| V1–V99 | Core (accounts, sessions, rooms, access policy); already in use: V1, V2 |
| V100–V199 | Messages |
| V200–V299 | Contacts |
| V300–V399 | Room admin |
| V400+ | Later tracks: claim a block of 100 here before the first migration |

- Inside a range, number upward with no gaps (V100, V101, …). Never edit or renumber a migration that has been merged.
- A migration may only depend on tables from core or from its own range. If a track needs another track's table, that track's migration must be merged first.
- Flyway `outOfOrder` is enabled **only** by the `local` Spring profile (`application-local.yml`; `docker compose` activates it through `APP_PROFILE`, default `local`). That lets a dev database that already holds V2xx accept a V1xx merged later. Never enable it in `application.yml` or any other profile. Fresh databases and tests always apply versions in numeric order.

## Parallel work rules

Three feature tracks (messages, contacts, room admin) run on separate branches at the same time.

- **Own only your track's folders.** Create and change files only under your track's packages and folders, e.g. `server/src/main/java/com/chat/<track>/`, `server/src/test/java/com/chat/<track>/`, `web/src/features/<track>/`, `e2e/tests/<track>*.spec.ts`, plus migrations in your range. Anything else is shared.
- **AccessPolicy: append only.** Add new `Action` values, new `DenyReason` values and new rules (new `case` branches, new helper methods). Never rewrite, reorder, rename or change the outcome of an existing action or rule, and never change an existing test's expectation. If an existing rule looks wrong, stop and raise it instead of changing it.
- **Shared UI files** (router `web/src/app/App.tsx`, sidebar `web/src/app/Sidebar.tsx`, layout `web/src/app/Shell.tsx`, `web/src/styles.css`): minimal additive edits only, such as adding a route, a menu item or a section. Don't reformat, reorder, rename or restructure what is there.
- The same applies to other shared server files (`ErrorCode`, `WebSocketConfig`, `StompDestinationGuard`, `SecurityConfig`, `application.yml`): add lines, don't rewrite existing ones.
- **Separate stacks:** each checkout runs its own compose project and ports (README, "Parallel stacks"), and points Playwright at it with `E2E_BASE_URL`.
- Every commit cites its requirement ids, e.g. `(R6.1 AC2)`.

## Commands

- Server tests: `cd server && ./gradlew test` (Testcontainers; needs Docker).
- Web tests: `cd web && npx vitest run && npx tsc --noEmit`.
- E2E: start a stack, then `cd e2e && npm install && npx playwright install chromium && E2E_BASE_URL=http://localhost:<WEB_PORT> npm test`.
