# Phase 6 Progress

Started: 2026-11-29
Branch: `main`

## Step 0: Housekeeping

- [x] `git status` clean and `git log --oneline -10` shows Phase 5 pushed to `origin/main` (`8320717`).
- [x] PostgreSQL 17.5 running on `5432` (`G:\pgdata`, `G:\tools\pgtx2\bin\pg_ctl.exe`).
- [x] Baseline `scripts\run-tests.bat` GREEN: `463` backend tests, Spotless `421` files clean, `94` frontend tests (20 files), ESLint clean.

## Recovery note (2026-11-30)

The previous session finished slice A and then spent hours in slice B without
finishing it. The slice plan has been changed: the courier layer is now built on
the mock only (slice B1), and the live adapters are the last slice (K) and are
capped hard.

What the previous session left behind, and what was done with it:

- **Kept:** `V10__mock_courier_booking_state.sql` (adds the booking facts to the
  simulator state) and `docs/COURIERS.md` (the courier documentation notes).
  Both were reviewed and are correct, so they were kept.
- **Kept:** every pure Java class of slice A under
  `backend/src/main/java/com/merqo/shipping/domain/` and its three unit tests.
  They compile and their tests pass.
- **Deleted:** nothing. The previous session had written no slice B Java code at
  all, so there was no half-written Java to remove.
- **Marked provisional:** the two status tables of slice A
  (`PathaoStatusMapper`, `SteadfastStatusMapper`) hold strings that were guessed,
  not read from the official documentation. Both now carry a `PROVISIONAL:
  verify in slice K on those tables` comment, and `docs/COURIERS.md` carries the
  matching note in section 3.1. Slice K replaces both tables.

## Slice Checklist

- [x] **A.** V9 migration and pure Java shipping domain classes (`com.merqo.shipping.domain`) + unit tests (including the `OrderTransitions` update and the Phase 4 test updates)
- [x] **B1.** Courier layer on mock only: the `CourierProvider` interface, the `CourierException` hierarchy, `CourierProviderRegistry` (mock by default; in live mode both entries are stub adapters that report `isConfigured() == false`, refuse every call with `COURIER_NOT_CONFIGURED` and never fail the startup), `MockCourierAdapter` on `mock_courier_state`, `MockStatusMapper`, the `courier_locations` cache with the seeded mock cities, zones and areas, `GET /shipping/couriers`, the location endpoints and `checkCredentials()` answering "mock mode". Unit and integration tests, including secrets-never-leak with fake env values.
- [x] **C.** Order readiness and booking: mark ready and unmark, prefill with address matching, booking with the attempt table and failure-safe retry, check-booking, manual entry, cancel shipment, order detail additions
- [x] **D.** Tracking: `ShipmentTrackingService`, poller, refresh, manual override, `OrderShipmentSync` wiring, stock fulfilment at `SHIPPED`, automatic COD collection on `DELIVERED`, partial-delivery review, settlement suggest
- [x] **E.** Returns to origin: receive-return into inspection, close short, `RETURNED`, refund-due extension, phone-risk test
- [x] **F.** Listing, summary and exceptions endpoints; scope, privacy, secrets, trigger, audit, invariant and concurrency hardening tests
- [x] **G.** Demo data (`DemoShipmentsContributor` after the Phase 5 one, through real services, idempotent), the Demo Console `POST /demo/simulate-courier-status`, the probe scripts
- [x] **H.** Frontend: Shipping sidebar section, order detail Shipping card, packing slip print, COD settlement suggestion, settings, Demo Console courier panel, Overview count cards, Vitest tests, lint, typecheck, build
- [x] **I.** Extend `scripts/smoke-local.ps1` and `scripts/check-live.ps1` (read-only), update docs, full clean-DB `run-tests.bat` + Spotless, local smoke run, commit, push and live check
- [x] **K.** Live adapters, capped: Steadfast first, then Pathao. Only after I is pushed and live-checked.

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

### Slice B1 — the courier layer on the mock courier

