# Phase 6 Progress

Started: 2026-11-29
Branch: `main`

## Step 0: Housekeeping
- [x] `git status` clean and `git log --oneline -10` shows Phase 5 pushed to `origin/main` (`8320717`).
- [x] PostgreSQL 17.5 running on `5432` (`G:\pgdata`, `G:\tools\pgtx2\bin\pg_ctl.exe`).
- [x] Baseline `scripts\run-tests.bat` GREEN: `463` backend tests, Spotless `421` files clean, `94` frontend tests (20 files), ESLint clean.

## Slice Checklist
- [x] **A.** V9 migration and pure Java shipping domain classes (`com.merqo.shipping.domain`) + unit tests (including the `OrderTransitions` update and the Phase 4 test updates)
- [ ] **B.** Courier configuration and adapters: registry, mock adapter, Pathao and Steadfast adapters from the official docs, location cache and endpoints, the credential check, the fake-server adapter tests, `docs/COURIERS.md`
- [ ] **C.** Order readiness and booking: mark ready and unmark, prefill with address matching, booking with the attempt table and failure-safe retry, check-booking, manual entry, cancel shipment, order detail additions
- [ ] **D.** Tracking: `ShipmentTrackingService`, poller, refresh, manual override, `OrderShipmentSync` wiring, stock fulfilment at `SHIPPED`, automatic COD collection on `DELIVERED`, partial-delivery review, settlement suggest
- [ ] **E.** Returns to origin: receive-return into inspection, close short, `RETURNED`, refund-due extension, phone-risk test
- [ ] **F.** Listing, summary and exceptions endpoints; scope, privacy, secrets, trigger, audit, invariant and concurrency hardening tests
- [ ] **G.** Demo data (`DemoShipmentsContributor` after the Phase 5 one, through real services, idempotent), the Demo Console `POST /demo/simulate-courier-status`, the probe scripts
- [ ] **H.** Frontend: Shipping sidebar section, order detail Shipping card, packing slip print, COD settlement suggestion, settings, Demo Console courier panel, Overview count cards, Vitest tests, lint, typecheck, build
- [ ] **I.** Extend `scripts/smoke-local.ps1` and `scripts/check-live.ps1` (read-only), update docs, full clean-DB `run-tests.bat` + Spotless, local smoke run, commit, push and live check

## Completed Classes & Tests

### Slice A — migration and pure Java domain classes

**Migration** `backend/src/main/resources/db/migration/V9__shipping_shipments_and_returns.sql` (Supabase-compatible only, no applied migration edited):
- `courier_locations` (mutable cache) — unique `(courier, kind, external_id)`.
- `shipments` (append-only) — unique `(courier, consignment_id)`, unique `shipment_number`, `demo_key`.
- `shipment_events` (append-only) — `source` in `BOOKING/COURIER_POLL/COURIER_REFRESH/MANUAL/SIMULATOR`, `needs_review`, `reported_collected`, `delivery_charge`.
- `courier_booking_attempts` (mutable, operational) — unique `(order_id, idempotency_key)`, partial unique index allowing at most one `REQUESTED`/`UNKNOWN` attempt per order.
- `shipment_return_receipts` (append-only), `shipment_return_closures` (append-only, unique `shipment_id`, note required).
- `mock_courier_state` (mutable, simulator only).
- `cod_collections` gained `source` (`MANUAL` default / `AUTO_DELIVERY`) and nullable `shipment_id` with a partial unique index `shipment_id WHERE source = 'AUTO_DELIVERY'`; the columns were **added** without touching existing rows, so the Phase 5 append-only trigger was not fired.
- `refund_requests` reason constraint replaced to allow `DELIVERY_REFUSED` (constraint swap, no row update).
- Four append-only triggers reuse `merqo_reject_append_only_mutation()`.

**Domain classes** (`backend/src/main/java/com/merqo/shipping/domain/`, framework-free):
`Courier`, `ShipmentStatus`, `ShipmentStatusProgression`, `CourierStatusMapper`, `PathaoStatusMapper`, `SteadfastStatusMapper`, `OrderShipmentSync`, `CourierProvider`, `CourierProviderRegistry`, `CourierException` + `CourierUnavailableException` / `CourierRejectedException` / `CourierAuthException`, `AddressMatcher`, `LocationCandidate`, `LocationOption`, `BookingPrefillBuilder`, `CodAmountPolicy`, `ReadyForShipmentGuard`, `BookingOutcome`, `BookingRetryPolicy`, `BookingRequest`, `BookingResult`, `DeliveryCollectionPolicy`, `ShipmentReturnRules`, `StaleShipmentPolicy`, `ShipmentFlags`, `TrackingResult`, `CancelResult`, `CredentialCheck`, `ShippingRuleException`.

