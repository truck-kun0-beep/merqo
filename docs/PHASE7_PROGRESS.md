# Phase 7 Progress

Started: 2026-12-02
Branch: `main`

## Step 0: Housekeeping

- [x] `git status` and `git log --oneline -10` verified (`680e0c1` Phase 6 pushed on `origin/main`; `docs/PHASE7_SPEC.md` saved verbatim and committed).
- [x] PostgreSQL 17.5 running on `5432` (`G:\pgdata`, `G:\tools\pgtx2\bin\postgres.exe`).
- [x] `scripts/smoke-local.ps1` seed-readiness polling fix verified (polls `/api/v1/auth/status`, `/api/v1/demo/accounts`, owner login, and seeded shipments with a 120s limit, failing clearly if `DEMO_MODE=false` or seed is incomplete).
- [x] Baseline `scripts\run-tests.bat` GREEN from clean `merqo_test`: **605** backend tests (0 failures), **99** frontend tests (21 test files), ESLint clean.

## Slice Checklist

- [x] **A1.** Pure Java domain classes (Section 4) with full unit tests, new settings (`SettingKey`), `ProcurementVisibility`, and new `ErrorCodes`.
- [x] **A2.** Migration `V12__procurement.sql` (next free Flyway version after Phase 6 `V10`/`V11`; all tables, indexes, triggers, sequences, Supabase-compatible only), JPA entities and repositories, `AuditAction` constants, `PERMISSIONS.md` notes, and repository integration smoke test.
- [x] **B.** Suppliers: CRUD, categories, product links with preferred rule, contact links, deactivation and variant/location guards, list and detail.
- [x] **C.** Purchase orders: create, edit, approve, mark sent, cancel, message endpoint, list and detail with receive-only visibility rule, status history.
- [x] **D.** Receiving: receipts, stock via `InventoryService.receive`, cost history on change only, ledger `PURCHASE` entry, close short, idempotency, quick purchase.
- [x] **E.** Ledger: payments, adjustments, opening balance (owner only), derived balances, `GET /suppliers/{id}/ledger`, payables with aging.
- [x] **F.** Search, price history, trend, supplier history, restock suggestions, summary.
- [x] **G.** Hardening: scope, privacy (Jackson key-absence across every endpoint family), append-only triggers, audit, invariants, and concurrency tests. Full suite green.
- [x] **H.** Demo data (`DemoProcurementContributor` after Phase 6, through real services, back-dated via internal method, idempotent, skipped when `DEMO_MODE=false`). Full suite green.
- [x] **I.** Frontend part 1: Suppliers list/detail tabs, "Who supplies this?" search & SVG trend, Products page search & purchase history panel, Payables page, Vitest tests, lint, typecheck, build clean.
- [x] **J.** Frontend part 2: PO list/editor/detail/message dialog, Receiving screen (scan-to-line, variance note, over-receipt, idempotency), Restock suggestions, Quick purchase, Overview count cards, Vitest tests, lint, typecheck, build clean.
- [x] **K.** Smoke test (`scripts/smoke-local.ps1`), live check (`scripts/check-live.ps1`), docs (`JAVA_GUIDE.md`, `ARCHITECTURE.md`, `ASSUMPTIONS.md`, `PERMISSIONS.md`, `TROUBLESHOOTING.md`, `SETUP.md`), full clean-DB `run-tests.bat` + Spotless, final commit, push to `origin/main`, and live check.

## Acceptance Checklist (Section 9)

- [x] Step 0 done (including the smoke race fix), spec saved, progress file created.
- [x] Suppliers have profiles, categories, product links, preferred rule, and working call and WhatsApp links.
- [x] Purchase orders follow one transition table; approval policy works; messages generate correct WhatsApp URLs within the length cap.
- [x] Receiving increases stock only at the PO destination through the inventory hooks, supports partial deliveries, tolerance and price variance notes, writes cost history only on a price change, and is idempotent and race-safe.
- [x] The ledger is append-only; balances and aging are derived and correct; advances, adjustments and owner-only opening balances work.
- [x] Searching a product code, name, SKU or barcode shows every supplier that supplied it with last, min, max, weighted average price, quantities, dates and price-rise flags; per-product and per-supplier purchase history and trend work.
- [x] Restock suggestions are deterministic, account for on-order quantity, and group by supplier.
- [x] Purchase money is invisible to users without money visibility; ledger endpoints need the ledger permission; scope and tampering tests pass.
- [x] Four append-only tables with triggers and no update or delete path; derived values are not stored.
- [x] Concurrency tests and invariants pass.
- [x] Demo data seeded through services with price history over time, idempotent, absent when `DEMO_MODE=false`.
- [x] Frontend screens exist, tests green, lint and build clean.
- [x] `smoke-local.ps1` ran green with procurement steps; `check-live.ps1` has read-only procurement steps.
- [x] Full suite green from a clean database, Spotless clean, docs updated, migration Supabase-compatible, pushed and live-checked (or the exact failure recorded).

