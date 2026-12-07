# Merqo — Report Facts Pack

Verified technical evidence extracted directly from the repository (`G:\Merqo`, branch `main`, commit `8bb77a1`). Every figure, identifier, constraint, endpoint, and diagram matches the source code, Flyway SQL migrations, configuration files, and test logs. Any item not directly verifiable from repository artifacts or latest tool runs is marked `UNVERIFIED`.

---

## 1. Identity and Versions

- **Project Name & Title:** `Merqo` — Omnichannel Retail Operations and Profit Intelligence System (`merqo-backend` / `merqo-frontend`, version `0.0.1-SNAPSHOT` / `0.0.1`).
- **Repository Top-Level Layout (`G:\Merqo`):**
  - `backend/` — Java 21 / Spring Boot 4.1.3 REST backend, domain packages, Flyway migrations, Maven Wrapper (`mvnw` / `mvnw.cmd`), JUnit 5 test suite.
  - `frontend/` — React 19 + TypeScript + Vite SPA (`frontend/src/`), static headers (`frontend/public/_headers`), Cloudflare Pages Functions same-origin proxy (`frontend/functions/`).
  - `docs/` — Phase specifications (`PHASE*_SPEC.md`), progress logs (`PHASE*_PROGRESS.md`), `ARCHITECTURE.md`, `ASSUMPTIONS.md`, `DEFINITIONS.md`, `PERMISSIONS.md`, `HELP_CENTER.md`, `GO_LIVE.md`, `DEMO_WALKTHROUGH.md`, `TROUBLESHOOTING.md`.
  - `scripts/` — Windows batch and PowerShell operational scripts (`start-all.bat`, `stop-all.bat`, `start-fresh.bat`, `stop-fresh.bat`, `run-tests.bat`, `setup-db.*`, `seed-demo.*`, `backup-db.*`, `restore-db.*`, `smoke-local.ps1`, `smoke-fresh.ps1`, `check-live.ps1`, `courier-probe.ps1`).
  - `tools/` — Local verification and measurement scripts (`measure-startup.ps1`, `measure-512mb.ps1`, `e2e-proxy-check.ps1`, `local-signout-check.ps1`, `verify-clean-db.ps1`) and website order webhook simulator (`website-order-sim.mjs`).
  - Root deployment/setup files: `Dockerfile`, `render.yaml`, `.env.example`, `README.md`, `SETUP.md`, `DEPLOY.md`.

### Toolchain & Library Versions

| Component / Library | Exact Version | Source |
| --- | --- | --- |
| Java (Runtime / Compiler level) | OpenJDK Temurin `21.0.13.1+2-LTS` / Java `21` | `java -version` / `backend/pom.xml` |
| Spring Boot | `4.1.3` (`spring-boot-starter-parent`) | `backend/pom.xml` |
| PostgreSQL (Local / Embedded Binary) | `17.5` | `G:\tools\pgtx2\bin\postgres.exe --version` |
| Node.js / npm | `v24.18.0` / `11.16.0` | `node -v` / `npm -v` |
| React / React DOM | `19.3.1` | `frontend/package.json` |
| TypeScript | `5.9.3` | `frontend/package.json` |
| Vite / `@vitejs/plugin-react` | `8.3.8` / `6.3.0` | `frontend/package.json` |
| Tailwind CSS / `@tailwindcss/vite` | `4.3.5` / `4.3.5` | `frontend/package.json` |
| React Router DOM | `7.18.6` | `frontend/package.json` |
| TanStack React Query | `5.108.2` | `frontend/package.json` |
| Zod | `^4.6.7` | `frontend/package.json` |
| Springdoc OpenAPI UI | `3.2.0` (`springdoc-openapi-starter-webmvc-ui`) | `backend/pom.xml` |
| Spotless / google-java-format | `3.0.0` / `1.28.0` (AOSP style) | `backend/pom.xml` |
| Spring Starters (`pom.xml`) | `webmvc`, `jackson`, `validation`, `security`, `data-jpa`, `actuator`, `flyway` (+ `flyway-database-postgresql`), `session-jdbc`, `postgresql` runtime driver | `backend/pom.xml` |
| Frontend Dev/Test Libraries | `vitest 5.1.1`, `jsdom 31.0.1`, `@testing-library/react 16.3.3`, `@testing-library/user-event 14.6.13`, `eslint 10.15.0`, `typescript-eslint 8.73.0`, `prettier 3.10.1` | `frontend/package.json` |

---

## 2. Size Metrics

### Codebase File & Line Counts
*(All file/line metrics measured in PowerShell via `Get-ChildItem` + `Get-Content | Measure-Object -Line` on `G:\Merqo`.)*

- **Java main files (`backend\src\main\java\**\*.java`):** **540** files, **82,338** lines
- **Java test files (`backend\src\test\java\**\*.java`):** **123** files, **39,687** lines
  - Integration test files (`*IntegrationTest.java`): **76** files
  - Unit / slice test files (`*Test.java`, excluding `*IntegrationTest.java`): **44** files
  - Shared test helper classes (`ScopeTestSupport.java`, `CsrfTestSupport.java`, `PosIntegrationSupport.java`): **3** files
  - Classes carrying Spring test context annotations (`@SpringBootTest` / `@WebMvcTest` / `@DataJpaTest`): **62** files (including `DefaultSpringUserTest`, `PublicEndpointPolicyTest`, `IntegrationSecurityTest`, `PaymentModeStartupTest`, `ScopeTestSupport` plus `@SpringBootTest` classes)
- **TypeScript / TSX files (`frontend\src` + `frontend\functions`, `*.ts` & `*.tsx`):** **180** files, **56,506** lines
  - Non-test files: **148** files, **44,804** lines
  - Test files (`*.test.ts`, `*.test.tsx`): **32** files, **11,702** lines

### Flyway Migrations (`backend/src/main/resources/db/migration/`, 17 files)
1. `V1__baseline_schema.sql` (6,094 bytes)
2. `V2__access_control_and_auth.sql` (13,576 bytes)
3. `V3__seed_permission_templates.sql` (7,423 bytes)
4. `V4__catalog_inventory_and_transfers.sql` (25,958 bytes)
5. `V5__stock_movement_sequence.sql` (2,754 bytes)
6. `V6__pos_sales_sessions_and_returns.sql` (15,965 bytes)
7. `V7__online_orders_and_integrations.sql` (12,108 bytes)
8. `V8__payments_refunds_and_cod.sql` (13,207 bytes)
9. `V9__shipping_shipments_and_returns.sql` (14,785 bytes)
10. `V10__mock_courier_booking_state.sql` (2,712 bytes)
11. `V11__shipment_partial_returns.sql` (1,283 bytes)
12. `V12__procurement.sql` (15,957 bytes)
13. `V13__dedupe_user_permission_overrides.sql` (896 bytes)
14. `V14__online_branch_fulfillment.sql` (581 bytes)
15. `V15__remove_ai_permission.sql` (222 bytes)
16. `V16__fix_settings_text_value_type.sql` (240 bytes)
17. `V17__phase8_costs_and_reporting.sql` (8,609 bytes)

### Database Tables (`81` unique tables across V1–V17)
*(Measured by counting unique `CREATE TABLE` targets in `V1`–`V17`; Flyway also creates `flyway_schema_history` at runtime.)*

- **System, Settings, Session & Audit (6):** `settings`, `locations`, `app_users`, `audit_logs`, `spring_session`, `spring_session_attributes`
- **Access Control & Auth (7):** `permission_templates`, `template_permissions`, `user_templates`, `user_permission_overrides`, `location_assignments`, `manager_delegations`, `login_attempts`
- **Catalog & Promotions (10):** `categories`, `brands`, `products`, `product_variants`, `variant_barcodes`, `variant_price_history`, `variant_cost_history`, `promotions`, `promotion_variants`, `promotion_locations`
- **Inventory & Transfers (10):** `inventory_balances`, `inventory_policies`, `stock_movements`, `stock_adjustments`, `stock_adjustment_lines`, `stock_counts`, `stock_count_lines`, `stock_transfers`, `stock_transfer_items`, `transfer_status_history`
- **POS, Cash Sessions & Returns (9):** `pin_attempts`, `cash_sessions`, `approval_tokens`, `sales`, `sale_lines`, `sale_payments`, `sale_returns`, `sale_return_lines`, `receipt_reprints`
- **Online Orders & Integrations (8):** `integration_clients`, `integration_rate_attempts`, `customers`, `orders`, `order_lines`, `order_status_history`, `order_call_logs`, `integration_inbox`
- **Payments, Refunds & COD (8):** `order_payments`, `payment_decisions`, `refund_requests`, `refund_events`, `cod_collections`, `courier_settlements`, `courier_settlement_lines`, `mock_provider_transactions`
- **Shipping & Returns-to-Origin (8):** `courier_locations`, `shipments`, `shipment_events`, `courier_booking_attempts`, `shipment_return_receipts`, `shipment_return_closures`, `mock_courier_state`, `shipment_partial_returns`
- **Procurement (9):** `suppliers`, `supplier_categories`, `supplier_variants`, `purchase_orders`, `purchase_order_lines`, `purchase_order_status_history`, `goods_receipts`, `goods_receipt_lines`, `supplier_ledger_entries`
- **Finance, Costs, Allocation & Capital (6):** `cost_categories`, `cost_entry_versions`, `cost_schedule_versions`, `allocation_rule_versions`, `allocation_rule_shares`, `capital_entries`

### REST Endpoints (`248` endpoints across `39` controllers)
*(Measured by counting method-level `@GetMapping`/`@PostMapping`/`@PutMapping`/`@PatchMapping`/`@DeleteMapping`/`@RequestMapping` annotations across `*Controller.java`.)*

| Controller | Base Path | Count |
| --- | --- | --- |
| `CatalogController` | `/api/v1/catalog` | 33 |
| `OrderController` | `/api/v1/orders` | 19 |
| `InventoryController` | `/api/v1/inventory` | 15 |
| `PurchaseOrderController` | `/api/v1/purchase-orders` | 12 |
| `SupplierController` | `/api/v1/suppliers` | 12 |
| `UserController` | `/api/v1/users` | 12 |
| `ReportController` | `/api/v1/reports` | 11 |
| `TransferController` | `/api/v1/transfers` | 9 |
| `AuthController` | `/api/v1` | 8 |
| `CostController` | `/api/v1/costs` | 8 |
| `LocationController` | `/api/v1/locations` | 8 |
| `ShipmentController` | `/api/v1/shipments` | 8 |
| `ShippingController` | `/api/v1/shipping` | 8 |
| `CodController` | `/api/v1` | 6 |
| `OrderPaymentController` | `/api/v1` | 6 |
| `PromotionController` | `/api/v1/promotions` | 6 |
| `RefundController` | `/api/v1` | 6 |
| `SaleController` | `/api/v1/pos/sales` | 6 |
| `IntegrationClientController` | `/api/v1/integration/clients` | 5 |
| `PermissionTemplateController` | `/api/v1` | 5 |
| `ProcurementController` | *(method-level `/api/v1/...`)* | 5 |
| `SupplierLedgerController` | `/api/v1/suppliers` | 5 |
| `CashSessionController` | `/api/v1/pos/sessions` | 4 |
| `DemoSimulatorController` | `/api/v1/demo` | 4 |
| `AllocationController` | `/api/v1/costs/allocation` | 3 |
| `AssignmentController` | `/api/v1` | 3 |
| `CapitalController` | `/api/v1/capital` | 2 |
| `GoodsReceiptController` | `/api/v1/goods-receipts` | 2 |
| `HealthController` | `/api/v1/health` | 2 |
| `InspectionController` | `/api/v1/inventory/inspections` | 2 |
| `IntegrationOrderController` | `/integration/v1/orders` | 2 |
| `PaymentHistoryController` | `/api/v1/payments` | 2 |
| `ReturnController` | `/api/v1/pos/sales/{saleId}/returns` | 2 |
| `SettingController` | `/api/v1/settings` | 2 |
| `ActionCenterController` | `/api/v1/action-center` | 1 |
| `ApprovalController` | `/api/v1/pos/approvals` | 1 |
| `AuditLogController` | `/api/v1/audit-logs` | 1 |
| `CustomerController` | `/api/v1/customers` | 1 |
| `IntegrationStockController` | `/integration/v1` | 1 |
| **Total** | **39 controllers** | **248** |

### Permissions (`58` constants in `com.merqo.access.Permission`)
- **Users and access (12):** `USER_VIEW`, `USER_CREATE`, `USER_EDIT`, `USER_DEACTIVATE`, `USER_ACCESS_MANAGE`, `MANAGER_MANAGE`, `LOCATION_VIEW`, `LOCATION_MANAGE`, `TEMPLATE_MANAGE`, `SETTINGS_VIEW`, `SETTINGS_MANAGE`, `AUDIT_VIEW`
- **Catalog (6):** `PRODUCT_VIEW`, `PRODUCT_CREATE`, `PRODUCT_EDIT`, `PRICE_EDIT`, `BARCODE_EDIT`, `DISCOUNT_MANAGE`
- **Inventory (8):** `INVENTORY_VIEW`, `INVENTORY_ADJUST`, `STOCK_COUNT`, `TRANSFER_VIEW`, `TRANSFER_REQUEST`, `TRANSFER_APPROVE`, `TRANSFER_DISPATCH`, `TRANSFER_RECEIVE`
- **Point of sale (6):** `POS_SELL`, `POS_DISCOUNT`, `POS_DISCOUNT_APPROVE`, `POS_REFUND`, `POS_CASH_SESSION`, `POS_REPRINT`
- **Orders (6):** `ORDER_VIEW`, `ORDER_CALL`, `ORDER_CONFIRM`, `ORDER_DECLINE`, `ORDER_CANCEL`, `ORDER_CREATE_MANUAL`
- **Shipping (3):** `SHIPMENT_VIEW`, `SHIPMENT_BOOK`, `SHIPMENT_UPDATE`
- **Payments (5):** `PAYMENT_VIEW`, `PAYMENT_RECORD`, `PAYMENT_VERIFY`, `REFUND_APPROVE`, `COD_SETTLEMENT_MANAGE`
- **Suppliers (6):** `SUPPLIER_VIEW`, `SUPPLIER_MANAGE`, `PO_CREATE`, `PO_APPROVE`, `PO_RECEIVE`, `SUPPLIER_PAYMENT_RECORD`
- **Finance (6):** `COST_VIEW`, `COST_EDIT_VARIABLE`, `COST_EDIT_FIXED`, `FINANCE_REPORT_VIEW`, `DASHBOARD_VIEW`, `DASHBOARD_COMPANY_VIEW`

### Audit Actions (`135` constants in `com.merqo.audit.AuditAction`)
`OWNER_BOOTSTRAPPED`, `OWNER_PASSWORD_RESET_BY_ENV`, `LOGIN_SUCCEEDED`, `LOGIN_LOCKED`, `LOGIN_FAILED`, `PASSWORD_CHANGED`, `PASSWORD_RESET`, `USER_CREATED`, `USER_UPDATED`, `USER_DEACTIVATED`, `USER_ACTIVATED`, `TEMPLATES_ASSIGNED`, `OVERRIDES_CHANGED`, `DELEGATIONS_CHANGED`, `ASSIGNMENT_CREATED`, `ASSIGNMENT_ENDED`, `MANAGER_REPLACED`, `LOCATION_CREATED`, `LOCATION_UPDATED`, `LOCATION_DEACTIVATED`, `LOCATION_ACTIVATED`, `ONLINE_LOCATION_CHANGED`, `LOCATION_SELLS_ONLINE_CHANGED`, `TEMPLATE_CREATED`, `TEMPLATE_UPDATED`, `SETTING_CHANGED`, `CATEGORY_CREATED`, `CATEGORY_UPDATED`, `CATEGORY_DEACTIVATED`, `CATEGORY_ACTIVATED`, `BRAND_CREATED`, `BRAND_UPDATED`, `BRAND_DEACTIVATED`, `BRAND_ACTIVATED`, `PRODUCT_CREATED`, `PRODUCT_UPDATED`, `PRODUCT_DEACTIVATED`, `PRODUCT_ACTIVATED`, `VARIANT_CREATED`, `VARIANT_UPDATED`, `VARIANT_DEACTIVATED`, `VARIANT_ACTIVATED`, `PRICE_CHANGED`, `COST_CHANGED`, `BARCODE_ADDED`, `BARCODE_CHANGED`, `BARCODE_REMOVED`, `PROMOTION_CREATED`, `PROMOTION_UPDATED`, `PROMOTION_ENDED`, `PROMOTION_ENABLED`, `PROMOTION_DISABLED`, `ADJUSTMENT_CREATED`, `INVENTORY_POLICY_CHANGED`, `COUNT_STARTED`, `COUNT_SUBMITTED`, `COUNT_APPLIED`, `COUNT_CANCELLED`, `TRANSFER_REQUESTED`, `TRANSFER_APPROVED`, `TRANSFER_REJECTED`, `TRANSFER_DISPATCHED`, `TRANSFER_RECEIVED`, `TRANSFER_CLOSED_WITH_SHORTAGE`, `TRANSFER_CANCELLED`, `CATALOG_IMPORTED`, `POS_SALE_COMPLETED`, `POS_DISCOUNT_APPROVED`, `POS_APPROVAL_FAILED`, `POS_RETURN_CREATED`, `RECEIPT_REPRINTED`, `CASH_SESSION_OPENED`, `CASH_SESSION_CLOSED`, `APPROVAL_PIN_CHANGED`, `INSPECTION_RESOLVED`, `INTEGRATION_CLIENT_CREATED`, `INTEGRATION_CLIENT_ROTATED`, `INTEGRATION_CLIENT_DISABLED`, `INTEGRATION_CLIENT_ENABLED`, `ORDER_RECEIVED`, `MANUAL_ORDER_CREATED`, `ORDER_CUSTOMER_EDITED`, `ORDER_CONFIRMED`, `ORDER_FULFILLMENT_LOCATION_CHANGED`, `ORDER_DECLINED`, `ORDER_CANCELLED`, `ORDER_CANCELLATION_REQUESTED`, `PAYMENT_RECORDED`, `PAYMENT_VERIFIED`, `PAYMENT_REJECTED`, `REFUND_REQUESTED`, `REFUND_APPROVED`, `REFUND_REJECTED`, `REFUND_PAID`, `COD_COLLECTION_RECORDED`, `COD_SETTLEMENT_RECORDED`, `ORDER_MARKED_READY`, `ORDER_UNMARKED_READY`, `SHIPMENT_BOOKED`, `SHIPMENT_MANUAL_RECORDED`, `SHIPMENT_BOOKING_FAILED`, `SHIPMENT_CANCELLED`, `SHIPMENT_STATUS_OVERRIDDEN`, `SHIPMENT_RETURN_RECEIVED`, `SHIPMENT_RETURN_CLOSED_SHORT`, `ORDER_SHIPPED`, `ORDER_DELIVERED`, `ORDER_REFUSED`, `ORDER_RETURNED`, `COD_AUTO_RECORDED`, `COURIER_LOCATIONS_REFRESHED`, `SUPPLIER_CREATED`, `SUPPLIER_UPDATED`, `SUPPLIER_DEACTIVATED`, `SUPPLIER_ACTIVATED`, `SUPPLIER_CATEGORIES_CHANGED`, `SUPPLIER_PRODUCT_LINK_CHANGED`, `PO_CREATED`, `PO_UPDATED`, `PO_APPROVED`, `PO_MARKED_SENT`, `PO_CANCELLED`, `PO_CLOSED_SHORT`, `GOODS_RECEIVED`, `SUPPLIER_PAYMENT_RECORDED`, `SUPPLIER_ADJUSTMENT_RECORDED`, `SUPPLIER_OPENING_BALANCE_RECORDED`, `QUICK_PURCHASE_RECORDED`, `COST_ENTRY_SET`, `COST_SCHEDULE_SET`, `COST_CATEGORY_CREATED`, `COST_CATEGORY_UPDATED`, `ALLOCATION_RULE_SET`, `CAPITAL_ENTRY_RECORDED`, `REPORT_EXPORTED`.

