# Phase 7B Progress

Started: 2026-12-04
Branch: `main`

## Step 0: Housekeeping

- [ ] `git status` and `git log --oneline -5` verified.
- [ ] PostgreSQL verified running on `5432` (`G:\pgdata`).
- [ ] Baseline `scripts\run-tests.bat` run green before any code changes.

## Slice Checklist

- [ ] **A1.** Fix form vs Zod string/number mismatches (`Record payment`, `Record COD collection`, and full audit across all forms + tests).
- [ ] **A2.** Prevent duplicate permission overrides (UI picker guard, `PUT /users/{id}/overrides` validation + conflict check, DB migration cleaning duplicates + unique index, tests).
- [ ] **A3.** Fix People location assignment (`PRIMARY_MANAGER_EXISTS`, role dropdown options, replace confirmation dialog, error mapping, HTTP + UI tests).
- [ ] **A4.** Fix shared button green-highlight state across sections (root cause fix in shared UI component + sibling button test).
- [ ] **B.** Brands and Categories screens (sidebar links, category tree up to depth 2, brands CRUD, inline `+ New category` / `+ New brand` in product forms, tests).
- [ ] **C.** Procurement screens fixes + enhancements (reproduce PO editor / Quick purchase bugs first, product search with debounce & keyboard selection, supplier-aware filtering + backend endpoint & toggle, integration + Vitest tests).
- [ ] **D.** Online order branch fulfilment (migration, `OnlineAvailabilityCalculator`, `DESK_ONLY` vs `ALL_FLAGGED`, `sells_online` owner toggle, `GET /orders/availability`, optional `fulfillmentLocationId` on Confirm, `PUT /orders/{id}/fulfillment-location`, branch read-only visibility, downstream ship/cancel/decline/return inspection, Phase 4/5/6/POS invariant & concurrency tests, demo data, UI screens & Vitest tests).
- [ ] **E.** Remove AI assistant completely (`ai` package, endpoints, frontend, `AI_USE` + migration, `LLM_MODE`, Phase 9 / AI docs, `grep` verification).
- [ ] **F.** Settings page layout restructuring (7 business-friendly sections, collapsed `Advanced`, unit suffixes, per-section Save, unsaved-changes warning, Vitest tests).
- [ ] **G.** Final finish (`scripts\run-tests.bat`, Spotless, docs updates, `scripts\smoke-local.ps1` extension + local run, `git push origin main`, `scripts\check-live.ps1`).

## Bug Root Causes (A to C)

- **A1:** _TBD (reproduce first)_
- **A2:** _TBD_
- **A3:** _TBD (reproduce first)_
- **A4:** _TBD_
- **C:** _TBD (reproduce first)_

**NEXT STEP:** Commit `docs/PHASE7B_SPEC.md` and `docs/PHASE7B_PROGRESS.md`, verify `git status`/`git log`/`5432`, and run baseline `scripts\run-tests.bat`.
