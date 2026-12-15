# ARCHITECTURE.md

**How Merqo is put together, and why.**

---

## 1. The big picture

Merqo is a **modular monolith**:

- one Spring Boot application,
- one PostgreSQL database,
- one React single page application,
- one Cloudflare Pages proxy so the browser sees a single origin.

There are no microservices, no message brokers and no caches. That is a
deliberate choice for a university project that has to be understandable in a
viva and deployable on free hosting.

```
┌─────────────────────────┐
│  Browser                │
│  (same origin only)     │
└───────────┬─────────────┘
            │ https://merqo.pages.dev/api/v1/...
┌───────────▼─────────────┐
│  Cloudflare Pages       │
│  functions/api/[[path]] │  ← the proxy
└───────────┬─────────────┘
            │ https://merqo.onrender.com/api/v1/...
┌───────────▼─────────────┐
│  Render free web svc    │
│  Spring Boot 4.1.3      │
│  (512 MB, sleeps        │
│   after 15 min idle)    │
└───────────┬─────────────┘
            │ JDBC (session mode pooler)
┌───────────▼─────────────┐
│  Supabase PostgreSQL    │
│  Flyway owns the schema │
└─────────────────────────┘
```

---

## 2. Package structure

```
com.merqo
├── MerqoApplication            entry point
├── auth                        login, sessions, first owner (Prompt 1)
├── user                        accounts, passwords, throttling (Prompt 1)
├── access                      permissions, templates, delegations (Prompt 1)
├── location                    warehouse, branches (Prompt 1)
├── settings                    the typed business settings (Prompt 1)
├── audit                       audit log (Prompt 1)
├── demo                        the demo seed (Prompt 1)
├── catalog                     products, variants, barcodes (Phase 2)
├── promotion                   the configurable discounts (Phase 2)
├── inventory                   stock, movements, adjustments (Phase 2)
├── transfers                   warehouse to branch transfers (Phase 2)
├── pos                         point of sale, scan to cart (Prompt 3)
├── orders                      online orders, calls, confirmations (Prompt 4)
├── customers                   customer history and risk (Prompt 4)
├── payments                    payments, refunds, COD (Prompt 5)
├── shipping                    Pathao and Steadfast (Prompt 6)
├── suppliers                   supplier ledger (Prompt 7)
├── procurement                 purchase orders, receiving (Prompt 7)
├── finance                     costs, allocation (Prompt 8)
├── analytics                   dashboards, action centre (Prompt 8)
├── tenancy                     multi-tenant context, RLS datasource, role guard, counters, provisioning (Phase 12)
├── integrations                website, courier and payment adapters
├── notifications               messages and links
└── common                      shared foundation (built in Prompt 0)
```

The packages that exist in the code today are the ones in bold in the table in
the README. A package is a flat folder of classes in this project: the inner
`controller/`, `service/`, `repository/` layout below is the target for the
business modules that come later. The modules that are already built keep their
classes in one folder, because each of them is small enough that the extra
folders would only hide the flow of a request.

Every business module uses the same inner layout:

```
<module>/
├── controller/   HTTP endpoints, no business logic
├── service/      business rules, transaction boundaries
├── repository/   the only place with SQL
├── domain/       entities, value objects, domain services
├── dto/          request and response records
├── mapper/       entity to DTO mapping
└── exception/    module specific failures
```

### The rules that keep it a modular monolith

1. **Controllers hold no business logic.** A controller reads the request, calls
   one service method and returns a DTO.
2. **Entities are never exposed.** The API answers with records from `dto`.
3. **Modules never touch another module's repository.** They call that module's
   service interface.
4. **Cross-module reactions use Spring application events.** For example, when
   a sale is confirmed, the inventory module listens for the event instead of
   the POS module calling the inventory repository.
5. **No raw SQL outside repositories.**
6. **Business values come from the `settings` table.** No name, address, phone,
   tax rate or threshold is a Java constant.

---

## 3. The common module (built in Prompt 0)

```
common/
├── money/
│   └── Money.java              value object, the only money arithmetic
├── time/
│   └── BusinessTime.java       UTC storage, Asia/Dhaka business days
├── error/
│   ├── BusinessException.java  abstract parent of every expected failure
│   ├── NotFoundException.java
│   ├── ConflictException.java
│   ├── PromotionConflictException.java  a conflict that names what it fights
│   ├── ValidationException.java
│   ├── ForbiddenException.java
│   ├── UnauthenticatedException.java
│   ├── ErrorCodes.java         every stable error code in one place
│   └── ProblemDetail.java      the RFC 7807 error shape
├── web/
│   ├── HealthController.java   /health and /health/ping
│   ├── GlobalExceptionHandler.java
│   ├── CorrelationIdFilter.java
│   ├── CorrelationIdFilterConfiguration.java
│   ├── CsrfTokenCookieFilter.java    the XSRF-TOKEN cookie
│   ├── ProblemAuthenticationEntryPoint.java
│   ├── ProblemAccessDeniedHandler.java
│   ├── ProblemResponseWriter.java
│   ├── PageRequest.java
│   └── PageResponse.java
└── config/
    ├── CommonConfiguration.java      the Clock bean
    ├── CorsConfigurationSetup.java    CORS from the environment
    ├── MerqoCorsProperties.java
    ├── MerqoModeProperties.java       DEMO_MODE, COURIER_MODE, ...
    ├── MerqoSessionProperties.java    cookie name, timeouts
    ├── SessionCookieConfiguration.java
    ├── OpenApiConfiguration.java
    ├── SecurityConfiguration.java
    └── WebConfiguration.java
```

### Why the common module exists

Every later module needs money, time, errors and a correlation id. Putting them
in one place means there is exactly one rounding rule and exactly one day
boundary in the whole system. That is also the part the instructor will ask
about, so it is written to be read.

### The modules built in Prompt 1

```
auth/      AuthController, OwnerBootstrapService, DemoService
user/      AppUser, AuthService, UserService, PasswordPolicy,
           LoginThrottlePolicy, SessionSecurityContextRepository,
           PasswordChangeRequiredFilter, CurrentUserService
access/    Permission, PermissionResolver, PermissionService,
           AccessContext, EffectivePermissions, DelegationPolicy,
           AssignmentService, the templates and the overrides
location/  Location, LocationService, LocationController
settings/  SettingKey, SettingService, SettingController
audit/     AuditEvent, AuditLog, AuditService, AuditLogController
demo/      DemoSeeder and the demo contributors
```

