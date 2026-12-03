# Phase 7B Progress

Started: 2026-12-04
Branch: `main`

## Step 0: Housekeeping

- [x] `git status` and `git log --oneline -5` verified (`5d90c4c` pushed; `71216c3` saved `PHASE7B_SPEC.md` and `PHASE7B_PROGRESS.md`).
- [x] PostgreSQL verified running on `5432` (`G:\pgdata`).
- [x] Baseline `scripts\run-tests.bat` run green before any code changes (**663** backend tests, **111** frontend tests / **23** files, ESLint & Spotless clean).

## Slice Checklist

- [x] **A1.** Fix form vs Zod string/number mismatches (`Record payment`, `Record COD collection`, and full audit across all forms + tests — **116** frontend tests / **24** files green, ESLint & `tsc -b` + Vite build clean).
- [x] **A2.** Prevent duplicate permission overrides (UI picker guard, `PUT /users/{id}/overrides` validation + conflict check, DB migration `V13` cleaning duplicates + unique index — `UserOverridesIntegrationTest` **2/2**, `UserDetailPage.test.tsx` **5/5**, ESLint, `tsc -b`, Spotless clean).
- [ ] **A3.** Fix People location assignment (`PRIMARY_MANAGER_EXISTS`, role dropdown options, replace confirmation dialog, error mapping, HTTP + UI tests).
- [ ] **A4.** Fix shared button green-highlight state across sections (root cause fix in shared UI component + sibling button test).
- [ ] **B.** Brands and Categories screens (sidebar links, category tree up to depth 2, brands CRUD, inline `+ New category` / `+ New brand` in product forms, tests).
- [ ] **C.** Procurement screens fixes + enhancements (reproduce PO editor / Quick purchase bugs first, product search with debounce & keyboard selection, supplier-aware filtering + backend endpoint & toggle, integration + Vitest tests).
- [ ] **D.** Online order branch fulfilment (migration, `OnlineAvailabilityCalculator`, `DESK_ONLY` vs `ALL_FLAGGED`, `sells_online` owner toggle, `GET /orders/availability`, optional `fulfillmentLocationId` on Confirm, `PUT /orders/{id}/fulfillment-location`, branch read-only visibility, downstream ship/cancel/decline/return inspection, Phase 4/5/6/POS invariant & concurrency tests, demo data, UI screens & Vitest tests).
- [ ] **E.** Remove AI assistant completely (`ai` package, endpoints, frontend, `AI_USE` + migration, `LLM_MODE`, Phase 9 / AI docs, `grep` verification).
- [ ] **F.** Settings page layout restructuring (7 business-friendly sections, collapsed `Advanced`, unit suffixes, per-section Save, unsaved-changes warning, Vitest tests).
- [ ] **G.** Final finish (`scripts\run-tests.bat`, Spotless, docs updates, `scripts\smoke-local.ps1` extension + local run, `git push origin main`, `scripts\check-live.ps1`).

## Bug Root Causes (A to C)

- **A1:** Backend Jackson serialized `BigDecimal` fields (`claimedAmount`, `shortfall`, `refundable`, `codUncollected`, `payment.amount`, `codWithCourier`, `taxRatePercent`, `sellingPrice`) as JSON numbers; prefilling those raw values into string state caused Zod `z.string()` validation to fail with `"Invalid input: expected string, received number"`, while `InventoryPage`, `TransfersPage`, and `ManualOrderPage` coerced empty strings with `Number(...)` before `safeParse`. Normalized all form state to `string` via `toFormString(...)`, updated all Zod schemas to validate strings and convert to numbers strictly on submit, and verified with `Phase7BSliceA1.test.tsx`.
- **A2:** UI `OverridesSection` appended overrides without checking existing `(permission, locationId)` keys, `UserService.replaceOverrides` skipped uniqueness checks across `(permission, locationId)`, and `ux_user_permission_overrides` in `V2` included `effect`, allowing conflicting `ALLOW`+`DENY` rows and throwing a 500 `DataIntegrityViolationException` on duplicates. Added `V13__dedupe_user_permission_overrides.sql`, service-level duplicate/conflict `VALIDATION_FAILED` rejection, and UI picker disable/dedupe guards.
- **A3:** _TBD (reproduce first)_
- **A4:** _TBD_
- **C:** _TBD (reproduce first)_

**NEXT STEP:** Slice A3 — reproduce People location assignment bugs (`PRIMARY_MANAGER_EXISTS` on staff assignments, role dropdown showing MANAGER on warehouse/staff, missing replace confirmation dialog, backend error mapping) via backend + UI tests, then fix `AssignmentRules`, `AssignmentService`, `posErrors.ts`, and `UserDetailPage`.
