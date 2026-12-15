# TROUBLESHOOTING.md

**What to do when something does not work.**

---

## 1. Local setup

### `psql` is not recognized

PostgreSQL is installed but not on the PATH.

```powershell
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" --version
```

If that works, either add `C:\Program Files\PostgreSQL\17\bin` to the PATH
(*System Properties → Environment Variables → Path → Edit*), or set `PGBIN`
before running the scripts:

```powershell
$env:PGBIN = "C:\Program Files\PostgreSQL\17\bin"
scripts\setup-db.bat
```

### `scripts\setup-db.bat` says "Could not create the database"

PostgreSQL is not running. Start the service:

```powershell
Get-Service postgresql* | Start-Service
```

Or check whether the password in `.env` matches the one you chose during the
PostgreSQL installation.

### `scripts\setup-db.bat` reports "role postgres does not exist"

The PostgreSQL superuser has a different name. Find it:

```powershell
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -d postgres -c "\du"
```

Then put that name in `DB_USER` in `.env`.

### The backend stops with "Connection refused"

The database is not running, or `DATABASE_URL` points somewhere else. Test the
connection directly:

```powershell
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -d merqo -c "SELECT 1"
```

### The backend stops with "FATAL: database merqo does not exist"

Run `scripts\setup-db.bat`.

### The backend stops with "password authentication failed"

The `DB_PASSWORD` in `.env` does not match. Reset it:

```powershell
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -d postgres -c "ALTER ROLE postgres WITH LOGIN PASSWORD 'yourpassword';"
```

### Port 8080 is already in use

```powershell
Get-NetTCPConnection -LocalPort 8080 | Select-Object OwningProcess
Stop-Process -Id <the number>
```

Or change `PORT` in `.env`.

### The frontend cannot reach the backend

The Vite dev server proxies `/api` to `VITE_API_PROXY_TARGET`, which defaults to
`http://localhost:8080`. If the backend runs elsewhere, set it in `.env`:

```dotenv
VITE_API_PROXY_TARGET=http://localhost:9090
```

Then restart the frontend.

---

## 2. Tests

### The backend integration test fails with "connection refused"

The `merqo_test` database does not exist or PostgreSQL is not running.

```powershell
scripts\setup-db.bat
```

### "Flyway cannot validate the migration"

Some migration file was changed after it was applied. Flyway checksums the
file. During development the safe fix is to rebuild the test database:

```powershell
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -d postgres -c "DROP DATABASE merqo_test;"
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -d postgres -c "CREATE DATABASE merqo_test;"
```

> **Never do this to the hosted database.** It would delete the data.

### The tests pass locally but fail on the free instance

The hosted database is reached through the **session mode pooler**. The
transaction mode pooler would break row locking. See A17 in
[ASSUMPTIONS.md](ASSUMPTIONS.md).

### The frontend test says "Failed to resolve import vitest"

```powershell
cd frontend
npm install
```

### The backend tests fail on a second run (`AuthAndScopingIntegrationTest` / `LoginAndSessionIntegrationTest`)

Integration tests run against the real `merqo_test` PostgreSQL database, and concurrency/POS tests create non-rolled-back users and failed login attempts. Before re-running the full backend suite after prior runs, recreate `merqo_test`:

```powershell
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -d postgres -c "DROP DATABASE IF EXISTS merqo_test WITH (FORCE);"
& "C:\Program Files\PostgreSQL\17\bin\psql.exe" -U postgres -d postgres -c "CREATE DATABASE merqo_test;"
```

---

## 3. POS errors and behaviours

### `409 POS_SESSION_REQUIRED` when completing a sale

Every POS sale and every **cash** refund requires an `OPEN` cash session belonging to the signed-in cashier at that exact branch. Open a shift drawer first via **Open session** (`POST /api/v1/pos/sessions`). Note that in `DEMO_MODE=true`, only the demo `cashier` account starts with an open session at Dhanmondi.

### `409 SESSION_ALREADY_OPEN` when opening a cash session

A cashier can hold at most one `OPEN` cash session across all locations at any time (enforced in PostgreSQL by partial unique index `ux_cash_sessions_one_open_per_cashier`). Close the existing shift session (`POST /api/v1/pos/sessions/{id}/close`) before opening another drawer.

### `422 DISCOUNT_LIMIT_EXCEEDED`, `422 APPROVAL_INVALID`, or `423 APPROVAL_LOCKED`