## Open Problems & Notes

- Next free Flyway migration version is **V12** (`V10__mock_courier_booking_state.sql` and `V11__shipment_partial_returns.sql` were applied in Phase 6).
- `SettingKey` already has `THRESHOLD_SUPPLIER_PRICE_RISE_PERCENT` (`threshold.supplier_price_rise_percent`, default `10`) and `INVENTORY_DEFAULT_REORDER_POINT` (`inventory.default_reorder_point`, default `5`).
- `Permission` already has `SUPPLIER_VIEW`, `SUPPLIER_MANAGE`, `PO_CREATE`, `PO_APPROVE`, `PO_RECEIVE`, `SUPPLIER_PAYMENT_RECORD`.
- `MovementType.PURCHASE_RECEIPT` and `VariantCostHistory.SourceType.PURCHASE` already exist.

## Completed Classes & Tests

### Slice A1 — pure Java procurement domain, settings, visibility, and error codes

- **Settings, ErrorCodes & Exception Handler**:
  - `SettingKey`: added `PROCUREMENT_REQUIRE_PO_APPROVAL` (`procurement.require_po_approval`, boolean, default `true`), `PROCUREMENT_PRICE_VARIANCE_PERCENT` (`procurement.price_variance_percent`, decimal `0..100`, default `5`), `PROCUREMENT_OVER_RECEIPT_TOLERANCE_PERCENT` (`procurement.over_receipt_tolerance_percent`, decimal `0..100`, default `10`).
  - `ErrorCodes`: added `SUPPLIER_INACTIVE`, `SUPPLIER_HAS_BALANCE`, `SUPPLIER_HAS_OPEN_ORDERS`, `PO_EMPTY`, `PO_NOT_EDITABLE`, `PO_LINE_INVALID`, `PO_NOT_RECEIVABLE`, `RECEIPT_EXCEEDS_ORDERED`, `PRICE_VARIANCE_NOTE_REQUIRED`, `DUPLICATE_SUPPLIER_INVOICE`, `OPENING_BALANCE_NOT_ALLOWED`, `PAYMENT_NOTE_REQUIRED`.
  - `GlobalExceptionHandler`: added `@ExceptionHandler(ProcurementRuleException.class)`.
- **Pure Java Domain Classes (`com.merqo.procurement.domain`)**:
  - `ProcurementRuleException`, `ProcurementVisibility`, `ContactLinks`, `PurchaseMessageBuilder`, `PurchaseOrderStatus`, `PurchaseOrderTransitions`, `PoApprovalPolicy`, `PurchaseOrderValidator`, `ReceivingRules`, `ReceiptValuation`, `LedgerEntryType`, `SupplierBalance`, `SupplierPaymentMethod`, `SupplierPaymentRules`, `OpeningBalanceRules`, `PayableAging`, `PurchaseHistoryStats`, `PriceChange`, `SupplierPriceRisePolicy`, `RestockSuggester`.
- **Unit Tests (`backend/src/test/java/com/merqo/procurement/domain/` + `SettingKeyTest`)**:
  - `ContactAndMessageDomainTest` (6 tests), `PurchaseOrderDomainTest` (8 tests), `ReceivingDomainTest` (6 tests), `SupplierLedgerDomainTest` (6 tests), `ProcurementAnalyticsDomainTest` (3 tests), `SettingKeyTest` (12 tests) — **41 tests, 0 failures**. Spotless **527** files clean.

### Slice A2 — V12 migration, JPA entities, repositories, audit actions, and PERMISSIONS.md

- **Flyway Migration (`V12__procurement.sql`)**:
  - Sequences `po_number_sequence`, `goods_receipt_number_sequence`, `supplier_ledger_number_sequence`.
  - Tables: `suppliers`, `supplier_categories`, `supplier_variants` (partial unique index `ux_supplier_variants_one_preferred`), `purchase_orders`, `purchase_order_lines`, `purchase_order_status_history` (append-only trigger), `goods_receipts` (append-only trigger), `goods_receipt_lines` (append-only trigger), `supplier_ledger_entries` (append-only trigger).