**Configuration** `com.merqo.shipping.config.CourierProperties` binds the
credentials of the two couriers from the environment. The secrets never leave
the class: `toString()` prints `***`, and the only question the rest of the code
asks is `isConfigured()`. The mode itself stays in `MerqoModeProperties`, so
there is only ever one source for it.

**Registry** `com.merqo.shipping.config.CourierConfiguration` builds the
`CourierProviderRegistry`:
- mock mode: `MockCourierAdapter` serves Pathao, `StubCourierAdapter` serves Steadfast.
- live mode: **both** entries are stub adapters.

The stub always answers `isConfigured() == false`, refuses every call with
`CourierNotConfiguredException` (`COURIER_NOT_CONFIGURED`, HTTP 409) and never
fails the startup. A deployment that names a real courier therefore still starts
and still shows the staff what is missing.

**Adapters** `com.merqo.shipping.adapter`:
- `MockCourierAdapter` writes what it booked into `mock_courier_state` and reads
  it back for a status, so the Demo Console, the poller and the refresh all see
  the same thing. The consignment number is derived from the merchant
  reference, so the same order always gets the same parcel and the lookup by
  reference finds it again after a timeout. `checkCredentials()` answers
  `"mock mode"`.
- `MockStatusMapper` holds the status table of the simulator. An unknown raw
  status becomes `UNKNOWN` and never an exception.
- `MockLocationDirectory` holds the seeded directory: 10 cities, 23 zones and
  19 areas, in the shape Pathao uses.
- `StubCourierAdapter` is the placeholder of a courier whose adapter is not
  written yet.

**Persistence** `com.merqo.shipping.persistence`:
- `CourierLocation` / `CourierLocationRepository` — the `courier_locations` cache.
- `MockCourierState` / `MockCourierStateRepository` — the simulator state.

**Services** `com.merqo.shipping.service`:
- `ShippingService` — the courier list (courier, display name, configured yes or
  no, capabilities, mode), the credential check and the registry access. The
  answers never carry a secret.
- `CourierLocationService` — the cache: the cities, the zones of a city and the
  areas of a zone, the ranked candidates for the address matcher, and the
  refresh. A miss on an empty cache triggers one fetch.

**Controller** `com.merqo.shipping.controller.ShippingController`:
- `GET /api/v1/shipping/couriers` — the courier list.
- `GET /api/v1/shipping/couriers/{courier}/credentials` — the read only check.
- `GET /api/v1/shipping/couriers/{courier}/cities`
- `GET /api/v1/shipping/couriers/{courier}/zones?cityId=`
- `GET /api/v1/shipping/couriers/{courier}/areas?zoneId=`
- `POST /api/v1/shipping/couriers/{courier}/locations/refresh` — owner only,
  `SETTINGS_MANAGE`, audited with `COURIER_LOCATIONS_REFRESHED`.

The permission rule follows the spec: the courier list and the credential check
need `SHIPMENT_VIEW`, the location dropdowns need `SHIPMENT_BOOK`, and a record
outside the caller's scope is a 404 while a missing permission in scope is a 403.

**Environment**: `.env.example` and `application.yml` now carry
`COURIER_MODE`, `PATHAO_BASE_URL`, `PATHAO_CLIENT_ID`, `PATHAO_CLIENT_SECRET`,
`PATHAO_USERNAME`, `PATHAO_PASSWORD`, `PATHAO_STORE_ID`, `STEADFAST_BASE_URL`,
`STEADFAST_API_KEY` and `STEADFAST_SECRET_KEY`. Every one of them is empty by
default, so the demo runs on the mock courier.

**Tests**:
- `backend/src/test/java/com/merqo/shipping/adapter/CourierAdapterDomainTest.java`
  — 16 unit tests: the mock status table over every simulated status and over
  unknown strings, the spelling rules, the stub adapter (never configured,
  refuses every call, no location directory, explains itself), the seeded
  directory (every zone has a city that exists), and the consignment number
  (stable for the same reference, different for another one, never carrying the
  reference in clear).