- Manual discounts above the cashier's `max_discount_percent` require an unused, non-expired (5-minute) token from `POST /api/v1/pos/approvals` issued for that same cashier and branch.
- Five wrong PIN entries within 15 minutes lock approval attempts for that approver for 15 minutes (`APPROVAL_LOCKED`). In `DEMO_MODE=true`, `owner`, `manager-dm`, and `manager-ut` all have demo PIN `1234`.
- Fixed manual line discounts greater than or equal to the post-promotion unit price are rejected even with a manager token (`INVALID_DISCOUNT`).

### `409 DUPLICATE_REFERENCE` on bKash or Nagad checkout

`ux_sale_payments_trx_id` enforces global uniqueness of `(method, reference)` across all branches and time for `BKASH` and `NAGAD`. Transaction IDs are normalized to uppercase (`^[A-Z0-9]{6,20}$`); use a new TrxID for each payment.

### `422 CARD_NUMBER_REJECTED` on card payment reference

Never enter a 13-to-19 digit PAN or Luhn-valid card number in `payment.reference`. Enter only the last 4 digits or gateway approval code.

---

## 4. Deployment

### The first thing to run when the site does not work

```powershell
scripts\check-live.bat
```

The script checks the frontend, the backend, the database, the proxy, demo mode
and the demo login, and it prints one `[PASS]` or `[FAIL]` line for each. The
line under a `[FAIL]` says what to do. Start there instead of guessing.

If the project was created under another name, pass the real URLs:

```powershell
scripts\check-live.bat https://<your-project>.pages.dev https://<your-api>.onrender.com
```

### The Render build fails

Open **Render → your service → Logs** and read the first error. The most
common causes:

- **"Could not resolve dependencies"** - the build machine could not reach
  Maven Central. Retry the deploy.
- **"Dockerfile not found"** - the Dockerfile path must be `./Dockerfile` and
  the context must be `.` (the repository root).
- **"Out of memory during the Maven build"** - the Docker build stage has no
  memory limit, but a very slow machine can still time out. Retry.

### Render deploys, but every request returns 503

The backend cannot reach the database. Check in this order:

1. `DATABASE_URL` uses the **session pooler** host, not `db.<ref>.supabase.co`.
2. `DB_USER` is `postgres.<ref>`, not just `postgres`.
3. `DB_PASSWORD` is the database password, not the Supabase account password.
4. The Supabase project is not paused. Open the Supabase dashboard: a paused
   project shows a "Restore" button.

### Flyway fails during the Render startup

```
org.flywaydb.core.internal.exception.FlywayException: Unsupported Database
```

The `flyway-database-postgresql` dependency is missing from the pom. It is
there in this repository; make sure the deployed commit includes it.

### The frontend shows "Server is waking up" forever

The Pages Function cannot reach the backend.

1. Check `API_BASE_URL` in **Cloudflare Pages → Settings → Environment
   variables**. It must be the full backend URL with `https://` and no trailing
   slash.
2. Redeploy after changing it: **Deployments → Trigger deploy**.
3. Open the Pages Function log: **Cloudflare Pages → your project → Functions
   → Logs**.

The answer of the proxy says what went wrong. Open the developer tools →
**Network** → the failing request → the body:

| `errorCode` | Meaning |
| --- | --- |
| `PROXY_NOT_CONFIGURED` | `API_BASE_URL` is not set on the Pages project. |
| `BACKEND_UNREACHABLE` | the backend refused the connection. It is asleep or the URL is wrong. |
| `BACKEND_TIMEOUT` | the backend did not answer in thirty seconds. |
| `BACKEND_UNAVAILABLE` | the backend answered with a gateway error of its own. |

The `correlationId` in the body ties the answer to the log lines of the
backend, so the same id can be searched in **Render → Logs**.

### The audit log shows the address of Cloudflare

That is expected. The proxy writes the address Cloudflare saw, not the header
the browser sent, so the browser cannot lie about where a request came from.
Somebody who calls the Render URL directly is therefore seen as Cloudflare.
See [ASSUMPTIONS.md](ASSUMPTIONS.md) A20.

### The frontend shows a CORS error

`CORS_ORIGINS` on Render must exactly match the Pages URL, including the
scheme, and must not have a trailing slash:

```
https://merqo.pages.dev
```

### The site works, then sleeps after 15 minutes