`access` is the module that decides **who may do what, and where**. It holds
no data of its own except the templates, the overrides and the delegations;
the accounts and the locations live in `user` and `location`. The services
never reach into another module's repository: they ask the module's service.

### The screens built in Prompt 1

```
frontend/src/
├── api/
│   ├── client.ts        the fetch wrapper, the CSRF header, the error shape
│   ├── auth.ts          sign in, sign out, the session, the demo accounts
│   ├── business.ts      one thin function per business endpoint
│   └── models.ts        the shapes of the answers, no behaviour
├── components/
│   └── AppShell.tsx     the navigation, only the links the permissions allow
├── pages/
│   ├── LoginPage.tsx              sign in, demo accounts, first owner setup
│   ├── ChangePasswordPage.tsx
│   ├── HomePage.tsx               the backend health
│   ├── LocationsPage.tsx          the branches and the warehouse
│   ├── UsersPage.tsx              the accounts
│   ├── UserDetailPage.tsx         templates, overrides, delegations, assignments
│   ├── PermissionTemplatesPage.tsx  the named sets of permissions
│   ├── AuditPage.tsx              the append only log
│   └── SettingsPage.tsx           the typed business values
└── session/
    ├── SessionProvider.tsx  the one place that asks "who am I?"
    └── RequireSession.tsx   the guard in front of every business screen
```

The frontend never decides what the caller may see. It asks the session once
and hides the links the caller cannot use, and the backend checks the
permission and the scope again on every request.

---

## 3a. The modules built in Phase 2

Phase 2 adds the catalogue, the pricing, the promotions, the inventory, the
stock counts and the transfers. They follow the same shape as the modules of
Phase 1: a controller reads the request, a service holds the rules, and the
repository is the only place with SQL.

### The catalog module

The **catalog** module owns what the shop sells: the category tree, the brands,
the products, the sellable variants, their barcodes, their selling prices and
their costs. It owns the tables `categories`, `brands`, `products`,
`product_variants`, `variant_barcodes`, `variant_price_history` and
`variant_cost_history`. The service is `CatalogService`; the pricing is a
second service, `CatalogPricingService`, which assembles the numbers of a
priced line, and the CSV import is a third, `CatalogImportService`, which calls
the same two instead of writing rows of its own.

### The pricing rules

The **pricing** rules are not a module of their own. They are the plain Java
classes in `com.merqo.catalog.domain`: `PriceCalculator` does the arithmetic,
`LinePricing` carries the numbers, `TaxPolicy` chooses the rate and decides
whether a price carries the tax, and `SkuSuggester` builds a readable SKU. They
know nothing about Spring, so every rounding case is unit tested without a
context.

### The promotion module

The **promotion** module owns the configurable discounts. It owns the tables
`promotions`, `promotion_variants` and `promotion_locations`. The service is
`PromotionService`; the two rules that matter are in the plain Java classes
`PromotionConflictDetector` (two promotions conflict when they share a variant,
a channel, a location and a period) and `PromotionResolver` (which one applies
now). A promotion is never deleted. It is ended or disabled.

### The inventory module

The **inventory** module owns the stock: the balance of every variant at every
location, the append only movement log, the adjustment documents, the reorder
policies and the stock counts. It owns the tables `inventory_balances`,
`inventory_policies`, `stock_movements`, `stock_adjustments`,
`stock_adjustment_lines`, `stock_counts` and `stock_count_lines`. The service
the screens use is `StockService`; behind it sits `InventoryService`, the narrow
interface the later phases use, and `InventoryLedger`, the only implementation
and the only place that changes the stock.

### The transfer module

The **transfer** module owns the movement of stock from one location to
another. It owns the tables `stock_transfers`, `stock_transfer_items` and
`transfer_status_history`. The service is `TransferService`; the state machine
is the plain Java class `TransferTransitions`, and the quantity rules of one
line are in `TransferLine`.

---

## 3b. The POS module built in Phase 3

Phase 3 implements the in-store Point of Sale counter checkout, cash drawer
sessions, manager discount PIN approvals, idempotent sales, receipts &
reprints, sales history & lookup, sale returns, and returned-item inspection
resolution across `com.merqo.pos` and `com.merqo.inventory`:

- **Cash drawer sessions** (`CashSessionController`, `CashSessionService`): open,
  live current/summary, and close reconciliation backed by
  `CashSessionReconciler`, one-open-session partial unique index
  `ux_cash_sessions_one_open_per_cashier`, and the closed-session immutability
  trigger `merqo_protect_cash_session()`.
- **Approval PINs & tokens** (`AuthController` `/auth/approval-pin`,
  `ApprovalController`, `ApprovalService`, `PinAttemptRecorder`): BCrypt PIN
  storage, 5-attempt / 15-minute lockout (`REQUIRES_NEW`), and single-use
  128-bit SHA-256 tokens with a 5-minute TTL from `Clock`.
- **Sales, receipts & reprints** (`SaleController`, `SaleService`,
  `SaleCalculator`, `DiscountAllocator`, `DiscountLimitPolicy`, `PaymentRules`,
  `ReceiptNumber`, `JsonReceiptRenderer`, `PlainTextReceiptRenderer`): strictly
  server-side pricing, `POS`-scope promotion lookup (`PromotionService.resolveAt`),
  largest-remainder whole-bill discount allocation, single-method payment rules
  (global TrxID uniqueness for `BKASH`/`NAGAD`, card PAN Luhn/digit rejection),
  `InventoryService.remove` stock deduction inside the same ACID transaction,
  and per-cashier idempotency key (`409 IDEMPOTENCY_CONFLICT` on mismatched
  payloads).
- **Sales history & scope** (`GET /pos/sales`, `GET /pos/sales/{id}`,
  `GET /pos/sales/lookup`): `Asia/Dhaka` business-day filtering, pagination,
  owner/manager vs single-cashier visibility, cross-branch `404`, and
  `COST_VIEW`-gated cost/margin suppression.