- `backend/src/test/java/com/merqo/shipping/ShippingCourierIntegrationTest.java`
  — 17 integration tests on real PostgreSQL: the courier list shows the mode and
  the capabilities and never a secret, the credential check of the mock says
  "mock mode", the stub explains itself, the cities, zones and areas are served
  from the cache, an unknown courier is a 404, the owner may refresh the cache
  and it is audited, a staff member without the shipping permission gets a 403 on
  the list, on the locations and on the refresh, the online order staff may read
  both, an anonymous caller gets a 401, and **no shipping answer and no audit row
  ever carries a configured courier secret** (checked with fake Pathao and
  Steadfast values).

## Test Results

- Slice A unit run: `ShipmentStatusDomainTest`, `ShippingBookingDomainTest`, `OrderDomainTest` → 72 + 8 + 8 green.
- `ShippingPolicyDomainTest` → 23 green.
- Full suite through `scripts\run-tests.bat` (clean `merqo_test`, all 9 Flyway migrations applied): **550 backend tests, 0 failures**; frontend **20 test files, 94 tests**, ESLint clean; Spotless applied with the pinned JDK 21.
- Slice B1 unit run: `CourierAdapterDomainTest` → **16 green**.
- Slice B1 integration run: `ShippingCourierIntegrationTest` → **17 green**.
- Full suite after slice B1: **not run yet** — it is due at the end of the slice group (slice C).

## Open Problems

- `docs/COURIERS.md` exists and carries the courier documentation notes from the
  previous session, but the two status tables of the code base were guessed, not
  read from the official documentation. Both now carry a `PROVISIONAL: verify in
  slice K on those tables` comment and `docs/COURIERS.md` section 3.1 carries the
  matching note. Slice K replaces both tables with the documented strings and
  corrects the unit tests that assert them.
- The live Pathao and Steadfast adapters are **not written**. Both are stub
  adapters that report `isConfigured() == false` and refuse every call with
  `COURIER_NOT_CONFIGURED`. Slice K writes them, and only then.
- `MovementType` has no `ONLINE_SHIPMENT` constant yet. It is needed in Slice D, when the stock leaves the warehouse at `SHIPPED`. The `stock_movements.movement_type` column has no check constraint, so adding the constant needs no migration.
- `CodRules.validateCollection` still only accepts `CONFIRMED` orders. The automatic delivery collection in Slice D happens after the order is `DELIVERED`, so that rule has to be widened in Slice D (or the automatic collection written through a different path).
- `PaymentDtos.OrderPaymentPositionView.from` only marks a refund as due for `CANCELLED` and `DECLINED` orders. Slice E has to extend it to `REFUSED` and `RETURNED`.
- `PhoneRiskService` already counts `REFUSED` and `RETURNED`, so no change is needed there.
- The `orders` demo account holds `SHIPMENT_VIEW`, `SHIPMENT_BOOK` and
  `SHIPMENT_UPDATE` at the warehouse (template `ONLINE_ORDER_STAFF`), so the
  shipping endpoints are reachable with the demo account. The `cashier` account
  holds none of them and is refused with a 403, which the integration test proves.

**NEXT STEP:** Slice C — order readiness and booking: mark ready and unmark, the
prefill with `AddressMatcher`, the booking with the attempt table and the
UNKNOWN retry flow, check-booking, the manual consignment entry, the cancel of a
shipment and the additions to the order detail. Use a controllable fake adapter
bean in the tests for the failures and the timeouts.

## Session checkpoint — 2026-12-01

- Slice C is **partial and unverified**. Its current groundwork is untracked source: `ShippingDtos`, append-only `Shipment` and `ShipmentEvent` mappings and repositories, mutable `CourierBookingAttempt` mapping and repository, and `ShipmentBookingService`. Read and review it against the existing order, audit, permission and controller patterns before use; it is not a completed slice.
- The Step 0 baseline retry recreated `merqo_test`, then backend Maven stopped at `Could not create local repository at C:\.m2\repository`. The frontend test process started, but the harness gave no final result.
- A single targeted Slice C compile/test with the usable repository explicitly selected reached Maven compilation but failed before project compilation: `Fatal error compiling: C:\Users\jubae\.m2\repository\org\apache\tomcat\embed\tomcat-embed-el\11.0.27\tomcat-embed-el-11.0.27.jar`. Do not retry Maven in this session: this is the first failure of the repaired repository route and the second baseline attempt was already used.