The free Render instance sleeps after fifteen idle minutes. Set up the uptime
monitor as described in [DEPLOY.md](../DEPLOY.md) step 6. The first request
after a sleep can take up to a minute.

### Render asks for a payment card

**Stop and report it.** Do not enter the card. The brief says: if any step
would need a card, stop and report it, do not work around it.

Note which screen asked and what it said. The likely fallback is to host the
frontend on Render as a static site together with the backend, or to use a
different free host for the backend. Both are documented in
[ASSUMPTIONS.md](ASSUMPTIONS.md) A2.

---

## 5. The browser

### Login does not work in Firefox or Safari but works in Chrome

Check that the login request goes to the **Pages** domain and not to the
Render domain. Open the developer tools → **Network** → click the login request
→ the URL must start with `https://merqo.pages.dev`.

If it points at `merqo.onrender.com`, then `API_BASE_URL` is wrong or the
proxy is not being used.

### The cookie is not sent

The session cookie must not be `SameSite=None`. With the Pages proxy the
cookie is a first party cookie, so `SameSite=Lax` is enough. A `None` cookie
is blocked by browsers that block third party cookies.

### The page is blank after a deploy

The browser cached the old `index.html`. Hard reload with `Ctrl+Shift+R`, or
open a private window.

### The sign out leaves the signed in shell on the screen

The user stays on the signed in shell and is sent to the login page at the
same time. The browser does not clear the session, so the shell keeps the
user of its cache.

Check the two things that make the sign out work:

1. the answer of the sign in carries the `XSRF-TOKEN` cookie, so the browser
   has a token that belongs to the session it is in. Without it every request
   that changes something is refused with a 403, and the sign out is one of
   them.
2. the two `Set-Cookie` headers of the answer of the sign in stay two
   headers. A proxy that joins them into one leaves the browser with one
   cookie only.

`scripts\check-live.ps1` checks both and says which one failed.

To walk the same path on your own machine, start the backend and the dev
server and run the local script:

```powershell
tools\local-signout-check.ps1 -BaseUrl http://localhost:5173
```

It prints the status of every step and the names of the cookies of every
answer, never a cookie value. The sign out has to answer 204 and the answer
of "who am I?" after it has to answer 401.

---

## 6. Getting help

When reporting a problem, include:

1. the **correlation id** from the error message, for example
   `a1b2c3d4-...`,
2. what you were doing,
3. the output of the command that failed.

The correlation id is in the `X-Correlation-Id` response header and in every log
line of that request, which makes the exact cause findable with one search.

---

## 7. Website Integration & Order Workflows

### Startup fails with `INTEGRATION_SECRET_KEY must be set when integration clients exist`

In production (`prod` profile), if any rows exist in `integration_clients`, you must set `INTEGRATION_SECRET_KEY` (any strong 32+ character string) in your environment variables before booting. In `dev` and `test` profiles a local default is preconfigured.

### Webhook calls fail with `401 SIGNATURE_EXPIRED` or `401 INVALID_SIGNATURE`

- Ensure your clock is synchronized (default allowed replay window is ±300 seconds, configured via `integration.signature_window_seconds`).
- Compute `HMAC-SHA256(secret, timestamp + "." + rawRequestBody)` over the exact raw request bytes (or empty string `""` for `GET` requests).
- Do **not** include browser session cookies (`MERQO_SESSION`) on `/integration/v1/**` calls, and do **not** send `X-Merqo-Key` headers on `/api/v1/**` staff endpoints.

---

## 8. Payments, Verification, Refunds & COD

### Startup fails because `PAYMENT_MODE=live` is not implemented

Set `PAYMENT_MODE=manual` (default for production without direct gateway credentials) or `PAYMENT_MODE=mock` (demo/testing with `mock_provider_transactions`). Live bKash/Nagad gateway integration is reserved behind `PaymentVerifier` (`BkashPaymentVerifier`) and intentionally fails closed if enabled prematurely.

### `Check with provider` returns `503 VERIFIER_UNAVAILABLE`

`POST /api/v1/payments/{id}/check` only runs when `PAYMENT_MODE=mock` (and `GET /api/v1/auth/status` returns `providerCheckEnabled: true`). In `manual` mode, use **Verify / Reject** (`POST /api/v1/payments/{id}/verify`) with manual statement/SMS evidence.

### `409 DUPLICATE_REFERENCE` on an online order or POS checkout