### Error Codes (`103` constants in `com.merqo.common.error.ErrorCodes`)
`UNAUTHENTICATED`, `INVALID_CREDENTIALS`, `ACCOUNT_LOCKED`, `TOO_MANY_REQUESTS`, `FORBIDDEN`, `CSRF_TOKEN_INVALID`, `NOT_FOUND`, `VALIDATION_FAILED`, `CONFLICT`, `PASSWORD_POLICY`, `OWNER_PROTECTED`, `OWNER_ONLY_PERMISSION`, `PRIMARY_MANAGER_EXISTS`, `DELEGATION_NOT_ALLOWED`, `ASSIGNMENT_NOT_ALLOWED`, `LOCATION_IN_USE`, `PASSWORD_CHANGE_REQUIRED`, `DUPLICATE_VALUE`, `BAD_REQUEST`, `BARCODE_REQUIRED`, `BARCODE_IN_USE`, `BARCODE_INVALID`, `BARCODE_NOT_FOUND`, `SKU_IN_USE`, `PROMOTION_CONFLICT`, `INSUFFICIENT_STOCK`, `INVALID_TRANSITION`, `VARIANT_IN_USE`, `CATEGORY_IN_USE`, `COUNT_NOT_OPEN`, `IMPORT_INVALID`, `POS_SESSION_REQUIRED`, `SESSION_ALREADY_OPEN`, `SESSION_NOT_OPEN`, `DISCOUNT_LIMIT_EXCEEDED`, `APPROVAL_INVALID`, `PIN_POLICY`, `PIN_LOCKED`, `PAYMENT_REFERENCE_REQUIRED`, `PAYMENT_INSUFFICIENT`, `CARD_NUMBER_REJECTED`, `DUPLICATE_REFERENCE`, `IDEMPOTENCY_CONFLICT`, `EMPTY_CART`, `ALREADY_RETURNED`, `RETURN_QUANTITY_EXCEEDED`, `RETURN_WINDOW_EXPIRED`, `INVALID_SIGNATURE`, `SIGNATURE_EXPIRED`, `INTEGRATION_DISABLED`, `UNKNOWN_SKU`, `ORDER_TOTAL_MISMATCH`, `INVALID_PHONE`, `ONLINE_LOCATION_NOT_SET`, `CALL_NOTE_REQUIRED`, `REASON_REQUIRED`, `RATE_LIMITED`, `PAYMENT_NOT_EXPECTED`, `PAYMENT_EXCEEDS_TOTAL`, `PAYMENT_ALREADY_DECIDED`, `AMOUNT_MISMATCH`, `SELF_VERIFICATION_NOT_ALLOWED`, `VERIFIER_UNAVAILABLE`, `REFUND_EXCEEDS_PAID`, `SELF_APPROVAL_NOT_ALLOWED`, `COD_NOT_EXPECTED`, `COD_EXCEEDS_EXPECTED`, `SETTLEMENT_MISMATCH`, `PAYMENT_NOT_READY`, `COURIER_NOT_CONFIGURED`, `COURIER_UNAVAILABLE`, `COURIER_REJECTED`, `COURIER_AUTH_FAILED`, `COURIER_LOCATION_REQUIRED`, `SHIPMENT_EXISTS`, `SHIPMENT_ACTIVE`, `SHIPMENT_NOT_ACTIVE`, `SHIPMENT_NOT_CANCELLABLE`, `BOOKING_IN_PROGRESS`, `BOOKING_OUTCOME_UNKNOWN`, `STATUS_NOT_ALLOWED`, `REFRESH_TOO_SOON`, `SUPPLIER_INACTIVE`, `SUPPLIER_HAS_BALANCE`, `SUPPLIER_HAS_OPEN_ORDERS`, `PO_EMPTY`, `PO_NOT_EDITABLE`, `PO_LINE_INVALID`, `PO_NOT_RECEIVABLE`, `RECEIPT_EXCEEDS_ORDERED`, `PRICE_VARIANCE_NOTE_REQUIRED`, `DUPLICATE_SUPPLIER_INVOICE`, `OPENING_BALANCE_NOT_ALLOWED`, `PAYMENT_NOTE_REQUIRED`, `INVALID_RANGE`, `RANGE_TOO_LARGE`, `COST_MONTH_INVALID`, `COST_NOTE_REQUIRED`, `COST_CATEGORY_UNKNOWN`, `ALLOCATION_INVALID`, `CAPITAL_ENTRY_INVALID`, `PAYLOAD_TOO_LARGE`, `INTERNAL_ERROR`.

### Setting Keys (`31` writable keys + `2` read-only session keys in `SettingKey`)
- **Business & Receipt & Tax (9):** `business.name`, `business.legal_name`, `business.phone`, `business.email`, `business.address`, `receipt.footer`, `receipt.paper_width_mm`, `tax.rate_percent`, `tax.inclusive`
- **Inventory & Analytics Thresholds (10):** `inventory.default_reorder_point`, `threshold.dead_stock_days`, `threshold.margin_drop_points`, `threshold.supplier_price_rise_percent`, `threshold.unconfirmed_order_hours`, `threshold.refusal_risk_count`, `threshold.margin_min_units`, `threshold.expense_growth_percent`, `threshold.cod_gap_days`, `threshold.unusual_adjustment_value`
- **POS, Orders & Payments (6):** `pos.return_window_days`, `orders.follow_up_default_minutes`, `online.stock_sources`, `integration.signature_window_seconds`, `payments.require_separate_verifier`, `payments.verification_overdue_hours`
- **Shipping & Procurement (6):** `courier.default_weight_kg`, `shipping.status_poll_minutes`, `shipping.stale_days`, `procurement.require_po_approval`, `procurement.price_variance_percent`, `procurement.over_receipt_tolerance_percent`
- **Read-only (`SettingKey.readOnlyKeys()`):** `session.idle_timeout_minutes`, `session.absolute_timeout_minutes`

### Frontend Routes, Sidebar & Help Center Counts
- **Routes (`frontend/src/App.tsx`):** **53** `<Route>` declarations total:
  - Public routes: `/login`, `/about/*` (lazy-loaded `HelpRoutes`: `/about`, `/about/:topicId`, `/about/glossary`, `/about/faq`, `/about/tours`, `/about/print`)
  - Protected `AppShell` layout routes: `/` (index), `/reports`, `/costs`, `/costs/allocation`, `/capital`, `/action-center`, `/pos`, `/pos/sales`, `/catalog/products`, `/catalog/products/:id`, `/catalog/categories`, `/catalog/brands`, `/catalog/import`, `/promotions`, `/inventory`, `/inventory/counts`, `/inventory/inspections`, `/transfers`, `/transfers/:id`, `/suppliers`, `/suppliers/search`, `/suppliers/payables`, `/suppliers/:id`, `/purchase-orders`, `/purchase-orders/new`, `/purchase-orders/quick`, `/purchase-orders/:id`, `/purchase-orders/:id/edit`, `/purchase-orders/:id/receive`, `/procurement/restock-suggestions`, `/locations`, `/users`, `/users/:id`, `/permission-templates`, `/audit`, `/settings`, `/settings/integrations`, `/orders`, `/orders/manual`, `/orders/availability`, `/orders/:id`, `/shipping`, `/payments`, `/demo/console`, `/change-password`, `/approval-pin`
  - Redirects / Dev / Fallback: `/definitions` & `/reports/definitions` -> `/about/reports-numbers`, `/dev/receipt-preview`, `*` (`NotFoundPage`)
- **Sidebar entries (`frontend/src/components/AppShell.tsx`):** **11** section groups (`Dashboard`, `Finance & reports`, `Orders`, `Shipping`, `Payments`, `Point of sale`, `Catalog`, `Inventory`, `Transfers`, `Suppliers`, `Organization`), containing **42** sidebar navigation links (`navGroups`) plus dedicated `Help center` (`/about`) links in the sidebar footer and user menu.
- **Help Center (`frontend/src/help/`):** **45** topics across `6` areas (`topicsStartHere`: 7, `topicsCatalogStock`: 8, `topicsSelling`: 7, `topicsOnlineOrders`: 7, `topicsSuppliersMoney`: 10, `topicsPeopleSettings`: 6), **67** glossary terms, **32** FAQ items, **7** guided tours, **6** role guides, **103** error-code help entries.

---

## 3. Test Evidence

### Most Recent Suite Runs
- **Full suite (`scripts\run-tests.bat` + `mvnw -o -B spotless:check`, run after final Java edit):**
  - **Backend Maven / Surefire:** **729** tests run, **0** failures, **0** errors, **0** skipped (`BUILD SUCCESS`, `02:01 min`) across **120** Surefire XML test reports:
    - **Integration tests (`*IntegrationTest`, real PostgreSQL 17.5):** **76** test classes, **270** test cases
    - **Pure-Java & non-IT unit/slice tests (`*Test`):** **44** test classes, **459** test cases
  - **Spotless check:** `BUILD SUCCESS` (**663** files clean)
- **Frontend verification (run after final `frontend/public/_headers` edit):**
  - **Vitest (`vitest run` in `jsdom`):** **32** test files passed, **164** tests passed (`17.75s`)
  - **ESLint (`eslint .`) & TypeScript (`tsc -b --noEmit`):** 0 errors
  - **Production Vite build (`vite build`):** lazy Help bundle `dist/assets/HelpRoutes-CyPUjUQn.js` measured at **185.95 kB** minified (**51.99 kB** gzipped).

### Concurrency Test Classes (`14` classes, `22` concurrency `@Test` methods)

| Test Class (`backend/src/test/java/...`) | Total `@Test` / Concurrency | Scenario Proved |
| --- | --- | --- |
| `com.merqo.auth.OwnerBootstrapIntegrationTest` | 5 / 1 | Simultaneous `createOwnerIfAbsent` race creates exactly 1 `OWNER` account via DB unique index + `REQUIRES_NEW` recovery. |
| `com.merqo.finance.Phase8HardeningIntegrationTest` | 4 / 1 | Six-thread simultaneous conflicting cost entries, duplicate cost writes, allocation splits, sale creation, and dashboard reads complete 2xx without lost updates. |
| `com.merqo.orders.OnlineBranchFulfillmentIntegrationTest` | 3 / 1 | Races between two branch order confirms, POS sale vs order confirm on last unit, and `fulfillment-location` move vs confirm preserve `reserved == SUM(CONFIRMED/READY_TO_SHIP)`. |
| `com.merqo.orders.OrderIntakeIntegrationTest` | 5 / 1 | Parallel duplicate HMAC webhook deliveries return one `201` and one `200` replay with 1 `orders` row and 1 `integration_inbox` row. |
| `com.merqo.orders.OrderStaffIntegrationTest` | 2 / 1 | Two parallel confirms for the last warehouse unit result in one `200` and one `409 INSUFFICIENT_STOCK`. |
| `com.merqo.payments.CodIntegrationTest` | 2 / 1 | Parallel COD collections exceeding expected total yield `[201, 409]`; parallel settlements exceeding collected balance yield `[201, 409]`. |
| `com.merqo.payments.OrderPaymentsIntegrationTest` | 3 / 1 | Races across POS vs online `BKASH` TrxID, two online `NAGAD` TrxIDs, and simultaneous verify vs reject decisions allow strictly one winner. |
| `com.merqo.payments.RefundsIntegrationTest` | 2 / 1 | Parallel refund request, approve, and pay races yield `[201/200, 409]` with exactly 1 `APPROVED` and 1 `PAID` `RefundEvent`. |
| `com.merqo.pos.CashSessionIntegrationTest` | 3 / 1 | Simultaneous `POST /api/v1/pos/sessions` calls by the same cashier yield `[201, 409]` leaving 1 `OPEN` session. |
| `com.merqo.pos.PosHardeningIntegrationTest` | 4 / 1 | Covers 2-cashier last-unit sale race, same-key idempotent sale retry, last-unit return race, and duplicate `BKASH` TrxID sale race. |
| `com.merqo.procurement.ProcurementConcurrencyAndInvariantsIntegrationTest` | 10 / 9 | Covers last-unit PO receipt race, idempotent receipt replay, receipt vs cancel race, draft approve race, duplicate supplier name race, idempotent payment & duplicate TrxID races, single-preferred supplier race, and parallel PO receipt + POS sale delta invariant. |
| `com.merqo.shipping.ShipmentBookingFailureIntegrationTest` | 2 / 1 | Covers distinct-key & same-key parallel courier booking races (1 courier API call) plus `ready` vs `cancel` order race. |
| `com.merqo.shipping.ShipmentReturnIntegrationTest` | 3 / 1 | Two parallel `receive-return` calls for the last returnable unit produce one `200` and one `422/409` rejection. |
| `com.merqo.shipping.ShipmentTrackingIntegrationTest` | 3 / 1 | Parallel `PICKED_UP` + `IN_TRANSIT` events fulfill stock once; parallel `DELIVERED` poll + manual refresh create 1 `AUTO_DELIVERY` COD collection. |

### Smoke Scripts & Live Check Results
- **`scripts/smoke-local.ps1`:** **103** `Assert-Step` calls defined (`101` run against standard seeded demo backend because 1 of 2 health branches executes and conditional cash-session open is skipped when `demo.cashier` already has an open `DM` session; recorded in `docs/PHASE8_PROGRESS.md` as `101/101`).
- **`scripts/smoke-fresh.ps1`:** **26** `Assert-Step` calls verifying empty-DB fresh start (`DEMO_MODE=false`, owner forced password change, setup, CSV import, transfer, POS sale, order, cost schedule, overview KPIs).
- **`scripts/check-live.ps1`:** **13** step groups totaling **47** individual `[PASS]`/`[FAIL]` assertions covering frontend DNS/headers/`/about`, backend ping/DB, Pages `/api` proxy, demo accounts/login, CSRF strict cookie jar, `POST /users/create` + `/deactivate`, and read-only checks for payments, shipping, procurement, finance reports, and logout.
  - **Recorded in `docs/PHASE*_PROGRESS.md`:** Passed in `PHASE6`, `PHASE8`, `PHASE8B`, `PHASE9`, and checked off in `PHASE10_PROGRESS.md` (note: `PHASE10_PROGRESS.md` omitted the explicit live summary text; in the live verification run executed after commit `8bb77a1` against `https://merqo.pages.dev` and `https://merqo.onrender.com`, **`check-live.ps1` passed 47/47 checks (`exit code 0`)**).

---

## 4. Architecture & Deployment