- **Returns & inspection** (`ReturnController`, `ReturnService`, `ReturnRules`,
  `InspectionController`, `InspectionService`, `InventoryService.receiveToInspection`):
  partial/full line returns with last-unit remainder refund accuracy,
  `pos.return_window_days` check (overridable by `POS_DISCOUNT_APPROVE`), cash
  refund adjustment to `expectedCash`, and `RESTOCK` vs `INSPECTION` workflow.
- **Append-only guarantees:** six tables (`sales`, `sale_lines`,
  `sale_payments`, `sale_returns`, `sale_return_lines`, `receipt_reprints`)
  enforce append-only immutability via `merqo_reject_append_only_mutation()`.

### The three rules that hold the Phase 2 modules together

**The dependency rule is one way.** Controllers call services, services call
repositories, and a module that needs the data of another module calls that
module's service, never its repository. The pricing service asks the promotion
service and the inventory service; the import asks the catalog service and the
inventory service; the transfer service asks the inventory service.

**The domain classes know nothing about Spring.** Everything under
`catalog/domain`, `inventory/domain` and `transfer/domain` is plain Java. The
transfer state machine and the price calculator are unit tested with `new` and
no Spring context, so a rule can be proved without a database and without a
running application.

**Four tables are append only.** `stock_movements`, `variant_price_history`,
`variant_cost_history` and `transfer_status_history` have a database trigger
that blocks `UPDATE` and `DELETE`, and their repositories expose no update and
no delete method. The rule is therefore in two places that cannot disagree: a
bug in the application cannot rewrite the history, and the type of the
repository does not even offer the method.

**The cost is private.** The purchase cost, the margin and the value of the
stock are only in the answer when the caller holds `COST_VIEW` or
`PRICE_EDIT` at that location. For everybody else the fields are absent, not
zero, so a missing cost can never be read as a cost of nothing.

**The scope is the caller's.** Every list query is scoped with
`context.visibleLocationIds(permission)`, and the location ids travel into the
repository so the filtering happens in SQL. A record outside the scope is
answered with `404`, and a record inside the scope without the permission with
`403`.

---

## 4. Request flow

```
Browser
  │
  ▼
Cloudflare Pages Function  (frontend/functions/api/[[path]].ts)
  │   forwards /api/* to the backend, returns the answer unchanged
  ▼
CorsFilter (development only)
  ▼
CorrelationIdFilter         ← puts the id into the MDC, every log line gets it
  ▼
SecurityFilterChain
  ▼
Controller                  ← reads the request, calls one service
  ▼
Service                     ← business rules, @Transactional
  ▼
Repository                  ← the only place with SQL
  ▼
PostgreSQL
```

If anything throws:

```
Exception
  ▼
GlobalExceptionHandler      ← turns it into one RFC 7807 problem detail
  ▼
Browser                     ← {errorCode, detail, correlationId, fieldErrors, conflicts, ...}
```

---

## 5. The same-origin solution

### The problem

The frontend is on `merqo.pages.dev`, the backend is on
`merqo.onrender.com`. If the browser called the backend directly, the
session cookie would be a **third party cookie**. Chrome, Edge, Firefox and
Safari all block or limit those by default now, so the login would work on the
developer's machine and break in front of the instructor.

### The solution

A **Cloudflare Pages Function** in `frontend/functions/api/[[path]].ts`
forwards every `/api/*` request to the backend and returns the response
unchanged. The browser therefore only ever talks to
`https://merqo.pages.dev`, and the session cookie is a **first party cookie**.

```
Browser  ──►  merqo.pages.dev/api/v1/...          (same origin, cookie works)
                    │
                    ▼
             Pages Function
                    │
                    ▼
             merqo.onrender.com/api/v1/...
```

### Why the session cookie and not a token

- **Tokens in `localStorage` are forbidden by the brief** and are also worse
  for security: `localStorage` is readable by any script on the page, so one
  cross site scripting bug hands the token to the attacker.
- A cookie with `HttpOnly` and `SameSite=Lax` is not readable by JavaScript at
  all.
- Sessions live in PostgreSQL (`spring_session` tables, created by Flyway), so
  a login survives the backend restarting. On a free Render instance the
  backend restarts often, so this matters.

The session tables are created by Flyway, not by Spring Session, so the schema
stays owned by one tool.

### The session holds only the user id

The session attribute is the id of the account and nothing else. The account,
its permission templates, its overrides and its location assignments are read
again on **every request**. That is what makes a change take effect at once:
ending an assignment, deactivating an account or changing a template is
visible on the very next request, not at the next sign in.

The session has two timeouts: the **idle timeout** of eight hours, which the
session itself enforces, and the **absolute timeout** of twelve hours, which
the repository enforces by refusing a session that was created longer ago
than that, no matter how often it was used.

### The same code locally

The Vite dev server proxies `/api` to `http://localhost:8080` with the same
shape. The frontend code is identical in development and production: it always
calls a relative `/api/v1/...` path.

### The proxy is the security boundary for the client address

The backend reads the address of the caller from the `X-Forwarded-For` header.
It writes that address into every audit row and counts it in the login throttle:
twenty failures from one address give a `429`, and five failures for one
account lock it.

A browser can send any `X-Forwarded-For` it likes. If the proxy passed that
header on, anybody could send twenty failures with a chosen address and lock
every account of the shop, or write a false address into the audit log.

So the proxy **drops every forwarded header the browser sent** and writes the
address Cloudflare saw (`CF-Connecting-IP`, which Cloudflare overwrites on every
request) instead. The backend then reads the address of the real caller and
never one the caller chose. The rule is proved by
`frontend/functions/api/proxy.test.ts`.

The same rule applies to the answers: they carry the session of the person who
asked, so they are sent with `Cache-Control: no-store` and are never stored by
the browser or by the edge.

### The free backend is asleep from time to time

A free Render instance sleeps after fifteen idle minutes. The proxy answers
with `503` and a problem detail when the backend does not answer, and the
frontend treats `502`, `503` and `504` as "the backend is waking up": the user
sees the waking screen and the request retries on its own. These statuses are
not business errors, so they never turn into a red box or a "wrong password"
message.

### Fallback

If the Pages Function cannot be used (for example the account cannot create
Pages projects), the frontend can fall back to calling the backend directly and
using a bearer token. That fallback is **not implemented** in this prompt
because it would weaken the cookie design, and it is only needed if the
Cloudflare route fails. It is listed in the known gaps.