Non-rejected bKash and Nagad TrxIDs are unique system-wide across both POS `sale_payments` and online `order_payments`. If a website claim was entered against the wrong order or mistyped, verify whether a **Pending** payment exists under **Payments → To verify** — rejecting a pending claim releases its TrxID immediately.

### `403 SELF_VERIFICATION_NOT_ALLOWED` or `403 SELF_APPROVAL_NOT_ALLOWED`

Non-owners cannot approve or reject their own refund requests, and when `payments.require_separate_verifier` is enabled in **Settings → Payments and COD**, non-owners cannot verify payments they recorded themselves. Ask a peer verifier or the owner to complete the second step.

### `409 BOOKING_OUTCOME_UNKNOWN` on order booking retry

A previous courier HTTP request timed out or failed with `5xx`, leaving an unresolved `UNKNOWN` row in `courier_booking_attempts`. Click **Check with courier** (`POST /api/v1/orders/{id}/shipments/check-booking`) so Merqo queries the courier by merchant reference (`orderNumber`) to adopt an existing consignment or mark the attempt safe to rebook.

### `429 REFRESH_TOO_SOON` when clicking Refresh on a parcel

Manual parcel refresh is rate-limited to once every 30 seconds per shipment to protect courier API quotas. Wait 30 seconds before refreshing the same parcel again.

### `409 COURIER_NOT_CONFIGURED` in `COURIER_MODE=live`

Environment variables for the chosen courier (`PATHAO_*` or `STEADFAST_*`) are missing or incomplete. Run `scripts\courier-probe.bat` to verify variable presence without printing secrets, or record the consignment manually with **Enter manual consignment**.

---

## 9. Procurement, Receiving & Supplier Ledger Errors

### `409 SUPPLIER_HAS_BALANCE` or `409 SUPPLIER_HAS_OPEN_ORDERS` when deactivating a supplier

A supplier cannot be deactivated while holding a non-zero ledger balance or any open PO (`APPROVED`, `SENT`, `PARTIALLY_RECEIVED`). Receive or cancel/close short any open POs and record a payment or credit adjustment so the balance reaches `0.00` before deactivating.

### `403 SELF_APPROVAL_NOT_ALLOWED` on `POST /purchase-orders/{id}/approve`

Non-owners cannot approve a draft PO they created when `procurement.require_po_approval=true`. Ask another `PO_APPROVE` holder or the owner to approve it, or disable the setting under **Settings → Procurement** if self-approval is intended for `PO_CREATE` holders.

### `422 PRICE_VARIANCE_NOTE_REQUIRED` or `409 RECEIPT_EXCEEDS_ORDERED` on receiving

- When a `PO_APPROVE` / owner user overrides a line unit cost by more than `procurement.price_variance_percent` (default `5%`), enter an explanatory **Line note**.
- Quantities above `outstanding` require a line note and are capped at `ordered + floor(ordered * procurement.over_receipt_tolerance_percent / 100)` (default `10%`). Non-approvers always receive at the PO price without overriding cost.

### `409 DUPLICATE_SUPPLIER_INVOICE` or `422 PAYMENT_NOTE_REQUIRED`

- Supplier challan/invoice numbers must be unique per supplier (`ux_goods_receipts_supplier_challan`). Check existing receipts on the PO or supplier before submitting.
- Overpaying a supplier (creating/increasing an advance) requires an explanatory note (`PAYMENT_NOTE_REQUIRED`), and card PAN patterns are rejected in challans/notes/references (`CARD_NUMBER_REJECTED`).

### No WhatsApp button appears on a supplier or PO message dialog

WhatsApp `wa.me` links only appear when a valid mobile number (or explicit WhatsApp number) is normalized to international `8801...` digits (`ContactLinks`). Landline numbers get a `tel:` **Call supplier** link only, and the user can click **Copy message** to paste the generated text manually.

---

## 10. People Assignments, Branch Fulfilment & Settings (Phase 7B)

### `409 PRIMARY_MANAGER_EXISTS` when assigning a user to a branch

Only appointing a **Manager** (`AssignmentType.MANAGER`) requires a single active primary manager per branch. Staff accounts (`AssignmentType.STAFF`) and warehouses (`STAFF` only) can be assigned freely without hitting `PRIMARY_MANAGER_EXISTS`. If appointing a new primary manager, confirm replacement in **People → User → Assignments** (which sends `replaceExisting: true`).

### `422 VALIDATION_FAILED` on saving user permission overrides