### Backend Package Inventory (`44` packages under `com.merqo.*`)
- `com.merqo`: Spring Boot entry point (`MerqoApplication`).
- `com.merqo.access`: Roles (`AccountType`), permissions (`Permission`), templates, overrides, assignments, delegations, `PermissionResolver`.
- `com.merqo.audit`: Append-only `AuditLog`, `AuditAction`, `AuditEvent`, `AuditService`, `AuditLogController`.
- `com.merqo.auth`: `/api/v1/auth/*` and `/api/v1/demo/*` endpoints, `OwnerBootstrapService`, `DemoService`, `AuthAudit`.
- `com.merqo.catalog`: Categories, brands, products, variants, barcodes, price/cost history, `CatalogImportService`, `CatalogController`.
- `com.merqo.catalog.domain`: Pure-Java catalog pricing, promotions conflict/resolution, barcode validation, CSV parsing/validation.
- `com.merqo.common.config`: Security filter chains, CORS, Spring Session cookie properties, Jackson/Clock config, OpenAPI, locale.
- `com.merqo.common.csv`: Formula-injection-safe `CsvWriter`.
- `com.merqo.common.error`: `BusinessException` hierarchy, `ErrorCodes`, RFC 7807 `ProblemDetail`.
- `com.merqo.common.money`: Immutable scale-2 `HALF_UP` `Money` and `LargestRemainder`.
- `com.merqo.common.time`: UTC persistence + `Asia/Dhaka` `BusinessTime`.
- `com.merqo.common.web`: `HealthController`, `GlobalExceptionHandler`, `CorrelationIdFilter`, `CsrfTokenCookieFilter`, `RequestSizeLimitFilter` (1 MB), pagination, security error handlers.
- `com.merqo.demo`: `DEMO_MODE=true` idempotent `DemoDataContributor` pipeline (9 ordered seeders) and `DemoSimulatorController`.
- `com.merqo.finance.api`: `ActionCenterController`, `AllocationController`, `CapitalController`, `CostController`, `ReportController`.
- `com.merqo.finance.domain`: Pure-Java effective cost resolution, edit policies, allocator/prorator, P&L calculator, branch ranker, stock valuation, RoS.
- `com.merqo.finance.domain.policy`: Pure-Java Action Center `InsightRule` contract and policies (`DeadStockPolicy`, `OverstockPolicy`, `MarginDropPolicy`, `ExpenseGrowthPolicy`, `WeakBranchPolicy`, `OrderFollowUpPolicy`).
- `com.merqo.finance.persistence`: Cost categories, append-only cost/allocation/capital entities and JPA repositories.
- `com.merqo.finance.service`: Cost/allocation/capital services, `FinanceFactRepository`, `FinanceDrilldownRepository`, report/CSV services, `ActionCenterService`.
- `com.merqo.finance.service.rules`: 15 Spring `@Component` insight rule evaluators across inventory, order/payment, procurement, and profit rules.
- `com.merqo.integration`: HMAC `IntegrationAuthFilter`, `IntegrationRateLimiter`, `IntegrationRejectionFilter`, AES-GCM `SecretCipher`, webhook inbox/stock/order intake endpoints.
- `com.merqo.inventory`: `StockBalance`, `InventoryPolicy`, `StockMovement`, adjustments, counts, `InventoryService` / `InventoryLedger`, `StockService`, `InventoryController`, `InspectionController`.
- `com.merqo.inventory.domain`: Pure-Java `InventoryBalance`, `MovementType`, `LowStockPolicy`, `AdjustmentFlagPolicy`, `StockCountCalculator`.
- `com.merqo.location`: Branch/warehouse entities, deactivation guards, `LocationService`, `LocationController`.
- `com.merqo.orders`: Online & manual orders, customers, call logs, `SoftHoldReader` impl, `OrderIntakeService`, `OrderStaffService`, `ManualOrderService`, `OrderController`, `CustomerController`.
- `com.merqo.orders.domain`: Pure-Java `OrderStatus`, `OrderTransitions`, `OnlineAvailabilityCalculator`, `IncomingOrderValidator`, `PhoneNumber`, `PhoneRiskPolicy`, `RequestSignature`, `WebsiteOrderSource`.
- `com.merqo.payments`: Order payments, decisions, refunds, COD collections/settlements, `JpaPaymentReferenceGuard`, native CTE payment history, controllers.
- `com.merqo.payments.domain`: Pure-Java `PaymentVerifier` strategy/registry, `OrderPaymentPosition`, `RefundTransitions`, `RefundRules`, `CardNumberGuard`, `SettlementCalculator`, `CodRules`.
- `com.merqo.pos`: Counter sales, cash sessions, approval PINs/tokens, POS returns, receipt reprints, POS controllers.
- `com.merqo.pos.domain`: Pure-Java `SaleCalculator`, `DiscountAllocator`, `DiscountLimitPolicy`, `PaymentRules`, `CashSessionReconciler`, `ReturnRules`, `ReceiptRenderer`.
- `com.merqo.procurement`: Suppliers, POs, goods receipts, supplier ledger/payables, analytics/restock controllers, services, deactivation guards.
- `com.merqo.procurement.domain`: Pure-Java PO transitions/validation, `ReceivingRules`, `PoApprovalPolicy`, `PayableAging`, `SupplierBalance`, `RestockSuggester`, `ContactLinks`.
- `com.merqo.procurement.persistence`: JPA entities and repositories for procurement.
- `com.merqo.promotion`: `POS`/`ONLINE`/`BOTH` promotion persistence, conflict detection, resolution, `PromotionController`.
- `com.merqo.settings`: `Setting`, `SettingKey`, `SettingService`, `SettingController`.
- `com.merqo.shipping`: `ShippingDtos`.
- `com.merqo.shipping.adapter`: `PathaoAdapter`, `SteadfastAdapter`, `MockCourierAdapter`, `StubCourierAdapter`, `CourierHttpSupport`, mock directory/mapper.
- `com.merqo.shipping.config`: `CourierConfiguration`, `CourierProperties`.
- `com.merqo.shipping.controller`: `ShippingController`, `ShipmentController`.
- `com.merqo.shipping.domain`: Pure-Java `CourierProvider`, `ReadyForShipmentGuard`, `CodAmountPolicy`, `ShipmentStatusProgression`, `OrderShipmentSync`, `BookingRetryPolicy`, `AddressMatcher`.
- `com.merqo.shipping.persistence`: Shipments, shipment events, booking attempts, courier locations, return receipts/partial returns/closures, mock state.
- `com.merqo.shipping.service`: `ShipmentBookingService`, `ShipmentTrackingService`, `ShipmentStatusPoller`, `ShipmentReturnService`, `ShippingService`, `ShippingQueryService`, `CourierLocationService`.
- `com.merqo.transfer`: Inter-location stock transfers, `TransferService`, `TransferController`, `OpenTransferVariantGuard`.
- `com.merqo.transfer.domain`: Pure-Java `TransferStatus`, `TransferTransitions`, `TransferLine`, `InvalidTransitionException`.
- `com.merqo.user`: User accounts, `AuthService`, BCrypt password policy, DB `LoginAttemptRecorder` throttling, `SessionSecurityContextRepository`, `PasswordChangeRequiredFilter`.

### Layering, Proxy, Session, CSRF & Deployment
- **Layering:** Thin `*Controller` classes enforce auth context and delegate to `@Transactional` `*Service` classes, which delegate pure math/invariants to `.domain` classes and communicate across modules via service/port interfaces (`InventoryService`, `CatalogService`, `PromotionService`, `OrderPaymentPositionService`, `ActionCenterReadPort`) rather than foreign repositories.
  *(Code vs. Docs note: Phase 6 `shipping` and Phase 8 `finance` use full nested subpackages, Phase 7 `procurement` uses `domain` + `persistence`, while Phases 1–5 keep controllers/services/entities/repos flat in `<module>` and no module has standalone `dto/`, `mapper/`, or `exception/` folders as `docs/ARCHITECTURE.md` generalizes.)*
- **Same-Origin Proxy:** Production `frontend/functions/api/[[path]].ts` intercepts `/api/*`, forwards to HTTPS `BACKEND_ORIGIN` (`https://merqo.onrender.com` fallback), strips spoofable `x-forwarded-*` / `cf-*` headers, derives `x-forwarded-for` solely from `cf-connecting-ip`, preserves multiple `Set-Cookie` headers individually, sets `Cache-Control: no-store`, and maps 502/503/504/30s-timeout to RFC 7807 `503`. Development `frontend/vite.config.ts` proxies `/api` to `VITE_API_PROXY_TARGET` (`http://localhost:8080`). `frontend/src/api/client.ts` always calls relative paths with `credentials: 'same-origin'`.
- **Session & CSRF Handling:**
  - `spring-boot-starter-session-jdbc` persists sessions in Flyway-managed `spring_session` tables; `SessionSecurityContextRepository` stores only `MERQO_USER_ID` + `MERQO_LOGIN_AT` and reloads `AppUser` + effective permissions per request (`480` min idle / `720` min absolute defaults). Cookie: `${SESSION_COOKIE_NAME:MERQO_SESSION}`, `HttpOnly`, `SameSite=Lax`, `Secure=true` in prod.
  - `@Order(2)` `/api/v1/**` chain uses `CookieCsrfTokenRepository.withHttpOnlyFalse()` (`XSRF-TOKEN` cookie, `X-XSRF-TOKEN` header validated on state-changing requests via `CsrfTokenCookieFilter`). `@Order(1)` `/integration/v1/**` chain is stateless HMAC-SHA256 (`X-Merqo-Key`, `X-Merqo-Timestamp`, `X-Merqo-Signature`), rejects browser session cookies, and `/api/v1/**` rejects `X-Merqo-*` headers.
- **Deployment Layout & JVM Tuning (`Dockerfile`, `render.yaml`, `application.yml`):**
  - **Frontend:** Cloudflare Pages static SPA (`frontend/dist`) + Pages Function proxy (`/api/*`) + `_headers` CSP/anti-framing rules.
  - **Backend:** Multi-stage Docker (`eclipse-temurin:21-jre-alpine`, non-root user `merqo`, `spring.threads.virtual.enabled=true`) on Render free tier (`512 MB` RAM, `plan: free`, `region: singapore`).
  - **Database:** Supabase PostgreSQL free tier (`500 MB`) over **Session Pooler** (port `5432`) with HikariCP (`maximum-pool-size=5`, `minimum-idle=1`, `max-lifetime=240000`, `keepalive-time=60000`, `connection-timeout=5000`, `validation-timeout=2000`, pgJDBC `connectTimeout=5`, `socketTimeout=15`, `tcpKeepAlive=true`).
  - **JVM Flags:** `-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k -XX:+ExitOnOutOfMemoryError`
  - **Keep-Alive:** External 10-min ping monitor against `/api/v1/health/ping` (recommended disabled on demo site in `GO_LIVE.md` to conserve free Render hours), Hikari `keepalive-time=60000` ms + `tcpKeepAlive`, frontend `ServerWakingUp` auto-retry on `502`/`503`/`504`, and `HealthController` retry loop (up to 5 stale-socket retries).
- **Environment Variable Names Referenced (names only):**
  - `DATABASE_URL`, `DB_USER`, `DB_PASSWORD`, `DB_SCHEMA`, `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE`, `DB_CONNECTION_TIMEOUT_MS`, `DB_VALIDATION_TIMEOUT_MS`, `DB_IDLE_TIMEOUT_MS`, `DB_MAX_LIFETIME_MS`, `DB_KEEPALIVE_TIME_MS`, `TEST_DATABASE_URL`, `TEST_DB_USER`, `TEST_DB_PASSWORD`
  - `PORT`, `SPRING_PROFILES_ACTIVE`, `JAVA_TOOL_OPTIONS`, `CORS_ORIGINS`, `PUBLIC_ORIGIN`, `MERQO_LOG_LEVEL`
  - `SESSION_COOKIE_NAME`, `SESSION_IDLE_TIMEOUT_MINUTES`, `SESSION_ABSOLUTE_TIMEOUT_MINUTES`, `SESSION_SECURE_COOKIE`
  - `DEMO_MODE`, `COURIER_MODE`, `PAYMENT_MODE` (`MERQO_PAYMENT_MODE` also mentioned in `ARCHITECTURE.md`), `WEBSITE_MODE`, `INTEGRATION_SECRET_KEY`
  - `PATHAO_BASE_URL`, `PATHAO_CLIENT_ID`, `PATHAO_CLIENT_SECRET`, `PATHAO_USERNAME`, `PATHAO_PASSWORD`, `PATHAO_STORE_ID`, `STEADFAST_BASE_URL`, `STEADFAST_API_KEY`, `STEADFAST_SECRET_KEY`
  - `INITIAL_OWNER_USERNAME`, `INITIAL_OWNER_EMAIL`, `INITIAL_OWNER_PASSWORD`, `RESET_OWNER_PASSWORD_ON_START`
  - `BACKEND_ORIGIN`, `API_BASE_URL`, `VITE_API_PROXY_TARGET`, `VITE_PORT`, `VITE_PREVIEW_PORT`, `UPTIME_PING_URL`, `PGBIN`, `JAVA_HOME`
- **Measured Startup Time & Memory Numbers:** **UNVERIFIED** (no measured run log exists in the repository; `DEPLOY.md` contains an illustrative `6.2 seconds` example, and `ARCHITECTURE.md` references a Prompt 0 hand-back report not checked into the repo, though `tools/measure-startup.ps1` and `tools/measure-512mb.ps1` exist).

---

## 5. OOP Evidence

- **Encapsulation (`InventoryBalance` + 6 entities):**
  - `InventoryBalance` (`backend/src/main/java/com/merqo/inventory/domain/InventoryBalance.java`): `private final` counts, invariant-checked constructor, pure mutator methods (`reserve`, `release`, `fulfillReservation`, `receive`, `remove`, etc.).
  - `PurchaseOrder` (`backend/src/main/java/com/merqo/procurement/persistence/PurchaseOrder.java`): `protected` JPA constructor, no public status/approval setters, explicit lifecycle methods (`updateDraft`, `markApproved`, `markSent`, `applyReceivingStatus`, `markClosedShort`, `markCancelled`).
  - `CashSession` (`backend/src/main/java/com/merqo/pos/CashSession.java`): `protected` JPA constructor, no setters on monetary columns, closed via `close(...)`.
  - Also: `StockCount` (`com.merqo.inventory`), `LocationAssignment` (`com.merqo.access`), `ApprovalToken` (`com.merqo.pos`), `CourierBookingAttempt` (`com.merqo.shipping.persistence`), `Money` (`com.merqo.common.money`).
- **Interfaces & Abstraction (`14` domain/service/port interfaces + `79` JPA repositories):**
  - `CourierProvider` (`com.merqo.shipping.domain`) -> `PathaoAdapter`, `SteadfastAdapter`, `MockCourierAdapter`, `StubCourierAdapter`
  - `CourierStatusMapper` (`com.merqo.shipping.domain`) -> `PathaoStatusMapper`, `SteadfastStatusMapper`, `MockStatusMapper`
  - `PaymentVerifier` (`com.merqo.payments.domain`) -> `ManualPaymentVerifier`, `MockPaymentVerifier`, `BkashPaymentVerifier` (+ `SimulatedTransactionStore` anonymous adapter in `PaymentVerifierConfiguration`)
  - `PaymentReferenceGuard` (`com.merqo.payments.domain`) -> `JpaPaymentReferenceGuard`
  - `ReceiptRenderer<T>` (`com.merqo.pos.domain`) -> `JsonReceiptRenderer`, `PlainTextReceiptRenderer`
  - `WebsiteOrderSource` (`com.merqo.orders.domain`) -> `GenericApiOrderSource`, `MockWebsiteOrderSource`
  - `InsightRule` (`com.merqo.finance.domain.policy`) -> 15 Spring `@Component` rule beans (`InventoryInsightRules`, `OrderPaymentInsightRules`, `ProcurementInsightRules`, `ProfitInsightRules`) + `InsightContext.InsightReadPort` (`ActionCenterReadPort`)
  - `InventoryService` (`com.merqo.inventory`) -> `InventoryLedger`
  - `VariantDeactivationGuard` (`com.merqo.catalog`) -> `OpenPurchaseOrderVariantGuard`, `OpenTransferVariantGuard`
  - `LocationDeactivationGuard` (`com.merqo.location`) -> `ActiveAssignmentLocationGuard`, `OnlineFulfillmentLocationGuard`, `OpenPurchaseOrderLocationGuard`
  - `SoftHoldReader` (`com.merqo.integration`) -> `OrderSoftHoldReader`
  - `DemoDataContributor` (`com.merqo.demo`) -> 9 ordered demo contributor classes
- **Patterns:**
  - **Strategy:** `CourierProvider`, `CourierStatusMapper`, `PaymentVerifier`, `ReceiptRenderer<T>`, `WebsiteOrderSource`, `InsightRule`, `VariantDeactivationGuard`, `LocationDeactivationGuard`, `CostAllocator` (`AllocationMethod`).
  - **Adapter:** `PathaoAdapter`, `SteadfastAdapter`, `MockCourierAdapter`, `GenericApiOrderSource`, `MockWebsiteOrderSource`, `PlainTextReceiptRenderer`, `JsonReceiptRenderer`, `ActionCenterReadPort`, `ApprovalToken.toSnapshot()`.
  - **State (Transition Tables):** `OrderTransitions`, `TransferTransitions`, `PurchaseOrderTransitions`, `RefundTransitions`, `ShipmentStatusProgression`, `BookingRetryPolicy`.
  - **Observer / Events:** No `ApplicationEventPublisher` or `@TransactionalEventListener` in main code; uses `@EventListener(ApplicationReadyEvent.class)` (`OwnerBootstrapService`), `ApplicationRunner` hooks (`DemoSeeder`, `IntegrationKeyStartupCheck`, `OrderCostSnapshotBackfill`), Spring collection-injected veto/rule lists (`List<InsightRule>`, `List<VariantDeactivationGuard>`, `List<LocationDeactivationGuard>`, `List<DemoDataContributor>`), and `@Scheduled` jobs (`ShipmentStatusPoller`, `LoginAttemptCleanupJob`).
  - **Factory / Registry:** `CourierProviderRegistry`, `PaymentVerifierRegistry`, `WebsiteOrderSourceResolver`, plus static factories `Money.of`/`parse`, `PhoneNumber.parse`, `CostMonth.parse`, `PeriodRange.of`, `ContactLinks.build`, `Username.of`, `SupplierBalance.fromEntries`, `OrderPaymentPosition.compute`.
  - **Composition:** Domain models compose value objects cleanly (`LinePricing` composes 7 `Money` fields; `IncomingOrder` composes `PhoneNumber`, `PaymentTerms`, and `Money`; `ProfitFacts` composes `Money`, `CostLine`s, and `CashMovements`; `InsightContext` composes `AccessContext`, `FinanceVisibility`, `PeriodRange`, `Clock`, `InsightSettings`, `InsightReadPort`). JPA entities compose `UUID` foreign keys instead of eager entity graphs. *(There is no standalone `Address` or `Contact` entity/embeddable; `AddressMatcher` and `ContactLinks` are domain utilities/records.)*
  - **Value Objects:** `Money`, `PhoneNumber`, `Username`, `CostMonth`, `PeriodRange`, `ContactLinks`, `PaymentTerms`, `EffectivePermissions`, `AccessContext`, `SupplierBalance`, `OrderPaymentPosition`, `ExpectedPrepayment`, `LinePricing`, `ReceiptData`, `ReceiptLineItem`, `SaleTotals`, `TransferLine`, `InventoryCommand`, `AuditEvent`, `ProblemDetail`, and shipping contract records.
  - **Exception Hierarchy:**
    - `BusinessException` (`abstract RuntimeException`, `backend/src/main/java/com/merqo/common/error/BusinessException.java`) -> 9 direct subclasses: `ConflictException` (-> `PromotionConflictException`), `ForbiddenException`, `NotFoundException`, `UnauthenticatedException`, `ValidationException`, `AuthService.{InvalidCredentialsException, LoginLockedException, TooManyRequestsException, PasswordPolicyException}`.
    - `CourierException` (`abstract RuntimeException`, `com.merqo.shipping.domain`) -> 4 subclasses: `CourierAuthException`, `CourierNotConfiguredException`, `CourierRejectedException`, `CourierUnavailableException`.
    - Pure-Java module rule exceptions (`extends RuntimeException` with `errorCode` + HTTP status): `FinanceRuleException`, `InsufficientStockException`, `OrderRuleException`, `PaymentRuleException`, `PosRuleException`, `ProcurementRuleException`, `ShippingRuleException`, `InvalidTransitionException`.
  - **Enums with Behavior (`79` enum declarations):** `Permission`, `AccountType`, `AssignmentType`, `SettingKey`, `OrderStatus`, `CallResult`, `CancelReason`, `DeclineReason`, `MovementType`, `TransferStatus`, `PurchaseOrderStatus`, `LedgerEntryType`, `SupplierPaymentMethod`, `PaymentMethod`, `OnlinePaymentMethod`, `RefundStatus`, `RefundPayoutMethod`, `Courier`, `ShipmentStatus`, `BookingOutcome`, `DiscountType`, `Scope`.
  - **Java Records:** **426** `record` declarations across `backend/src/main/java` (top modules: `finance` 117, `procurement` 57, `shipping` 44, `orders` 39, `payments` 39, `pos` 31, `catalog` 19, `user` 15, `access` 14, `inventory` 10).