- **Persistence (`com.merqo.procurement.persistence`)**:
  - Entities: `Supplier`, `SupplierCategory`, `SupplierCategoryId`, `SupplierVariant`, `PurchaseOrder`, `PurchaseOrderLine`, `PurchaseOrderStatusHistory`, `GoodsReceipt`, `GoodsReceiptLine`, `SupplierLedgerEntry`.
  - Repositories: `SupplierRepository`, `SupplierCategoryRepository`, `SupplierVariantRepository`, `PurchaseOrderRepository`, `PurchaseOrderLineRepository`, `PurchaseOrderStatusHistoryRepository`, `GoodsReceiptRepository`, `GoodsReceiptLineRepository`, `SupplierLedgerEntryRepository` (append-only repos expose zero update/delete methods).
- **Audit & Docs**: `AuditAction` (all 17 Phase 7 actions), `docs/PERMISSIONS.md` (Section 15 Phase 7 permissions & money visibility).
- **Tests**: `ProcurementRepositorySmokeIntegrationTest` (2 tests, 0 failures — persists V12 entities, sequences, verifies append-only triggers on all 4 tables, and verifies append-only repositories declare no update/delete methods).

### Slice B — Suppliers, categories, product links, contact links, and deactivation guards

- **Procurement Services & Controllers (`com.merqo.procurement`)**:
  - `ProcurementFormatting`: human number formatting (`PO-000001`, `GRN-000001`, `LED-000001`), variant label formatting, Dhaka zone constant, SHA-256 hashing.
  - `SupplierService` & `SupplierController`: list/filter, detail, create/update (case-insensitive duplicate protection, PAN guard on notes, never logging phone/WhatsApp/address), activate/deactivate (open-PO check + ledger-gated balance check without leaking balance), replace categories, list/upsert/delete product links (with variant pessimistic lock for preferred uniqueness and money-gating on `agreedUnitCost`), free-line `POST /suppliers/{id}/restock-message` with `ContactLinks` & `PurchaseMessageBuilder`.
  - `OpenPurchaseOrderVariantGuard` (`VariantDeactivationGuard`) and `OpenPurchaseOrderLocationGuard` (`LocationDeactivationGuard`).
  - Repository updates: `ProductVariantRepository.findByIdForUpdate`, `SupplierCategoryRepository.findBySupplierIdIn`, `SupplierLedgerEntryRepository.findBySupplierIdIn`.
- **Tests**: `SupplierIntegrationTest` (3 tests) + `PublicEndpointPolicyTest` (5 tests) — **8 tests, 0 failures**.

### Slice C — Purchase orders, approval policy, messaging, and receive-only visibility

- **Procurement Services & Controllers (`com.merqo.procurement`)**:
  - `PurchaseOrderService` & `PurchaseOrderController`: `GET /purchase-orders` (status/supplier/destination/search/Dhaka-date filters, `SUPPLIER_VIEW` vs `PO_RECEIVE`-only location & receivable filtering), `GET /purchase-orders/{id}`, `POST /purchase-orders` (draft creation, unit cost prefill cascade with 0+warning fallback, money-writer enforcement), `PUT /purchase-orders/{id}` (locked with `PO_NOT_EDITABLE` once non-draft), `POST /purchase-orders/{id}/approve` (`PoApprovalPolicy`), `POST /purchase-orders/{id}/mark-sent`, `POST /purchase-orders/{id}/cancel` (`REASON_REQUIRED`, `INVALID_TRANSITION` once partially received), `GET /purchase-orders/{id}/message` (`PurchaseMessageBuilder` & `ContactLinks`).
- **Tests**: `PurchaseOrderIntegrationTest` (**3 tests, 0 failures**).

### Slice D — Receiving, cost history, close short, and quick purchase

- **Procurement Services & Controllers (`com.merqo.procurement`)**:
  - `ReceivingService` & `GoodsReceiptController` + `PurchaseOrderController` / `PurchaseOrderService`: `POST /purchase-orders/{id}/receipts` (`PO_RECEIVE` at destination, `Idempotency-Key` + `409 IDEMPOTENCY_CONFLICT`, `409 DUPLICATE_SUPPLIER_INVOICE` on duplicate challan, `PO_APPROVE`-gated cost override, `ReceivingRules` tolerance/variance notes, `InventoryService.receive` in deterministic `variantId` order, `VariantCostHistory` `PURCHASE` row written only when cost differs, `PURCHASE` ledger entry, status transition + history, `GOODS_RECEIVED` audit), `GET /purchase-orders/{id}/receipts`, `POST /purchase-orders/{id}/close-short`, `POST /purchase-orders/quick` (atomic PO + approve + full receive in one transaction composing existing services, `QUICK_PURCHASE_RECORDED` audit), `GET /goods-receipts`, `GET /goods-receipts/{id}` (all money-gated via `ProcurementVisibility`).