---

## 6. Database access

### Schema ownership

Flyway owns the schema. Hibernate is set to `ddl-auto: validate`, so a missing
or wrong column fails the startup instead of silently changing the database.

### The migration files

```
backend/src/main/resources/db/migration/
├── V1__baseline_schema.sql
├── V2__access_control_and_auth.sql
├── V3__seed_permission_templates.sql
├── V4__catalog_inventory_and_transfers.sql
├── V9__shipping_and_returns.sql
├── V10__mock_courier_booking_state.sql
├── V18__drop_shipment_partial_returns.sql
└── V12__procurement.sql
```

Every later prompt adds `V5__...` and so on. A migration is never
edited after it has been applied; a mistake is fixed with a new migration.

`V4__catalog_inventory_and_transfers.sql` is the schema of Phase 2. It creates
the catalogue, the promotions, the inventory and the transfers, the three
number sequences (`ADJ-000001`, `CNT-000001`, `TRF-000001`), the shared
append only guard `merqo_reject_append_only_mutation` and the four triggers
that use it.

### Why PostgreSQL and never H2

The hardest requirement in this project is that two cashiers cannot sell the
same last item. That behaviour depends on how PostgreSQL locks rows
(`SELECT ... FOR UPDATE` or an atomic conditional update). H2 does not lock the
same way, so a test against H2 would pass while production is broken. The
integration tests therefore run against a real `merqo_test` database.

### Connection string

```
jdbc:postgresql://HOST:5432/DBNAME?user=USER&password=PASSWORD
```

On Supabase the **session mode pooler** must be used, not the transaction mode
pooler. Transaction mode hands out a different backend connection per
statement, which breaks prepared statements and row locking. The session mode
pooler also supports IPv4, which the direct connection may not.

The pool is deliberately small (`maximum-pool-size=5`), because the free
Supabase tier limits the number of client connections.

---

## 7. Configuration

Everything is an environment variable. Nothing secret is in the code and
nothing secret is in git.

| Variable | Meaning | Default |
| --- | --- | --- |
| `DATABASE_URL` | JDBC connection string | `jdbc:postgresql://localhost:5432/merqo` |
| `DB_USER` | database user | `postgres` |
| `DB_PASSWORD` | database password | `postgres` |
| `DB_SCHEMA` | schema name | `public` |
| `PORT` | HTTP port | `8080` |
| `CORS_ORIGINS` | allowed browser origins | `http://localhost:5173` |
| `DEMO_MODE` | demo experience on or off | `false` |
| `COURIER_MODE` | `mock`, `pathao`, `steadfast` | `mock` |
| `PAYMENT_MODE` | `mock`, `manual` | `mock` |
| `WEBSITE_MODE` | `mock`, `generic` | `mock` |
| `SESSION_COOKIE_NAME` | the name of the session cookie | `MERQO_SESSION` |
| `SESSION_IDLE_TIMEOUT_MINUTES` | how long a session may sit unused | `480` |
| `SESSION_ABSOLUTE_TIMEOUT_MINUTES` | how long a session may live in total | `720` |
| `SESSION_SECURE_COOKIE` | the `Secure` flag on the cookie | `false`, `true` in `prod` |
| `INITIAL_OWNER_USERNAME` | first owner, used when `DEMO_MODE=false` | `owner` |
| `INITIAL_OWNER_EMAIL` | first owner, used when `DEMO_MODE=false` | empty |
| `INITIAL_OWNER_PASSWORD` | first owner, used when `DEMO_MODE=false` | empty |
| `RESET_OWNER_PASSWORD_ON_START` | resets the owner password on every start | `false` |

Profiles: `dev` (local), `test` (`merqo_test`), `prod` (Render).

The complete list with the comments lives in [`.env.example`](../.env.example).
The frontend reads `VITE_API_PROXY_TARGET`, `VITE_PORT` and
`VITE_PREVIEW_PORT`; the Cloudflare Pages Function reads `API_BASE_URL`.

---

## 8. Performance for 512 MB

The free Render instance has 512 MB of RAM, so the backend is tuned for it:

| Measure | Value | Why |
| --- | --- | --- |
| `-XX:MaxRAMPercentage=70` | the heap never grows past 70 % of the container | leaves room for the JVM itself |
| `-XX:+UseSerialGC` | the serial garbage collector | a small heap does not need a parallel collector, and it uses less memory |
| `-Xss512k` | smaller thread stacks | many request threads, little recursion |
| `maximum-pool-size=5` | five database connections | the free Supabase tier limits connections |
| `spring.threads.virtual.enabled=true` | virtual threads for request handling | cheap threads for waiting on the database |

Measured startup time and memory use are in the hand-back report of Prompt 0.

---

## 9. Patterns used, and where they will appear

| Concept | Where |
| --- | --- |
| Encapsulation | `Money`, `BusinessTime`, `MerqoModeProperties`, `MerqoSessionProperties`, `AccessContext`, `InventoryBalance`, `TransferLine`, all domain objects |
| Abstraction | `BusinessException`, `SecurityFilterChain`, `WebMvcConfigurer`, `PermissionResolver`, `DelegationPolicy`, `InventoryService` |
| Inheritance | the `BusinessException` family |
| Polymorphism | `GlobalExceptionHandler`, the `DemoDataContributor` family, the `VariantDeactivationGuard` family, later the discount and payment strategies |
| Interfaces | `AppUserRepository`, `AuditLogRepository`, `DemoDataContributor`, `InventoryService`, `VariantDeactivationGuard`, later `CourierProvider`, `PaymentVerifier`, `DiscountRule`, `ReceiptRenderer`, `WebsiteOrderSource` |
| Strategy | `SessionSecurityContextRepository`, the permission resolver, `VariantDeactivationGuard`, `OpenTransferVariantGuard`, later discount rules, payment verifiers, cost allocation |
| Adapter | `PathaoAdapter`, `SteadfastAdapter`, `MockCourierAdapter`, website connectors |
| Factory / registry | choosing an implementation from `COURIER_MODE` and friends |
| State | the transfer status transitions in one transition table, `TransferTransitions`; the order transitions come later |
| Observer | Spring application events for stock and order changes; the `DemoSeeder` reacts to the application start |
| Composition | a sale contains lines; an order contains lines, payments and shipments; `EffectivePermissions` holds the global and the location scoped permissions; `LinePricing` holds every part of a price |
| Value objects | `Money`, `Quantity` as immutable records, `ProblemDetail` and `PageResponse` as records, `LinePricing`, `InventoryCommand`, `StockCountCalculator.Variance` |
| Builder | `AuditEvent.Builder`, for an event with many optional parts |
| Fail fast | `AccessContext.requireGlobal` and `require`, `TransferTransitions.require`, `CatalogRules`, `InventoryBalance`, so a service cannot forget to check |