### Verbatim Code Excerpts

**1. Encapsulation & Invariants — `backend/src/main/java/com/merqo/inventory/domain/InventoryBalance.java` (lines 133–146):**
```java
    public InventoryBalance reserve(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("The quantity must be positive");
        }
        if (quantity > getAvailable()) {
            throw new InsufficientStockException(
                    "Only "
                            + getAvailable()
                            + " piece(s) are available, but "
                            + quantity
                            + " were asked for.");
        }
        return new InventoryBalance(onHand, reserved + quantity, inInspection);
    }
```

**2. Immutable Value Object — `backend/src/main/java/com/merqo/common/money/Money.java` (lines 45–65):**
```java
    private final BigDecimal amount;

    private Money(BigDecimal amount) {
        this.amount = amount;
    }

    /**
     * Creates a {@code Money} from any number, rounding to scale 2 with HALF_UP.
     *
     * <p>The value is rounded once here, so a {@code Money} always holds a valid currency amount. A
     * unit price of 33.335 therefore becomes 33.34 before it is multiplied by a quantity.
     *
     * @param value the raw amount, never {@code null}
     * @return the money value
     */
    public static Money of(BigDecimal value) {
        if (value == null) {
            throw new IllegalArgumentException("Money value must not be null");
        }
        return new Money(value.setScale(SCALE, RoundingMode.HALF_UP));
    }
```

**3. Transition Table (`EnumMap` + `EnumSet`) — `backend/src/main/java/com/merqo/payments/domain/RefundTransitions.java` (lines 18–31):**
```java
public final class RefundTransitions {

    private static final Map<RefundStatus, Set<RefundStatus>> ALLOWED =
            new EnumMap<>(RefundStatus.class);

    static {
        ALLOWED.put(
                RefundStatus.REQUESTED, EnumSet.of(RefundStatus.APPROVED, RefundStatus.REJECTED));
        ALLOWED.put(RefundStatus.APPROVED, EnumSet.of(RefundStatus.PAID, RefundStatus.REJECTED));
        ALLOWED.put(RefundStatus.REJECTED, EnumSet.noneOf(RefundStatus.class));
        ALLOWED.put(RefundStatus.PAID, EnumSet.noneOf(RefundStatus.class));
    }

    private RefundTransitions() {}
```

**4. Strategy Selection Registry — `backend/src/main/java/com/merqo/payments/domain/PaymentVerifierRegistry.java` (lines 36–55):**
```java
        switch (normalized) {
            case "manual" -> {
                this.mode = "manual";
                this.activeVerifier = manualVerifier;
            }
            case "mock" -> {
                this.mode = "mock";
                this.activeVerifier = mockVerifier;
            }
            case "live" ->
                    throw new IllegalStateException(BkashPaymentVerifier.NOT_IMPLEMENTED_MESSAGE);
            default ->
                    throw new IllegalStateException(
                            "Unsupported PAYMENT_MODE '"
                                    + configuredMode
                                    + "'. Expected one of: manual, mock, live.");
        }
        if (bkashStubVerifier == null) {
            throw new IllegalArgumentException("bkashStubVerifier must not be null");
        }
```

**5. Enum with Domain Metadata — `backend/src/main/java/com/merqo/orders/domain/OrderStatus.java` (lines 16–38):**
```java
public enum OrderStatus {
    PENDING_CONFIRMATION(true, false, false),
    FOLLOW_UP(true, false, false),
    CONFIRMED(false, true, false),
    DECLINED(false, false, true),
    CANCELLED(false, false, true),

    // Phase 6 shipping statuses.
    READY_TO_SHIP(false, true, false),
    SHIPPED(false, false, false),
    DELIVERED(false, false, true),
    REFUSED(false, false, true),
    RETURNED(false, false, true);

    private final boolean softHold;
    private final boolean holdsReservation;
    private final boolean terminal;

    OrderStatus(boolean softHold, boolean holdsReservation, boolean terminal) {
        this.softHold = softHold;
        this.holdsReservation = holdsReservation;
        this.terminal = terminal;
    }
```

---

## 6. Pure-Java Domain Classes (No Spring / No JPA Imports)

### Access Control (`com.merqo.access`, `com.merqo.user`)
- `AccessContext` — Immutable caller identity, account type, and effective permissions snapshot (`CostDomainTest`, `ProfitAndReportDomainTest`, `PurchaseOrderDomainTest`).
- `AccountType` — Role tier enum (`OWNER`, `MANAGER`, `STAFF`) (`AssignmentRulesTest`, `DelegationPolicyTest`).
- `AssignmentRules` — Location assignment invariant checks (`AssignmentRulesTest`).
- `AssignmentType` — Assignment role enum (`MANAGER`, `STAFF`) (`AssignmentRulesTest`).
- `DelegationPolicy` — Rules validating manager delegation grants (`DelegationPolicyTest`).
- `EffectivePermissions` — Immutable permission and location-scope snapshot record (`PermissionResolverTest`, `DelegationPolicyTest`).
- `LocationType` — Location category enum (`BRANCH`, `WAREHOUSE`) (`AssignmentRulesTest`).
- `Permission` — 58-entry closed permission enum (`PermissionResolverTest`, `DelegationPolicyTest`).
- `PermissionResolver` — Computes effective global and per-location permissions (`PermissionResolverTest`).
- `LoginThrottlePolicy` — Brute-force login attempt lockout decision rules (`LoginThrottlePolicyTest`).
- `PasswordChangePolicy` — Allowed endpoints when password reset is forced (tested via `PasswordChangeRequiredIntegrationTest`).
- `PasswordPolicy` — Password complexity rules (`PasswordPolicyTest`).
- `Username` — Self-validating lowercase username record (`UsernameTest`).

### Catalog & Pricing (`com.merqo.catalog.domain`, `com.merqo.common.money`, `com.merqo.promotion`)
- `BarcodeRules` — Normalization and reserved `MQ-` prefix prohibition (`BarcodeRulesTest`, `ReturnAndReceiptDomainTest`).
- `CatalogImportValidator` & `CsvReader` — Pure CSV parsing and row validation (`CsvImportTest`).
- `DiscountType` & `Scope` — Promotion type and channel scope enums (`PromotionDomainTest`, `SalePricingAndDiscountDomainTest`).
- `LinePricing`, `PriceCalculator`, `TaxPolicy` — Line pricing, tax inclusive/exclusive calculation (`PriceCalculatorTest`).
- `Promotion`, `PromotionConflictDetector`, `PromotionResolver` — Active promotion representation, overlap detection, selection (`PromotionDomainTest`).
- `SkuSuggester` — Deterministic SKU generation (`SkuSuggesterTest`).
- `Money`, `LargestRemainder` — Immutable BDT currency value object and Hamilton split (`MoneyTest`, `SalePricingAndDiscountDomainTest`, `CostDomainTest`).

### Inventory & Transfers (`com.merqo.inventory`, `com.merqo.inventory.domain`, `com.merqo.transfer.domain`)
- `InventoryBalance`, `MovementType`, `LowStockPolicy`, `AdjustmentFlagPolicy`, `StockCountCalculator`, `InsufficientStockException` — Pure stock balance invariants, signed ledger movements, reorder/adjustment/count rules (`InventoryDomainTest`).
- `InventoryCommand`, `InventoryService` — Stock mutation contract and port interface (tested via inventory/POS integration tests).
- `TransferStatus`, `TransferTransitions`, `TransferLine`, `InvalidTransitionException` — Transfer state machine and quantity/shortage invariants (`TransferDomainTest`).

### Point of Sale (`com.merqo.pos`, `com.merqo.pos.domain`)
- `ApprovalPinPolicy`, `ApprovalTokenRules`, `CashSessionReconciler` — PIN format, single-use token checks, drawer reconciliation (`ApprovalAndSessionDomainTest`).
- `DiscountAllocator`, `DiscountLimitPolicy`, `SaleCalculator`, `SaleTotals` — Line/bill discount ceiling checks and minor-unit sale math (`SalePricingAndDiscountDomainTest`).
- `PaymentMethod`, `PaymentRules` — Method rules and TrxID/PAN format guards (`PaymentRulesTest`).
- `ReceiptRenderer<T>`, `JsonReceiptRenderer`, `PlainTextReceiptRenderer`, `ReceiptData`, `ReceiptLineItem`, `ReceiptNumber`, `ReturnRules` — Receipt formatting (`MQ-YYYY-NNNNNN`) and POS return calculation (`ReturnAndReceiptDomainTest`).
- `PosRuleException`, `CashSessionStatus`, `ReturnDisposition`, `ReturnReason` — POS domain exception and lifecycle enums (`ApprovalAndSessionDomainTest`, `DemoPosIntegrationTest`).

### Orders (`com.merqo.orders`, `com.merqo.orders.domain`)
- `OrderStatus`, `OrderTransitions`, `OrderChannel`, `OrderRuleException` — Order state machine and channel enum (`OrderDomainTest`).
- `IncomingOrder`, `IncomingOrderValidator`, `CallResult`, `CancelReason`, `DeclineReason`, `PaymentTerms` — Order intake validation, call/reason rules, payment terms (`OrderDomainTest`).
- `OnlineAvailabilityCalculator` — Sellable online pool calculation minus safety stock and soft holds (`OnlineAvailabilityCalculatorTest`, `OrderDomainTest`).
- `PhoneNumber`, `PhoneHistory`, `PhoneRiskPolicy` — Normalized BD mobile numbers and refusal-risk grading (`OrderDomainTest`).
- `RequestSignature` — HMAC-SHA256 webhook signature and replay verification (`RequestSignatureTest`).
- `WebsiteOrderSource`, `OrderNumber` — Storefront adapter interface and `ORD-NNNNNN` formatter (tested via `OrderIntakeIntegrationTest`).

### Payments (`com.merqo.payments`, `com.merqo.payments.domain`)
- `PaymentVerifier`, `ManualPaymentVerifier`, `MockPaymentVerifier`, `BkashPaymentVerifier`, `PaymentVerifierRegistry` — Verification strategy and registry (`PaymentAndVerificationDomainTest`).
- `CardNumberGuard`, `OnlinePaymentMethod`, `PaymentDecision`, `PaymentStatus`, `RecordedPaymentRules`, `RefundPayoutMethod`, `VerificationPolicy` — Card PAN rejection, online method normalization, separation-of-duties verification (`PaymentAndVerificationDomainTest`).
- `ExpectedPrepayment`, `OrderPaymentPosition`, `RefundTransitions`, `RefundStatus`, `RefundRules`, `RefundApprovalPolicy`, `SettlementCalculator`, `CodRules`, `CodGapPolicy`, `PaymentRuleException` — Derived order balances, refund state machine, settlement reconciliation (`RefundAndCodDomainTest`).
- `PaymentReferenceGuard`, `PaymentSource` — Cross-channel TrxID guard interface and source enum (tested via `OrderPaymentsIntegrationTest`).

### Shipping (`com.merqo.shipping.domain`, `com.merqo.shipping.adapter`)
- `ShipmentStatus`, `ShipmentStatusProgression`, `CourierStatusMapper`, `PathaoStatusMapper`, `SteadfastStatusMapper` — Rank-ordered shipment transitions and courier status translation (`ShipmentStatusDomainTest`).
- `ReadyForShipmentGuard`, `CodAmountPolicy`, `OrderShipmentSync`, `BookingRetryPolicy`, `BookingPrefillBuilder`, `AddressMatcher`, `ShipmentReturnRules`, `DeliveryCollectionPolicy`, `CourierProvider`, `CourierProviderRegistry`, `CourierException` (+ 4 subclasses) — Booking validation, server COD calculation, order sync, retry state machine (`ShippingBookingDomainTest`).
- `ShipmentFlags`, `StaleShipmentPolicy`, `Courier`, `ShippingRuleException`, and 7 booking/tracking records — Shipping flags/staleness rules (`ShippingPolicyDomainTest`).
- `MockLocationDirectory`, `MockStatusMapper`, `StubCourierAdapter` (`CourierAdapterDomainTest`); `PathaoAdapter`, `SteadfastAdapter`, `CourierHttpSupport` (`LiveCourierAdaptersTest`).

### Procurement (`com.merqo.procurement.domain`)
- `PurchaseOrderStatus`, `PurchaseOrderTransitions`, `PurchaseOrderValidator`, `PoApprovalPolicy`, `ProcurementVisibility`, `ProcurementRuleException` — PO state machine, line validation, single-level approval policy, money visibility (`PurchaseOrderDomainTest`).
- `ReceivingRules`, `ReceiptValuation` — Over-receipt tolerance, variance-note checks, receipt totals (`ReceivingDomainTest`).
- `LedgerEntryType`, `SupplierBalance`, `OpeningBalanceRules`, `SupplierPaymentRules`, `PayableAging` — FIFO aging (`0-30`/`31-60`/`61+`), ledger balance sign rules (`SupplierLedgerDomainTest`).
- `PriceChange`, `PurchaseHistoryStats`, `RestockSuggester`, `SupplierPriceRisePolicy` — Unit cost history analytics and reorder recommendations (`ProcurementAnalyticsDomainTest`).
- `ContactLinks`, `PurchaseMessageBuilder` — `tel:` / `wa.me` link formatting with length capping (`ContactAndMessageDomainTest`).

### Finance & Reports (`com.merqo.finance.domain`, `com.merqo.finance.domain.policy`)
- `CostMonth`, `PeriodRange`, `PeriodComparison` — Year-month validation and reporting date range/comparison splits (`PeriodRangeAndCostMonthTest`).
- `CostCategory`, `CostKind`, `CostEditPolicy`, `EffectiveCostResolver`, `CostProrator`, `CostAllocator`, `AllocationMethod`, `FinanceVisibility`, `FinanceRuleException` — Effective-dated cost resolution, past-month/variance note rules, daily proration, exact allocation (`CostDomainTest`).
- `ProfitCalculator`, `ProfitFacts`, `ProfitLines`, `ProductProfitRow`, `BranchRanker`, `StockValuation`, `ReturnOnStock` — Multi-line P&L computation, branch sorting, stock valuation, RoS (`ProfitAndReportDomainTest`).
- `InsightRule`, `Insight`, `InsightContext`, `InsightTarget`, `InsightType`, `Severity`, `DeadStockPolicy`, `OverstockPolicy`, `MarginDropPolicy`, `ExpenseGrowthPolicy`, `WeakBranchPolicy`, `OrderFollowUpPolicy` — Action Center policy abstractions and rule evaluators (`FinancePoliciesAndCsvTest`, `ActionCenterIntegrationTest`).

---

## 7. Database Design

### Core Tables Grouped by Module (with Purpose & Key Columns)

- **System & Auth (`settings`, `locations`, `app_users`, `audit_logs`, `spring_session`, `login_attempts`):**
  - `settings`: `id`, `setting_key` (unique), `setting_value`, `value_type`.
  - `locations`: `id`, `code` (unique), `name`, `location_type` (`BRANCH`/`WAREHOUSE`), `is_online_fulfillment`, `sells_online`, `is_active`.
  - `app_users`: `id`, `username` (unique), `email`, `password_hash`, `full_name`, `account_type` (`OWNER`/`MANAGER`/`STAFF`), `max_discount_percent`, `approval_pin_hash`, `must_change_password`, `failed_login_count`, `locked_until`, `employee_code`, `is_active`.
  - `audit_logs`: `id`, `occurred_at`, `actor_user_id`, `actor_username`, `action`, `entity_type`, `entity_id`, `location_id`, `ip_address`, `old_values` (`JSONB`), `new_values` (`JSONB`), `correlation_id`.
- **RBAC (`permission_templates`, `template_permissions`, `user_templates`, `user_permission_overrides`, `location_assignments`, `manager_delegations`):**
  - `user_permission_overrides`: `id`, `user_id`, `permission`, `effect` (`ALLOW`/`DENY`), `location_id`.
  - `location_assignments`: `id`, `user_id`, `location_id`, `assignment_type` (`MANAGER`/`STAFF`), `started_at`, `ended_at`.
- **Catalog (`categories`, `brands`, `products`, `product_variants`, `variant_barcodes`, `variant_price_history`, `variant_cost_history`, `promotions`, `promotion_variants`, `promotion_locations`):**
  - `products`: `id`, `product_code`, `name`, `category_id`, `brand_id`, `tax_rate_percent`, `is_active`.
  - `product_variants`: `id`, `product_id`, `sku`, `color`, `size`, `other_attribute`, `selling_price`, `is_active`.
  - `variant_barcodes`: `id`, `barcode` (unique), `variant_id`, `kind` (`PRIMARY`/`ALTERNATE`).
  - `variant_price_history` / `variant_cost_history`: `id`, `variant_id`, `value`, `effective_from`, `source_type`, `source_id`, `set_by`.