- **Tests**: `ReceivingAndQuickPurchaseIntegrationTest` (3 tests) + `PurchaseOrderIntegrationTest` (3 tests) + `PublicEndpointPolicyTest` (5 tests) — **11 tests, 0 failures**.

### Slice E — Supplier ledger, payments, adjustments, opening balances, and payables aging

- **Procurement Services & Controllers (`com.merqo.procurement`)**:
  - `SupplierLedgerService` & `SupplierLedgerController`: `POST /suppliers/{id}/payments` (`SupplierPaymentRules`, reference normalization & uniqueness, advance requires note, `Idempotency-Key`), `POST /suppliers/{id}/adjustments` (`DEBIT`/`CREDIT`, required note, `Idempotency-Key`), `POST /suppliers/{id}/opening-balance` (owner only via `OpeningBalanceRules`, once on empty ledger), `GET /suppliers/{id}/ledger` (newest-first entries with chronological running balance and current balance/payable/advance), `GET /suppliers/payables` (`PayableAging` 4-bucket FIFO aging with company totals, `overdueOnly` and `q` filters).
- **Tests**: `SupplierLedgerIntegrationTest` (2 tests) + `PublicEndpointPolicyTest` (5 tests) — **7 tests, 0 failures**.

### Slice F — Search, price history, trend, supplier history, restock suggestions, and summary

- **Procurement Search & Suggestions (`com.merqo.procurement`)**:
  - `ProcurementSearchService` & `ProcurementController`: `GET /api/v1/suppliers/search-by-product` (min 2 chars, matches product code/name/SKU/exact barcode up to 20 variants, ranks purchased suppliers newest-first and linked-never-purchased last as `"listed, not yet purchased"`, money-gated stats & price-rise flag), `GET /api/v1/catalog/variants/{id}/purchase-history` & `GET /api/v1/suppliers/{id}/purchase-history` (paginated newest-first Dhaka dates, supplier/product/date filters, money-gated `PurchaseHistoryStats` & oldest-to-newest 50-point trend), `GET /api/v1/procurement/restock-suggestions` (location-scoped `PO_CREATE` + `INVENTORY_VIEW`, accounts for on-order quantities, grouped by suggested supplier), `GET /api/v1/procurement/summary` (permission-scoped counts).
  - Repository updates: `ProductVariantRepository.searchForSupplierLookup` & `findAllActiveWithActiveProduct`, `GoodsReceiptRepository.findBySupplierIdOrderByReceivedAtDesc`.
- **Tests**: `ProcurementSearchAndSuggestionsIntegrationTest` (2 tests) + `PublicEndpointPolicyTest` (5 tests) — **7 tests, 0 failures**.

### Slice G — Hardening: scope, privacy, triggers, audit, invariants, and concurrency

- **Hardening & Concurrency Integration Tests (`com.merqo.procurement`)**:
  - `ProcurementHardeningIntegrationTest` (3 tests): session-less `401`, Dhanmondi cashier/manager `403`/`404`, `PO_RECEIVE`-only WH user visibility/scope, permission gates (`SUPPLIER_VIEW`, `PO_CREATE`, `PO_APPROVE`, `SUPPLIER_PAYMENT_RECORD`, owner-only opening balance), swapped UUIDs `404`; Logback capture verifying phone/WhatsApp/address never logged; `CARD_NUMBER_REJECTED` across notes/references/challans; recursive Jackson key-absence across every Phase 7 endpoint family; append-only DB triggers (`UPDATE`/`DELETE` refused on all 4 tables) + repository immutability; all 17 Phase 7 `AuditAction` entries verified without phone/address leakage.
  - `ProcurementConcurrencyAndInvariantsIntegrationTest` (10 tests): 9 `ExecutorService` + `CountDownLatch` concurrency tests (last-qty receipt race, duplicate idempotency-key receipt, receipt vs cancel race, draft approval race, duplicate supplier name race, duplicate idempotency-key payment, duplicate payment reference race, simultaneous set-preferred supplier, simultaneous receipt + Phase 3 POS sale) and the 5-formula mathematical invariants test (`supplier_balance`, `received <= ordered + tolerance`, `PURCHASE_RECEIPT` movement sum, `quantity_delta` vs `on_hand`, and aging buckets vs balance).
