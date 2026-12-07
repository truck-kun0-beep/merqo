# Merqo — Phase 10 Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

> Note: `JAVA_GUIDE.md` skipped (viva cancelled). Do not start Phase 11. Setup screen, Getting started checklist, owner data export, and Hardware check page do not exist in this codebase (describe owner creation via `INITIAL_OWNER_*` env vars only).

## Slices
- [ ] **Step 0**: Verify `docs/PHASE9_PROGRESS.md`, check Phase 9 live deployment via `scripts\check-live.ps1`, save `docs/PHASE10_SPEC.md`, create and commit `docs/PHASE10_PROGRESS.md`
- [ ] **Slice A**: Remove the Definitions page (`DefinitionsPage.tsx`, `/definitions` redirect -> `/about/reports-numbers` / `/about`, remove `GET /reports/definitions` + tests + OpenAPI + script checks, keep `docs/DEFINITIONS.md` intact, static dashboard info popovers linking to Help, `grep -ri "definitions"` verification)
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

NEXT STEP: Verify Phase 9 completion (`docs/PHASE9_PROGRESS.md` + `scripts/check-live.ps1`) and execute Slice A.