- **Inventory & Transfers (`inventory_balances`, `inventory_policies`, `stock_movements`, `stock_adjustments`, `stock_counts`, `stock_transfers`, `stock_transfer_items`, `transfer_status_history`):**
  - `inventory_balances`: `id`, `location_id`, `variant_id`, `on_hand`, `reserved`, `in_inspection`, `version`.
  - `stock_movements`: `id`, `location_id`, `variant_id`, `movement_type`, `quantity_delta`, `on_hand_after`, `reference_type`, `reference_id`, `unit_cost`, `seq`, `created_at`.
  - `stock_transfers` & `stock_transfer_items`: `id`, `number`, `source_location_id`, `destination_location_id`, `status`, line `requested_qty`, `approved_qty`, `dispatched_qty`, `received_qty`, `shortage_qty`.
- **POS (`pin_attempts`, `cash_sessions`, `approval_tokens`, `sales`, `sale_lines`, `sale_payments`, `sale_returns`, `sale_return_lines`, `receipt_reprints`):**
  - `cash_sessions`: `id`, `session_number`, `location_id`, `cashier_id`, `opening_cash`, `status`, `counted_*`, `expected_*`, `difference_*`.
  - `sales`: `id`, `receipt_number`, `location_id`, `cash_session_id`, `cashier_id`, `subtotal`, `promotion_discount`, `manual_discount`, `tax_total`, `total`, `payment_method`, `idempotency_key`, `request_hash`.
  - `sale_lines`: `id`, `sale_id`, `line_index`, `variant_id`, `quantity`, `list_price`, `net_unit_price`, `line_total`, `unit_cost_snapshot`.
  - `sale_payments`: `id`, `sale_id` (unique), `method`, `amount`, `tendered`, `change_given`, `reference`.
- **Orders & Integrations (`integration_clients`, `integration_inbox`, `customers`, `orders`, `order_lines`, `order_status_history`, `order_call_logs`):**
  - `customers`: `id`, `normalized_phone` (unique), `name`.
  - `orders`: `id`, `order_number`, `channel`, `status`, `location_id`, `fulfillment_location_id`, `customer_id`, `phone_normalized`, `total`, `payment_mode`, `advance_amount`, `cod_amount`, `integration_client_id`, `external_order_id`.
  - `order_lines`: `id`, `order_id`, `line_index`, `variant_id`, `quantity`, `unit_price`, `line_total`, `unit_cost_snapshot`.
- **Payments & Shipping (`order_payments`, `payment_decisions`, `refund_requests`, `refund_events`, `cod_collections`, `courier_settlements`, `shipments`, `shipment_events`, `courier_booking_attempts`, `shipment_return_receipts`, `shipment_partial_returns`, `shipment_return_closures`):**
  - `order_payments`: `id`, `payment_number`, `order_id`, `method`, `amount`, `reference`, `source`, `recorded_by`, `recorded_at`.
  - `payment_decisions`: `id`, `payment_id`, `decision`, `decided_by`, `decider_kind`.
  - `refund_requests` & `refund_events`: `id`, `refund_number`, `order_id`, `amount`, `reason`, `requested_by`; event `event_type`, `actor_id`, `payout_method`, `payout_reference`.
  - `cod_collections`: `id`, `order_id`, `courier`, `amount`, `collected_on`, `source`, `shipment_id`.
  - `shipments` & `shipment_events`: `id`, `shipment_number`, `order_id`, `courier`, `consignment_id`, `cod_amount`; event `shipment_id`, `status`, `source`, `occurred_at`.
- **Procurement (`suppliers`, `supplier_categories`, `supplier_variants`, `purchase_orders`, `purchase_order_lines`, `purchase_order_status_history`, `goods_receipts`, `goods_receipt_lines`, `supplier_ledger_entries`):**
  - `suppliers`: `id`, `name`, `phone`, `whatsapp_number`, `payment_terms_days`, `is_active`.
  - `purchase_orders` & `purchase_order_lines`: `id`, `po_number`, `supplier_id`, `destination_location_id`, `status`, `quick_idempotency_key`; line `variant_id`, `quantity_ordered`, `unit_cost`.
  - `goods_receipts` & `goods_receipt_lines`: `id`, `receipt_number`, `purchase_order_id`, `supplier_id`, `location_id`, `challan_number`, `total_value`, `idempotency_key`; line `quantity`, `unit_cost`, `po_unit_cost`.
  - `supplier_ledger_entries`: `id`, `entry_number`, `supplier_id`, `entry_type`, `amount`, `entry_date`, `purchase_order_id`, `goods_receipt_id`, `method`, `reference`, `idempotency_key`.
- **Finance (`cost_categories`, `cost_entry_versions`, `cost_schedule_versions`, `allocation_rule_versions`, `allocation_rule_shares`, `capital_entries`):**
  - `cost_categories`: `id`, `code` (unique), `label`, `kind` (`FIXED`/`VARIABLE`).
  - `cost_entry_versions` & `cost_schedule_versions`: `id`, `location_id`, `category_id`, `employee_id`, `month`/`effective_month`, `amount`, `note`, `set_by`, `seq`.
  - `allocation_rule_versions` & `allocation_rule_shares`: `id`, `effective_month`, `method`, `seq`; share `rule_id`, `location_id`, `percent`.
  - `capital_entries`: `id`, `entry_type` (`CONTRIBUTION`/`WITHDRAWAL`), `amount`, `entry_date`, `note`, `set_by`.

### Append-Only Database Triggers (**34 protected tables**)
- `merqo_reject_audit_mutation()` (`V2`) -> `trg_audit_logs_append_only` (`BEFORE UPDATE OR DELETE` on `audit_logs`)
- `merqo_protect_cash_session()` (`V6`) -> `trg_cash_sessions_protect` (`BEFORE UPDATE OR DELETE` on `cash_sessions`; blocks all `DELETE` and blocks `UPDATE` once `OLD.status = 'CLOSED'`)
- `merqo_reject_append_only_mutation()` (`V4`, `BEFORE UPDATE OR DELETE`) protects **32** append-only ledger/history tables:
  - `V4` (4): `variant_price_history`, `variant_cost_history`, `stock_movements`, `transfer_status_history`
  - `V6` (6): `sales`, `sale_lines`, `sale_payments`, `sale_returns`, `sale_return_lines`, `receipt_reprints`
  - `V7` (2): `order_status_history`, `order_call_logs`
  - `V8` (7): `order_payments`, `payment_decisions`, `refund_requests`, `refund_events`, `cod_collections`, `courier_settlements`, `courier_settlement_lines`
  - `V9` (4): `shipments`, `shipment_events`, `shipment_return_receipts`, `shipment_return_closures`
  - `V11` (1): `shipment_partial_returns`
  - `V12` (4): `purchase_order_status_history`, `goods_receipts`, `goods_receipt_lines`, `supplier_ledger_entries`
  - `V17` (5): `cost_entry_versions`, `cost_schedule_versions`, `allocation_rule_versions`, `allocation_rule_shares`, `capital_entries` *(count check: 4+6+2+7+4+1+4+5 = 33 trigger tables via `merqo_reject_append_only_mutation()`, plus `audit_logs` = **34 strict append-only tables**, plus `cash_sessions` closed-immutability guard)*

### Key Unique & Partial Unique Indexes Enforcing Business Rules
- `ux_app_users_single_owner ON app_users ((account_type)) WHERE account_type = 'OWNER'` (`V2`) — at most one owner.
- `ux_locations_single_online ON locations ((is_online_fulfillment)) WHERE is_online_fulfillment = TRUE AND is_active = TRUE` (`V2`) — at most one active primary online fulfillment warehouse.
- `ux_location_assignments_active_pair` & `ux_location_assignments_active_manager ON location_assignments (location_id) WHERE ended_at IS NULL AND assignment_type = 'MANAGER'` (`V2`) — one active branch manager per branch.
- `ux_user_permission_overrides` (`V13`) — prevents duplicate permission overrides across global (`COALESCE(location_id, zero-uuid)`) and branch scope.
- `ux_variant_barcodes_barcode` & `ux_variant_barcodes_one_primary` (`V4`) — globally unique barcodes, one primary barcode per variant.
- `ux_cash_sessions_one_open_per_cashier ON cash_sessions (cashier_id) WHERE status = 'OPEN'` (`V6`) — one open drawer per cashier.
- `ux_sales_idempotency ON sales (cashier_id, idempotency_key)` & `ux_sale_payments_sale ON sale_payments (sale_id)` (`V6`).
- `ux_sale_payments_trx_id ON sale_payments (method, reference) WHERE reference IS NOT NULL AND method IN ('BKASH', 'NAGAD')` (`V6`) + `uq_order_payments_active_trx_id` (`V8`) — prevents duplicate mobile-wallet TrxIDs.
- `ux_orders_client_external` & `ux_integration_inbox_client_external` (`V7`) — deduplicates incoming storefront orders.
- `ux_refund_events_payout_ref` (`V8`) — unique payout reference per method.
- `ux_courier_booking_attempts_open ON courier_booking_attempts (order_id) WHERE state IN ('REQUESTED', 'UNKNOWN')` (`V9`) — prevents parallel courier bookings per order.
- `ux_cod_collections_auto_shipment ON cod_collections (shipment_id) WHERE source = 'AUTO_DELIVERY' AND shipment_id IS NOT NULL` (`V9`) — ensures at most one automatic COD collection per delivered parcel.
- `ux_supplier_variants_one_preferred ON supplier_variants (variant_id) WHERE is_preferred = TRUE` (`V12`) — at most one preferred supplier per variant.
- `ux_goods_receipts_supplier_challan` (`V12`), `ux_purchase_orders_quick_idempotency` (`V12`), `ux_supplier_ledger_payment_ref` (`V12`), `ux_supplier_ledger_opening_balance` (`V12`).

### Mermaid `erDiagram` (28 Core Domain Tables)

```mermaid
erDiagram
    locations {
        uuid id PK
        varchar code UK
        varchar name
        varchar location_type
        boolean is_online_fulfillment
        boolean sells_online
        boolean is_active
    }
    app_users {
        uuid id PK
        varchar username UK
        varchar account_type
        varchar employee_code UK
        numeric max_discount_percent
        boolean is_active
    }
    location_assignments {
        uuid id PK
        uuid user_id FK
        uuid location_id FK
        varchar assignment_type
        timestamptz ended_at
    }
    categories {
        uuid id PK
        varchar name
        uuid parent_id FK
    }
    brands {
        uuid id PK
        varchar name UK
    }
    products {
        uuid id PK
        varchar product_code UK
        varchar name
        uuid category_id FK
        uuid brand_id FK
        numeric tax_rate_percent
    }
    product_variants {
        uuid id PK
        uuid product_id FK
        varchar sku UK
        numeric selling_price
        boolean is_active
    }
    inventory_balances {
        uuid id PK
        uuid location_id FK
        uuid variant_id FK
        int on_hand
        int reserved
        int in_inspection
        bigint version
    }
    stock_movements {
        uuid id PK
        uuid location_id FK
        uuid variant_id FK
        varchar movement_type
        int quantity_delta
        int on_hand_after
        numeric unit_cost
        bigint seq
    }
    stock_transfers {
        uuid id PK
        varchar number UK
        uuid source_location_id FK
        uuid destination_location_id FK
        varchar status
    }
    stock_transfer_items {
        uuid id PK
        uuid transfer_id FK
        uuid variant_id FK
        int requested_qty
        int dispatched_qty
        int received_qty
        int shortage_qty
    }
    cash_sessions {
        uuid id PK
        varchar session_number UK
        uuid location_id FK
        uuid cashier_id FK
        varchar status
        numeric opening_cash
    }
    sales {
        uuid id PK
        varchar receipt_number UK
        uuid location_id FK
        uuid cash_session_id FK
        uuid cashier_id FK
        numeric total
        varchar payment_method
    }
    sale_lines {
        uuid id PK
        uuid sale_id FK
        uuid variant_id FK
        int quantity
        numeric line_total
        numeric unit_cost_snapshot
    }
    sale_payments {
        uuid id PK
        uuid sale_id FK
        varchar method
        numeric amount
        varchar reference
    }
    customers {
        uuid id PK
        varchar normalized_phone UK
        varchar name
    }
    orders {
        uuid id PK
        varchar order_number UK
        varchar channel
        varchar status
        uuid location_id FK
        uuid fulfillment_location_id FK
        uuid customer_id FK
        numeric total
        varchar payment_mode
    }
    order_lines {
        uuid id PK
        uuid order_id FK
        uuid variant_id FK
        int quantity
        numeric unit_price
        numeric line_total
        numeric unit_cost_snapshot
    }
    order_payments {
        uuid id PK
        varchar payment_number UK
        uuid order_id FK
        varchar method
        numeric amount
        varchar reference
    }
    payment_decisions {
        uuid id PK
        uuid payment_id FK
        varchar decision
        uuid decided_by FK
    }
    refund_requests {
        uuid id PK
        varchar refund_number UK
        uuid order_id FK
        numeric amount
        varchar reason
    }
    shipments {
        uuid id PK
        varchar shipment_number
        uuid order_id FK
        varchar courier
        varchar consignment_id
        numeric cod_amount
    }
    suppliers {
        uuid id PK
        varchar name UK
        int payment_terms_days
        boolean is_active
    }
    purchase_orders {
        uuid id PK
        varchar po_number UK
        uuid supplier_id FK
        uuid destination_location_id FK
        varchar status
    }
    purchase_order_lines {
        uuid id PK
        uuid purchase_order_id FK
        uuid variant_id FK
        int quantity_ordered
        numeric unit_cost
    }
    goods_receipts {
        uuid id PK
        varchar receipt_number UK
        uuid purchase_order_id FK
        uuid supplier_id FK
        uuid location_id FK
        numeric total_value
    }
    supplier_ledger_entries {
        uuid id PK
        varchar entry_number UK
        uuid supplier_id FK
        uuid purchase_order_id FK
        uuid goods_receipt_id FK
        varchar entry_type
        numeric amount
    }
    cost_entry_versions {
        uuid id PK
        uuid location_id FK
        uuid category_id FK
        date month
        numeric amount
        bigint seq
    }

    locations ||--o{ location_assignments : scopes
    app_users ||--o{ location_assignments : holds
    categories ||--o{ products : classifies
    brands ||--o{ products : owns
    products ||--o{ product_variants : has
    locations ||--o{ inventory_balances : stores
    product_variants ||--o{ inventory_balances : tracked_in
    locations ||--o{ stock_movements : logs
    product_variants ||--o{ stock_movements : moved
    locations ||--o{ stock_transfers : sends_or_receives
    stock_transfers ||--o{ stock_transfer_items : contains
    product_variants ||--o{ stock_transfer_items : transfers
    locations ||--o{ cash_sessions : hosts
    app_users ||--o{ cash_sessions : opens
    cash_sessions ||--o{ sales : groups
    sales ||--o{ sale_lines : details
    product_variants ||--o{ sale_lines : sold
    sales ||--|| sale_payments : settled_by
    customers ||--o{ orders : places
    locations ||--o{ orders : fulfills
    orders ||--o{ order_lines : details
    product_variants ||--o{ order_lines : ordered
    orders ||--o{ order_payments : collects
    order_payments ||--o{ payment_decisions : verified_by
    orders ||--o{ refund_requests : refunds
    orders ||--o{ shipments : ships_via
    suppliers ||--o{ purchase_orders : supplies
    locations ||--o{ purchase_orders : receives_at
    purchase_orders ||--o{ purchase_order_lines : requests
    purchase_orders ||--o{ goods_receipts : receives
    suppliers ||--o{ supplier_ledger_entries : owes_or_paid
    goods_receipts ||--o{ supplier_ledger_entries : posts_purchase
    locations ||--o{ cost_entry_versions : incurs
```

---

## 8. Diagram Sources (Mermaid)

### 8.1 State Machines (`stateDiagram-v2`)

#### Order Status (`OrderStatus` / `OrderTransitions`)
```mermaid
stateDiagram-v2
    [*] --> PENDING_CONFIRMATION : intake / manual create
    PENDING_CONFIRMATION --> FOLLOW_UP : logCall (followUp=true)
    PENDING_CONFIRMATION --> CONFIRMED : confirm (reserve stock)
    PENDING_CONFIRMATION --> DECLINED : decline
    PENDING_CONFIRMATION --> CANCELLED : cancel
    FOLLOW_UP --> CONFIRMED : confirm (reserve stock)
    FOLLOW_UP --> DECLINED : decline
    FOLLOW_UP --> CANCELLED : cancel
    CONFIRMED --> READY_TO_SHIP : markReady
    CONFIRMED --> CANCELLED : cancel (release reservation)
    READY_TO_SHIP --> CONFIRMED : unmarkReady
    READY_TO_SHIP --> SHIPPED : tracking PICKED_UP / IN_TRANSIT / OUT_FOR_DELIVERY
    READY_TO_SHIP --> CANCELLED : cancel (release reservation)
    SHIPPED --> DELIVERED : tracking DELIVERED / resolvePartial
    SHIPPED --> REFUSED : tracking DELIVERY_FAILED / RETURNING
    REFUSED --> RETURNED : receiveReturn / closeReturnShort
    DECLINED --> [*]
    CANCELLED --> [*]
    DELIVERED --> [*]
    RETURNED --> [*]
```

#### Transfer Status (`TransferStatus` / `TransferTransitions`)
```mermaid
stateDiagram-v2
    [*] --> REQUESTED : request
    REQUESTED --> APPROVED : approve
    REQUESTED --> REJECTED : reject
    REQUESTED --> CANCELLED : cancel
    APPROVED --> DISPATCHED : dispatch (TRANSFER_OUT)
    APPROVED --> CANCELLED : cancel
    DISPATCHED --> PARTIALLY_RECEIVED : receive partial (TRANSFER_IN)
    DISPATCHED --> RECEIVED : receive full (TRANSFER_IN)
    DISPATCHED --> CLOSED_WITH_SHORTAGE : closeWithShortage
    PARTIALLY_RECEIVED --> PARTIALLY_RECEIVED : receive partial (TRANSFER_IN)
    PARTIALLY_RECEIVED --> RECEIVED : receive remaining (TRANSFER_IN)
    PARTIALLY_RECEIVED --> CLOSED_WITH_SHORTAGE : closeWithShortage
    REJECTED --> [*]
    RECEIVED --> [*]
    CLOSED_WITH_SHORTAGE --> [*]
    CANCELLED --> [*]
```