**Order domain updates**: `OrderStatus` (`SHIPPED` no longer holds a reservation), `OrderTransitions` (`CONFIRMED ⇄ READY_TO_SHIP`, `READY_TO_SHIP → SHIPPED|CANCELLED`, `SHIPPED → DELIVERED|REFUSED`, `REFUSED → RETURNED`), `OrderStaffService.cancel` now releases the reservation for every status that holds one.

**Enums**: `AuditAction` gained the 15 Phase 6 actions, `ErrorCodes` the 15 new codes, `SettingKey` the three new settings (`courier.default_weight_kg`, `shipping.status_poll_minutes`, `shipping.stale_days`) with their range checks.

**Tests**:
- `ShipmentStatusDomainTest` — courier identity, shipment status flags, the full progression matrix (repeat, late, regression, hold, unknown, returning), both courier status tables over every documented raw status plus unknown strings.
- `ShippingBookingDomainTest` — order sync for every pair, COD amount policy, ready-for-shipment guard, booking prefill (truncation, many items, invalid phone), retry policy and the idempotency key rule, delivery collection policy, return rules, address matcher (exact, misspelling, ambiguous, no match, auto-select thresholds), registry, courier failures, booking request.
- `ShippingPolicyDomainTest` — the stale policy at the Asia/Dhaka day boundary (17:59:59 UTC vs 18:00:00 UTC) with a fixed `Clock`, the order sync matrix, the COD amount policy, the courier identity, the prefill, the credential check, the shipment flags, the shipment status and the location option.
- `OrderDomainTest` (Phase 4) updated for the new transition table and the reservation semantics: `holdsReservation()` is true only for `CONFIRMED` and `READY_TO_SHIP`; the transition matrix is now asserted pair by pair against the whole table.

**Bugs the Slice A tests found and fixed**:
- `AddressMatcher` scored a misspelling as 0.0 (the prefix rule was only applied when a word matched) and compared a city with an area. Now every kind is scored against the part of the address that names it, and the prefix rule also applies when no word matches.
- `ShipmentStatusProgression` had no `mayApply` helper, so every caller had to repeat the decision switch.
- `ShipmentReturnRules` returned the lines in the order of the caller's map, so the "first" line was not stable.
- `DeliveryCollectionPolicy` flagged a mismatch against the full expected amount instead of the amount still outstanding, so a partial collection of a partly collected order was wrongly flagged.
- `OrderShipmentSync` did not import `OrderTransitions`, so the phase did not compile.

## Test Results
- Slice A unit run: `ShipmentStatusDomainTest`, `ShippingBookingDomainTest`, `OrderDomainTest` → 72 + 8 + 8 green.
- `ShippingPolicyDomainTest` → 23 green.
- Full suite through `scripts\run-tests.bat` (clean `merqo_test`, all 9 Flyway migrations applied): **550 backend tests, 0 failures**; frontend **20 test files, 94 tests**, ESLint clean; Spotless applied with the pinned JDK 21.

## Open Problems
- `docs/COURIERS.md` does not exist yet: the official Pathao Merchant API and Steadfast Courier API documentation has not been read yet. The two live adapters must be written from those documents (Slice B), never from memory. The status tables in `PathaoStatusMapper` and `SteadfastStatusMapper` are placeholders that must be verified against the official documents and corrected if the official strings differ.
- `MovementType` has no `ONLINE_SHIPMENT` constant yet. It is needed in Slice D, when the stock leaves the warehouse at `SHIPPED`. The `stock_movements.movement_type` column has no check constraint, so adding the constant needs no migration.
- `CodRules.validateCollection` still only accepts `CONFIRMED` orders. The automatic delivery collection in Slice D happens after the order is `DELIVERED`, so that rule has to be widened in Slice D (or the automatic collection written through a different path).
- `PaymentDtos.OrderPaymentPositionView.from` only marks a refund as due for `CANCELLED` and `DECLINED` orders. Slice E has to extend it to `REFUSED` and `RETURNED`.
- `PhoneRiskService` already counts `REFUSED` and `RETURNED`, so no change is needed there.

**NEXT STEP:** Slice B — read the official Pathao Merchant API and Steadfast Courier API documentation (record the URLs and the date in `docs/COURIERS.md`), then write the courier configuration, the registry with the mock adapter, the two live adapters, the location cache with its endpoints, the credential check and the fake-server adapter tests.
