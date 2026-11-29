# Phase 6 Progress

Started: 2026-11-29
Branch: `main`

## Step 0: Housekeeping
- [x] `git status` clean and `git log --oneline -10` shows Phase 5 pushed to `origin/main` (`8320717`).
- [x] PostgreSQL 17.5 running on `5432` (`G:\pgdata`, `G:\tools\pgtx2\bin\pg_ctl.exe`).
- [x] Baseline `scripts\run-tests.bat` GREEN: `463` backend tests, Spotless `421` files clean, `94` frontend tests (20 files), ESLint clean.

## Slice Checklist
- [ ] **A.** V9 migration and pure Java shipping domain classes (`com.merqo.shipping.domain`) + unit tests (including the `OrderTransitions` update and the Phase 4 test updates)
- [ ] **B.** Courier configuration and adapters: registry, mock adapter, Pathao and Steadfast adapters from the official docs, location cache and endpoints, the credential check, the fake-server adapter tests, `docs/COURIERS.md`
- [ ] **C.** Order readiness and booking: mark ready and unmark, prefill with address matching, booking with the attempt table and failure-safe retry, check-booking, manual entry, cancel shipment, order detail additions
- [ ] **D.** Tracking: `ShipmentTrackingService`, poller, refresh, manual override, `OrderShipmentSync` wiring, stock fulfilment at `SHIPPED`, automatic COD collection on `DELIVERED`, partial-delivery review, settlement suggest
- [ ] **E.** Returns to origin: receive-return into inspection, close short, `RETURNED`, refund-due extension, phone-risk test
- [ ] **F.** Listing, summary and exceptions endpoints; scope, privacy, secrets, trigger, audit, invariant and concurrency hardening tests
- [ ] **G.** Demo data (`DemoShipmentsContributor` after the Phase 5 one, through real services, idempotent), the Demo Console `POST /demo/simulate-courier-status`, the probe scripts
- [ ] **H.** Frontend: Shipping sidebar section, order detail Shipping card, packing slip print, COD settlement suggestion, settings, Demo Console courier panel, Overview count cards, Vitest tests, lint, typecheck, build
- [ ] **I.** Extend `scripts/smoke-local.ps1` and `scripts/check-live.ps1` (read-only), update docs, full clean-DB `run-tests.bat` + Spotless, local smoke run, commit, push and live check

## Completed Classes & Tests
- None yet.

## Open Problems
- None.

**NEXT STEP:** Slice A — write the V9 migration and the pure Java shipping domain classes with their unit tests.