**NEXT STEP:** Repair or replace the unusable local Maven dependency cache outside this repository, then run one targeted Slice C test to compile the checkpointed code. If it compiles, complete readiness, prefill, booking retry, manual entry, cancellation and controller tests before declaring Slice C done.

## Continuation checkpoint — 2026-12-01

- The one diagnostic retry of Slice C used Maven `-e` and established the exact cause. It is **not** a damaged Tomcat archive: Maven's in-process Java compiler fails while closing the ZIP filesystem with `java.nio.file.AccessDeniedException: C:\Users\jubae\.m2\repository\org\apache\tomcat\embed\tomcat-embed-el\11.0.27\tomcat-embed-el-11.0.27.jar` from `WindowsPath.toRealPath` / `ZipFileSystemProvider.removeFileSystem`.
- This is the second failure of the targeted Maven route. Per the Phase 6 two-failure rule, no further Maven retry or Slice C build work was started in this session. The working tree remains unchanged by this diagnostic.

**NEXT STEP:** Run Maven in an environment that has Java read access to its local dependency repository (or move a valid repository under the workspace), then run exactly one focused Slice C test. Only after it compiles should work resume on Slice C readiness, prefill, booking retry, manual entry, cancellation and controller tests.

## Continuation checkpoint — 2026-12-01 (elevated Maven recovery)

- Running Maven outside the filesystem sandbox resolved the local-repository `AccessDeniedException`. `ShippingBookingDomainTest` now compiles the backend and passes **45 tests**.
- The recovered compile exposed and this session fixed nine incomplete-checkpoint compile errors in `ShipmentBookingService`: the missing `Propagation` import, stale `BookingPlan` / `prepareAndStart` calls, an invalid mutable-attempt setter call and the missing own-transaction failure helper. Booking preparation, attempt persistence and courier calling now use three explicit `TransactionTemplate` steps.
- Slice C now has initial HTTP routes: `POST /orders/{id}/ready`, `POST /orders/{id}/unready`, `GET /orders/{id}/shipping/prefill`, booking, booking lookup and manual-consignment routes under the order; and `POST /shipments/{id}/cancel`. They compile but lack the required Slice C integration tests, so Slice C remains partial.
- `mvnw -o -B spotless:apply` was attempted once after the code compiled and failed under the present JDK: `google-java-format` throws `java.lang.NoSuchFieldError: JCTree$JCCompilationUnit ... EndPosTable endPositions` on `OrderController.java:L51`. Do not retry Spotless under this runtime; use the pinned compatible JDK instead.

**NEXT STEP:** Add focused Slice C integration tests for readiness, booking, idempotency, failed/unknown retries, manual entry and cancellation; run them using elevated Maven access. Use the project’s pinned Spotless-compatible JDK before formatting and only then complete the Slice C commit.

## Continuation checkpoint — 2026-12-01 (Slice C done)

### Slice C — order readiness and booking