`PUT /api/v1/users/{id}/overrides` rejects duplicate `(permission, locationId)` pairs and conflicting `ALLOW` + `DENY` overrides on the same permission and location scope (`V13`). Edit or remove the existing override row instead of adding a duplicate.

### `409 SHIPMENT_ACTIVE` when changing order fulfilment location

Once a parcel has been booked (`shipments` row exists), `PUT /api/v1/orders/{id}/fulfillment-location` refuses to move the reservation so courier records and reserved stock never diverge. Cancel an un-picked shipment first if you need to re-allocate to another branch.

### Technical webhook settings missing in Settings screen

`integration.signature_window_seconds` lives under the **Advanced** section at the bottom of **Settings**, collapsed by default to keep business settings focused. Click **Show Advanced** to view or adjust it.

---

## 11. Costs, Profit Reports & Action Center (Phase 8)

### `422 COST_NOTE_REQUIRED` when saving a cost entry or schedule

Merqo requires a non-blank explanatory `note` whenever editing a calendar month earlier than the current `Asia/Dhaka` month, or when changing an existing positive monthly cost by more than 50%. Enter a short note explaining the variance or late invoice and resubmit.

### `422 RANGE_TOO_LARGE` on Overview or Reports

Reporting queries are bounded to at most **366 inclusive Asia/Dhaka days** per request to keep constant-memory `GROUP BY` execution predictable on 512 MB hosts. Narrow your custom `from..to` date window or split the comparison across months.

### `422 ALLOCATION_INVALID` when saving a `CUSTOM_PERCENT` rule

All eligible locations (`BRANCH` + active `WAREHOUSE` locations) must be included with non-negative percentages that sum strictly to **`100.00%`**. Check the live total badge on **Cost allocation** before saving.

### Managers cannot see employee pay, central costs, or `Profit & Loss` CSV export

By design (`FinanceVisibility`):
- **Employee salaries** (`MANAGER_PAY`, `STAFF_PAY`) and **Capital ledger** require owner / `COST_EDIT_FIXED`.
- **Company-wide totals and Central costs** require `DASHBOARD_COMPANY_VIEW` / `OWNER`.
- **Gross/Operating profit & `profit.csv`** require both `FINANCE_REPORT_VIEW` and `COST_VIEW`.

### Custom Business Name missing in header after editing Settings

Ensure the latest Flyway migration (`V16__fix_settings_text_value_type.sql`) has been applied so `business.name` allows arbitrary shop names instead of integer-typed defaults (`"Merqo"` fallback is shown when blank).

---

## 12. Database Connection Recovery & Security Hardening (Phase 9-lite)

### `/api/v1/health/ping` reports `503` (`DOWN`) after free-tier PostgreSQL idle sleep

Free-tier PostgreSQL hosts (e.g. Supabase) close idle TCP connections between requests. Merqo configures HikariCP (`maxLifetime: 240000`, `keepaliveTime: 60000`, `connectionTimeout: 5000`, `validationTimeout: 2000`) plus pgJDBC `connectTimeout=5`, `socketTimeout=15`, and `tcpKeepAlive=true`, and `HealthController.ping()` retries the lightweight `SELECT 1` probe once to evict a stale socket before reporting `DOWN`. If `/api/v1/health/ping` still returns `503`, wait 30–60 seconds for the database instance to wake and retry. Never bypass or weaken the health probe.

### CSP violation or missing security header behind Cloudflare Pages