Only the ones that are real in the current code are described in
[JAVA_GUIDE.md](JAVA_GUIDE.md) with a concrete class path. The rest appear as
the prompts that need them arrive.

---

## 10. Security

- **Default deny.** The security chain ends with `anyRequest().authenticated()`.
  The only endpoints that may be called without signing in are the six names on
  the public allow list in `SecurityConfiguration.PUBLIC_ENDPOINTS`: the login,
  the status, the two demo endpoints and the two health endpoints.
  `PublicEndpointPolicyTest` walks every endpoint the application really maps
  and proves that the allow list holds no business endpoint and no name that
  answers nothing, so a new endpoint cannot be left open by accident.
- Individual accounts with a BCrypt hash. No shared logins.
- Login throttling: five failures lock the account, twenty failures from one
  address throttle the address. The counter lives in its own table, so a
  restart of the backend does not clear it.
- Every endpoint checks **both** the permission and the user's assigned
  locations. A branch id sent by the client is never trusted, and a location
  outside the scope is answered with `404`, not with `403`.
- A wrong password always gives the same answer as an account that does not
  exist, and the hash is computed either way, so neither the message nor the
  timing leaks that the account exists.
- CSRF is on. The token travels in a readable `XSRF-TOKEN` cookie and comes
  back in the `X-XSRF-TOKEN` header; a request that changes something without
  it is refused with `403 CSRF_TOKEN_INVALID`.
- The session is stored in PostgreSQL and the session holds **only the user
  id**. The permissions are read again on every request, so ending an
  assignment or deactivating an account takes effect on the very next request.
- Sensitive actions are audited: who, when, old value, new value. The audit
  log is append only, and a database trigger refuses any `UPDATE` or
  `DELETE`.
- **The cost is private.** The purchase cost, the margin and the value of the
  stock are only part of an answer when the caller holds `COST_VIEW` or
  `PRICE_EDIT` at that location. For everybody else the fields are **absent,
  not zero**, so a missing cost can never be read as a cost of nothing.
- **The scope is the caller's.** Every list query is scoped with
  `context.visibleLocationIds(permission)`, and the location ids travel into
  the repository, so the filtering happens in SQL and never in memory. A
  warehouse manager and a branch manager therefore see different stock, and a
  branch manager never sees the warehouse on hand numbers.
- Secrets only in environment variables. `.env` is in `.gitignore`.
- No personal data and no secrets in the logs.
- The session cookie is `HttpOnly`, `SameSite=Lax` and host only, so it never
  leaves the site of the frontend.

---

## 11. Phase 4 Online Orders & Integration Isolation

- **Two isolated security filter chains (`SecurityConfiguration`):**
  - `@Order(1)` handles `/integration/v1/**` statelessly with `IntegrationAuthFilter` (`X-Merqo-Key`, `X-Merqo-Timestamp`, `X-Merqo-Signature`), rejects browser `MERQO_SESSION` cookies, and enforces a DB-backed `60 req/min` sliding rate limit (`integration_rate_attempts`).
  - `@Order(2)` handles `/api/v1/**` with PostgreSQL sessions + CSRF and rejects `X-Merqo-Key` / `X-Merqo-Signature` headers via `IntegrationRejectionFilter`.
- **Encrypted API secrets:** client secrets are encrypted at rest with AES-GCM (`SecretCipher`, `INTEGRATION_SECRET_KEY`) and exposed plaintext once at creation or rotation.
- **Warehouse soft holds vs hard reservations:** unconfirmed orders (`PENDING_CONFIRMATION`, `FOLLOW_UP`) contribute derived soft holds via `OrderSoftHoldReader` (no mutable balance column); confirming reserves hard stock in `inventory_balances.reserved` all-or-nothing inside the transaction.
- **Append-only order logs:** `order_status_history` and `order_call_logs` reuse PostgreSQL trigger `merqo_reject_append_only_mutation()`.

---

## 12. Phase 5 Payments, Verification, Refunds & COD Isolation

- **Pluggable verification modes (`PAYMENT_MODE`):** `PaymentVerifierRegistry` dispatches on `MERQO_PAYMENT_MODE` / `PAYMENT_MODE` (`manual` default, `mock` for simulated provider checks against `mock_provider_transactions`, and fail-fast startup rejection for unimplemented `live` mode in `BkashPaymentVerifier`).
- **System-wide TrxID guard (`JpaPaymentReferenceGuard`):** acquires a PostgreSQL transaction-scoped advisory lock (`pg_advisory_xact_lock(hashtext(method || ':' || reference))`) and checks both POS `sale_payments` and non-rejected `order_payments` (`BKASH`/`NAGAD`), plus a DB partial unique index (`uq_order_payments_active_trx_id`). Rejecting a payment immediately releases its TrxID.
- **Strict WH scope vs read-only finance reporting:** payment recording, verification, refunds, and COD tracking require warehouse scope (`404` for DM branch staff/managers) plus action permissions; read-only `/payments/history` and `/payments/summary` enforce `PAYMENT_VIEW` locations and `COD_SETTLEMENT_MANAGE` directly inside the PostgreSQL CTE `UNION ALL` query.
- **Append-only Phase 5 ledger tables (`V8`):** all 7 ledger tables (`order_payments`, `payment_decisions`, `refund_requests`, `refund_events`, `cod_collections`, `courier_settlements`, `courier_settlement_lines`) reuse `merqo_reject_append_only_mutation()`. `CardNumberGuard` rejects 13–19 digit PANs across every input before persistence or logging.


## 13. Phase 6 Shipping, Courier Integration, Auto-COD & Returns