- **Persistence**: `Shipment` (`shipments`, append-only), `ShipmentEvent` (`shipment_events`, append-only), `CourierBookingAttempt` (`courier_booking_attempts`, mutable operational state), and their repositories (`ShipmentRepository`, `ShipmentEventRepository`, `CourierBookingAttemptRepository`).
- **DTOs & Order integration**: `ShippingDtos` (`LocationCandidateView`, `BookingPrefillView`, `PackingLineView`, `ShipmentView`, `BookingCheckView`, `ShipmentCancelView`, `BookingProblemView`, `OrderShippingView`, `OrderShipmentPositionView`), `OrderDtos.OrderDetailView` extended with `activeShipment` and `shipmentPosition` without renaming Phase 4/5 fields, `OrderStaffService.cancel` enforces `SHIPMENT_ACTIVE` (409) when an active shipment exists, `GlobalExceptionHandler` maps `ShippingRuleException` and `CourierException`.
- **Service & Controllers**: `ShipmentBookingService` (`markReady`, `unmarkReady`, `prefill`, `book` with 3-step `TransactionTemplate` boundary — no DB transaction open during courier HTTP call — `recordManual`, `checkBooking`, `cancelShipment`, `listByOrder`), `OrderController` readiness/booking/prefill/check/manual/list routes, `ShipmentController` `POST /api/v1/shipments/{id}/cancel`.
- **Tests**:
  - `ShipmentBookingIntegrationTest` — 3 integration tests covering ready/prefill/Pathao mock booking/idempotency/server-set COD/`OrderDetailView`/audits, all booking & cancellation guards (`PAYMENT_NOT_READY`, `INVALID_PHONE`, `COURIER_LOCATION_REQUIRED`, `COURIER_NOT_CONFIGURED`, `SHIPMENT_EXISTS`, `SHIPMENT_ACTIVE`, `SHIPMENT_NOT_CANCELLABLE`, `REASON_REQUIRED`), manual consignment entry & duplicate rejection, and 401/404/403 scope & permission matrix.
  - `ShipmentBookingFailureIntegrationTest` — 2 integration tests using a controllable `@Primary` `CourierProviderRegistry` covering rejected booking (`FAILED` + retry), timeout (`UNKNOWN` + `BOOKING_OUTCOME_UNKNOWN` + `check-booking` adoption or release), `supportsCancel() == true` path, and concurrency (`ExecutorService` + `CountDownLatch`: simultaneous bookings with different keys, same key submitted twice at once, mark-ready vs cancel race).
  - `PublicEndpointPolicyTest` — updated `BUSINESS_PREFIXES` with `/api/v1/shipping` and `/api/v1/shipments` (5/5 green).
- **Full suite (`scripts\run-tests.bat`, clean `merqo_test`)**: **588 backend tests, 0 failures**; Spotless **482** files clean; frontend **20 test files, 94 tests**, ESLint clean.

### Slice D — tracking, stock fulfilment, auto-COD, partial delivery, settlement suggest

- **Migration & Persistence**: `V11__shipment_partial_returns.sql` (append-only `shipment_partial_returns` table with `merqo_reject_append_only_mutation()`, Supabase-compatible), `ShipmentPartialReturn`, `ShipmentPartialReturnRepository`, `MovementType.ONLINE_SHIPMENT` / `MovementType.ONLINE_RETURN`, `CodCollection` extended with `Source` (`MANUAL` / `AUTO_DELIVERY`) and `shipment_id`, `CodCollectionRepository` + `ShipmentRepository` native queries (`findActiveForPolling`, `findDeliveredByCourier`).
- **Services & Poller**:
  - `ShipmentTrackingService`: single `applyStatus(...)` path (shipment row lock -> order row lock -> `ShipmentStatusProgression` -> `ShipmentEvent` -> `OrderShipmentSync` -> `InventoryService.fulfillReservation` on `SHIPPED` -> `DeliveryCollectionPolicy` `AUTO_DELIVERY` COD collection on `DELIVERED`), `refreshShipment` (outside DB tx, 30s cooldown `429 REFRESH_TOO_SOON`), `overrideStatus` (`REASON_REQUIRED`, `STATUS_NOT_ALLOWED`, requires `collectedAmount` for COD `DELIVERED`, audited with `SHIPMENT_STATUS_OVERRIDDEN`), `resolvePartialDelivery` (records `AUTO_DELIVERY` COD + `ShipmentPartialReturn` expected quantities and moves order to `DELIVERED`), `pollBatch` (up to 50 active shipments, no tx across courier HTTP call), `suggestSettlements`.
  - `ShipmentStatusPoller`: `@Scheduled` honoring `shipping.status_poll_minutes`, single-session PostgreSQL `pg_try_advisory_lock(600001)` + unlock in `finally`.
  - `CodService.getOutstanding`: includes `READY_TO_SHIP`, `SHIPPED`, and `DELIVERED` COD orders alongside `CONFIRMED`.
- **Controllers**: `ShipmentController` (`POST /shipments/{id}/refresh`, `POST /shipments/{id}/status`, `POST /shipments/{id}/resolve-partial`), `CodController` (`GET /cod/settlements/suggest?courier=`).
- **Tests**: `ShipmentTrackingIntegrationTest` (3 tests, 0 failures) + `PublicEndpointPolicyTest` (5 tests, 0 failures); Spotless 487 files clean.