#### Purchase Order Status (`PurchaseOrderStatus` / `PurchaseOrderTransitions`)
```mermaid
stateDiagram-v2
    [*] --> DRAFT : createDraft
    DRAFT --> APPROVED : approve
    DRAFT --> CANCELLED : cancel
    APPROVED --> SENT : markSent
    APPROVED --> PARTIALLY_RECEIVED : receive partial
    APPROVED --> RECEIVED : receive full / quickPurchase
    APPROVED --> CANCELLED : cancel
    SENT --> PARTIALLY_RECEIVED : receive partial
    SENT --> RECEIVED : receive full
    SENT --> CANCELLED : cancel
    PARTIALLY_RECEIVED --> PARTIALLY_RECEIVED : receive partial
    PARTIALLY_RECEIVED --> RECEIVED : receive remaining
    PARTIALLY_RECEIVED --> CLOSED_SHORT : closeShort
    RECEIVED --> [*]
    CLOSED_SHORT --> [*]
    CANCELLED --> [*]
```

#### Refund Status (`RefundStatus` / `RefundTransitions`)
```mermaid
stateDiagram-v2
    [*] --> REQUESTED : requestRefund
    REQUESTED --> APPROVED : approve (RefundEvent APPROVED)
    REQUESTED --> REJECTED : reject (RefundEvent REJECTED)
    APPROVED --> PAID : pay (RefundEvent PAID)
    APPROVED --> REJECTED : reject (RefundEvent REJECTED)
    PAID --> [*]
    REJECTED --> [*]
```

#### Shipment Status (`ShipmentStatus` / `ShipmentStatusProgression`)
```mermaid
stateDiagram-v2
    [*] --> BOOKED : book / recordManual
    BOOKED --> PICKUP_PENDING : poll / refresh / manual
    PICKUP_PENDING --> PICKED_UP : courier advance
    PICKED_UP --> IN_TRANSIT : courier advance
    IN_TRANSIT --> OUT_FOR_DELIVERY : courier advance
    OUT_FOR_DELIVERY --> DELIVERED : delivered
    OUT_FOR_DELIVERY --> DELIVERY_FAILED : failed attempt
    OUT_FOR_DELIVERY --> PARTIAL_DELIVERED : partial delivered
    BOOKED --> ON_HOLD : exception hold
    PICKUP_PENDING --> ON_HOLD : exception hold
    PICKED_UP --> ON_HOLD : exception hold
    IN_TRANSIT --> ON_HOLD : exception hold
    OUT_FOR_DELIVERY --> ON_HOLD : exception hold
    ON_HOLD --> IN_TRANSIT : resume progression
    PARTIAL_DELIVERED --> DELIVERED : resolvePartialDelivery
    DELIVERY_FAILED --> RETURNING : courier return
    RETURNING --> RETURNED_TO_SENDER : receiveReturn / closeReturnShort
    BOOKED --> CANCELLED : cancelShipment
    PICKUP_PENDING --> CANCELLED : cancelShipment
    DELIVERED --> [*]
    RETURNED_TO_SENDER --> [*]
    CANCELLED --> [*]
```

---

### 8.2 Sequence Diagrams (`sequenceDiagram`)

#### POS Sale (`POST /api/v1/pos/sales`)
```mermaid
sequenceDiagram
    actor Cashier
    participant SaleController
    participant SaleService
    participant CashSessionService
    participant SaleCalculator
    participant PaymentReferenceGuard
    participant InventoryLedger
    participant AuditService

    Cashier->>SaleController: POST /api/v1/pos/sales (Idempotency-Key)
    SaleController->>SaleService: createSale(context, command, key)
    SaleService->>SaleService: check idempotency replay / acquire TX
    SaleService->>CashSessionService: requireOpenSession(userId, locationId)
    SaleService->>SaleCalculator: calculate(lines, promotions, tax, discounts)
    opt Manual discount exceeds cashier limit
        SaleService->>SaleService: ApprovalService.consumeToken(...)
    end
    SaleService->>PaymentReferenceGuard: requireUniqueTrxId(method, ref)
    SaleService->>InventoryLedger: remove(InventoryCommand POS_SALE)
    InventoryLedger-->>SaleService: updated StockBalance + StockMovement
    SaleService->>SaleService: save Sale, SaleLine[], SalePayment
    SaleService->>AuditService: record(POS_SALE_COMPLETED)
    SaleService-->>SaleController: 201 Created (SaleReceipt)
    SaleController-->>Cashier: JSON receipt response
```

#### Online Order (Website Call to Delivery)
```mermaid
sequenceDiagram
    participant Storefront
    participant IntegrationOrderController
    participant OrderIntakeService
    participant OrderStaffService
    participant InventoryLedger
    participant ShipmentBookingService
    participant CourierProvider
    participant ShipmentTrackingService

    Storefront->>IntegrationOrderController: POST /integration/v1/orders (HMAC)
    IntegrationOrderController->>OrderIntakeService: receiveOrder(...)
    OrderIntakeService-->>Storefront: 201 Created (PENDING_CONFIRMATION)

    OrderStaffService->>OrderStaffService: logCall() -> FOLLOW_UP (optional)
    OrderStaffService->>InventoryLedger: reserve(locationId, variantId, qty)
    Note over OrderStaffService: status = CONFIRMED

    OrderStaffService->>ShipmentBookingService: markReady(orderId) -> READY_TO_SHIP
    ShipmentBookingService->>ShipmentBookingService: Tx1 prepareAndStartBooking (REQUESTED)
    ShipmentBookingService->>CourierProvider: createShipment(bookingRequest) [no DB TX]
    CourierProvider-->>ShipmentBookingService: BookingResult (consignmentId)
    ShipmentBookingService->>ShipmentBookingService: Tx2 finishBooking (Shipment + Event BOOKED)

    ShipmentTrackingService->>CourierProvider: fetchStatus(consignmentId)
    ShipmentTrackingService->>InventoryLedger: fulfillReservation(ONLINE_SHIPMENT)
    Note over ShipmentTrackingService: Order status = SHIPPED
    ShipmentTrackingService->>ShipmentTrackingService: tracking DELIVERED -> Order DELIVERED + auto CodCollection
```

#### Goods Receiving (`POST /api/v1/purchase-orders/{id}/receipts`)
```mermaid
sequenceDiagram
    actor Staff
    participant PurchaseOrderController
    participant ReceivingService
    participant ReceivingRules
    participant InventoryLedger
    participant CatalogCostHistory
    participant SupplierLedger

    Staff->>PurchaseOrderController: POST /api/v1/purchase-orders/{id}/receipts (Idempotency-Key)
    PurchaseOrderController->>ReceivingService: receive(context, poId, key, request)
    ReceivingService->>ReceivingService: lock PO & verify idempotency/challan uniqueness
    ReceivingService->>ReceivingRules: requireReceivable & validateLine(tolerance, variance)
    ReceivingService->>ReceivingService: save GoodsReceipt + GoodsReceiptLine[]
    ReceivingService->>InventoryLedger: receive(PURCHASE_RECEIPT)
    ReceivingService->>CatalogCostHistory: appendCostHistoryIfChanged(PURCHASE)
    ReceivingService->>SupplierLedger: record PURCHASE ledger entry
    ReceivingService->>ReceivingService: update PO -> PARTIALLY_RECEIVED / RECEIVED
    ReceivingService-->>PurchaseOrderController: 201 Created (ReceiptView)
    PurchaseOrderController-->>Staff: receipt JSON
```

#### Refund (`POST /api/v1/orders/{id}/refunds` -> Approve -> Pay)
```mermaid
sequenceDiagram
    actor Staff
    actor Approver
    participant RefundController
    participant RefundService
    participant OrderPaymentPositionService
    participant RefundApprovalPolicy
    participant AuditService

    Staff->>RefundController: POST /api/v1/orders/{id}/refunds
    RefundController->>RefundService: requestRefund(...)
    RefundService->>OrderPaymentPositionService: computePosition(order)
    RefundService->>RefundService: validate RefundRules & save RefundRequest
    RefundService->>AuditService: record(REFUND_REQUESTED)

    Approver->>RefundController: POST /api/v1/refunds/{id}/approve
    RefundController->>RefundService: approve(...)
    RefundService->>RefundApprovalPolicy: assertCanDecide(requestedBy, actor)
    RefundService->>RefundService: append RefundEvent(APPROVED)
    RefundService->>AuditService: record(REFUND_APPROVED)

    Staff->>RefundController: POST /api/v1/refunds/{id}/pay
    RefundController->>RefundService: pay(...)
    RefundService->>RefundService: append RefundEvent(PAID) + unique ref check
    RefundService->>AuditService: record(REFUND_PAID)
```

---

### 8.3 Class Diagrams (`classDiagram`)
*(Attributes and public domain/state methods match the Java classes directly.)*

```mermaid
classDiagram
    class InventoryBalance {
        -int onHand
        -int reserved
        -int inInspection
        +getOnHand() int
        +getReserved() int
        +getInInspection() int
        +getAvailable() int
        +receive(int quantity) InventoryBalance
        +remove(int quantity) InventoryBalance
        +reserve(int quantity) InventoryBalance
        +release(int quantity) InventoryBalance
        +fulfillReservation(int quantity) InventoryBalance
        +moveToInspection(int quantity) InventoryBalance
        +receiveToInspection(int quantity) InventoryBalance
        +resolveInspection(int quantity, int accepted) InventoryBalance
    }

    class StockBalance {
        -UUID id
        -UUID locationId
        -UUID variantId
        -int onHand
        -int reserved
        -int inInspection
        -long version
        +getAvailable() int
        +apply(int onHand, int reserved, int inInspection, Instant updatedAt) void
    }

    class InventoryPolicy {
        -UUID id
        -UUID locationId
        -UUID variantId
        -int reorderPoint
        -int targetStock
        -int onlineSafetyStock
        +apply(int reorderPoint, int targetStock, int onlineSafetyStock, Instant updatedAt) void
    }

    class StockMovement {
        -UUID id
        -UUID locationId
        -UUID variantId
        -MovementType movementType
        -int quantityDelta
        -int onHandAfter
        -String referenceType
        -UUID referenceId
        -BigDecimal unitCost
        -Long seq
    }

    class StockTransfer {
        -UUID id
        -String number
        -UUID sourceLocationId
        -UUID destinationLocationId
        -TransferStatus status
        +markApproved(UUID approvedBy, Instant approvedAt) void
        +markDispatched(UUID dispatchedBy, Instant dispatchedAt) void
        +markReceived(UUID receivedBy, Instant receivedAt) void
        +markClosed(UUID closedBy, Instant closedAt) void
    }

    class StockTransferItem {
        -UUID id
        -UUID transferId
        -UUID variantId
        -int requestedQuantity
        -Integer approvedQuantity
        -int dispatchedQuantity
        -int receivedQuantity
        -int shortageQuantity
    }

    class CashSession {
        -UUID id
        -String sessionNumber
        -UUID locationId
        -UUID cashierId
        -BigDecimal openingCash
        -CashSessionStatus status
        -BigDecimal countedCash
        -BigDecimal expectedCash
        -BigDecimal differenceCash
        +close(...) void
    }

    class Sale {
        -UUID id
        -String receiptNumber
        -UUID locationId
        -UUID cashSessionId
        -UUID cashierId
        -BigDecimal subtotal
        -BigDecimal manualDiscount
        -BigDecimal taxTotal
        -BigDecimal total
        -PaymentMethod paymentMethod
        -String idempotencyKey
    }

    class SaleLine {
        -UUID id
        -UUID saleId
        -int lineIndex
        -UUID variantId
        -int quantity
        -BigDecimal listPrice
        -BigDecimal netUnitPrice
        -BigDecimal lineTotal
        -BigDecimal unitCostSnapshot
    }

    class SalePayment {
        -UUID id
        -UUID saleId
        -PaymentMethod method
        -BigDecimal amount
        -BigDecimal tendered
        -BigDecimal changeGiven
        -String reference
    }

    class Order {
        -UUID id
        -String orderNumber
        -OrderChannel channel
        -OrderStatus status
        -UUID locationId
        -UUID fulfillmentLocationId
        -UUID customerId
        -BigDecimal total
        -PaymentMode paymentMode
        -BigDecimal advanceAmount
        -BigDecimal codAmount
        +effectiveFulfillmentLocationId() UUID
    }

    class OrderLine {
        -UUID id
        -UUID orderId
        -int lineIndex
        -UUID variantId
        -int quantity
        -BigDecimal unitPrice
        -BigDecimal lineTotal
        -BigDecimal unitCostSnapshot
    }

    class OrderPayment {
        -UUID id
        -String paymentNumber
        -UUID orderId
        -OnlinePaymentMethod method
        -BigDecimal amount
        -String reference
        -PaymentSource source
    }

    class RefundRequest {
        -UUID id
        -String refundNumber
        -UUID orderId
        -BigDecimal amount
        -RefundReason reason
        -UUID requestedBy
    }

    class Shipment {
        -UUID id
        -String shipmentNumber
        -UUID orderId
        -Courier courier
        -Source source
        -String consignmentId
        -String trackingCode
        -BigDecimal codAmount
    }

    class ShipmentEvent {
        -UUID id
        -UUID shipmentId
        -ShipmentStatus status
        -String rawStatus
        -Source source
        -Instant occurredAt
    }

    StockBalance ..> InventoryBalance : updates via
    StockTransfer "1" --> "*" StockTransferItem : transferId
    CashSession "1" --> "*" Sale : cashSessionId
    Sale "1" --> "*" SaleLine : saleId
    Sale "1" --> "1" SalePayment : saleId
    Order "1" --> "*" OrderLine : orderId
    Order "1" --> "*" OrderPayment : orderId
    Order "1" --> "*" RefundRequest : orderId
    Order "1" --> "*" Shipment : orderId
    Shipment "1" --> "*" ShipmentEvent : shipmentId
```

---

## 9. Roles and Use Cases

### Account & Assignment Enums
- `AccountType`:
  - `OWNER` (`owner=true`, `mayHoldManagerAssignments=true`, `mayReceiveDelegatedPermissions=true`) — single system owner; dynamically holds all `58` permissions globally and at all locations (`EffectivePermissions.forOwner()`).
  - `MANAGER` (`owner=false`, `mayHoldManagerAssignments=true`, `mayReceiveDelegatedPermissions=true`) — branch manager (`MANAGER` or `STAFF` assignment on `BRANCH` locations only; cannot manage warehouses).
  - `STAFF` (`owner=false`, `mayHoldManagerAssignments=false`, `mayReceiveDelegatedPermissions=false`) — operational staff assigned `STAFF` at `BRANCH` or `WAREHOUSE`.
- `AssignmentType`: `MANAGER` (`BRANCH` only), `STAFF` (`BRANCH` or `WAREHOUSE`).

### Seeded Permission Templates (`V3__seed_permission_templates.sql` + `V15`)

| Template Code | Label | Permissions Held (after `V15` AI removal) |
| --- | --- | --- |
| `CASHIER` | Cashier (6) | `PRODUCT_VIEW`, `INVENTORY_VIEW`, `POS_SELL`, `POS_DISCOUNT`, `POS_CASH_SESSION`, `POS_REPRINT` |
| `ONLINE_ORDER_STAFF` | Online order staff (14) | `PRODUCT_VIEW`, `INVENTORY_VIEW`, `ORDER_VIEW`, `ORDER_CALL`, `ORDER_CONFIRM`, `ORDER_DECLINE`, `ORDER_CANCEL`, `ORDER_CREATE_MANUAL`, `SHIPMENT_VIEW`, `SHIPMENT_BOOK`, `SHIPMENT_UPDATE`, `PAYMENT_VIEW`, `PAYMENT_RECORD`, `PAYMENT_VERIFY` |
| `INVENTORY_STAFF` | Inventory staff (10) | `PRODUCT_VIEW`, `PRODUCT_CREATE`, `PRODUCT_EDIT`, `BARCODE_EDIT`, `INVENTORY_VIEW`, `INVENTORY_ADJUST`, `STOCK_COUNT`, `TRANSFER_VIEW`, `TRANSFER_REQUEST`, `TRANSFER_RECEIVE` |
| `WAREHOUSE_STAFF` | Warehouse staff (11) | `PRODUCT_VIEW`, `INVENTORY_VIEW`, `INVENTORY_ADJUST`, `STOCK_COUNT`, `TRANSFER_VIEW`, `TRANSFER_REQUEST`, `TRANSFER_APPROVE`, `TRANSFER_DISPATCH`, `TRANSFER_RECEIVE`, `PO_RECEIVE`, `SUPPLIER_VIEW` |
| `FINANCE_STAFF` | Finance staff (8) | `PAYMENT_VIEW`, `PAYMENT_VERIFY`, `COD_SETTLEMENT_MANAGE`, `SUPPLIER_VIEW`, `SUPPLIER_PAYMENT_RECORD`, `COST_VIEW`, `COST_EDIT_VARIABLE`, `FINANCE_REPORT_VIEW` |
| `MANAGER` | Manager (24) | `PRODUCT_VIEW`, `DISCOUNT_MANAGE`, `INVENTORY_VIEW`, `TRANSFER_VIEW`, `TRANSFER_REQUEST`, `TRANSFER_RECEIVE`, `POS_SELL`, `POS_DISCOUNT`, `POS_DISCOUNT_APPROVE`, `POS_REFUND`, `POS_CASH_SESSION`, `POS_REPRINT`, `USER_VIEW`, `USER_CREATE`, `USER_EDIT`, `USER_DEACTIVATE`, `USER_ACCESS_MANAGE`, `LOCATION_VIEW`, `AUDIT_VIEW`, `PAYMENT_VIEW`, `COST_VIEW`, `COST_EDIT_VARIABLE`, `FINANCE_REPORT_VIEW`, `DASHBOARD_VIEW` |
| `CUSTOM` | Custom (0) | Empty baseline for custom user overrides |

### Seeded Demo Accounts (`DemoAccountsContributor`, `DEMO_MODE=true` only)

