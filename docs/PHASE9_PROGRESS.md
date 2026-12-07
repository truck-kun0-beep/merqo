# Merqo — Phase 9-lite Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

> Note: `JAVA_GUIDE.md` skipped (viva cancelled). Do not start Phase 10.

## Slices
- [x] **Step 0**: Housekeeping (`git status`, `git log --oneline -5`, PostgreSQL on 5432, verify Phase 8B committed/pushed in `docs/PHASE8B_PROGRESS.md`, baseline `scripts\run-tests.bat`)
- [x] **Slice A**: Security & robustness sweep (items 1–8: security headers + CSP, cookies/timeouts/logout replay, DB-backed throttles & rate limits, generic RFC 7807 error bodies, size/nesting limits, Hikari DB recovery + `/health/ping` DOWN/UP, direct dependencies inventory in `docs/ARCHITECTURE.md`, secrets-in-git audit)
- [x] **Slice B**: Zero-data screens (empty dashboard/reports/Action Center rendering + next-action empty states on 11 list screens + backend empty-DB/far-year report tests + frontend zero-data tests)
- [x] **Slice C**: Fresh-start check (`scripts/start-fresh.bat`, `scripts/stop-fresh.bat`, `scripts/smoke-fresh.ps1`, local run against `merqo_fresh`, bug fixes + tests, cleanup)
- [x] **Finish**: Update `docs/TROUBLESHOOTING.md`, `docs/ARCHITECTURE.md`, `docs/ASSUMPTIONS.md`, extend `scripts/check-live.ps1` for security headers, full `scripts\run-tests.bat` + Spotless, commit, push, deploy, live check (`scripts\check-live.ps1`)

## Security Sweep Results (Slice A)
1. Security headers & CSP: **Fixed & verified** — `SecurityConfiguration`, `frontend/public/_headers`, and `frontend/functions/api/[[path]].ts` enforce `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, and strict `Content-Security-Policy` (`default-src 'self'; script-src 'self'; frame-ancestors 'none'; object-src 'none'`); verified `dist/index.html` has zero inline `<script>` or `http://` external links, and tested across `SecuritySweepIntegrationTest` and `proxy.test.ts`.
2. Cookies, timeouts & logout replay: **OK & verified** — host-only `HttpOnly` + `SameSite=Lax` cookie (`Secure` when enabled), 480m idle / 720m absolute timeout enforced via `SessionSecurityContextRepository`, and `SPRING_SESSION` invalidation on `/api/v1/auth/logout` returns `401 UNAUTHENTICATED` on replay (`SecuritySweepIntegrationTest`, `LoginAndSessionIntegrationTest`).
3. DB-backed throttles & rate limiting: **OK & verified** — login throttling (`login_attempts`), PIN throttling (`pin_attempts`), and integration rate limiting (`integration_rate_attempts`, `LIMIT_PER_MINUTE`) all persist and query PostgreSQL tables across requests (`SecuritySweepIntegrationTest`).
4. Generic RFC 7807 error bodies: **Fixed & verified** — `GlobalExceptionHandler` returns sanitized RFC 7807 `ProblemDetail` (`correlationId`, `errorCode`, generic detail), removes Java class names (`MethodArgumentTypeMismatchException`) from `BAD_REQUEST` responses, and leaks zero SQL/table/stack/exception details on `500` (`SecuritySweepIntegrationTest`).
5. Request size & JSON nesting limits: **Fixed & verified** — added `RequestSizeLimitFilter` (`1 MB` non-multipart JSON body cap -> `413 PAYLOAD_TOO_LARGE`), `CachedBodyHttpServletRequest` `256 KB` integration body cap (`413`), `1 MB` multipart limit (`413`), and Jackson `JsonFactoryBuilderCustomizer` (`StreamReadConstraints` max depth `100`, max doc `1 MB`, max string `1 MB` -> `400 BAD_REQUEST` on 150-level nested JSON) (`SecuritySweepIntegrationTest`).
6. Database recovery & `/health/ping`: **Fixed & verified** — tuned Hikari timeouts/keepalive + pgJDBC `connectTimeout=5`/`socketTimeout=15`/`tcpKeepAlive=true` below free-tier idle cut-offs, aligned `HealthController` top-level `status`/`pong` with `database.status`, added single-retry probe on stale socket eviction, and proved `pg_terminate_backend` recovery + `DOWN`->`UP` transition (`DbRecoveryAndHealthIntegrationTest`).
7. Dependencies inventory & EOL check: **Documented limit** — direct backend (`mvnw dependency:list -DexcludeTransitive=true`) and frontend (`package.json`) dependency versions recorded in `docs/ARCHITECTURE.md`; runtime stacks are current LTS/active (Java 21, Spring Boot 4.1.3, React 19.3.1, Vite 8.3.8), online CVE/EOL feeds not queried in offline environment.
8. Secrets in git & `.env.example` check: **OK** — `git ls-files` contains zero `.env` or secret/key files; `.env.example` holds placeholder values only and `SecretsNeverLeakIntegrationTest` passes.

