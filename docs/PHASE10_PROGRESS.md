# Merqo — Phase 10 Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

> Note: `JAVA_GUIDE.md` skipped (viva cancelled). Do not start Phase 11. Setup screen, Getting started checklist, owner data export, and Hardware check page do not exist in this codebase (describe owner creation via `INITIAL_OWNER_*` env vars only).

## Slices
- [x] **Step 0**: Verify `docs/PHASE9_PROGRESS.md`, check Phase 9 live deployment via `scripts\check-live.ps1`, save `docs/PHASE10_SPEC.md`, create and commit `docs/PHASE10_PROGRESS.md`
- [x] **Slice A**: Remove the Definitions page (`DefinitionsPage.tsx`, `/definitions` redirect -> `/about/reports-numbers` / `/about`, remove `GET /reports/definitions` + tests + OpenAPI + script checks, keep `docs/DEFINITIONS.md` intact, static dashboard info popovers linking to Help, `grep -ri "definitions"` verification)
- [ ] **Slice B**: Help center foundation (routes `/about`, `/about/:topicId`, `/about/glossary`, `/about/faq`, `/about/tours`, `/about/print` signed-in + signed-out lightweight shell + `"How Merqo works"` login link, typed model in `frontend/src/help/`, pure TS search engine `search.ts`, Home/Topic/Print/Glossary/FAQ/Tours pages, 5 inline SVG diagrams, accessibility & responsive layout)
- [ ] **Slice C**: Help center content (written accurately against current code & docs in batches)
  - [ ] C1: Start here and basics
  - [ ] C2: Catalog and stock
  - [ ] C3: Selling
  - [ ] C4: Online orders, payments, shipping
  - [ ] C5: Suppliers and money
  - [ ] C6: People, settings, safety
  - [ ] C7: Glossary (60+), FAQ (30+), 7 tours, 6 role paths, and complete Error code table
- [ ] **Slice D**: Contextual help (`?` header button + route-to-topic map across main screens, tricky-field inline hints with `"Learn more"`, Help link in user menu & sidebar footer, zero blocking popups)
- [ ] **Slice E**: Quality & integrity tests (all content integrity assertions, 40-query search suite, signed-out zero-network test, role chips / permission filter / disabled button reason, accessibility DOM assertions, print/diagrams, lazy bundle size < 150 KB gzipped)
- [ ] **Slice F**: Finish (`docs/HELP_CENTER.md`, update `README.md`/`ARCHITECTURE.md`/`ASSUMPTIONS.md`, extend `scripts/check-live.ps1` for `/about`, full `scripts\run-tests.bat` + Spotless, commit, push, deploy, live check)

## Slice A Summary
- Deleted `frontend/src/pages/DefinitionsPage.tsx`, removed the `Definitions` sidebar link from `AppShell.tsx`, removed `DefinitionView`/`fetchDefinitions` from `api/finance.ts`, removed header `Definitions` buttons in `HomePage.tsx` and `ReportsPage.tsx`, and redirected `/definitions` and `/reports/definitions` in `App.tsx` to `/about` (upgraded to `/about/reports-numbers` in Slice B).
- Replaced `HomePage` KPI info modal fetch with static plain-language sentences and a `"Learn more"` link (`KPI_HELP_INFO`).
- Removed `GET /api/v1/reports/definitions` from `ReportController.java`, `FinanceReportService.java`, and `scripts/check-live.ps1`; mapped `NoResourceFoundException`/`NoHandlerFoundException` in `GlobalExceptionHandler.java` so removed/unknown routes cleanly return `404 NOT_FOUND` instead of `500`. Kept `docs/DEFINITIONS.md` untouched.
- Fixed Cloudflare Pages `frontend/public/_headers` comment syntax (`/* ... */` -> `#`) spotted during live check.
- `grep` over `frontend/src` & `backend/src`: only `/definitions` redirect routes, removal tests (`SliceADefinitionsRemoval.test.tsx`, `FinanceZeroDataIntegrationTest.java`, `ReportEngineIntegrationTest.java`), and 2 unrelated internal domain comments (`ProfitLines.java`, `FinanceCostCalculatorService.java`).

NEXT STEP: Build Slice B (Help center foundation: routes, shell, content model, search engine, Home/Topic/Print/Glossary/FAQ/Tours pages, and 5 SVG diagrams).