`SecurityConfiguration` sets `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, and `Content-Security-Policy` on backend responses, while `frontend/public/_headers` (for static assets) and `frontend/functions/api/[[path]].ts` (for proxied `/api/*` calls) enforce the same headers at the Cloudflare Pages edge. If a browser reports blocked inline scripts or styles:
- Confirm `frontend/dist/index.html` contains zero inline `<script>` tags (`style-src 'self' 'unsafe-inline'` is retained only for print components).
- Verify `scripts/check-live.ps1` passes the Step 1 (`frontend`) and Step 3 (`proxied API`) header assertions.

### `413 PAYLOAD_TOO_LARGE` or `400 BAD_REQUEST` on deep/large JSON payloads

`RequestSizeLimitFilter` rejects non-multipart bodies over **1 MB** (`413`), `/integration/**` raw-body verification caps payloads at **256 KB** (`413`), and Jackson `StreamReadConstraints` caps JSON nesting depth at **100**, document length at **1 MB**, and string length at **1 MB** (`400 BAD_REQUEST` with no Java class names or stack trace in RFC 7807 `ProblemDetail`). For large catalog uploads, use multipart CSV import (`/api/v1/imports/catalog`, `1 MB` cap).

### Fresh local run against an empty database (`DEMO_MODE=false`)

Use `scripts\start-fresh.bat` (creates empty PostgreSQL `merqo_fresh`, starts backend with `DEMO_MODE=false`), `powershell -ExecutionPolicy Bypass -File scripts\smoke-fresh.ps1` (verifies onboarding, locations, CSV catalog import, stock transfer, branch-scoped POS sale, signed website order, advance payment, costs, and P&L reports end to end), and `scripts\stop-fresh.bat` (stops port `8080` and drops `merqo_fresh`).

---

## 13. Phase 11 Practical Fixes

### `400 BAD_REQUEST` ("The request could not be read...") with field details in `errors[]`

Check the response `errors[]` array: malformed dates, `YYYY-MM` month fields, numbers, or enum names include safe expectation hints such as `effectiveMonth: expected a month like 2026-12` or `method: expected one of EQUAL, BY_SALES, CUSTOM_PERCENT` without echoing submitted values.

### `409 CATEGORY_IN_USE` or `409 BRAND_IN_USE` when deleting a category or brand

Only master-data entries with zero referencing products (including deactivated ones), zero sub-categories, and (for categories) zero supplier/stock-count links can be physically deleted. Click **Deactivate instead** in the delete dialog (or deactivate the item first) so historical catalog and sales records stay intact.

### Courier status showing `UNKNOWN` on Shipping exceptions

Any unmapped or retired courier status maps non-fatally to `UNKNOWN` and surfaces in **Shipping → Exceptions**. Staff resolve it via manual status override (`DELIVERED` or `DELIVERY_FAILED`) with a reason.

### Out-of-stock item disabled in POS `F3` / `Ctrl+K` product search

POS product search checks live available stock (`onHand - reserved`) at the cashier's active branch. Restock or transfer stock to that branch before billing, or press `F2` / `Esc` to return to the barcode scanner.

---

## 14. Multi-Tenancy, Split Database Roles & PostgreSQL RLS (Phase 12)

### `permission denied for table ...` or `permission denied for sequence ...` at runtime

The application connects as `DB_USER` (`merqo_app`), which is intentionally an unprivileged non-owner role with `NOBYPASSRLS`.

- Run `scripts\setup-db.bat` locally so `merqo_app` exists and holds schema/table grants, or run the `CREATE ROLE merqo_app` + `GRANT` / `ALTER DEFAULT PRIVILEGES` SQL snippet from [docs/TENANCY.md](TENANCY.md) as `postgres`.
- When adding a new migration, ensure `V19`+ grant conventions (or `GRANT ... TO merqo_app` guarded by `IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'merqo_app')`) are included if needed.

### Queries return empty results (`0` rows) or writes fail with `violates row-level security policy`

PostgreSQL RLS is **fail-closed**: every tenant table enforces `business_id = NULLIF(current_setting('app.business_id', true), '')::uuid`. If a code path, test, background job, or manual `psql` session runs without `TenantContext` bound to an active `business_id` (or `SET app.business_id = '...'`), reads safely return zero rows and inserts/updates are blocked by RLS.
- In backend jobs/scripts/tests, wrap tenant-scoped work in `TenantContext.runWith(businessId, ...)` or `TenantContext.callWith(businessId, ...)`.
- Remember to use `TenantTestSupport` (or the default `@BeforeEach` / test listener) when executing direct repository calls outside HTTP requests.

### Startup fails in `DatabaseRoleGuard` (`superuser`, `BYPASSRLS`, or table ownership)

`DatabaseRoleGuard` intentionally aborts startup in `prod` and `test` profiles if `DB_USER` has `SUPERUSER`, `BYPASSRLS`, or owns tenant tables (for example if Supabase's `postgres` user was put in `DB_USER`). Set `FLYWAY_USER` / `FLYWAY_PASSWORD` to `postgres.<PROJECT_REF>` and `DB_USER` / `DB_PASSWORD` to `merqo_app.<PROJECT_REF>`.

### `403 TENANT_SUSPENDED` on sign-in, session requests, or integration webhooks

The business row in `businesses` has `status = 'SUSPENDED'`. Restoring `status` to `'ACTIVE'` takes effect immediately on the next request without clearing sessions or rotating integration keys.
