# Merqo

**Omnichannel retail operations, inventory control, and profit intelligence platform.**

Merqo unifies in-store Point of Sale (POS), online order verification, warehouse-to-branch stock transfers, courier dispatch, supplier procurement, and operating profit analytics into a single multi-location system. Designed around strict location-scoped access control, concurrency-safe PostgreSQL inventory locking, and append-only financial ledgers, it supports a central warehouse and multiple retail branches from one deployable stack.

![Java 21](https://img.shields.io/badge/Java-21%20LTS-007396?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot 4.1.3](https://img.shields.io/badge/Spring%20Boot-4.1.3-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![React 19.3](https://img.shields.io/badge/React-19.3.1-61DAFB?style=flat-square&logo=react&logoColor=black)
![TypeScript 5.9](https://img.shields.io/badge/TypeScript-5.9.3-3178C6?style=flat-square&logo=typescript&logoColor=white)
![PostgreSQL 17](https://img.shields.io/badge/PostgreSQL-17-4169E1?style=flat-square&logo=postgresql&logoColor=white)
![Flyway 12.4](https://img.shields.io/badge/Flyway-12.4.0-CC0200?style=flat-square&logo=flyway&logoColor=white)

> **Demo Deployment:** [https://merqo.pages.dev](https://merqo.pages.dev) (configured in [`DEPLOY.md`](DEPLOY.md) and [`scripts/check-live.ps1`](scripts/check-live.ps1) with `DEMO_MODE=true`; free-tier backend instances sleep after 15 minutes of inactivity and auto-wake on request).

---

## Table of Contents

- [Overview](#overview)
- [Key Features](#key-features)
- [Technology Stack](#technology-stack)
- [System Architecture](#system-architecture)
- [Project Structure](#project-structure)
- [Getting Started](#getting-started)
- [Environment Variables](#environment-variables)
- [Usage & Demo Mode](#usage--demo-mode)
- [API Documentation](#api-documentation)
- [Database Design](#database-design)
- [Security](#security)
- [Testing & Verification](#testing--verification)
- [Deployment](#deployment)
- [Documentation Index](#documentation-index)
- [Contributing](#contributing)
- [License](#license)

---

## Overview

Multi-branch retailers often split counter sales, webshop orders, courier tracking, supplier payables, and monthly expense tracking across disconnected spreadsheets and tools. Merqo consolidates those workflows into a single **modular monolith** backed by PostgreSQL so stock, cash, receivables, and cost-of-goods-sold (COGS) stay synchronized across every channel.

### Core Engineering Principles

- **Server-enforced scoping and cost privacy:** Every endpoint resolves permissions and assigned locations from the server-side session (`AccessContext`). Records outside a caller's assigned branches return `404 NOT_FOUND` to avoid leaking existence, while restricted financial fields (unit costs, margins, valuations, salaries) are omitted entirely from JSON payloads (`@JsonInclude(NON_NULL)`) rather than serialized as `0`.
- **Deterministic money and business-day semantics:** Monetary arithmetic uses `BigDecimal` (scale `2`, `RoundingMode.HALF_UP`) via [`Money`](backend/src/main/java/com/merqo/common/money/Money.java). Timestamps are persisted in UTC (`TIMESTAMPTZ`), while business-day cutoffs, receipts, and financial reports evaluate against `Asia/Dhaka` via [`BusinessTime`](backend/src/main/java/com/merqo/common/time/BusinessTime.java).
- **Append-only operational and financial ledgers:** Critical historical tables—including stock movements, price/cost histories, POS sales and returns, order status/call logs, payments, refunds, COD settlements, shipments, goods receipts, supplier ledger entries, cost versions, and audit logs—are protected against `UPDATE` and `DELETE` by the PostgreSQL trigger `merqo_reject_append_only_mutation()`.
- **Real PostgreSQL concurrency guarantees:** Row-level stock reservations (`SELECT ... FOR UPDATE`), deterministic `(locationId, variantId)` lock ordering, and transaction-scoped advisory locks (`pg_advisory_xact_lock`) prevent overselling and duplicate mobile-wallet transaction IDs under concurrent requests. Integration tests run exclusively against real PostgreSQL (`merqo_test`), never H2.

### Intended Users

| Role | Scope | Primary Responsibilities |
| --- | --- | --- |
| **Owner** | Global (all locations) | Business settings, location lifecycle, manager appointments, permission templates, pricing, fixed/central costs, capital ledger, company-wide P&L |
| **Branch Manager** | Assigned branches only | Branch POS oversight, approval PIN overrides, branch promotions, transfer requests/receiving, staff delegation, branch-level variable costs and reports |
| **Cashier** | Assigned branch | Opening/closing cash drawer sessions, barcode counter checkout, reprints, and within-window POS returns |
| **Online Order Staff** | Warehouse / online desk | Confirming webshop or manual orders, customer call logging, payment verification, courier booking, return-to-origin handling |
| **Warehouse Staff** | Warehouse | Stock counts, stock adjustments, transfer dispatch, purchase order goods receiving (without purchase-cost visibility) |
| **Finance Staff** | Assigned scope / global | Advance payment verification, COD courier settlement reconciliation, supplier payments, payables aging, and P&L reporting |

---

## Key Features

### Access Control, Multi-Location & Audit
- **58 fine-grained permissions** across 9 domains (`com.merqo.access.Permission`), distinguishing global (`G`), location-scoped (`L`), owner-only (`O`), and delegable (`D`) capabilities.
- **7 seeded role templates** (`CASHIER`, `ONLINE_ORDER_STAFF`, `INVENTORY_STAFF`, `WAREHOUSE_STAFF`, `FINANCE_STAFF`, `MANAGER`, `CUSTOM`), per-user `ALLOW`/`DENY` overrides (with duplicate/conflict validation), and bounded manager delegation lists (`DelegationPolicy`).
- **One-manager-per-branch invariant** enforced in both Java (`AssignmentRules`) and PostgreSQL (`ux_location_assignments_active_manager`).
- **31 typed runtime business settings** (`SettingKey`) controlling tax rate/inclusivity, receipt paper width (`58mm`/`80mm`), reorder defaults, online stock sourcing, verification rules, and alert thresholds, plus an append-only audit trail covering **135 audit actions**.

### Catalog, Pricing & Promotions
- **Hierarchical taxonomy & SKUs:** Depth-2 categories, brands, products, sellable variants, multi-barcode mapping, and immutable price/cost history tables.
- **Bulk CSV import:** Two-phase `/import/validate` and `/import/commit` workflow with downloadable templates and validation feedback.
- **Server-side pricing & promotions:** Deterministic `PriceCalculator` and `TaxPolicy` domain services paired with channel-scoped (`POS` / `ONLINE`) and location-scoped promotions with automatic overlap/conflict detection (`PromotionConflictDetector`).

### Inventory, Stock Counts & Transfers
- **Multi-pool stock tracking:** Separates `on_hand`, `reserved`, and `inspection` balances per `(location, variant)` with per-variant reorder policies.
- **Stock counts & adjustments:** Count lifecycle (`DRAFT` → `SUBMITTED` → `APPLIED` / `CANCELLED`) and variance calculations, plus stock adjustments that automatically flag entries exceeding `threshold.unusual_adjustment_value`.
- **Warehouse-to-branch transfers:** Strict state-machine transitions (`REQUESTED` → `APPROVED` → `DISPATCHED` → `PARTIALLY_RECEIVED` / `RECEIVED` / `REJECTED` / `CANCELLED` / `CLOSED_WITH_SHORTAGE`).

### Point of Sale (POS) & Returns
- **Hardware-free or USB-HID barcode scanning:** Keyboard-emulated barcode scan input (`ScanInput`) resolving live server prices, active `POS` promotions, tax, and branch stock.
- **Cash drawer reconciliation:** One open cash session per cashier enforced by a partial unique index, with expected-cash reconciliation and immutable closed sessions.
- **Manager PIN approvals:** BCrypt-hashed 4–8 digit approval PINs with 5-attempt / 15-minute lockouts and 5-minute single-use approval tokens for over-limit discounts and expired return overrides.
- **Idempotent checkout & thermal receipts:** Per-cashier idempotency keys, single-method payment rules (`CASH`, `CARD`, `BKASH`, `NAGAD`) with PAN rejection and cross-channel TrxID uniqueness, formatted 58mm/80mm print/PDF receipts (`MQ-<year>-<6 digits>`), watermarked reprints, partial/full returns, and post-return inspection (`RESTOCK` / `WRITE_OFF`).

### Online Orders, Website Integration & Couriers
- **HMAC-SHA256 storefront integration (`/integration/v1/**`):** Dedicated stateless API for external websites with AES-GCM encrypted client secrets, replay-window validation, PostgreSQL-backed rate limiting (`60 req/min`), idempotent order intake (`integration_inbox`), BD phone normalization, price-mismatch flagging, and real-time online availability queries.
- **Multi-location fulfillment routing:** Supports warehouse-only (`DESK_ONLY`) or multi-location (`ALL_FLAGGED` via `sells_online`) stock sourcing, derived soft holds on unconfirmed orders, atomic hard stock reservation on confirmation, and re-routing prior to shipment.
- **Customer refusal-risk intelligence:** Derived customer delivery/refusal history (`NEW`, `OK`, `WATCH`, `HIGH`) and mandatory call-outcome logging.
- **Pathao & Steadfast courier adapters:** Pluggable `COURIER_MODE` (`mock` or `live`) using JDK `HttpClient` without holding database locks across outbound HTTP calls, automated background polling (`pg_try_advisory_lock`), rate-limited manual refreshes, auto-COD creation on delivery, and full/partial return-to-origin processing.

### Payments, Refunds & COD Settlement
- **Verification modes (`PAYMENT_MODE`):** Supports `manual` verification against bank/wallet statements and `mock` provider simulation (while failing fast on startup if unimplemented `live` mode is set).
- **Cross-channel TrxID uniqueness:** Advisory-locked deduplication across both POS `sale_payments` and online `order_payments` (`BKASH`/`NAGAD`).
- **Refund & COD ledgers:** Two-step refund request/approval/payout workflow (enforcing `payments.require_separate_verifier` / dual-control separation) and courier COD collection + settlement reconciliation with `OVER`/`SHORT` variance notes.

### Procurement & Supplier Ledger
- **Supplier catalog & price intelligence:** Supplier profiles, category mappings, variant-to-supplier links with agreed unit costs, and historical purchase-price trends.
- **Purchase orders & scan-to-receive:** Full PO lifecycle (`DRAFT` → `APPROVED` → `SENT` → `PARTIALLY_RECEIVED` → `RECEIVED` / `CLOSED_SHORT`), WhatsApp `wa.me` / `tel:` supplier message builder, quick purchase flow, restock suggestions, and barcode/SKU receiving (`GoodsReceipt`) that updates stock and cost history atomically.
- **Payables & ledger:** Derived supplier balances, FIFO payables aging buckets, supplier payments, debit/credit adjustments, and owner-gated opening balances.

### Operating Costs, Profit Reporting & Action Center
- **Versioned monthly costs & schedules:** Immutable `cost_entry_versions` and `cost_schedule_versions` with `Asia/Dhaka` day-overlap proration, `what-if` operating profit preview, central cost allocation (`EQUAL`, `BY_SALES`, `CUSTOM_PERCENT`), and an owner-only capital ledger.
- **O(1)-query analytical reports:** SQL-aggregated Overview, P&L, Branch Ranking, Products, Staff, Stock Valuation, Debts, Investment, and Orders Performance reports—plus formula-injection-safe CSV exports (`profit.csv`, `products.csv`).
- **15-rule Action Center:** Strategy-pattern `InsightRule` engine generating scoped, severity-ranked operational and financial alerts (`RESTOCK_NOW`, `DEAD_STOCK`, `MARGIN_DROPPING`, `SUPPLIER_PRICE_RISE`, `WEAK_BRANCH`, `ORDER_FOLLOW_UP`, `HIGH_REFUSAL_RISK`, `COD_GAP`, `UNUSUAL_ADJUSTMENT`, `PAYMENT_OVERDUE`, `SHIPPING_EXCEPTION`, `REFUND_DUE`, `SUPPLIER_OVERDUE`, `PO_AWAITING_APPROVAL`, `BELOW_COST_PRICE`).

### Built-in Help Center (`/about/*`)
- Lazy-loaded, zero-dependency TypeScript/React documentation center (`~52 KB` gzipped chunk) accessible both signed-in and signed-out (`"How Merqo works"` on `/login`) without making API calls.
- Includes **36 topics**, **67 glossary terms**, **32 FAQs**, **7 guided tours**, **6 role paths**, **103 error-code explanations**, **5 accessible inline SVG diagrams**, contextual `?` header buttons, inline field hints, and deterministic client-side search with typo tolerance.

---

## Technology Stack

| Layer | Technologies & Pinned Versions |
| --- | --- |
| **Backend** | Java 21 (Temurin LTS), Spring Boot 4.1.3 (Spring Framework 7.0.11), Spring WebMVC, Spring Security, Spring Data JPA, Spring Session JDBC, Spring Validation, Spring Actuator, Jackson, springdoc-openapi 3.2.0 |
| **Frontend** | React 19.3.1, TypeScript 5.9.3, Vite 8.3.8, Tailwind CSS 4.3.5, React Router 7.18.6, TanStack Query 5.108.2, Zod 4.x |
| **Database & Migrations** | PostgreSQL 17 (local & test; Supabase Session Pooler in hosted environments), Flyway 12.4.0 (`flyway-database-postgresql`), PostgreSQL JDBC 42.7.14, HikariCP |
| **Edge Proxy & Hosting** | Cloudflare Pages + Pages Functions (`functions/api/[[path]].ts`), Render (Dockerized multi-stage build on `eclipse-temurin:21-jre-alpine`), Maven 3.9.9 Wrapper (`mvnw`) |
| **Testing & Code Quality** | JUnit 6.0.3 (via Spring Boot 4.1.3), Mockito 5.23.0, Spring Security Test, Vitest 5.1.1, jsdom 31.0.1, React Testing Library 16.3.3, Spotless 3.0.0 (`google-java-format` 1.28.0 AOSP), ESLint 10.15.0, Prettier 3.10.1 |

---

## System Architecture

Merqo is structured as a **modular monolith** backed by a single PostgreSQL database and served to browsers through a same-origin edge proxy.

### Request & Deployment Topology

```mermaid
flowchart LR
    Browser["Browser SPA (React 19 + TypeScript)"] -->|"/api/v1/* (Same-Origin Cookie + CSRF)"| Edge["Cloudflare Pages / Vite Dev Proxy"]
    Edge -->|"Forwards /api/*; strips spoofed forwarded headers"| Backend["Spring Boot 4.1.3 (Java 21, 512 MB Container)"]
    Storefront["External Webshop / Simulator"] -->|"/integration/v1/* (HMAC-SHA256)"| Backend
    Backend -->|"JDBC + HikariCP (Max 5 Pool)"| DB["PostgreSQL 17 (Flyway V1-V17, 81 Tables)"]
    Backend <-->|"JDK HttpClient (Lock-Free)"| Couriers["Pathao / Steadfast Adapters (Mock or Live)"]
```

### Key Architectural Mechanisms

1. **Same-Origin Cookie Boundary (`frontend/functions/api/[[path]].ts`):**
   Because the frontend (`*.pages.dev`) and backend (`*.onrender.com`) live on separate domains, Cloudflare Pages Functions proxy `/api/*` requests to `BACKEND_ORIGIN`. This keeps `MERQO_SESSION` and `XSRF-TOKEN` first-party cookies (compatible with strict third-party cookie blocking in modern browsers), drops client-supplied `X-Forwarded-*` headers in favor of `CF-Connecting-IP`, enforces `Cache-Control: no-store`, and maps `502`/`503`/`504` gateway responses to structured RFC 7807 `BACKEND_UNAVAILABLE` payloads that trigger the frontend's auto-retrying waking screen.
2. **Modular Monolith Boundaries (`com.merqo.*`):**
   19 domain packages encapsulate their own controllers, services, domain rules, and persistence repositories. Modules communicate through service interfaces and Spring application events—never by calling another module's repository directly.
3. **Pure-Java Domain Cores:**
   Business math and state machines (`PriceCalculator`, `PromotionResolver`, `TransferTransitions`, `SaleCalculator`, `ProfitCalculator`, `CostAllocator`, `CostProrator`, and Action Center policies) live in framework-free domain classes so rules are unit-tested independently of Spring or PostgreSQL.
4. **Dual Security Filter Chains:**
   `@Order(1)` handles `/integration/v1/**` statelessly with HMAC-SHA256 verification and rejects browser session cookies; `@Order(2)` handles `/api/v1/**` with PostgreSQL-backed HTTP sessions (`spring_session`) and CSRF tokens while rejecting HMAC integration headers.
5. **512 MB Memory Profile (`Dockerfile` & `application.yml`):**
   Configured with `-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k -XX:+ExitOnOutOfMemoryError`, Java 21 virtual threads (`spring.threads.virtual.enabled=true`), and a capped Hikari pool (`maximum-pool-size=5`) tuned for free-tier containers and Supabase connection limits.

---

## Project Structure

```text
merqo/
├── backend/
│   ├── mvnw / mvnw.cmd                  # Maven Wrapper (Maven 3.9.9)
│   ├── pom.xml                          # Pinned dependencies & Spotless AOSP config
│   └── src/
│       ├── main/java/com/merqo/
│       │   ├── MerqoApplication.java
│       │   ├── access/                  # Permissions (58), templates, delegations, assignments
│       │   ├── audit/                   # Append-only audit log (135 actions)
│       │   ├── auth/                    # Login, sessions, owner bootstrap, approval PINs
│       │   ├── catalog/                 # Categories, brands, products, variants, barcodes, CSV import
│       │   ├── common/                  # Money, BusinessTime, RFC 7807 errors, security & web filters
│       │   ├── demo/                    # Idempotent demo seeders & simulator endpoints
│       │   ├── finance/                 # Costs, schedules, allocation, capital, reports, Action Center
│       │   ├── integration/             # Storefront HMAC auth, rate limiter, order/stock intake
│       │   ├── inventory/               # Stock balances, movements, adjustments, counts, inspections
│       │   ├── location/                # Warehouse & branch lifecycle, online fulfillment flags
│       │   ├── orders/                  # Order desk, call logs, soft holds, confirmation, risk scoring
│       │   ├── payments/                # Order payments, verifiers, refunds, COD collections & settlements
│       │   ├── pos/                     # Cash sessions, barcode sales, discount approvals, receipts, returns
│       │   ├── procurement/             # Suppliers, POs, goods receipts, supplier ledger & aging
│       │   ├── promotion/               # Channel/location discounts & conflict detection
│       │   ├── settings/                # 31 typed runtime business settings
│       │   ├── shipping/                # Pathao/Steadfast/Mock adapters, booking, polling, returns
│       │   ├── transfer/                # Warehouse-to-branch stock transfers & state machine
│       │   └── user/                    # User accounts, password policy, login throttling
│       ├── main/resources/
│       │   ├── application*.yml         # Base, dev, test, and prod profiles
│       │   └── db/migration/            # Flyway SQL migrations (V1 through V17)
│       └── test/java/com/merqo/         # 120 unit & real-PostgreSQL integration test classes
├── frontend/
│   ├── package.json                     # React 19, Vite 8, Tailwind 4, Vitest 5
│   ├── vite.config.ts / vitest.config.ts
│   ├── functions/api/[[path]].ts        # Cloudflare Pages same-origin /api/* proxy
│   ├── public/                          # _headers (CSP/security), _routes.json, static assets
│   └── src/
│       ├── api/                         # Fetch client, auth, domain API wrappers, TypeScript models
│       ├── components/                  # AppShell, ScanInput, receipts, shipping/payment cards, help hints
│       ├── help/                        # Help center catalog, search engine, route map, permissions metadata
│       ├── pages/                       # 53 route targets across POS, Orders, Catalog, Procurement, Finance, Help
│       ├── session/                     # SessionProvider, RequireSession guards
│       └── test/                        # Vitest setup & 32 UI/proxy test files
├── docs/                                # Architecture, permissions, couriers, integration API, go-live guides
├── scripts/                             # Windows .bat & PowerShell setup, test, smoke, backup & probe scripts
├── tools/                               # Website order HMAC simulator (.mjs / .ps1) & benchmark utilities
├── Dockerfile                           # Multi-stage JDK 21 build & JRE 21 Alpine runtime
├── render.yaml                          # Render web service Blueprint
├── .env.example                         # Documented environment variables template
├── SETUP.md                             # Detailed Windows 11 setup guide
└── DEPLOY.md                            # Hosted deployment guide (Supabase + Render + Cloudflare Pages)
```

---

## Getting Started

### Prerequisites

| Tool | Required Version | Notes |
| --- | --- | --- |
| **JDK** | Java 21 LTS (Temurin) | Required by compiler level and Spotless `google-java-format`; verify `java -version` shows `21.x` |
| **PostgreSQL** | 17 or newer | Local service on port `5432` with `psql` in `PATH` (or `PGBIN` set) |
| **Node.js** | 20 LTS or newer | Tested with Node.js `24.18.0 LTS` and `npm 11.16.0` |
| **Git** | Any current version | — |

### 1. Clone and Configure Environment

```powershell
git clone https://github.com/truck-kun0-beep/merqo.git merqo
cd merqo
copy .env.example .env
```

Edit `.env` and set at least `DB_PASSWORD` to match your local PostgreSQL password (and `INTEGRATION_SECRET_KEY` if testing integration clients).

### 2. Provision Local Databases

Run the database setup script to create `merqo` (development) and `merqo_test` (integration tests):

```bat
scripts\setup-db.bat
```

### 3. Start the Application

#### Option A: Demo Mode (`DEMO_MODE=true`, default in `.env.example`)

```bat
scripts\start-all.bat
```

This builds the backend if needed, starts Spring Boot (`dev` profile) on port `8080`, and launches the Vite dev server on port `5173` with `/api` proxied to `http://localhost:8080`.

Stop both processes with:

```bat
scripts\stop-all.bat
```

#### Option B: Fresh Empty Database Mode (`DEMO_MODE=false`)

To verify a clean first-run store without demo data, use the isolated `merqo_fresh` database script:

```bat
scripts\start-fresh.bat
```

Then start the frontend (`cd frontend && npm run dev`) and sign in with the temporary owner credentials printed by the script (`owner` / `a-long-local-test-password-1`, forced password change on first login). Clean up with `scripts\stop-fresh.bat`.

#### Option C: Manual Backend & Frontend Commands

```powershell
# Terminal 1 — Backend (from repo root)
cd backend
.\mvnw.cmd -B spring-boot:run -Dspring-boot.run.profiles=dev

# Terminal 2 — Frontend (from repo root)
cd frontend
npm install
npm run dev
```

### 4. Production Build Commands

```powershell
# Backend executable JAR
cd backend
.\mvnw.cmd -B -DskipTests package

# Frontend static bundle (outputs to frontend/dist)
cd frontend
npm run build
```

### Local Development Endpoints

| URL | Purpose |
| --- | --- |
| `http://localhost:5173` | React SPA (proxies `/api/*` to backend) |
| `http://localhost:5173/about` | Built-in Help Center (accessible signed-in or signed-out) |
| `http://localhost:8080/api/v1/health` | Application & database health JSON |
| `http://localhost:8080/api/v1/health/ping` | Lightweight liveness ping |
| `http://localhost:8080/swagger-ui.html` | Interactive Swagger / OpenAPI UI |
| `http://localhost:8080/v3/api-docs` | OpenAPI 3 JSON specification |
| `http://localhost:8080/actuator/health` | Spring Boot Actuator health endpoint |

---

## Environment Variables

All runtime configuration is injected via environment variables (see [`.env.example`](.env.example) and [`application.yml`](backend/src/main/resources/application.yml)). Never commit `.env` or real credentials.

### Application & Mode Flags

| Variable | Description | Example / Default |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Active Spring profile (`dev`, `test`, `prod`) | `dev` (or `prod` on Render) |
| `DEMO_MODE` | Enables demo seeders, one-click demo accounts, and simulator endpoints | `false` (`true` in `.env.example` / `dev` profile) |
| `COURIER_MODE` | Courier adapter mode: `mock` or `live` | `mock` |
| `PAYMENT_MODE` | Payment verifier mode: `manual`, `mock`, or `live` (reserved; fails fast on startup) | `manual` (`mock` in demo) |
| `WEBSITE_MODE` | Website order source mode: `mock` or `generic` | `mock` |

### Database & Connection Pool

| Variable | Description | Example / Default |
| --- | --- | --- |
| `DATABASE_URL` | PostgreSQL JDBC URL (use Supabase Session Pooler `:5432` in hosted prod) | `jdbc:postgresql://localhost:5432/merqo` |
| `DB_USER` | Database username | `postgres` |
| `DB_PASSWORD` | Database password | `postgres` *(replace locally/prod)* |
| `DB_SCHEMA` | Target PostgreSQL schema | `public` |
| `DB_POOL_MAX_SIZE` | HikariCP max pool size (and `DB_POOL_MIN_IDLE`, timeout overrides) | `5` |
| `TEST_DATABASE_URL` | JDBC URL used by the `test` profile | `jdbc:postgresql://localhost:5432/merqo_test` |
| `TEST_DB_USER` | Test database username | `postgres` |
| `TEST_DB_PASSWORD` | Test database password | `postgres` |

### Server, CORS & Sessions

| Variable | Description | Example / Default |
| --- | --- | --- |
| `PORT` | HTTP server port (injected automatically by Render) | `8080` |
| `PUBLIC_ORIGIN` | Fallback allowed origin when `CORS_ORIGINS` is unset | `http://localhost:5173` |
| `CORS_ORIGINS` | Comma-separated allowed browser origins | `http://localhost:5173,http://localhost:4173` |
| `SESSION_COOKIE_NAME` | Host-only session cookie name | `MERQO_SESSION` |
| `SESSION_IDLE_TIMEOUT_MINUTES` | Session inactivity timeout in minutes | `480` |
| `SESSION_ABSOLUTE_TIMEOUT_MINUTES` | Hard maximum session lifetime in minutes | `720` |
| `SESSION_SECURE_COOKIE` | Sets `Secure` cookie flag (`true` by default in `prod` profile) | `false` (`true` in `prod`) |
| `MERQO_LOG_LEVEL` | Log level for `com.merqo` | `INFO` (`DEBUG` in `dev` profile) |

### Security, Bootstrap & External Integrations

| Variable | Description | Example / Default |
| --- | --- | --- |
| `INTEGRATION_SECRET_KEY` | 32+ char AES-GCM master key for encrypting storefront API secrets | `CHANGE_ME_STRONG_INTEGRATION_MASTER_KEY` |
| `INITIAL_OWNER_USERNAME` | Initial owner username when `DEMO_MODE=false` | `owner` |
| `INITIAL_OWNER_EMAIL` | Optional initial owner email when `DEMO_MODE=false` | *(empty)* |
| `INITIAL_OWNER_PASSWORD` | Temporary initial owner password (`>= 10` chars; forced reset on first login) | `CHANGE_ME_STRONG_PASSWORD` |
| `RESET_OWNER_PASSWORD_ON_START` | One-off owner password reset flag (`true` / `false`); remove after reset | `false` |
| `PATHAO_BASE_URL`, `PATHAO_CLIENT_ID`, `PATHAO_CLIENT_SECRET`, `PATHAO_USERNAME`, `PATHAO_PASSWORD`, `PATHAO_STORE_ID` | Pathao `/aladdin/api/v1` credentials when `COURIER_MODE=live` | *(empty in mock)* |
| `STEADFAST_BASE_URL`, `STEADFAST_API_KEY`, `STEADFAST_SECRET_KEY` | Steadfast `/api/v1` credentials when `COURIER_MODE=live` | *(empty in mock)* |

### Frontend & Cloudflare Pages Proxy

| Variable | Description | Example / Default |
| --- | --- | --- |
| `BACKEND_ORIGIN` | Bare `https://` origin read by `frontend/functions/api/[[path]].ts` (falls back to `API_BASE_URL` or `https://merqo.onrender.com`) | `https://your-backend.onrender.com` |
| `VITE_API_PROXY_TARGET` | Local Vite dev proxy target for `/api/*` | `http://localhost:8080` |
| `VITE_PORT` / `VITE_PREVIEW_PORT` | Local Vite dev and preview server ports | `5173` / `4173` |

---

## Usage & Demo Mode

### Seeded Demo Accounts (`DEMO_MODE=true`)

When `DEMO_MODE=true`, `DemoSeeder` idempotently populates locations, accounts, catalog items, stock, promotions, transfers, POS history, online orders, payments, shipments, suppliers, purchase orders, and 60-day finance history on startup.

Demo accounts carry unusable random password hashes and authenticate exclusively via the one-click `/api/v1/demo/login` endpoint (which returns `404` when `DEMO_MODE=false`):

| Demo Key | Role / Template | Assigned Scope |
| --- | --- | --- |
| `owner` | `OWNER` (all permissions) | Global (Warehouse + all branches) |
| `manager-dm` | `MANAGER` (with delegation list) | Dhanmondi (`DM`) and Mirpur (`MP`) only |
| `manager-ut` | `MANAGER` (with delegation list) | Uttara (`UT`) only |
| `cashier` | `CASHIER` (`max_discount_percent = 5`) | Dhanmondi (`DM`) |
| `orders` | `ONLINE_ORDER_STAFF` | Main Warehouse (`WH`) |
| `warehouse` | `WAREHOUSE_STAFF` | Main Warehouse (`WH`) |

> **Demo Approval PIN:** In `DEMO_MODE=true`, the seeded manager override PIN for testing over-limit POS discounts is `1234` (documented in [`SETUP.md`](SETUP.md)).

### Testing POS & Storefront Webhooks Without Hardware

- **POS Counter Checkout:** Sign in as `cashier`, open `/pos`, type a seeded barcode (e.g., `890TE100BLK01`, `890TE100WHT01`, or `890HO200M01`) into the scan box, press `Enter`, and print receipts to PDF using your browser's print dialog.
- **External Website Orders:** Submit HMAC-signed test orders to `/integration/v1/orders` using the included simulators:

```powershell
# PowerShell simulator
tools\website-simulator\send-order.ps1 -Sku TE-100-BLK -UnitPrice 750.00 -Replay

# Node.js simulator
node tools/website-simulator/send-order.mjs --sku TE-100-BLK --price 750.00 --replay
```

---

## API Documentation

Merqo exposes **248 REST endpoints across 39 controllers**, split across two strictly isolated security surfaces:

1. **Staff & Operations API (`/api/v1/**`):** Session-authenticated (`MERQO_SESSION` cookie + `X-XSRF-TOKEN` CSRF header). OpenAPI documentation is served at `/swagger-ui.html` and `/v3/api-docs`.
2. **External Storefront Integration API (`/integration/v1/**`):** Stateless HMAC-SHA256 authenticated for external e-commerce platforms. See [`docs/INTEGRATION_API.md`](docs/INTEGRATION_API.md) for signing recipes and payload schemas.

### Integration API (`/integration/v1/**`)

Every request must carry `X-Merqo-Key`, `X-Merqo-Timestamp` (UTC epoch seconds, `±300s` replay window by default), and `X-Merqo-Signature` (`HMAC_SHA256(secret, timestamp + "." + rawBody)`).

| Method | Endpoint | Purpose |
| --- | --- | --- |
| `POST` | `/integration/v1/orders` | Idempotently submit an online order (`externalOrderId` key), normalize BD phones, compare online pricing, and record advance claims |
| `GET` | `/integration/v1/orders/{externalOrderId}` | Query order status and timestamps scoped to the calling integration client |
| `GET` | `/integration/v1/stock?sku=...` | Query sellable online stock (`max(0, onHand - reserved - softHolds - safetyStock)`) |

<details>
<summary><strong>Staff & Operations API Endpoints by Module (36 Controllers under /api/v1)</strong></summary>

| Module | Base Path(s) | Key Endpoints & Capabilities |
| --- | --- | --- |
| **Health** | `/api/v1/health` | `GET /`, `GET /ping` (public liveness & single-retry DB check) |
| **Auth & Demo** | `/api/v1/auth`, `/api/v1/demo` | `GET /auth/status`, `POST /auth/login`, `POST /auth/logout`, `GET /auth/me`, `POST /auth/change-password`, `PUT /auth/approval-pin`, `GET /demo/accounts`, `POST /demo/login`, `GET /demo/simulator-info`, `POST /demo/simulate-*` |
| **Users & Access** | `/api/v1/users`, `/api/v1/permissions`, `/api/v1/permission-templates`, `/api/v1/assignments` | User CRUD/activation/password reset, template & override assignment, effective permission resolution, manager delegations, location assignments (`POST /assignments`, `POST /assignments/{id}/end`) |
| **Locations & Settings & Audit** | `/api/v1/locations`, `/api/v1/settings`, `/api/v1/audit-logs` | Warehouse/branch CRUD, `online-fulfillment` & `sells-online` toggles, typed settings `GET`/`PUT`, filtered append-only audit log query |
| **Catalog & Promotions** | `/api/v1/catalog`, `/api/v1/promotions` | Categories, brands, products, variants, price/cost updates, multi-barcode CRUD, `GET /lookup`, `GET /variants/{id}/price-preview`, CSV `POST /import/validate` & `/import/commit`, promotion CRUD/end/toggle |
| **Inventory & Transfers** | `/api/v1/inventory`, `/api/v1/inventory/inspections`, `/api/v1/transfers` | Stock balances/totals, movement ledger, adjustments, reorder policies, stock counts (`submit`/`apply`/`cancel`), return inspection resolution, transfer lifecycle (`approve`/`reject`/`dispatch`/`receive`/`close`/`cancel`) |
| **Point of Sale (POS)** | `/api/v1/pos/sessions`, `/api/v1/pos/approvals`, `/api/v1/pos/sales` | Open/current/summary/close cash sessions, manager approval PIN token issuance, idempotent sale creation, sales history/lookup, receipts & reprints, partial/full sale returns |
| **Online Orders & Customers** | `/api/v1/orders`, `/api/v1/customers` | Manual order creation, order list/counts/availability, call logs, customer edits, `confirm`/`decline`/`cancel`, `PUT /{id}/fulfillment-location`, `ready`/`unready`, shipment booking, customer delivery-risk history |
| **Payments, Refunds & COD** | `/api/v1/orders/{id}/payments`, `/api/v1/payments`, `/api/v1/refunds`, `/api/v1/cod` | Record/verify/check order payments, pending verification queue, unified POS/online payment history & summary, refund request/approve/reject/pay, COD collection & courier settlement reconciliation |
| **Shipping & Couriers** | `/api/v1/shipments`, `/api/v1/shipping` | Shipment listing, refresh, status override, partial-return & return-to-origin receipt/short-closure, courier credential probe, Pathao city/zone/area directory & cache refresh, shipping summary & exceptions |
| **Procurement & Suppliers** | `/api/v1/suppliers`, `/api/v1/purchase-orders`, `/api/v1/goods-receipts`, `/api/v1/procurement` | Supplier CRUD, category/variant links, purchase orders (`approve`/`mark-sent`/`cancel`/`close-short`/`receipts`/`quick`), WhatsApp message preview, restock suggestions, payables aging & supplier ledger |
| **Integrations Admin** | `/api/v1/integration/clients` | Owner-only integration API client key creation, secret rotation, enable/disable |
| **Finance, Costs & Action Center** | `/api/v1/costs`, `/api/v1/costs/allocation`, `/api/v1/capital`, `/api/v1/reports`, `/api/v1/action-center` | Cost categories/grid/schedules/history/preview, allocation rules & split preview, owner capital ledger, 9 JSON report endpoints + 2 CSV exports (`profit.csv`, `products.csv`), 15-rule Action Center feed |

</details>

---

## Database Design

Flyway owns the PostgreSQL schema (`spring.jpa.hibernate.ddl-auto=validate`) across **17 sequential migrations** ([`V1`–`V17`](backend/src/main/resources/db/migration)), defining **81 application tables** plus `flyway_schema_history`.

### Schema Summary

| Domain Group | Tables | Key Highlights |
| --- | --- | --- |
| **System, Session & Audit** | 6 | `settings`, `locations`, `app_users`, `audit_logs`, `spring_session`, `spring_session_attributes` |
| **Access Control & Auth** | 7 | `permission_templates`, `template_permissions`, `user_templates`, `user_permission_overrides`, `location_assignments`, `manager_delegations`, `login_attempts` |
| **Catalog & Promotions** | 10 | `categories`, `brands`, `products`, `product_variants`, `variant_barcodes`, `variant_price_history`, `variant_cost_history`, `promotions`, `promotion_variants`, `promotion_locations` |
| **Inventory & Transfers** | 10 | `inventory_balances`, `inventory_policies`, `stock_movements`, `stock_adjustments`, `stock_adjustment_lines`, `stock_counts`, `stock_count_lines`, `stock_transfers`, `stock_transfer_items`, `transfer_status_history` |
| **POS, Sessions & Returns** | 9 | `pin_attempts`, `cash_sessions`, `approval_tokens`, `sales`, `sale_lines`, `sale_payments`, `sale_returns`, `sale_return_lines`, `receipt_reprints` |
| **Online Orders & Integrations** | 8 | `integration_clients`, `integration_rate_attempts`, `customers`, `orders`, `order_lines`, `order_status_history`, `order_call_logs`, `integration_inbox` |
| **Payments, Refunds & COD** | 8 | `order_payments`, `payment_decisions`, `refund_requests`, `refund_events`, `cod_collections`, `courier_settlements`, `courier_settlement_lines`, `mock_provider_transactions` |
| **Shipping & Returns** | 8 | `courier_locations`, `shipments`, `shipment_events`, `courier_booking_attempts`, `shipment_return_receipts`, `shipment_return_closures`, `mock_courier_state`, `shipment_partial_returns` |
| **Procurement** | 9 | `suppliers`, `supplier_categories`, `supplier_variants`, `purchase_orders`, `purchase_order_lines`, `purchase_order_status_history`, `goods_receipts`, `goods_receipt_lines`, `supplier_ledger_entries` |
| **Finance, Allocation & Capital** | 6 | `cost_categories`, `cost_entry_versions`, `cost_schedule_versions`, `allocation_rule_versions`, `allocation_rule_shares`, `capital_entries` |

### Core Entity Relationships

```mermaid
erDiagram
    locations ||--o{ location_assignments : "assigns"
    app_users ||--o{ location_assignments : "works at"
    locations ||--o{ inventory_balances : "holds stock"
    product_variants ||--o{ inventory_balances : "tracked in"
    products ||--o{ product_variants : "has variants"

    locations ||--o{ cash_sessions : "hosts"
    app_users ||--o{ cash_sessions : "operates"
    cash_sessions ||--o{ sales : "records"
    sales ||--o{ sale_lines : "contains"
    product_variants ||--o{ sale_lines : "sold in"

    locations ||--o{ orders : "originates / fulfills"
    customers ||--o{ orders : "places"
    orders ||--o{ order_lines : "contains"
    product_variants ||--o{ order_lines : "ordered in"
    orders ||--o{ order_payments : "paid via"
    orders ||--o{ shipments : "dispatched via"

    suppliers ||--o{ purchase_orders : "receives"
    locations ||--o{ purchase_orders : "destined for"
    purchase_orders ||--o{ goods_receipts : "fulfilled by"
    suppliers ||--o{ supplier_ledger_entries : "accounted in"

    cost_categories ||--o{ cost_entry_versions : "classifies"
    locations ||--o{ cost_entry_versions : "incurs"
```

---

## Security

Implemented controls verified in [`SecurityConfiguration`](backend/src/main/java/com/merqo/common/config/SecurityConfiguration.java), [`_headers`](frontend/public/_headers), and integration security tests:

- **Default-deny endpoint policy:** Every `/api/v1/**` route requires authentication except six explicit `PUBLIC_ENDPOINTS` (`/api/v1/health`, `/api/v1/health/ping`, `/api/v1/auth/status`, `/api/v1/auth/login`, `/api/v1/demo/accounts`, `/api/v1/demo/login`), enforced continuously by `PublicEndpointPolicyTest`.
- **PostgreSQL-backed sessions & live permission evaluation:** `MERQO_SESSION` cookies (`HttpOnly`, `SameSite=Lax`, `Secure` in `prod`) store only the session reference in `spring_session` (`480` min idle / `720` min absolute timeout). Roles, templates, overrides, and assignments are re-evaluated on every request so revocations apply immediately.
- **CSRF protection:** Double-submit `XSRF-TOKEN` cookie and `X-XSRF-TOKEN` header validation on state-changing `/api/v1/**` requests (`403 CSRF_TOKEN_INVALID`).
- **Password, PIN & rate-limit persistence:** BCrypt (`cost 10`) hashes for passwords and approval PINs; persistent PostgreSQL-backed login throttling (`login_attempts`), PIN lockouts (`pin_attempts`), and integration rate limiting (`integration_rate_attempts`, 60 req/min).
- **Encryption & secret hygiene:** Storefront integration secrets are encrypted at rest with AES-GCM (`INTEGRATION_SECRET_KEY`) and returned in plaintext only once upon creation or rotation. Courier credentials and secrets live strictly in environment variables and are excluded from audit logs and responses.
- **Input, parser & header hardening:** Enforces `1 MB` JSON body caps (`RequestSizeLimitFilter`), `256 KB` integration body caps (`CachedBodyHttpServletRequest`), `1 MB` multipart limits, Jackson `StreamReadConstraints` (max depth `100`, max doc `1 MB`, max string `1 MB`), strict `Content-Security-Policy` / `X-Frame-Options: DENY` / `nosniff` headers, sanitized RFC 7807 `ProblemDetail` errors (never exposing stack traces or SQL), and CSV formula-injection neutralization (`CsvWriter`).

---

## Testing & Verification

Merqo's test suite includes **120 backend unit and integration test classes** (running against real PostgreSQL `merqo_test`) and **32 frontend Vitest test files** (UI, routing, Help Center integrity, and Cloudflare proxy tests).

### Full Suite (Backend + Frontend + Lint + Formatting)

```bat
scripts\run-tests.bat
```

This drops and recreates `merqo_test`, executes `mvnw.cmd -B clean verify` (unit tests, integration tests, and Spotless style checks), and runs `npm run test` and `npm run lint` in `frontend/`.

### Targeted Suites

```powershell
# Backend unit & PostgreSQL integration tests + Spotless check
cd backend
.\mvnw.cmd -B clean verify

# Auto-format Java sources (Google Java Format AOSP)
.\mvnw.cmd spotless:apply

# Frontend tests, typecheck, lint, formatting, and production build
cd frontend
npm run test
npm run typecheck
npm run lint
npm run format:check
npm run build
```

### Operational & Smoke Verification Scripts

| Script | Purpose |
| --- | --- |
| `scripts\smoke-fresh.ps1` | End-to-end verification against an empty `DEMO_MODE=false` database (`merqo_fresh`) |
| `scripts\smoke-local.ps1` | End-to-end local HTTP workflow verification across orders, payments, shipping, and procurement |
| `scripts\courier-probe.bat` | Read-only Pathao/Steadfast credential verification (`COURIER_MODE=live`) without booking parcels |
| `scripts\check-live.bat` | Read-only live deployment verification (security headers, `/about`, proxy cookies, CSRF, demo login) |

---

## Deployment

Merqo is configured for a zero-cost hosted topology using **Supabase**, **Render**, and **Cloudflare Pages** (detailed step-by-step instructions live in [`DEPLOY.md`](DEPLOY.md) and [`docs/GO_LIVE.md`](docs/GO_LIVE.md)):

| Component | Platform | Configuration |
| --- | --- | --- |
| **PostgreSQL Database** | Supabase (Free Tier) | Connect via **Session Pooler** (port `5432`) rather than Transaction Pooler (`6543`) so prepared statements and `SELECT ... FOR UPDATE` row locks function properly. |
| **Backend Service** | Render Web Service (Docker) | Built from [`Dockerfile`](Dockerfile) / [`render.yaml`](render.yaml) with `SPRING_PROFILES_ACTIVE=prod` and health check path `/api/v1/health/ping`. |
| **Frontend + `/api` Proxy** | Cloudflare Pages | Root directory `frontend`, build command `npm run build`, output directory `dist`. Set `BACKEND_ORIGIN` to the bare `https://` Render service origin so [`functions/api/[[path]].ts`](frontend/functions/api/%5B%5Bpath%5D%5D.ts) keeps auth cookies same-origin. |

### Production Checklist Summary

1. Provision a dedicated PostgreSQL database (`DEMO_MODE=false`) and generate a fresh 32+ character `INTEGRATION_SECRET_KEY`.
2. Set `INITIAL_OWNER_USERNAME` and a temporary `INITIAL_OWNER_PASSWORD` (`>= 10` characters), then remove `INITIAL_OWNER_PASSWORD` after completing the forced first-login password change.
3. Set `PAYMENT_MODE=manual` for real operations (do not set `PAYMENT_MODE=live` without implementing a live gateway verifier, as startup rejects it intentionally).
4. Set `PUBLIC_ORIGIN` and `CORS_ORIGINS` on the backend to your exact Cloudflare Pages origin, and configure `BACKEND_ORIGIN` on Cloudflare Pages.
5. Run periodic local backups using [`scripts/backup-db.bat`](scripts/backup-db.bat) and [`scripts/restore-db.bat`](scripts/restore-db.bat) (Supabase free tier does not include automated backups).

---

## Documentation Index

| Document | Contents |
| --- | --- |
| [`SETUP.md`](SETUP.md) | Step-by-step Windows 11 local setup, demo data, and hardware-free POS testing |
| [`DEPLOY.md`](DEPLOY.md) | Deployment walkthrough for GitHub, Supabase, Render, and Cloudflare Pages |
| [`docs/GO_LIVE.md`](docs/GO_LIVE.md) | Real-store production launch guide (`DEMO_MODE=false`), secrets, and recovery |
| [`docs/DEPLOY-CHECKLIST.md`](docs/DEPLOY-CHECKLIST.md) | Condensed deployment checklist |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | Module design, request flow, phase architecture, and dependency inventory |
| [`docs/PERMISSIONS.md`](docs/PERMISSIONS.md) | Complete 58-permission matrix, templates, delegation rules, and endpoint enforcement |
| [`docs/INTEGRATION_API.md`](docs/INTEGRATION_API.md) | External storefront `/integration/v1/**` HMAC-SHA256 specification and signing recipes |
| [`docs/COURIERS.md`](docs/COURIERS.md) | Pathao (`/aladdin/api/v1`) and Steadfast (`/api/v1`) API integration details and status maps |
| [`docs/HELP_CENTER.md`](docs/HELP_CENTER.md) | Built-in `/about/*` Help Center authoring rules and integrity checks |
| [`docs/ASSUMPTIONS.md`](docs/ASSUMPTIONS.md) | Domain and engineering assumptions |
| [`docs/DEFINITIONS.md`](docs/DEFINITIONS.md) | Financial and operational metric definitions |
| [`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md) | Common local setup, database, CORS, and deployment fixes |

---

## Contributing

1. **Fork and branch** from `main` using a descriptive branch name.
2. **Follow code formatting rules:**
   - Java code must pass Spotless (`google-java-format` AOSP style): run `cd backend && .\mvnw.cmd spotless:check` (or `spotless:apply`).
   - TypeScript/React code must pass `npm run lint`, `npm run typecheck`, and `npm run format:check` in `frontend/`.
3. **Never add new SQL schema changes to existing migrations:** create a new versioned Flyway migration (`V18__...sql`) and verify Hibernate validation (`ddl-auto=validate`) against real PostgreSQL.
4. **Update Help Center & tests when adding features:** if adding routes, permissions, or `ErrorCodes`, update `frontend/src/help/` and verify `HelpCenter.test.tsx` and `PublicEndpointPolicyTest` pass.
5. **Run the full verification suite** (`scripts\run-tests.bat`) before opening a pull request, and verify `git status` contains no `.env` files, secrets, or database dumps.

---

## License

Academic project. Not for commercial use. No separate `LICENSE` file is distributed in this repository.