- **Full Suite Verification (`scripts\run-tests.bat` from clean `merqo_test`)**: **662** backend tests (0 failures, 0 errors), **99** frontend tests (21 test files), ESLint clean.

### Slice H — Demo procurement data (`DemoProcurementContributor`)

- **Demo Seeder (`com.merqo.demo.DemoProcurementContributor`, `order() = 80`, `@ConditionalOnProperty(name = "merqo.demo-mode", havingValue = "true")`)**:
  - `PurchaseOrderService.createDraftInternal(AccessContext, SavePoInput, Instant)` added for back-dated demo seeding.
  - Seeded 6 suppliers (`Dhaka Knitwear Ltd`, `Narayanganj Denim Mill`, `Old Dhaka Jewels`, `Gazipur Footwear Works`, `Babu Bazar Wholesale Mart`, inactive `Legacy Garment Traders`) with categories, clearly fake Bangladeshi phone/WhatsApp numbers, and 15 preferred/secondary variant links.
  - Seeded 15 purchase orders across all 7 statuses (`DRAFT`, `APPROVED`, `SENT`, `PARTIALLY_RECEIVED`, `RECEIVED`, `CLOSED_SHORT`, `CANCELLED`) and all 4 locations (`WH`, `DM`, `MP`, `UT`) over the past 90 days; back-dated receipts for 5+ variants with price changes (including `TE-100-BLK` >10% rise, `HD-200-M` fall, `JN-300-32` across 2 suppliers, price-variance notes) strictly preceding Phase 2 `IMPORT` cost rows so current costs remain intact (`400.00`, `1200.00`, `1500.00`, `1900.00`, `3100.00`).
  - Seeded opening balances for 2 suppliers, payments, and 1 credit adjustment producing multi-bucket overdue payables (`OVERDUE_1_30`, `OVERDUE_31_60`, `OVERDUE_61_PLUS`) and 1 supplier advance (`Gazipur Footwear Works`).
- **Tests**: `DemoProcurementIntegrationTest` (1 test) + `DemoModeOffIntegrationTest` (6 tests), plus full `scripts\run-tests.bat` from clean `merqo_test`: **663** backend tests (0 failures), **99** frontend tests (21 test files), ESLint clean.

### Slice I — Frontend part 1 (Suppliers, Search & Price Trend, Product History, Payables)

- **API, Visibility, Validation & Error Mapping**:
  - `frontend/src/api/procurement.ts`: full Phase 7 TypeScript interfaces & endpoint wrappers matching backend DTOs.
  - `frontend/src/lib/procurementVisibility.ts`: `canSeePurchaseMoney` & `canSeeLedger`.
  - `frontend/src/lib/posErrors.ts`: mapped all Phase 7 error codes (`SUPPLIER_INACTIVE`, `SUPPLIER_HAS_BALANCE`, `SUPPLIER_HAS_OPEN_ORDERS`, `PO_EMPTY`, `PO_NOT_EDITABLE`, `PO_LINE_INVALID`, `PO_NOT_RECEIVABLE`, `RECEIPT_EXCEEDS_ORDERED`, `PRICE_VARIANCE_NOTE_REQUIRED`, `DUPLICATE_SUPPLIER_INVOICE`, `OPENING_BALANCE_NOT_ALLOWED`, `PAYMENT_NOTE_REQUIRED`, `INVALID_TRANSITION`, etc.).
  - `frontend/src/lib/validation.ts`: Zod schemas for supplier, product link, payment (reference + overpayment advance note + card-number guard), adjustment, and owner-only opening balance.
  - `frontend/src/lib/trendChart.ts` & `frontend/src/components/PriceTrendChart.tsx`: pure SVG price trend line chart with deterministic point mapping.
- **Screens & Navigation**:
  - `AppShell.tsx` & `App.tsx`: `Suppliers` sidebar section (`Suppliers`, `Who supplies this?`, `Payables`) gated by permissions.
  - `SuppliersPage.tsx`, `SupplierDetailPage.tsx` (Profile, Products with `ScanInput`, Purchase history, Purchase orders, permission-gated Ledger), `SupplierSearchPage.tsx` + `SupplierSearchPanel.tsx`, `PayablesPage.tsx`, plus `ProductsPage.tsx` search panel and `ProductDetailPage.tsx` (`VariantPurchaseHistoryPanel.tsx`).