- **Pluggable courier adapters (`CourierProvider` / `CourierProviderRegistry`):** `CourierConfiguration` selects `MockCourierAdapter` (for both Pathao and Steadfast in `COURIER_MODE=mock`) or live `PathaoAdapter` / `SteadfastAdapter` (via JDK `HttpClient` with 5s connect / 15s read timeouts). Missing live credentials never fail startup.
- **No DB locks across courier HTTP calls:** `ShipmentBookingService.book` executes three explicit `TransactionTemplate` boundaries: validate & insert `courier_booking_attempts` (`REQUESTED`), release DB connection for the courier HTTP call, then save `shipments` + `shipment_events` (`SUCCEEDED`) or `FAILED` / `UNKNOWN`.
- **Single tracking path (`ShipmentTrackingService.applyStatus`):** Shared by `ShipmentStatusPoller` (PostgreSQL `pg_try_advisory_lock(600001)` honoring `shipping.status_poll_minutes`), rate-limited manual `/refresh` (30s cooldown), and audited manual status overrides: enforces `ShipmentStatusProgression`, transitions orders (`READY_TO_SHIP -> SHIPPED -> DELIVERED / REFUSED`), fulfills reserved stock (`MovementType.ONLINE_SHIPMENT`) on `SHIPPED`, and writes `AUTO_DELIVERY` `cod_collections` on `DELIVERED`.
- **Append-only shipping & return ledgers (`V9`, `V18`):** `shipments`, `shipment_events`, `shipment_return_receipts`, and `shipment_return_closures` all enforce immutability via `merqo_reject_append_only_mutation()` (`V18` drops the unused `shipment_partial_returns` table). Operational state (`courier_booking_attempts`, `courier_locations`, `mock_courier_state`) is documented mutable state.

---

## 14. Phase 7 Suppliers, Purchase Orders, Receiving & Supplier Ledger (`com.merqo.procurement`)

- **Modular packaging:** All Phase 7 domain policies (`com.merqo.procurement.domain`), persistence (`com.merqo.procurement.persistence`), controllers (`SupplierController`, `PurchaseOrderController`, `GoodsReceiptController`, `SupplierLedgerController`, `ProcurementController`), and services (`SupplierService`, `PurchaseOrderService`, `ReceivingService`, `SupplierLedgerService`, `ProcurementSearchService`) live cleanly in the `procurement` package without direct cross-module repository calls.
- **Single stock mutation door:** Receiving increases stock exclusively via `InventoryService.receive` (`MovementType.PURCHASE_RECEIPT`, reference type `GOODS_RECEIPT`) in deterministic `variantId` lock order (`OpenPurchaseOrderVariantGuard` and `OpenPurchaseOrderLocationGuard` also plug into Phase 1/2 deactivation checks).
- **Four append-only tables (`V12`):** `purchase_order_status_history`, `goods_receipts`, `goods_receipt_lines`, and `supplier_ledger_entries` all reuse `merqo_reject_append_only_mutation()` and expose zero repository mutation/delete methods.
- **Derived state & strict money visibility:** Supplier balances, FIFO payables aging, received/outstanding PO quantities, on-order counts, weighted average purchase prices, price-change percentages, and restock suggestions are always derived, never stored. `ProcurementVisibility` ensures unit costs, totals, price statistics, and agreed prices are absent (not zero) unless `canSeePurchaseMoney` holds, while ledger/aging operations require `canSeeLedger`.
- **Server clocks & frontend integration:** HTTP endpoints stamp server `Clock` / `Asia/Dhaka` business dates (never accepting client back-dating; internal demo hook reserved for `DemoProcurementContributor`), reuse `Idempotency-Key` headers on retryable writes, and surface Suppliers, "Who supplies this?" + SVG price trends, Payables aging, Purchase Orders, Scan-to-receive, Restock Suggestions, Quick Purchase, and Overview count cards behind Vite/Pages same-origin routing.

---

## 15. Phase 7B Enhancements: Branch Online Fulfilment, Taxonomy & Permission Cleanup

- **Multi-location online fulfilment (`V14` — replaces Phase 4 desk-only rule):** Orders gain a nullable `fulfillment_location_id` column (`effectiveFulfillmentLocationId()` falls back to `location_id`), and `locations` adds `sells_online` (owner-controlled via `POST /api/v1/locations/{id}/sells-online`). `SettingKey.ONLINE_STOCK_SOURCES` switches `GET /integration/v1/stock` between `DESK_ONLY` (online desk warehouse minus soft holds and safety stock) and `ALL_FLAGGED` (summed across `sells_online = true` locations minus soft holds).
- **Order confirmation, atomic moves & downstream lifecycle:** `POST /api/v1/orders/{id}/confirm` accepts an optional `fulfillmentLocationId`, returns multi-line `409 INSUFFICIENT_STOCK` alternatives, and locks balances in deterministic `(locationId, variantId)` order via `InventoryService.balanceOfLocked`. While `CONFIRMED` with no shipment, `PUT /api/v1/orders/{id}/fulfillment-location` atomically releases and reserves stock across locations. Shipment deduction (`ONLINE_SHIPMENT`), cancellation releases, and return-to-origin inspection all execute at `effectiveFulfillmentLocationId()`.
- **Branch `"available quantity"` privacy & read-only branch view:** `GET /api/v1/orders/availability` and order line availability omit `onHand`/`reserved` (`null` with `@JsonInclude(NON_NULL)`) for locations where the caller lacks `INVENTORY_VIEW`. Assigned branch users holding `ORDER_VIEW` see orders fulfilled at their branch in read-only mode (`readOnlyBranchView = true`, zero money/payment/phone-history fields, `403`/`404` on mutations).
- **Catalog taxonomy, procurement UX & AI removal (`V13`, `V15`):** Exposed `Categories` (depth 2) and `Brands` screens plus inline `+ New category`/`+ New brand` modal creation, unified keyboard-accessible `ProcurementVariantPicker` + `/suppliers/{id}/orderable-variants`, enforced unique non-conflicting user permission overrides (`V13`), reorganized `SettingsPage` into 7 sections, and completely removed `AI_USE`, `LLM_MODE`, and all AI references (`V15`).

---

## 16. Phase 8 Editable Costs, Central Allocation, Reporting Engine & Action Center (`com.merqo.finance`)