## Zero-Data Sweep Results (Slice B)
- Fixed zero-location fresh-database visibility guards in `FinanceDrilldownService` (`getBranches` returns empty list instead of 403 for company-wide roles when zero locations exist; `getDebts` includes empty `courierReceivables` for owner/`COD_SETTLEMENT_MANAGE` with zero locations) and aligned `gross_margin_percent` definition text with `ProfitCalculator` (`null` when Net Sales = 0).
- Added backend `FinanceZeroDataIntegrationTest` (isolated empty schema `DEMO_MODE=false` across all report, CSV, and Action Center endpoints) and `FarYearEmptyReportsIntegrationTest` (`2099-01-01..2099-01-31` across existing locations & catalog).
- Updated `HomePage`, `ReportsPage`, `ActionCenterPage`, and all 11 list screens (`LocationsPage`, `ProductsPage`, `InventoryPage`, `TransfersPage`, `SuppliersPage`, `PurchaseOrdersPage`, `OrdersPage`, `ShippingPage`, `PaymentsPage`, `SalesHistoryPage`, `UsersPage`) with next-action empty states and `Phase9ZeroData.test.tsx`.

## Fresh-Start Check Results (Slice C)
- Created `scripts/start-fresh.bat`, `scripts/stop-fresh.bat`, and `scripts/smoke-fresh.ps1` to launch an isolated empty `merqo_fresh` PostgreSQL database with `DEMO_MODE=false` and drive the full owner -> locations -> catalog CSV import -> transfer -> staff scoping -> POS sale -> integration website order -> advance payment -> costs -> P&L/CSV/Action Center flow.
- Caught and fixed real state-transition bug in `TransferService.approve`/`reject`/`dispatch`: `requireStatus` previously passed the current state (`REQUESTED`/`APPROVED`) instead of the target state (`APPROVED`/`REJECTED`/`DISPATCHED`) to `TransferTransitions.require`, causing `/approve`, `/reject`, and `/dispatch` to fail with `409 INVALID_TRANSITION`. Added regression suite `TransferLifecycleIntegrationTest` (`18` transfer tests passing with `TransferDomainTest`).
- Verified `smoke-fresh.ps1` end-to-end against `merqo_fresh`: `ALL 26 FRESH-START SMOKE CHECKS PASSED.`, followed by `stop-fresh.bat -y` cleanup.

## Finish Summary
- Updated `docs/TROUBLESHOOTING.md` (Section 12), `docs/ARCHITECTURE.md` (Section 17), and `docs/ASSUMPTIONS.md` (`A69`–`A71`).
- Extended `scripts/check-live.ps1` with read-only security-header verification (`X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, `Content-Security-Policy`) on both Step 1 (`frontend`) and Step 3 (`proxied API`).
- Ran full `scripts\run-tests.bat` after final edits (`729` backend tests passed, `30` frontend test files / `156` tests passed, ESLint clean), `mvnw -o -B spotless:check` clean, and `npm run typecheck && npm run build` clean.

NEXT STEP: None — Phase 9-lite complete (do not start Phase 10).