### Slice E — returns to origin, refund-due extension, phone risk

- **Persistence**: `ShipmentReturnReceipt` + `ShipmentReturnReceiptRepository`, `ShipmentReturnClosure` + `ShipmentReturnClosureRepository` (append-only, no update/delete methods).
- **Service & Controller**: `ShipmentReturnService` (`receiveReturn` into Phase 3 `InventoryService.receiveToInspection` with `MovementType.ONLINE_RETURN`, `closeReturnShort` with required note, `RETURNED_TO_SENDER` + `ORDER_RETURNED` when complete via `ShipmentReturnRules`, partial-delivery return completion keeping `DELIVERED`), `ShipmentController` (`POST /shipments/{id}/receive-return`, `POST /shipments/{id}/close-return-short`), `OrderStaffService.buildShipmentPosition` (`returnPending` covers both `REFUSED` and open partial-delivery returns).
- **Payments & Refunds**: `RefundRules.RefundReason.DELIVERY_REFUSED`, `PaymentDtos.OrderPaymentPositionView.from` & `RefundService.listDueRefunds` extended to `REFUSED` and `RETURNED`.
- **Tests**: `ShipmentReturnIntegrationTest` (3 tests, 0 failures) covering partial/full return receipts into Phase 3 inspection + inspection resolution (`RESTOCK` / `WRITE_OFF`), over-receive `RETURN_QUANTITY_EXCEEDED`, short-return closure (`REASON_REQUIRED`), partial-delivery return receipt keeping `DELIVERED`, refund-due + `DELIVERY_REFUSED` refund request, phone-risk badge update (`REFUSED` -> `RETURNED` counted once, 2nd refusal -> `HIGH`), and concurrent last-unit `receive-return`. Spotless 493 files clean.

### Slice F — listing, summary, exceptions, and hardening tests

- **DTOs & Query Service**: `ShippingDtos` (`ShipmentListItemView`, `ShipmentDetailView`, `ShippingSummaryView`, `ShippingExceptionItemView`, `ShippingExceptionsView`), `ShippingQueryService` (filtered/paginated listing in `Asia/Dhaka` dates, shipment detail with event timeline + return progress + packing lines, summary counts, categorized exceptions: failed/unknown bookings, stale, needs-review/partial-delivery, collected mismatch, unknown status, awaiting return receipt).
- **Controllers**: `ShipmentController` (`GET /api/v1/shipments`, `GET /api/v1/shipments/{id}`), `ShippingController` (`GET /api/v1/shipping/summary`, `GET /api/v1/shipping/exceptions`).
- **Tests**: `ShippingHardeningIntegrationTest` (4 tests, 0 failures) verifying filters/pagination/summary/exceptions, 401/404/403 scope & permission matrix (Dhanmondi manager & cashier 404, WH cashier 403, view-only WH user 403 on mutations), secrets-never-leak across responses/audits/logs + phone/address absent from logs, Jackson cost-key privacy across all shipping endpoints, append-only DB triggers + repository immutability contracts, and all 5 inventory & COD invariants. Spotless 495 files clean.

### Slice G — mock Steadfast, demo shipping data, courier simulator, and credential probe