- **Pure-Java finance domain (`com.merqo.finance.domain`):** Period boundaries (`PeriodRange` enforcing <= 366 Dhaka days and 92-day weekly trend switch, `CostMonth`), version resolution (`EffectiveCostResolver`), edit/note policies (`CostEditPolicy`), day-overlap proration (`CostProrator`), central split calculation (`CostAllocator` delegating to shared `common.money.LargestRemainder`), `ProfitCalculator`, `BranchRanker`, `StockValuation`, `ReturnOnStock`, `FinanceVisibility`, `CsvWriter` (with spreadsheet formula-injection neutralization), and `Action Center` rule policies (`DeadStockPolicy`, `OverstockPolicy`, `MarginDropPolicy`, `ExpenseGrowthPolicy`, `WeakBranchPolicy`, `OrderFollowUpPolicy`) are pure Java classes tested independently of Spring and PostgreSQL.
- **Append-only cost, allocation, and capital ledgers (`V17`):** `cost_entry_versions`, `cost_schedule_versions`, `allocation_rule_versions`, `allocation_rule_shares`, and `capital_entries` enforce immutability via PostgreSQL trigger `merqo_reject_append_only_mutation()`. Every table with mutable history uses a database identity `seq` column (`GENERATED ALWAYS AS IDENTITY`) so concurrent writes resolve deterministically regardless of clock resolution. `cost_categories` is mutable master data audited through `AuditService`. `order_lines.unit_cost_snapshot` is stamped when orders become `SHIPPED` and idempotently backfilled at startup by `OrderCostSnapshotBackfill`.
- **O(1) aggregated SQL facts & zero-entity-loop profit computation:** `FinanceFactRepository` and `FinanceDrilldownRepository` run constant-count `GROUP BY` SQL queries anchored to `Asia/Dhaka` half-open UTC boundaries (`AT TIME ZONE 'Asia/Dhaka'`), never loading sales/orders into entity loops (`<= 35`/`<= 45` SQL statements regardless of dataset growth). Every profit, margin, allocation, and cash number is computed on demand from those facts and persisted inputs with zero stored summaries or caches.
- **Whole-body key-absence privacy (`FinanceVisibility` + `@JsonInclude(NON_NULL)`):** Restricted users receive neither zeros nor placeholders for hidden costs, COGS, shrinkage, margins, company totals, central overhead shares, capital, or employee salary rows — sensitive JSON keys are omitted completely, verified recursively across every Phase 8 endpoint with Jackson.
- **Strategy-pattern Action Center & Dynamic Business Name:** All 15 `InsightRule` `@Component` beans plug into `ActionCenterService` behind `ActionCenterReadPort`, scoped to caller locations/permissions (`404` out-of-scope), capped at 20 items per type, and ordered `HIGH -> MEDIUM -> LOW`. `V16` fixes `settings.value_type` for `TEXT` settings so updating `business.name` updates the navigation header (`AppShell.tsx`) and customer receipts (`Receipt.tsx`, `PackingSlip.tsx`, `OrderShippingCard.tsx`) with `'Merqo'` blank fallback.

---

## 17. Phase 9-lite Security Hardening, Zero-Data Safety & Fresh-Start Mode