| Username | Account Type | Assigned Locations | Key Role Scope & Capabilities |
| --- | --- | --- | --- |
| `owner` | `OWNER` | All (global) | All 58 permissions everywhere (`WH`, `DM`, `MP`, `UT`), fixed/central cost & allocation rules, capital ledger, staff/manager/location/settings/integration governance, approval PIN capability. |
| `demo.manager.dm` | `MANAGER` | `DM` (Dhanmondi), `MP` (Mirpur) | `MANAGER` template (24 perms scoped to `DM` & `MP`), `ManagerDelegation` defaults, branch dashboards/P&L/variable costs/POS approvals at `DM` & `MP`; `404` on `UT` & `WH`. |
| `demo.manager.ut` | `MANAGER` | `UT` (Uttara) | `MANAGER` template scoped solely to `UT` plus manager approval capability; isolated from `DM`, `MP`, `WH`. |
| `demo.cashier` | `STAFF` | `DM` (Dhanmondi) | `CASHIER` template (6 perms at `DM`), `max_discount_percent = 5`, starts with open `DM` cash session; POS checkout, returns only with override/approval. |
| `demo.orders` | `STAFF` | `WH` (Main Warehouse) | `ONLINE_ORDER_STAFF` template (14 perms at `WH`); call logging, order confirm/decline, courier booking, shipment tracking, order payment verification. |
| `demo.warehouse` | `STAFF` | `WH` (Main Warehouse) | `WAREHOUSE_STAFF` template (11 perms at `WH`); stock adjustments, counts, transfer dispatch/approve/receive, goods receipt (`PO_RECEIVE`) with zero purchase cost/total visibility. |

### Main Use Cases per Role
- **Owner (`OWNER`):** Configure store settings and thresholds, manage branches/warehouses/integration keys, manage users/managers/templates, set effective-dated fixed costs & central allocation rules, record capital contributions/withdrawals, oversee company P&L and Action Center.
- **Branch Manager (`MANAGER`):** Supervise assigned branch operations, approve large POS discounts/returns with PIN, review branch KPIs and P&L, manage branch variable monthly costs, create branch promotions, manage branch staff access within delegation bounds, view branch audit events.
- **Cashier (`STAFF`):** Open/close cash drawer session, scan barcodes, process counter sales and manual discounts within cap, capture single-method payments (`CASH`/`BKASH`/`NAGAD`/`CARD`), reprint duplicate receipts.
- **Online Orders Staff (`STAFF`):** Process incoming storefront and manual orders, log confirmation calls, confirm (reserving stock) or decline orders, verify advance payments, mark ready, book courier parcels, monitor transit/returns/refunds.
- **Warehouse Staff (`STAFF`):** Perform physical stock counts and adjustments, approve/dispatch/receive inter-location transfers, receive goods against approved purchase orders without viewing supplier monetary costs.

---

## 10. Business Rules and Invariants (30 Verified Rules)

| # | Business Rule / Invariant | Enforcement (Java Class & DB Constraint) | Proving Test Class |
| --- | --- | --- | --- |
| 1 | Stock never negative (`on_hand >= 0`, `reserved >= 0`, `reserved <= on_hand`, `available = on_hand - reserved`) | `InventoryBalance`, `InventoryLedger`, `ck_inventory_balances_non_negative`, `ck_inventory_balances_reserved` | `InventoryDomainTest`, `PosHardeningIntegrationTest`, `OrderStaffIntegrationTest` |
| 2 | Physical movement ledger identity (`SUM(quantity_delta) == on_hand`) | `InventoryLedger`, `StockMovement`, `seq` (`V5`), `StockMovementRepository` | `PosHardeningIntegrationTest`, `ProcurementConcurrencyAndInvariantsIntegrationTest` |
| 3 | Server-side POS pricing & online price-mismatch check | `SaleService`, `SaleCalculator`, `PriceCalculator`, `OnlinePricingService` | `SaleIntegrationTest`, `OrderIntakeIntegrationTest`, `PriceCalculatorTest` |
| 4 | Single payment method and one `sale_payments` row per POS sale | `PaymentRules`, `SaleService`, `ux_sale_payments_sale` (`V6`) | `PaymentRulesTest`, `SaleIntegrationTest` |
| 5 | 34 append-only ledger/history tables block `UPDATE` and `DELETE` | `merqo_reject_audit_mutation()` (`V2`), `merqo_reject_append_only_mutation()` (`V4`), append-only repos | `AuditAppendOnlyIntegrationTest`, `PosHardeningIntegrationTest`, `OrderStaffIntegrationTest`, `ProcurementHardeningIntegrationTest` |
| 6 | Cross-channel `BKASH`/`NAGAD` TrxID global uniqueness (freed on payment reject) | `JpaPaymentReferenceGuard` (`pg_advisory_xact_lock`), `ux_sale_payments_trx_id`, `uq_order_payments_active_trx_id` | `OrderPaymentsIntegrationTest`, `PosHardeningIntegrationTest`, `SaleIntegrationTest` |
| 7 | Unconfirmed orders apply derived soft hold; confirm atomically reserves stock in UUID order | `OrderSoftHoldReader`, `OnlineAvailabilityCalculator`, `OrderStaffService.confirm` | `OnlineAvailabilityCalculatorTest`, `OrderStaffIntegrationTest`, `OnlineBranchFulfillmentIntegrationTest` |
| 8 | Effective-dated monthly costs & `seq` tie-break; past/variance >50% edits require note | `EffectiveCostResolver`, `CostEditPolicy`, `CostService`, `cost_entry_versions`/`cost_schedule_versions` `seq` | `CostDomainTest`, `CostAndAllocationIntegrationTest` |
| 9 | `CUSTOM_PERCENT` allocation sums to `100.00%`; `LargestRemainder` guarantees zero-paisa drift | `CostAllocator`, `LargestRemainder`, `DiscountAllocator`, `AllocationService` | `CostDomainTest`, `CostAndAllocationIntegrationTest`, `SalePricingAndDiscountDomainTest` |
| 10 | Cashier discount limit, SHA-256 single-use 5-min approval token & 5-try PIN lockout | `DiscountLimitPolicy`, `ApprovalPinPolicy`, `ApprovalTokenRules`, `ApprovalService`, `ux_approval_tokens_hash` | `SalePricingAndDiscountDomainTest`, `ApprovalAndSessionDomainTest`, `ApprovalIntegrationTest`, `PosGroup3DiscountsIntegrationTest` |
| 11 | Configurable time windows (`payments.verification_overdue_hours=24`, `pos.return_window_days=30`, `LoginAttemptCleanupJob=24h`; transfers have no time expiry) | `SettingKey`, `OrderPaymentInsightRules`, `ReturnRules`, `LoginAttemptCleanupJob` | `ActionCenterIntegrationTest`, `ReturnAndInspectionIntegrationTest`, `SecuritySweepIntegrationTest` |
| 12 | At most one `OPEN` cash session per cashier; closed sessions are immutable | `CashSessionService`, `CashSessionReconciler`, `ux_cash_sessions_one_open_per_cashier`, `trg_cash_sessions_protect` | `CashSessionIntegrationTest`, `ApprovalAndSessionDomainTest`, `PosGroup6SessionAuditDenyIntegrationTest` |
| 13 | At most one active `MANAGER` per `BRANCH`; warehouses accept `STAFF` only | `AssignmentRules`, `AssignmentService`, `ux_location_assignments_active_manager` (`V2`) | `AssignmentRulesTest`, `UserAssignmentIntegrationTest` |
| 14 | At most one `OWNER` account; race-safe bootstrap & owner protection | `OwnerBootstrapService`, `UserService`, `PermissionResolver`, `ux_app_users_single_owner` (`V2`) | `OwnerBootstrapIntegrationTest`, `PermissionResolverTest`, `AuthAndScopingIntegrationTest` |
| 15 | Full 13–19 digit payment card PANs (Luhn-checked) rejected before save or log | `PaymentRules.looksLikeCardNumber`, `CardNumberGuard` | `PaymentRulesTest`, `SaleIntegrationTest`, `PaymentHardeningIntegrationTest` |
| 16 | Audit log secrets redacted (`[REDACTED]`) and audit rows immutable | `AuditEvent.Builder`, `AuditService`, `trg_audit_logs_append_only` | `AuditEventTest`, `SecretsNeverLeakIntegrationTest`, `AuditAppendOnlyIntegrationTest` |
| 17 | `Idempotency-Key` safe replay and `409 IDEMPOTENCY_CONFLICT` on mismatched payload | `SaleService`, `ReturnService`, `ReceivingService`, `SupplierLedgerService`, `ShipmentBookingService`, unique idempotency indexes | `SaleIntegrationTest`, `OrderIntakeIntegrationTest`, `ShipmentBookingIntegrationTest`, `ProcurementConcurrencyAndInvariantsIntegrationTest` |
| 18 | Lock-free 3-Tx courier booking; prepayment + BD phone gate + parallel booking block | `ReadyForShipmentGuard`, `CodAmountPolicy`, `ShipmentBookingService`, `ux_courier_booking_attempts_open` (`V9`) | `ShippingBookingDomainTest`, `ShipmentBookingIntegrationTest`, `ShipmentBookingFailureIntegrationTest` |
| 19 | PO over-receipt tolerance, variance note, and receive-only purchase-money hiding | `ReceivingRules`, `ReceivingService`, `ProcurementVisibility` | `ReceivingDomainTest`, `ReceivingAndQuickPurchaseIntegrationTest`, `ProcurementHardeningIntegrationTest` |
| 20 | Single-level PO approval (`procurement.require_po_approval`) with creator self-approval block | `PoApprovalPolicy`, `PurchaseOrderService` | `PurchaseOrderDomainTest`, `PurchaseOrderIntegrationTest` |
| 21 | Unique challan per supplier; `OWNER`-only one-time opening balance on empty ledger; advance note | `OpeningBalanceRules`, `SupplierPaymentRules`, `ux_goods_receipts_supplier_challan`, `ux_supplier_ledger_opening_balance` | `SupplierLedgerDomainTest`, `SupplierLedgerIntegrationTest`, `ReceivingAndQuickPurchaseIntegrationTest` |
| 22 | Supplier/variant/location deactivation integrity guards (balance, open POs, open transfers, assignments) | `SupplierService`, `OpenTransferVariantGuard`, `OpenPurchaseOrderVariantGuard`, `LocationDeactivationGuard` impls | `SupplierIntegrationTest`, `CatalogIntegrationTest`, `TransferLifecycleIntegrationTest` |
| 23 | Reserved `MQ-` barcode prefix ban & mandatory primary barcode for active variants | `BarcodeRules`, `CatalogRules`, `ck_variant_barcodes_no_reserved_prefix`, `ux_variant_barcodes_one_primary` | `BarcodeRulesTest`, `CatalogIntegrationTest` |
| 24 | Transfers move stock on dispatch/receive only; in-transit derived without reservation | `TransferTransitions`, `TransferLine`, `TransferService`, `ck_stock_transfers_different_locations` | `TransferDomainTest`, `TransferLifecycleIntegrationTest` |
| 25 | Non-overlapping active promotions per `(variant, channel, location, window)` | `PromotionConflictDetector`, `PromotionResolver`, `PromotionService` | `PromotionDomainTest`, `PromotionIntegrationTest` |
| 26 | `DENY`-wins RBAC resolution, non-conflicting overrides, out-of-scope `404` vs missing permission `403` | `PermissionResolver`, `AccessContext`, `UserService`, `ux_user_permission_overrides` (`V13`) | `PermissionResolverTest`, `UserOverridesIntegrationTest`, `AuthAndScopingIntegrationTest` |
| 27 | Cost, COGS, margin, and salary keys completely omitted (`@JsonInclude(NON_NULL)`) without permission | `CatalogService`, `FinanceVisibility`, `ProcurementVisibility`, DTO annotations | `PosHardeningIntegrationTest`, `OrderHardeningIntegrationTest`, `ProcurementHardeningIntegrationTest`, `Phase8HardeningIntegrationTest` |
| 28 | Refund cap against net verified paid & four-eyes refund/payment verification separation | `OrderPaymentPosition`, `RefundRules`, `RefundApprovalPolicy`, `VerificationPolicy` | `RefundAndCodDomainTest`, `PaymentAndVerificationDomainTest`, `RefundsIntegrationTest`, `OrderPaymentsIntegrationTest` |
| 29 | Default-deny `/api/v1/**`, CSRF protection, isolated HMAC `/integration/v1/**` (60/min rate limit, 1 MB cap) | `SecurityConfiguration`, `IntegrationAuthFilter`, `IntegrationRejectionFilter`, `IntegrationRateLimiter`, `RequestSizeLimitFilter` | `PublicEndpointPolicyTest`, `IntegrationSecurityTest`, `CsrfAfterLoginIntegrationTest`, `SecuritySweepIntegrationTest` |
| 30 | Re-routing confirmed online order fulfillment location atomically moves `reserved` in deterministic lock order | `OrderStaffService.changeFulfillmentLocation`, `InventoryService.release`/`reserve` | `OnlineBranchFulfillmentIntegrationTest` |

---

## 11. Workflows in Words

1. **Stock Transfer:**
   1. Staff at a branch or warehouse creates a `REQUESTED` transfer naming source location, destination location, and line quantities (`inventory_balances` unchanged).
   2. Authorized staff (`TRANSFER_APPROVE`) approves or rejects the request (`REQUESTED -> APPROVED` or `REJECTED`; `APPROVED` can still be `CANCELLED`).
   3. Source staff (`TRANSFER_DISPATCH`) dispatches the transfer, calling `InventoryService.remove` (`MovementType.TRANSFER_OUT`) at source; stock moves from source `on_hand` into derived `in_transit`.
   4. Destination staff (`TRANSFER_RECEIVE`) records received units (full or partial), calling `InventoryService.receive` (`MovementType.TRANSFER_IN`) at destination (`DISPATCHED -> PARTIALLY_RECEIVED` or `RECEIVED`); unresolved shortages can be closed via `CLOSED_WITH_SHORTAGE`.

2. **POS Sale and Return:**
   1. Cashier with an active `OPEN` drawer session (`CashSession`) scans barcodes (`MQ-` prohibited on SKUs, `GET /catalog/lookup`) to assemble items.
   2. On checkout (`POST /api/v1/pos/sales` with `Idempotency-Key`), the server looks up catalog prices, active `POS` promotions, product/global tax, and variant cost snapshots, applies manual discounts (verifying any single-use manager `ApprovalToken` if over cashier limit), validates single-method payment & unique `BKASH`/`NAGAD` TrxID, deducts `on_hand` via `MovementType.POS_SALE`, and stores immutable `Sale`, `SaleLine[]`, `SalePayment`, and receipt `MQ-YYYY-NNNNNN`.
   3. On a return (`POST /api/v1/pos/sales/{id}/returns`), `ReturnRules` validates return window (`pos.return_window_days`, overridable by `POS_DISCOUNT_APPROVE`) and remaining returnable quantity, issues refund math via `LargestRemainder`, and handles each line's `ReturnDisposition`: `RESTOCK` (`MovementType.POS_RETURN`, +`on_hand`), `INSPECTION` (`in_inspection` +1, `quantityDelta = 0`), or `WRITTEN_OFF` (no stock restoration). Inspection units are later resolved via `InspectionService` (`RESTORE` -> `on_hand` +1; `WRITE_OFF` -> shrinkage movement).

3. **Online Order to Delivery (Including Refused Path):**
   1. Storefront submits HMAC-signed `POST /integration/v1/orders` (or staff submits `/api/v1/orders/manual`), deduplicated via `integration_inbox`, creating a `PENDING_CONFIRMATION` order contributing a derived soft hold.
   2. Staff calls customer (`FOLLOW_UP` if call expects callback), optionally verifies/records advance payments (`PaymentDecision.VERIFIED`/`REJECTED`), and confirms the order (`CONFIRMED`), atomically locking and incrementing `inventory_balances.reserved` at the chosen fulfillment location (or declining/cancelling cleanly). Confirmed orders without active shipments can still switch fulfillment branch atomically (`PUT /fulfillment-location`).
   3. Staff marks the order `READY_TO_SHIP` (`ReadyForShipmentGuard` enforces settled advance payment and valid BD phone) and books a Pathao/Steadfast parcel (`POST /shipments`) using the 3-Tx pattern (no DB lock across HTTP call; server calculates COD via `CodAmountPolicy`).
   4. Courier polling (`ShipmentStatusPoller`) or manual refresh updates `ShipmentEvent`. On pickup/transit, `InventoryService.fulfillReservation` deducts both `on_hand` and `reserved` (`ONLINE_SHIPMENT`) and moves the order to `SHIPPED`.
   5. **Delivered path:** Courier `DELIVERED` closes the order (`DELIVERED`), records delivery charge recognition, and auto-creates a `cod_collections` (`AUTO_DELIVERY`) row if COD > 0 (later reconciled via `courier_settlements`).
   6. **Refused path:** Courier `DELIVERY_FAILED` / `RETURNING` moves the order to `REFUSED`; warehouse receives returning parcel lines (`receive-return` or `close-return-short` into inspection/restock/write-off), transitioning the parcel to `RETURNED_TO_SENDER` and order to `RETURNED`, making verified prepayments eligible for refund (`refund_requests` -> `APPROVED` -> `PAID`).

4. **Supplier Purchase and Receipt:**
   1. Authorized staff creates a `DRAFT` purchase order selecting supplier, destination location, lines, and unit costs (optionally sharing `tel:` / `wa.me` link messages).
   2. If `procurement.require_po_approval=true`, a non-creator approver (`PO_APPROVE` or `OWNER`) approves (`DRAFT -> APPROVED`) and optionally marks `SENT`.
   3. On physical arrival (`POST /purchase-orders/{id}/receipts` or one-step `POST /purchase-orders/quick`), `ReceivingService` validates challan uniqueness, line tolerance (`procurement.over_receipt_tolerance_percent`), and price variance notes (`procurement.price_variance_percent`), persists immutable `GoodsReceipt` + lines, adds stock (`MovementType.PURCHASE_RECEIPT`), appends `VariantCostHistory` (`PURCHASE`) if cost changed, posts a `PURCHASE` debt entry to `supplier_ledger_entries`, and transitions PO to `PARTIALLY_RECEIVED` or `RECEIVED` (or `CLOSED_SHORT`).
   4. Finance staff/owner pays supplier bills (`supplier_ledger_entries` `PAYMENT` / `ADJUSTMENT_CREDIT`), aged FIFO in `0–30`, `31–60`, and `61+` day buckets.