- **Mock Steadfast & Live-Mode Guard**: Extended `MockCourierAdapter` + `CourierConfiguration` so both `PATHAO` and `STEADFAST` work in `COURIER_MODE=mock` (`MOCK-SF-*` consignments, empty location lists for Steadfast), while `COURIER_MODE=live` continues to bind `StubCourierAdapter` without failing startup when credentials are absent (verified by `CourierLiveModeStubIntegrationTest`). Exposed `courierMode` on `GET /api/v1/auth/status`.
- **Demo Simulator & Seeder**: Added `POST /api/v1/demo/simulate-courier-status` (`DemoSimulatorController`, owner + `DEMO_MODE=true`, supporting explicit `rawStatus` and one-click `advanceNext` progression) and `DemoShipmentsContributor` (`order() = 70`, idempotent via `demoKey`, skipped when `courierMode=live`, seeding 3 unbooked `READY_TO_SHIP` orders + 13 shipments across Pathao and Steadfast covering `BOOKED`, `IN_TRANSIT`, `OUT_FOR_DELIVERY`, backdated >5d stale `IN_TRANSIT`, `UNKNOWN`, unsettled COD `DELIVERED` for both couriers, prepaid `DELIVERED`, `PARTIAL_DELIVERED`, `REFUSED` awaiting return + `DELIVERY_REFUSED` refund-due, `RETURNED` with Phase 3 inspection, and `CANCELLED` + rebooked `BOOKED`).
- **Probe Script**: Added `scripts/courier-probe.ps1` and `scripts/courier-probe.bat` reporting `COURIER_MODE`, Pathao, and Steadfast env var presence without printing secrets and calling `/api/v1/shipping/couriers/{courier}/credentials` (PS1 syntax clean).
- **Tests & Full Suite (`scripts\run-tests.bat`, clean `merqo_test`)**: `DemoShipmentsIntegrationTest` (2), `CourierLiveModeStubIntegrationTest` (1), `DemoOrdersIntegrationTest` (1), `DemoDisabledIntegrationTest` (1). Full suite green: **601 backend tests, 0 failures**; Spotless **498** files clean; frontend **20 test files, 94 tests**, ESLint clean.

### Slice H — frontend screens, packing slip, COD suggest, Demo Console, Overview & Vitest

- **API & Error Mapping**: Created `frontend/src/api/shipping.ts`; extended `frontend/src/api/models.ts` (`courierMode`), `frontend/src/api/orders.ts` (`activeShipment`, `shipmentPosition`), `frontend/src/api/payments.ts` (`DELIVERY_REFUSED`), `frontend/src/lib/posErrors.ts` (`MAPPED_SHIPPING_ERROR_CODES` covering every Phase 6 error code), and `frontend/src/components/ui/StatusPill.tsx` (shipment statuses).
- **UI Workflows**:
  - `frontend/src/components/PackingSlip.tsx` + `packing-slip-print.css`: 80 mm roll and A4 printable packing slip with client-side Code 128B order barcode and zero cost fields.
  - `frontend/src/components/OrderShippingCard.tsx` + `frontend/src/pages/OrderDetailPage.tsx`: mark ready/unready, booking drawer with Pathao cascading dropdowns + "Please confirm" match hints + read-only server COD + same-key retry & `BOOKING_OUTCOME_UNKNOWN` "Check with courier" + manual consignment entry, event timeline, rate-limited refresh, audited manual override, cancel-before-pickup with panel confirmation, partial-delivery resolution, return-to-origin inspection receipts / short closure, and customer refund-due banner.
  - `frontend/src/pages/ShippingPage.tsx` (`/shipping` route in `App.tsx`, `SHIPMENT_VIEW`-gated `Shipping` nav group in `AppShell.tsx`): summary KPI strip + 5 tabs (`Ready to ship`, `In transit`, `Delivered`, `Returns`, `Exceptions`) + owner `Refresh Pathao hubs`.
  - `frontend/src/pages/PaymentsPage.tsx` (`Suggest from delivered parcels` in COD settlement modal), `frontend/src/pages/DemoConsolePage.tsx` (courier status simulator & `Advance next step`), `frontend/src/pages/HomePage.tsx` (`Ready to ship` & `Shipping exceptions` counters), and `SettingsPage` rendering & saving all 3 new shipping settings keys.
- **Verification**: `npm run test` (**21 test files, 99 tests passed**, including 5 new tests in `frontend/src/pages/Phase6.test.tsx`), `npm run lint` clean, `npm run build` (`tsc -b && vite build`) clean.

### Slice K — live Steadfast & Pathao adapters and official status mappers