- **Tests & Build**: `Phase7Part1.test.tsx` (6 tests) — **22 files, 105 tests passed** (`vitest run`), `eslint` clean, `tsc -b && vite build` clean.

### Slice J — Frontend part 2 (POs, Receiving, Restock Suggestions, Quick Purchase & Overview)

- **Helpers & Shared UI**:
  - `frontend/src/lib/poMath.ts`: integer minor-unit arithmetic (`computePoLineTotalMinor`, `computePoOrderTotalMinor`, `formatMinorAsDecimal`), `maxReceivableForLine`, and `exceedsPriceVarianceThreshold`.
  - `frontend/src/components/ui/StatusPill.tsx`: status badges for `DRAFT`, `SENT`, and `CLOSED_SHORT`.
  - `frontend/src/api/procurement.ts`: Purchase order, message builder, goods receiving, quick purchase, restock suggestions, and procurement summary types and API calls.
- **Screens & Wiring**:
  - `PurchaseOrdersPage.tsx` (status tabs, supplier/destination/date/search filters, receive-only no-money layout).
  - `PurchaseOrderEditorPage.tsx` (`ScanInput` barcode line addition, variant search, prefilled costs when allowed, live minor-unit totals, draft editing).
  - `PurchaseOrderDetailPage.tsx` (status timeline, approve, message dialog with `includePrices` toggle / `Open WhatsApp` / `Copy message` / `Call supplier`, mark sent, cancel with reason, close short, goods receipts list).
  - `PurchaseOrderReceivePage.tsx` (barcode `ScanInput` scan-to-line increment by 1, tolerance max validation, over-outstanding note requirement, `PO_APPROVE`-gated cost override with variance note prompt, retry-safe `Idempotency-Key`, receipt confirmation).
  - `RestockSuggestionsPage.tsx` (location filter, supplier-grouped table, unassigned items banner, `Create draft orders` creating one draft PO per supplier).
  - `QuickPurchasePage.tsx` (atomic PO + approve + full receive with `Idempotency-Key` retry support).
  - `HomePage.tsx` (permission-gated `"Purchase orders awaiting approval"` and `"Suppliers overdue"` count cards with financial KPI cards left `—`), `AppShell.tsx` (permission-gated nav items), `App.tsx` (Phase 7 PO & restock routes).
**Tests & Build**: `Phase7Part2.test.tsx` (6 tests) — **23 files, 111 tests passed** (`vitest run`), `eslint` clean, `tsc -b && vite build` clean.

### Slice K — Smoke test, live check, documentation & final verification

- **Smoke & Live Scripts**:
  - `scripts/smoke-local.ps1`: extended with owner procurement workflow checks (supplier creation, variant link with agreed price, draft PO, approve, WhatsApp message URL validation, mark sent, partial receipt, final higher-price receipt with variance note, stock & cost check, second supplier opening balance + payment + ledger + payables, product code & name search, purchase history stats, restock suggestions + suggestion draft PO, atomic quick purchase). Ran against packaged local backend (`http://localhost:18080`, mock modes): **All 71 local smoke checks passed**.
  - `scripts/check-live.ps1`: extended with Step 8d read-only Phase 7 checks (`GET /suppliers`, `GET /purchase-orders`, `GET /suppliers/payables`, `GET /suppliers/search-by-product?q=te`, `GET /procurement/summary`).
- **Documentation & Migration Audit**:
  - Updated `docs/JAVA_GUIDE.md` (all procurement domain/service/persistence/demo classes, Mermaid procurement class diagram, all 8 Phase 7 viva Q&As), `docs/ARCHITECTURE.md` (Phase 7 section + `V12__procurement.sql`), `docs/ASSUMPTIONS.md` (`A52`–`A58`), `docs/PERMISSIONS.md` (Section 15), `docs/TROUBLESHOOTING.md` (Section 9), and `SETUP.md` ("Testing procurement without a supplier").
  - Audited `backend/src/main/resources/db/migration/V12__procurement.sql`: uses only standard PostgreSQL tables, sequences, partial unique indexes, CHECK constraints, and `merqo_reject_append_only_mutation()` triggers (100% Supabase-compatible).
- **Final Verification**:
  - `scripts\run-tests.bat` from clean `merqo_test`: **663** backend tests (0 failures, 0 errors, 0 skipped), Spotless clean, **111** frontend Vitest tests (23 files), ESLint clean.

**NEXT STEP:** Phase 7 complete; await user review / deploy verification before starting Phase 8.
