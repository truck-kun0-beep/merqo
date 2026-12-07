# Merqo — Phase 10 Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

> Note: `JAVA_GUIDE.md` skipped (viva cancelled). Do not start Phase 11. Setup screen, Getting started checklist, owner data export, and Hardware check page do not exist in this codebase (describe owner creation via `INITIAL_OWNER_*` env vars only).

## Slices
- [x] **Step 0**: Verify `docs/PHASE9_PROGRESS.md`, check Phase 9 live deployment via `scripts\check-live.ps1`, save `docs/PHASE10_SPEC.md`, create and commit `docs/PHASE10_PROGRESS.md`
- [x] **Slice A**: Remove the Definitions page (`DefinitionsPage.tsx`, `/definitions` redirect -> `/about/reports-numbers` / `/about`, remove `GET /reports/definitions` + tests + OpenAPI + script checks, keep `docs/DEFINITIONS.md` intact, static dashboard info popovers linking to Help, `grep -ri "definitions"` verification)
- [x] **Slice B**: Help center foundation (routes `/about`, `/about/:topicId`, `/about/glossary`, `/about/faq`, `/about/tours`, `/about/print` signed-in + signed-out lightweight shell + `"How Merqo works"` login link, typed model in `frontend/src/help/`, pure TS search engine `search.ts`, Home/Topic/Print/Glossary/FAQ/Tours pages, 5 inline SVG diagrams, accessibility & responsive layout)
- [x] **Slice C**: Help center content (written accurately against current code & docs in batches)
  - [x] C1: Start here and basics
  - [x] C2: Catalog and stock
  - [x] C3: Selling
  - [x] C4: Online orders, payments, shipping
  - [x] C5: Suppliers and money
  - [x] C6: People, settings, safety
  - [x] C7: Glossary (60+), FAQ (30+), 7 tours, 6 role paths, and complete Error code table
- [x] **Slice D**: Contextual help (`?` header button + route-to-topic map across main screens, tricky-field inline hints with `"Learn more"`, Help link in user menu & sidebar footer, zero blocking popups)
- [x] **Slice E**: Quality & integrity tests (all content integrity assertions, 40-query search suite, signed-out zero-network test, role chips / permission filter / disabled button reason, accessibility DOM assertions, print/diagrams, lazy bundle size < 150 KB gzipped)
- [x] **Slice F**: Finish (`docs/HELP_CENTER.md`, update `README.md`/`ARCHITECTURE.md`/`ASSUMPTIONS.md`, extend `scripts/check-live.ps1` for `/about`, full `scripts\run-tests.bat` + Spotless, commit, push, deploy, live check)

## Slice A Summary
- Deleted `frontend/src/pages/DefinitionsPage.tsx`, removed the `Definitions` sidebar link from `AppShell.tsx`, removed `DefinitionView`/`fetchDefinitions` from `api/finance.ts`, removed header `Definitions` buttons in `HomePage.tsx` and `ReportsPage.tsx`, and redirected `/definitions` and `/reports/definitions` in `App.tsx` to `/about` (upgraded to `/about/reports-numbers` in Slice B).
- Replaced `HomePage` KPI info modal fetch with static plain-language sentences and a `"Learn more"` link (`KPI_HELP_INFO`).
- Removed `GET /api/v1/reports/definitions` from `ReportController.java`, `FinanceReportService.java`, and `scripts/check-live.ps1`; mapped `NoResourceFoundException`/`NoHandlerFoundException` in `GlobalExceptionHandler.java` so removed/unknown routes cleanly return `404 NOT_FOUND` instead of `500`. Kept `docs/DEFINITIONS.md` untouched.
- Fixed Cloudflare Pages `frontend/public/_headers` comment syntax (`/* ... */` -> `#`) and merged the duplicate `/*` rule blocks into a single `/*` rule so `X-Frame-Options: DENY` and `Content-Security-Policy` are not overwritten by the later `/*` `Cache-Control: no-cache` block.
- `grep` over `frontend/src` & `backend/src`: only `/definitions` redirect routes, removal tests (`SliceADefinitionsRemoval.test.tsx`, `FinanceZeroDataIntegrationTest.java`, `ReportEngineIntegrationTest.java`), and 2 unrelated internal domain comments (`ProfitLines.java`, `FinanceCostCalculatorService.java`).

## Slices B–E Summary
- Built lazy-loaded Help center at `/about/*` (`/about`, `/about/:topicId`, `/about/glossary`, `/about/faq`, `/about/tours`, `/about/print`) with signed-in `AppShell` integration and signed-out `PublicHelpShell` making zero API requests (plus `"How Merqo works"` link on `LoginPage.tsx`).
- Added pure TypeScript content model, integrity validator, deterministic search engine (`search.ts` with synonyms, prefix matching, and 1-edit typo tolerance for 5+ chars), and 5 accessible inline SVG diagrams (`HelpDiagrams.tsx`).
- Authored 36 accurate topics across all 6 areas covering every sidebar route, 67 glossary terms, 32 FAQ entries, 7 guided tours, 6 role paths, and 103 backend/frontend error code entries.
- Wired contextual `?` button in `PageHeader`, sidebar footer + user menu Help links, and inline `"Learn more"` hints on `PromotionsPage`, `OrderPaymentsCard`, `CostsPage`, `AllocationPage`, and `PosPage`.
- Verified `HelpCenter.test.tsx` (all integrity, sidebar, error-code, 42-query search, UI permission/public zero-network, accessibility, and diagram assertions) and measured lazy `HelpRoutes` chunk at `51.99 kB` gzipped (`< 150 KB` budget).

## Slice F Summary
- Created `docs/HELP_CENTER.md`, updated `README.md`, `docs/ARCHITECTURE.md` (Section 18), and `docs/ASSUMPTIONS.md` (`A72`–`A73`) without touching `JAVA_GUIDE.md`.
- Extended `scripts/check-live.ps1` (read-only) to verify `/about` answers `200` and returns the Merqo app shell.
- Fixed `HealthController.probeDatabaseOnceWithRetry()` to retry up to 5 attempts on stale-connection `DataAccessException` (failing immediately on `CannotGetJdbcConnectionException`), resolving a `DbRecoveryAndHealthIntegrationTest` flake when multiple idle pooled connections died after `pg_terminate_backend`.
- Full verification after final edit: `scripts\run-tests.bat` (`729` backend tests, `164` frontend tests across `32` files, ESLint) + `spotless:check` + `tsc -b --noEmit` + `vite build` all passed cleanly.

NEXT STEP: None — Phase 10 complete (do not start Phase 11).