- **Defence-in-depth edge & API security headers:** `SecurityConfiguration`, `frontend/public/_headers`, and `frontend/functions/api/[[path]].ts` enforce `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, and `Content-Security-Policy` (`default-src 'self'; script-src 'self'; frame-ancestors 'none'; object-src 'none'`). Cookies are host-only `HttpOnly` (`SameSite=Lax`), sessions invalidate cleanly in `SPRING_SESSION`, and auth/PIN/integration throttles persist in PostgreSQL tables.
- **Bounded input & sanitised RFC 7807 errors:** `RequestSizeLimitFilter` (`1 MB` JSON limit), `CachedBodyHttpServletRequest` (`256 KB` integration cap), and `CommonConfiguration` Jackson `StreamReadConstraints` (max depth `100`, max document `1 MB`, max string `1 MB`) protect JVM memory alongside sanitised `GlobalExceptionHandler` responses free of Java class names, SQL statements, or stack traces.
- **Free-tier connection recovery:** `application.yml` bounds Hikari lifetimes/validation and pgJDBC socket timeouts below free-host idle cut-offs; `HealthController` executes a single-retry `SELECT 1` probe to flush stale pooled sockets and keep top-level `status`/`pong` aligned with `database.status`.
- **Zero-data & fresh-start (`DEMO_MODE=false`) guarantees:** `FinanceDrilldownService` handles zero-location installations cleanly without false `403`s for company-wide roles, every report/CSV/Action Center endpoint handles zero rows and far-future empty date ranges without `500`/`NaN`, `TransferService` enforces accurate target-state transitions across request/approve/dispatch/receive/reject, and all 11 operational frontend list screens present action-oriented empty states. `scripts/start-fresh.bat`, `scripts/stop-fresh.bat`, and `scripts/smoke-fresh.ps1` automate isolated empty-database verification (`merqo_fresh`).

---

## 18. Phase 10 Built-in Help Center (`/about/*`) & Removal of Definitions Page

- **Removal of `/reports/definitions` and `DefinitionsPage.tsx`:** Removed `GET /api/v1/reports/definitions`, `DefinitionView`, `DefinitionsPage.tsx`, and the sidebar `Definitions` item (`docs/DEFINITIONS.md` remains preserved). Added explicit `NoResourceFoundException` -> `404 NOT_FOUND` mapping in `GlobalExceptionHandler`. Dashboard KPI `?` popovers use static plain-language sentences linking to `/about/reports-numbers`; `/definitions` and `/reports/definitions` redirect to `/about/reports-numbers`.
- **Lazy-loaded zero-dependency Help center (`frontend/src/help/` & `pages/help/`):** Mounted via `React.lazy` at `/about/*` (~52 KB gzipped chunk), running inside `AppShell` when signed in and `PublicHelpShell` when signed out (zero API calls, zero business name/user leakage, accessible from `"How Merqo works"` on `LoginPage`).
- **Typed content, deterministic search & integrity tests:** Covers all 36 topics across 6 areas, 5 accessible inline SVG diagrams, 67 glossary terms, 32 FAQs, 7 guided tours, 6 role start-here paths, and 103 error-code explanations, plus contextual `?` buttons in `PageHeader` (`routeMap.ts`) and inline `"Learn more"` hints on complex fields (`HelpHint`). Enforced by `validateHelpCatalog` and `HelpCenter.test.tsx`.

---

## 19. Phase 12 Multi-Tenant Core (`com.merqo.tenancy`, `V19`, `V20`)

- **Shared schema with fail-closed PostgreSQL RLS (`TENANCY.md`):** Every tenant-owned table (`77` tables including `business_counters`, `0` exceptions outside the 8-table platform allow-list) carries `business_id UUID NOT NULL REFERENCES businesses(id)` with `USING`/`WITH CHECK` policies comparing `business_id` to `NULLIF(current_setting('app.business_id', true), '')::uuid`. `TenancySchemaLintIntegrationTest` enforces column, non-nullability, RLS, policy, and leading `business_id` index invariants across all `public` tables at build time.
- **Two database roles & pool hygiene:** Flyway connects as migration owner (`FLYWAY_USER` / `FLYWAY_PASSWORD`), while application pools run strictly as unprivileged `merqo_app` (`DB_USER` / `DB_PASSWORD`, `NOSUPERUSER NOBYPASSRLS`) enforced on startup by `DatabaseRoleGuard`. `TenantAwareDataSource` binds `app.business_id` from `TenantContext` on borrow and issues `RESET app.business_id` + rollback before returning connections to HikariCP.
- **Directory lookups, per-business sequences & provisioning:** Pre-auth lookup uses `login_directory` and `integration_key_directory` (no RLS bypass). All 15 human-number sequences are replaced by atomic `business_counters` via `NumberService`; 103 non-PK unique rules and all advisory locks are scoped by `business_id`. `TenantProvisioningService.createBusinessWithOwner` shares `TenantSeedCatalog` constants with migrations to atomically create new businesses with matching templates, cost categories, and default settings.
- **Tenant-aware entry points & background loops:** `AuthService`, `SessionSecurityContextRepository`, `IntegrationAuthFilter`, `OwnerBootstrapService`, `DemoService`, `ShipmentStatusPoller`, `OrderCostSnapshotBackfill`, and `IntegrationKeyStartupCheck` bind/clear `TenantContext`, fail closed on null tenant, and enforce `403 TENANT_SUSPENDED` immediately for suspended businesses. `PromotionService.requireAccessibleReferences` and peer service checks ensure client-supplied referenced IDs are validated through RLS-filtered repositories.


---

## Direct Dependencies & EOL Audit (Phase 9-lite)

Offline inventory captured from `backend/pom.xml`, `mvnw dependency:list -DexcludeTransitive=true`, and `frontend/package.json`. Online CVE/EOL feeds were not queried in the offline build environment; all runtime baselines use active LTS or current release series.

### Backend (`pom.xml`, Java 21 LTS, Spring Boot Parent `4.1.3`)

| Dependency | Version | Role |
|---|---|---|
| `org.springframework.boot:spring-boot-starter-webmvc` | `4.1.3` | HTTP controllers, servlet stack, validation/exception wiring |
| `org.springframework.boot:spring-boot-starter-jackson` | `4.1.3` | JSON serialization with `StreamReadConstraints` depth/size caps |
| `org.springframework.boot:spring-boot-starter-validation` | `4.1.3` | Bean Validation (`@NotBlank`, `@Min`, etc.) on request DTOs |
| `org.springframework.boot:spring-boot-starter-security` | `4.1.3` | Session auth, CSRF protection, CSP & security headers |
| `org.springframework.boot:spring-boot-starter-data-jpa` | `4.1.3` | Repositories, transactions, Hibernate schema validation |
| `org.springframework.boot:spring-boot-starter-actuator` | `4.1.3` | Metrics & process liveness metadata |
| `org.springframework.boot:spring-boot-starter-flyway` | `4.1.3` | Spring Boot Flyway integration |
| `org.springframework.boot:spring-boot-session-jdbc` | `4.1.3` | PostgreSQL-backed HTTP session storage (`SPRING_SESSION`) |
| `org.flywaydb:flyway-database-postgresql` | `12.4.0` | Versioned SQL schema migrations |
| `org.postgresql:postgresql` | `42.7.14` | PostgreSQL JDBC driver (with connect/socket timeouts + keepalive) |
| `org.springdoc:springdoc-openapi-starter-webmvc-ui` | `3.2.0` | OpenAPI / Swagger schema generation (disabled in prod if configured) |
| `spring-boot-starter-test` / `webmvc-test` / `data-jpa-test` | `4.1.3` | JUnit integration test starters |
| `org.springframework.security:spring-security-test` | `7.1.3` | Test security context & CSRF helpers |
| `com.diffplug.spotless:spotless-maven-plugin` (`google-java-format`) | `3.0.0` (`1.28.0`) | Deterministic Java formatting |

### Frontend (`frontend/package.json`)

| Dependency | Version | Role |
|---|---|---|
| `react` / `react-dom` | `19.3.1` | Core UI runtime (runtime) |
| `react-router-dom` | `7.18.6` | Client-side routing (runtime) |
| `@tanstack/react-query` | `5.108.2` | Server state & cache invalidation (runtime) |
| `zod` | `^4.6.7` | Form/input schema validation (runtime) |
| `vite` / `@vitejs/plugin-react` | `8.3.8` / `6.3.0` | Dev server & production bundler (dev) |
| `typescript` | `5.9.3` | Static type checking (`tsc -b`) (dev) |
| `tailwindcss` / `@tailwindcss/vite` | `4.3.5` | Styling & utility CSS generation (dev) |
| `vitest` / `jsdom` | `5.1.1` / `31.0.1` | Unit & UI integration test runner (dev) |
| `@testing-library/react` / `jest-dom` / `user-event` / `dom` | `16.3.3` / `6.9.1` / `14.6.13` / `10.4.1` | DOM testing helpers (dev) |
| `eslint` / `typescript-eslint` / `prettier` / `@eslint/js` / `globals` | `10.15.0` / `8.73.0` / `3.10.1` / `10.0.1` / `17.14.0` | Linting and code formatting (dev) |
| `@types/node` / `@types/react` / `@types/react-dom` | `26.6.6` / `19.3.0` / `19.3.0` | TypeScript ambient declarations (dev) |