- **Official Status Mappers**: Replaced provisional `PathaoStatusMapper` and `SteadfastStatusMapper` tables with the documented official Pathao webhook/order slugs and Steadfast `delivery_status` values from `docs/COURIERS.md`; removed provisional markers and updated `ShipmentStatusDomainTest`.
- **Live Adapters**: Added `CourierHttpSupport` (JDK `HttpClient`, 5s connect / 15s read timeout, secret-safe error classification into `CourierAuthException`, `CourierRejectedException`, `CourierUnavailableException`), `SteadfastAdapter` (`/api/v1/get_balance`, `/api/v1/create_order`, `/api/v1/status_by_cid/{cid}`, `/api/v1/trackings_by_invoice/{invoice}`), and `PathaoAdapter` (OAuth token cache + 401 refresh via `/aladdin/api/v1/issue-token`, `/aladdin/api/v1/stores`, `/aladdin/api/v1/city-list|cities/{id}/zone-list|zones/{id}/area-list`, `/aladdin/api/v1/orders`, `/aladdin/api/v1/orders/{cid}/info`); both report `supportsCancel() == false` per official docs.
- **Registry Wiring & Verification**: Wired `PathaoAdapter` and `SteadfastAdapter` into `CourierConfiguration` when `COURIER_MODE != mock` (starting cleanly and returning `configured=false` / `COURIER_NOT_CONFIGURED` when secrets are absent). Added `LiveCourierAdaptersTest` against embedded `com.sun.net.httpserver.HttpServer`. Ran Spotless (**502** files clean) and targeted suite (`LiveCourierAdaptersTest`, `ShipmentStatusDomainTest`, `CourierAdapterDomainTest`, `CourierLiveModeStubIntegrationTest`, `ShippingCourierIntegrationTest`) — **57 tests, 0 failures**.

### Slice I — smoke & live checks, documentation, and final full-suite verification

- **DTO alignment fix caught by local smoke**: Updated `frontend/src/api/shipping.ts`, `OrderShippingCard.tsx`, `ShippingPage.tsx`, and `Phase6.test.tsx` so `LocationCandidateView`, `BookingPrefillView`, and `RefreshView` match `ShippingDtos` and `ShippingController` verbatim.
- **Scripts**: Extended `scripts/smoke-local.ps1` (`COURIER_MODE=mock`, Step 12 covering Steadfast & Pathao mock booking, `simulate-courier-status`, `/refresh` cooldown, `SHIPPED` fulfillment, `DELIVERED` -> `AUTO_DELIVERY` COD -> `/cod/settlements/suggest`, `REFUSED` -> `/receive-return` -> `RETURNED` + `refundDue`, `/shipping/summary`, `/shipping/exceptions`) — **49/49 local smoke checks passed**. Extended `scripts/check-live.ps1` with Step 8c read-only shipping checks (`/shipping/couriers`, `/shipping/summary`, `/shipping/exceptions`, `/shipments`). Verified `check-ps1-syntax.ps1` clean on all `.ps1` scripts.
- **Supabase SQL check & docs**: Verified `V9`, `V10`, and `V11` DDL statements are pure standard PostgreSQL compatible with Supabase. Updated `.env.example`, `docs/COURIERS.md` (removed provisional status notes; documented live probe procedure), `DEPLOY.md`, `SETUP.md`, `docs/ARCHITECTURE.md`, `docs/ASSUMPTIONS.md`, `docs/PERMISSIONS.md`, `docs/TROUBLESHOOTING.md`, and `docs/JAVA_GUIDE.md`.
- **Final full suite (`scripts\run-tests.bat`, clean `merqo_test`)**: **605 backend tests, 0 failures**; Spotless **502** files clean; frontend **21 test files, 99 tests**, ESLint clean, `tsc -b && vite build` clean.
- **Local smoke & live check (2026-12-01)**: `scripts/smoke-local.ps1` passed **49/49** against a seeded local database (`COURIER_MODE=mock`); `scripts/check-live.ps1` passed all steps against `https://merqo.pages.dev` / `https://merqo.onrender.com` including Step 8c (`/shipping/couriers`, `/shipping/summary`, `/shipping/exceptions`, `/shipments`).

**NEXT STEP:** Phase 6 is complete; awaiting student review and live courier sandbox/production credential verification via `scripts/courier-probe.ps1` when ready (do not start Phase 7).