5. **Month-End Costs and Profit:**
   1. Branch managers/finance staff enter monthly variable costs (`cost_entry_versions`) and the owner enters branch/central fixed costs and ongoing monthly cost schedules (`cost_schedule_versions`) plus optional central allocation rules (`allocation_rule_versions`: `BY_SALES`, `EQUAL`, or 100.00% `CUSTOM_PERCENT` via `LargestRemainder`). Edits to prior months or >50% changes require an audit note.
   2. Finance services query pre-aggregated SQL facts (`FinanceFactRepository` across `sales`, `orders`, `stock_movements`, `cod_collections`, `courier_settlements`) using frozen `unit_cost_snapshot` COGS (`ORDER_SHIPPED` backfill + live `SaleLine`/`OrderLine` snapshots).
   3. `EffectiveCostResolver` + `CostProrator` compute daily-prorated monthly branch fixed/variable costs + allocated central overhead over `[from, to]`.
   4. `ProfitCalculator` produces P&L (`Gross sales - Returns - Discounts = Net sales - COGS = Gross profit + Delivery income - Operating costs - Courier fees - Shrinkage = Operating profit`), branch rankings (`BranchRanker`), product profitability (`ProductProfitRow`), `StockValuation` / `ReturnOnStock`, CSV exports (`profit.csv`, `products.csv`), and live Action Center alerts across 15 rules.

---

## 12. Feature List by Phase (`137` Total Commits on `main`)

*(Counted from `git log --reverse --format="%ad | %h | %s"` on `G:\Merqo`, `2026-11-20` to `2026-12-07`.)*

| Phase | Commit Date Range | Commits | Major Features Delivered |
| --- | --- | --- | --- |
| **Prompt 0 (Foundation)** | `2026-11-20` | 3 | Monorepo layout, Spring Boot 4.1.3 skeleton, `Money`, `BusinessTime`, `V1`, React/Vite shell, Pages `/api` proxy, `Dockerfile`, `render.yaml`, core docs. |
| **Prompt 1 (Auth & Access)** | `2026-11-22` | 1 | `V2`–`V3` RBAC (`Permission`, templates, overrides, assignments, delegations), `OwnerBootstrapService`, JDBC sessions, CSRF, locations, settings, append-only `audit_logs`. |
| **Phase 2 & Track 1/2 UI** | `2026-11-24` – `2026-11-26` | 18 | `V4`–`V5` catalog, barcodes, promotions, `InventoryBalance`, `stock_movements`, counts, adjustments, transfers; design system, Phase 1–2 screens, `Receipt` SVG Code 128 preview, early POS UI screens (`ui/pos-screens`). |
| **Phase 3 (POS & Track 3 UI)** | `2026-11-27` | 15 | `V6` cash sessions, reconciliation, approval PIN/SHA-256 tokens, POS sales/returns/reprints/inspections, POS demo data, Approval PIN & Inspections frontend wiring, Overview placeholder. |
| **Phase 3B (POS Hardening & CSRF)** | `2026-11-27` | 9 | Repeatable `run-tests.bat`, CSRF cookie fix across proxy, full POS integration test closure (Groups 1–6: TrxID locks, discount caps, branch scoping, cost privacy). |
| **Phase 4 (Online Orders & Integrations)** | `2026-11-28` | 12 | `V7` HMAC website webhook (`/integration/v1/*`), AES-GCM integration keys, soft holds, confirmation/call logs, manual orders, customer phone risk, `DemoConsolePage`. |
| **Phase 5 (Payments, Refunds & COD)** | `2026-11-28` | 9 | `V8` append-only `order_payments`/`payment_decisions`, TrxID advisory lock, `PaymentVerifierRegistry` (`manual`/`mock`/`live` stub), four-eyes refunds, COD collections & courier settlements, native SQL CTE history. |
| **Phase 6 (Shipping & Returns)** | `2026-11-29` – `2026-12-01` | 16 | `V9`–`V11` Pathao & Steadfast adapters + Mock courier, lock-free 3-Tx booking, polling/refresh/override tracking, auto-COD, partial delivery resolution, return-to-origin inspection, 80mm/A4 packing slips. |
| **Phase 7 (Suppliers & Procurement)** | `2026-12-01` – `2026-12-04` | 15 | `V12` suppliers, category/product links, PO drafts/single approval, `wa.me`/`tel:` links, goods receiving & tolerance/variance checks, `supplier_ledger_entries`, FIFO aging, Who Supplies This search, restock suggestions, quick purchase. |
| **Phase 7B (Fix Pass)** | `2026-12-04` | 11 | `V13`–`V16` Zod form alignment, override dedupe, branch-manager replacement, shared sidebar fixes, Categories/Brands pages, supplier-aware PO search, online branch fulfillment, Settings tabs, removal of unused AI scope. |
| **Phase 7C (Mobile & Cleanup)** | `2026-12-05` | 1 | Responsive mobile navigation drawer, scroll lock, mobile table/button polish, branding consistency, repository cleanup. |
| **Phase 8 (Costs, Profit & Action Center)** | `2026-12-05` – `2026-12-06` | 13 | `V17` cost snapshots, monthly cost entries/schedules, central allocation rules, capital ledger, SQL fact queries, P&L / Branch / Product / Staff / Stock / Debts / Investment reports, CSV exports, 15-rule Action Center, live dashboard. |
| **Phase 8B (Branding & 2nd Deploy)** | `2026-12-06` | 4 | Privacy fix removing `businessName` from public `/auth/status`, `businessName` on `/auth/me`, second-deployment support & `GO_LIVE.md`. |
| **Phase 9-lite (Hardening & Fresh Start)** | `2026-12-07` | 5 | Strict CSP & security headers sweep, 1 MB request & Jackson depth caps, Hikari free-tier recovery tests, zero-data empty states, `start-fresh`/`smoke-fresh` baseline, transfer lifecycle fix. |
| **Phase 10 (Help Center & Definitions Removal)** | `2026-12-07` | 5 | Removal of `DefinitionsPage` & `GET /reports/definitions`, `NoResourceFoundException` -> `404`, lazy-loaded `/about/*` Help Center (45 topics, 67 glossary terms, 32 FAQs, 7 tours, 103 error entries, 5 SVG diagrams, search), contextual `?` & inline hints, `_headers` merge, `HealthController` retry fix. |

---

## 13. Known Limits and Code-vs-Docs Discrepancies

### Honest Technical Limits (from `docs/ASSUMPTIONS.md`, `SETUP.md`, `DEPLOY.md`, and code)
1. **Mock External Adapters; Live Adapters Unverified Against Real Accounts:** Production shipping defaults to `COURIER_MODE=mock`, payment verification defaults to `PAYMENT_MODE=manual`, and website webhook defaults to `WEBSITE_MODE=mock`. `PathaoAdapter` and `SteadfastAdapter` were tested with JDK `HttpClient` mocks (`LiveCourierAdaptersTest`) and `BkashPaymentVerifier` is a fail-fast `live` stub (`VERIFIER_UNAVAILABLE`); no live third-party courier/payment credentials or thermal hardware were exercised (`A18`, `A45`).
2. **Manual Payment & Settlement Verification:** Without live gateway callbacks, `order_payments` verification (`manual` mode) and `courier_settlements` depend on staff entry, enforced internally via optional separate-verifier and four-eyes refund approval policies (`A45`, `A48`).
3. **Single-Tenant Deployment Model:** One Merqo deployment (`database + backend + frontend`) serves one business (`A15`, `ux_app_users_single_owner` enforces a single `OWNER` per database; a separate business requires a separate deployment per `docs/GO_LIVE.md`).
4. **Free-Tier Hosting Limits:** Render free web instances sleep after ~15 minutes of inactivity (causing ~30–60s cold wakes handled by `ServerWakingUp`) and cap RAM at `512 MB`; Supabase free PostgreSQL caps storage at `500 MB` and requires the Session Pooler (`5432`) for Hikari (`maximum-pool-size=5`, `A11`, `A17`, `A71`).
5. **No Automated Messaging (Email / SMS / WhatsApp Dispatch) or Scheduled Digests:** Supplier messages build pre-filled `tel:` and `wa.me` links (capped under `1,800` chars) only; Merqo sends zero automated SMS, WhatsApp messages, or emails (`A58`, `A67`).
6. **Polling-Only Courier Sync (No Inbound Courier Webhooks):** Shipment statuses update only via `ShipmentStatusPoller` (`shipping.status_poll_minutes`), manual refresh (30s cooldown), or staff override (`A50`).
7. **No Customer-Initiated Post-Delivery Online Returns:** Return-to-origin handling (`ShipmentReturnService`) covers courier `REFUSED` and unresolved `PARTIAL_DELIVERED` parcels; completed `DELIVERED` online orders have no post-delivery return flow (`A51`).
8. **Latest-Cost Accounting & No API Back-Dating:** Inventory valuations, COGS snapshots, and `ReturnOnStock` use latest recorded purchase/manual cost rather than FIFO/LIFO tax lots (weighted-average appears only as a procurement comparison stat); live API operations use `BusinessTime` (`Asia/Dhaka`) and prohibit back-dating (`A23`, `A52`, `A53`, `A65`).
9. **Rules-Based Action Center Only:** All 15 alerts derive dynamically on read from live thresholds with no persistent dismiss/snooze, forecasting, or external ML/AI modules (`V15`, `A67`).
10. **Other Fixed Scope Decisions:** Whole-number stock quantities (`A22`), unbuilt optional screens excluded from Phase 9 (`A73`: setup screen, checklist, bulk owner export, hardware check — initial owner setup uses `INITIAL_OWNER_*` env vars), `1 MB` payload & multipart caps (`A70`), `'unsafe-inline'` retained only in `style-src` CSP (`A69`).

### Code-vs-Docs Discrepancies Observed
- **`ACTION_CENTER_VIEW` on Frontend Route Gate:** `frontend/src/App.tsx` (line 132) and `AppShell.tsx` (line 192) include `'ACTION_CENTER_VIEW'` in the multi-permission `OR` list for `/action-center`, whereas backend `com.merqo.access.Permission` (`58` entries) has no `ACTION_CENTER_VIEW` constant (`ActionCenterController` checks `DASHBOARD_VIEW`, `FINANCE_REPORT_VIEW`, `COST_VIEW`, `INVENTORY_VIEW`, `ORDER_VIEW`, `PAYMENT_VIEW`, `SHIPMENT_VIEW`, `SUPPLIER_VIEW`, or `OWNER`).
- **Stale `56` vs Actual `58` Count in `docs/HELP_CENTER.md`:** `docs/HELP_CENTER.md` line 13 mentions `"56-code permission labels"`, while both `Permission.java` and `frontend/src/help/permissions.ts` contain **58** permissions.
- **Removed `/reports/definitions` Still Listed in Older Scripts/Docs:** `docs/PERMISSIONS.md` and `scripts/smoke-fresh.ps1` still reference `/api/v1/reports/definitions`, which was removed in Phase 10 Slice A (`DefinitionsPage` removed, `GET /api/v1/reports/definitions` now returns `404`).
- **Module Subpackage Description vs Code (`docs/ARCHITECTURE.md`):** `docs/ARCHITECTURE.md` describes standard `dto/`/`mapper/`/`exception/` folders per module, whereas only Phase 6 (`shipping`) and Phase 8 (`finance`) split subpackages (`controller`/`api`, `service`, `domain`, `persistence`), Phase 7 uses `domain` + `persistence`, and Phases 1–5 keep classes flat in `<module>`.
- **Missing Startup/Memory Measurement Artifact (`docs/ARCHITECTURE.md`):** `docs/ARCHITECTURE.md` line 578 cites a Prompt 0 hand-back report for measured startup time and memory numbers that is not present in the repository (`UNVERIFIED`).
- **`JAVA_GUIDE.md` Ignored per Project Rules:** Retained untouched as viva documentation was cancelled.

---

## 14. Screenshot Shot List (`25` Captures for Manual Student Capture at `1280px` Width)

Recommended target directory: `docs/report-assets/screenshots/` (capture desktop viewport `1280px` wide; seed demo database with `DEMO_MODE=true`).

| # | Suggested Filename | Route | Demo Account (Username) | What to Capture / Show |
| --- | --- | --- | --- | --- |
| 1 | `01-login.png` | `/login` | *(signed out)* | Merqo brand login form, demo quick-sign-in panel (`6` demo buttons), `"How Merqo works"` link, zero private business name leakage. |
| 2 | `02-help-center.png` | `/about` | *(signed out or `owner`)* | Built-in Help Center home: search bar, role quick-start chips, `6` area cards, Glossary/FAQ/Tours/Print links. |
| 3 | `03-dashboard-owner.png` | `/` | `owner` | Owner Overview KPI cards (`Net sales`, `Gross profit`, `Operating profit`, `Cash received`), period comparison, branch comparison table, Action Center summary. |
| 4 | `04-dashboard-manager.png` | `/` | `demo.manager.dm` | Branch-scoped dashboard limited to `DM` (Dhanmondi) and `MP` (Mirpur), demonstrating `UT`/`WH` data isolation. |
| 5 | `05-products-variants.png` | `/catalog/products` | `owner` | Product list with category/brand filters, active variants count, SKU, selling price, and purchase cost column. |
| 6 | `06-product-detail-barcode.png` | `/catalog/products/:id` | `owner` | Single product detail page displaying variants, primary/alternate barcode chips, price/cost history, and attribute combinations. |
| 7 | `07-promotions.png` | `/promotions` | `owner` | Active `POS`/`ONLINE`/`BOTH` promotions list and modal/form with Channel scope inline help hint (`?` / `"Learn more"`). |
| 8 | `08-inventory-stock.png` | `/inventory` | `owner` (or `demo.warehouse`) | Stock table across locations showing `On hand`, `Reserved`, `Available`, `In inspection`, reorder point policies, and movement history/adjustment trigger. |
| 9 | `09-transfers.png` | `/transfers` | `demo.warehouse` | Inter-location stock transfers list (`WH -> DM`/`MP`/`UT`) with `REQUESTED`/`APPROVED`/`DISPATCHED`/`RECEIVED` badges. |
| 10 | `10-transfer-detail.png` | `/transfers/:id` | `demo.warehouse` | Single stock transfer timeline, source/destination quantities (`requested`, `dispatched`, `received`, `shortage`), and action buttons. |
| 11 | `11-pos-cart.png` | `/pos` | `demo.cashier` | Keyboard-first POS register at `DM`: open cash session badge, focused barcode scan input, populated cart lines, discount controls, payment selector (`CASH`/`BKASH`/`NAGAD`/`CARD`). |
| 12 | `12-pos-receipt.png` | `/pos/sales` (or `/dev/receipt-preview`) | `demo.cashier` | Completed POS sale / reprint receipt view showing `MQ-YYYY-NNNNNN`, Code 128 barcode SVG, promotion & manual discount lines, and Print button. |
| 13 | `13-online-orders.png` | `/orders` | `demo.orders` | Online & manual orders queue filtered by status (`PENDING_CONFIRMATION`, `CONFIRMED`, `READY_TO_SHIP`, `SHIPPED`, `DELIVERED`) with channel & payment badges. |
| 14 | `14-order-detail-calls.png` | `/orders/:id` | `demo.orders` | Online order detail page showing customer phone risk badge, call-attempt log (`OrderCallLog`), line availability by branch, and confirm/fulfillment branch selector. |
| 15 | `15-payment-verify.png` | `/payments?tab=pending` | `demo.orders` (or `owner`) | Pending online payments verification queue with TrxID reference (`BKASH`/`NAGAD`), Verify/Reject controls, and provider check action. |
| 16 | `16-shipping-timeline.png` | `/shipping?tab=in_transit` (plus open order shipment drawer) | `demo.orders` | Shipping workspace (`Ready to ship`, `In transit`, `Delivered`, `Returns`, `Exceptions`) and shipment event timeline with consignment/tracking ID and courier refresh. |
| 17 | `17-cod-settlements.png` | `/payments?tab=cod` | `owner` | COD & courier settlements tab showing collected-vs-unsettled courier balance, `"Suggest from delivered parcels"`, fees total, and net settlement calculation. |
| 18 | `18-supplier-search.png` | `/suppliers/search` | `owner` | `"Who supplies this?"` variant-to-supplier comparison table displaying preferred supplier flag, price-rise indicator, and last/min/avg purchase unit costs. |
| 19 | `19-po-receiving.png` | `/purchase-orders/:id/receive` | `demo.warehouse` (and once as `owner` for cost contrast) | Goods receiving screen showing ordered vs received quantities, challan field, scan-to-line input; capture `demo.warehouse` to show purchase cost columns omitted for `PO_RECEIVE`-only role. |
| 20 | `20-costs-grid.png` | `/costs` | `owner` | Monthly editable costs grid showing branch (`DM`/`MP`/`UT`/`WH`) and `CENTRAL` rows across `FIXED`/`VARIABLE` categories, effective schedule mode, and what-if preview impact. |
| 21 | `21-cost-allocation.png` | `/costs/allocation` | `owner` | Central overhead allocation rules (`BY_SALES`, `EQUAL`, `CUSTOM_PERCENT` 100.00% split validation) and computed branch share preview. |
| 22 | `22-reports-pnl.png` | `/reports` (`Profit & Loss` tab) | `owner` | Full P&L waterfall statement (`Gross sales` through `Operating profit`), date range picker, comparison toggle, and `profit.csv` export button. |
| 23 | `23-reports-branches.png` | `/reports` (`Branches` tab) | `owner` | Branch & Warehouse profitability comparison table showing per-location sales, COGS, allocated central overhead, operating profit, margin %, and Return on Stock (`RoS`). |
| 24 | `24-action-center.png` | `/action-center` | `owner` | Live Action Center feed grouped by `HIGH` / `MEDIUM` / `LOW` severity across the 15 operational and financial rules with direct drill-down links. |
| 25 | `25-people-audit.png` | `/users` and `/audit` (take both or `/users/:id` permissions view) | `owner` | People & access management (`/users` showing `OWNER`, `MANAGER`, `STAFF`, templates, overrides, branch assignments) plus `/audit` immutable JSON-diff event filter view. |
