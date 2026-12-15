# SETUP.md - Local development on Windows 11

This guide takes a fresh Windows 11 machine to a running Merqo. Everything is a
click in a normal application or a double click on a `.bat` file. No Linux
server, no SSH, no Docker.

**Time needed:** about 30 minutes the first time, 5 minutes afterwards.

---

## 1. What you need to install

Install these four things, in this order. Each link is the official download
page.

| # | Software | Version | Download |
| --- | --- | --- | --- |
| 1 | **JDK 21** | 21 LTS | <https://adoptium.net/temurin/releases/?version=21> |
| 2 | **PostgreSQL** | 17 or newer | <https://www.postgresql.org/download/windows/> |
| 3 | **Node.js LTS** | 20 or newer | <https://nodejs.org/en/download> |
| 4 | **Git** | any current version | <https://git-scm.com/download/win> |

### 1.1 JDK 21

1. Open <https://adoptium.net/temurin/releases/?version=21>.
2. Download the **JDK 21** `.msi` file for Windows x64.
3. Double click it and accept the defaults. Tick "Set `JAVA_HOME` variable" if
   the installer offers it.
4. Open a **new** PowerShell window and check:

```powershell
java -version
```

You must see `21.x`. If you see another version, `JAVA_HOME` points at the
wrong JDK. Fix it in *System Properties → Environment Variables* and open a new
terminal.

### 1.2 PostgreSQL

1. Open <https://www.postgresql.org/download/windows/> and download the
   installer.
2. Run it. The defaults are fine, with two exceptions:
   - **Password**: choose one and write it down. You will need it in `.env`.
   - **Port**: leave `5432`.
3. Keep **pgAdmin** ticked if you want a graphical tool, it is useful for
   looking at the data.
4. When the installer finishes, PostgreSQL is already running as a Windows
   service. Check it:

```powershell
Get-Service -Name postgresql*
```

The status should be `Running`.

> **Note:** the installer adds `psql` to the PATH only for new terminals. If
> `psql` is not found, add `C:\Program Files\PostgreSQL\17\bin` to the PATH, or
> set the `PGBIN` variable in the scripts.

### 1.3 Node.js LTS and Git

Install both with the default options. Check them:

```powershell
node -v
npm -v
git --version
```

---

## 2. Get the code

```powershell
git clone <your-repo-url> merqo
cd merqo
```

If you do not have a GitHub repository yet, create one at
<https://github.com/new> (make it private or public, both work), then push:

```powershell
git remote add origin <your-repo-url>
git push -u origin main
```

---

## 3. Create the `.env` file

The `.env` file holds your local settings. It is **never** committed, because
`.gitignore` already excludes it.

```powershell
copy .env.example .env
```

Open `.env` in Notepad and set the PostgreSQL passwords and URL:

```dotenv
FLYWAY_USER=postgres
FLYWAY_PASSWORD=the-password-you-chose-in-the-postgresql-installer
DB_USER=merqo_app
DB_PASSWORD=merqo_app_local
DATABASE_URL=jdbc:postgresql://localhost:5432/merqo
```

Flyway uses `FLYWAY_USER` (the schema owner) to apply migrations, while the backend application pool runs under `DB_USER` (`merqo_app`, an unprivileged login role with `NOBYPASSRLS`) so PostgreSQL Row Level Security isolates tenants at the database boundary.

Everything else can stay as it is. `DEMO_MODE=true` shows the demo experience.

> **Never commit `.env`.** Only `.env.example` belongs in git. Check with
> `git status` before you commit.

---

## 4. Create the databases

Double click **`scripts\setup-db.bat`**, or run it from PowerShell:

```powershell
scripts\setup-db.bat
```

It creates the databases `merqo` (development) and `merqo_test` (tests), creates or updates the unprivileged `merqo_app` application role (`NOSUPERUSER NOBYPASSRLS`), grants database/schema privileges, and verifies the `FLYWAY_USER` migration role from your `.env`.

Expected output:

```
[OK]   Created database merqo
[OK]   Created database merqo_test
[OK]   Role postgres can log in with the password from .env
```

Running it twice is harmless: it skips the databases that already exist.

---

## 5. Start Merqo

Double click **`scripts\start-all.bat`**.

It opens two windows:

| Window | What it is | Address |
| --- | --- | --- |
| `Merqo backend` | Spring Boot on port 8080 | <http://localhost:8080> |
| the current one | Vite dev server on port 5173 | <http://localhost:5173> |

The first start builds the backend jar and downloads the Maven dependencies, so
it takes a few minutes. Later starts take seconds.

Open **<http://localhost:5173>**. The home page shows the backend health:
application `UP`, database `UP`.

With `DEMO_MODE=true` the backend writes the demo locations and the demo
accounts into the database at every start. The login page then shows the demo
accounts, and one click signs you in. The seed is idempotent, so starting the
backend twice gives the same rows as starting it once.

### What the demo seed writes in Phase 2

The seed now writes the whole shop, so there is something to look at on the
first run:

| What | What it holds |
| --- | --- |
| The catalogue | The categories, the brands, the products and the variants with their barcodes, their selling prices and their costs. |
| The opening stock | The stock of the variants at the warehouse and at the branches. |
| The promotions | The discounts that apply at the counter, the ones for the online channel, and the ones that are scheduled or already over. |
| The transfers | The transfers in the states `REQUESTED`, `APPROVED`, `DISPATCHED`, `PARTIALLY_RECEIVED` and `RECEIVED`. |
| The counts | A stock count that has been applied. |
| The adjustments | A stock adjustment that was flagged as unusual. |

### The demo accounts and the demo locations

| Key | Account | Where |
| --- | --- | --- |
| `owner` | Demo Owner | Everywhere. |
| `manager-dm` | Demo Manager (two branches) | Dhanmondi and Mirpur. |
| `manager-ut` | Demo Manager Uttara | Uttara only. |
| `cashier` | Demo Cashier | Dhanmondi. |
| `orders` | Demo Online Orders | The warehouse. |
| `warehouse` | Demo Warehouse | The warehouse. |

| Code | Location | Kind |
| --- | --- | --- |
| `WH` | Main Warehouse | Warehouse, and the place the online orders are fulfilled from. |
| `DM` | Dhanmondi | Branch. |
| `MP` | Mirpur | Branch. |
| `UT` | Uttara | Branch. |

Sign in as `manager-dm` to see the scoping: the stock of Dhanmondi and Mirpur
is there, the warehouse stock and Uttara are not.

### The frontend talks to its own origin

The Vite dev server proxies `/api/*` to `http://localhost:8080`, exactly like
the Cloudflare Pages Function does in production. The browser therefore only
ever calls `http://localhost:5173/api/...`, which is why the session cookie
behaves the same in development and in production.

To point the dev server at a different backend, set `VITE_API_PROXY_TARGET` in
`.env`.

---

## 6. Stop Merqo

Double click **`scripts\stop-all.bat`**, or press `Ctrl+C` in the two windows.

---

## 7. Run the tests

```powershell
scripts\run-tests.bat
```

This runs:

1. the backend unit tests (`Money`, `BusinessTime`), which need no database,
2. the backend integration tests, which use the real `merqo_test` database,
3. the frontend tests with Vitest,
4. the frontend lint.

### Running only the backend

```powershell
cd backend
mvnw.cmd clean verify
```

### Running only the frontend

```powershell
cd frontend
npm install
npm run test
npm run lint
npm run build
```

---

## 8. The business settings

The business values live in the database, not in the code, and the owner edits
them on the **Settings** screen. Phase 2 added one setting:

| Key | What it means | Type | Default |
| --- | --- | --- | --- |
| `inventory.default_reorder_point` | The reorder point a variant uses when it has no policy row of its own. A variant is low on stock when the available stock is at or below it. A reorder point of zero means "do not warn about this variant". | whole number | `5` |

It is edited under **Settings → Inventory**. The owner only may change it, and
the value takes effect on the very next request, because nothing is cached.

The other Phase 2 values already existed:

| Key | What it means | Default |
| --- | --- | --- |
| `tax.rate_percent` | The tax rate of the whole shop. A product with a rate of its own wins over this one. | `0` |
| `tax.inclusive` | Whether the prices already carry the tax. | `false` |
| `threshold.unusual_adjustment_value` | The value at cost above which a stock adjustment is flagged as unusual. | `5000.00` |

---

## 9. Testing the POS without hardware

Merqo POS requires no physical barcode scanner or thermal receipt printer during
development or verification:

1. **Scan by typing (`ScanInput`)**: sign in as the demo cashier
   (`cashier`, Dhanmondi branch) where an open cash session is already seeded.
   Focus the POS scan box, type a barcode (for example `890TE100BLK01` for
   Classic Cotton Tee Black, `890TE100WHT01`, or `890HO200M01`), and press
   `Enter`. Any USB HID barcode scanner works the same way because it acts as
   a keyboard that types characters followed by `Enter`.
2. **Server barcode lookup**: the live lookup hits
   `GET /api/v1/catalog/lookup?barcode=...&scope=POS&locationId=...` to return
   the active variant price, active POS promotion, effective tax, and branch
   available stock.
3. **Discount override without hardware**: enter a manual line or bill discount
   above the cashier's `max_discount_percent` (`5%`), then enter the seeded
   demo approval PIN `1234` in the manager override step to obtain a single-use
   token from `POST /api/v1/pos/approvals` (or update your PIN via
   `PUT /api/v1/auth/approval-pin`).
4. **Print to PDF / thermal 80mm preview**: after checkout, click **Print
   receipt** (or **Reprint** in Sales History). In Chromium / Edge / Firefox,
   select **Save as PDF** as the print destination to verify the formatted 80mm
   receipt layout (`businessName`, branch address/phone, `MQ-<year>-<6 digits>`
   receipt number, item breakdown, payment reference, and `DUPLICATE RECEIPT`
   watermark on reprints). Plain-text thermal formatting is also tested in
   `PlainTextReceiptRenderer`.

---

## 10. Useful URLs while developing

| URL | What it shows |
| --- | --- |
| <http://localhost:5173> | The frontend home page with the health report |
| <http://localhost:8080/api/v1/health> | The backend health report as JSON |
| <http://localhost:8080/api/v1/health/ping> | The trivial ping the uptime monitor calls |
| <http://localhost:8080/swagger-ui.html> | The interactive API documentation |
| <http://localhost:8080/v3/api-docs> | The OpenAPI description as JSON |
| <http://localhost:8080/actuator/health> | The Spring Boot health endpoint |

---

## 11. Common problems

See [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) for the full list. The
three most common ones:

**"psql not found"** - PostgreSQL is not on the PATH. Restart the terminal, or
add `C:\Program Files\PostgreSQL\17\bin` to the PATH, or set `PGBIN` in the
script.

**"Connection refused" on the health page** - the backend is not running or
PostgreSQL is not running. Check `Get-Service postgresql*` and look at the
`Merqo backend` window for the error.

**Port already in use** - another program uses 8080 or 5173. Run
`scripts\stop-all.bat`, or change `PORT` in `.env` and the port in
`frontend/vite.config.ts`.

---

## 12. Next step

Sign in on <http://localhost:5173>. With `DEMO_MODE=true` the login page
shows the demo accounts; one click signs you in. The demo locations, the demo
accounts, the demo catalogue, Phase 3 POS history, Phase 4 demo webshop
orders, and Phase 5 payments, refunds, and COD settlements are seeded on startup.

To test Phase 5 mock payment verification locally:
- Start the backend with `PAYMENT_MODE=mock` (the default `PAYMENT_MODE=manual` disables automatic provider checks).
- Use the **Demo Console** (`Simulate provider payment` / `POST /api/v1/demo/simulate-payment`) or seeded overdue claims, then verify or run **Check with provider** from an order or **Payments → To verify**.
- Use `scripts\smoke-local.ps1` to verify the full Phase 4–5 HTTP workflow end-to-end against a local JAR.

To simulate external website orders locally against a running backend without extra tools:

```powershell
# PowerShell simulator
tools\website-simulator\send-order.ps1 -Sku TE-100-BLK -UnitPrice 750.00 -Replay

# Node.js simulator
node tools/website-simulator/send-order.mjs --sku TE-100-BLK --price 750.00 --replay
```

Or run the full Phase 4 local HTTP verification flow: `scripts\smoke-local.ps1`.

Then follow [DEPLOY.md](DEPLOY.md) to put Merqo online.

## Phase 6 Courier Simulation & Shipping Setup

- Local shipping tests and `smoke-local.ps1` default to `COURIER_MODE=mock` where `MockCourierAdapter` simulates both Pathao and Steadfast via `mock_courier_state`.
- Demo Console (Owner, `DEMO_MODE=true`) provides `Simulate courier parcel status` (`POST /api/v1/demo/simulate-courier-status`) with one-click `Advance next step`.
- To verify a sandbox/live courier account safely without creating a parcel, populate `PATHAO_*` or `STEADFAST_*` in your environment and run `scripts\courier-probe.bat`.

---

## Testing procurement without a supplier

No live supplier accounts, WhatsApp Business API credentials, or physical scanners are needed to verify Phase 7 workflows:

1. **Seeded suppliers & 90-day PO history (`DEMO_MODE=true`)**: `DemoProcurementContributor` seeds 6 suppliers (5 active Bangladeshi fabric/footwear/jewellery/wholesale suppliers with clearly fake numbers plus 1 inactive landline supplier), 15 variant links, 15 POs across all 7 statuses (`DRAFT`, `APPROVED`, `SENT`, `PARTIALLY_RECEIVED`, `RECEIVED`, `CLOSED_SHORT`, `CANCELLED`) at `WH`, `DM`, `MP`, and `UT`, multi-bucket overdue payables, and one advance balance.
2. **Supplier message dialog (no outgoing WhatsApp needed)**: open any non-cancelled PO, click **Message supplier**, toggle **Include unit prices in message**, inspect the generated `https://wa.me/880...?text=...` preview URL under **Open WhatsApp** or click **Copy message** (`tel:` **Call supplier** is shown for landline suppliers without WhatsApp).
3. **Receiving by typing a barcode (`ScanInput`)**: open any `APPROVED`, `SENT`, or `PARTIALLY_RECEIVED` PO, click **Receive goods**, type a line's barcode or SKU (e.g. `890TE100BLK01` or `TE-100-BLK`) into the scan box, and press `Enter` to increment that line's received quantity by 1; or test `warehouse` login (`PO_RECEIVE`) to verify prices are completely hidden during receiving.
4. **End-to-end automated verification**: run `scripts\smoke-local.ps1` to verify supplier creation, draft/approve/WhatsApp link/mark-sent/partial+higher-price receiving/cost update, ledger opening balance + payment + payables aging, product code & name search, restock suggestions -> draft PO, quick purchase, and Phase 7B flows (branch online fulfilment, nested categories/brands, duplicate override rejection, staff branch assignment, no `AI` permissions) against a local backend.

---

## Branch Fulfilment & Organized Settings (Phase 7B)

- **Branch online fulfilment demo orders (`DEMO_MODE=true`):** `DemoOrdersContributor` seeds `demo-ord-21` (CONFIRMED at Dhanmondi `DM`) and `demo-ord-22` (`PENDING_CONFIRMATION` for stock held only at `DM`), so confirming or inspecting availability immediately shows per-location stock pools and branch preselection without exposures on `onHand`/`reserved`.
- **Website stock sources:** Under **Settings → Orders and returns**, `online.stock_sources` defaults to `DESK_ONLY` (Main Warehouse `WH`). To aggregate online availability across selected branches, switch `online.stock_sources` to `ALL_FLAGGED` and toggle **Sells online** on branches under **Locations** (owner only).
- **Organized settings sections:** Settings are grouped into 7 business sections (`Inventory and profit alerts`, `Orders and returns`, `Payments and COD`, `Shipping`, `Procurement`, `Business and receipt`, plus collapsed **Advanced** for webhook settings). Save individual sections independently or use the sticky save bar.

---

## 13. Reading the dashboard with demo data (Phase 8)

When `DEMO_MODE=true`, `DemoFinanceContributor` extends demo history to ~60 days so every chart, report, and alert looks realistic on first sign-in:

1. **Sign in as Owner (`owner`)**:
   - Open **Overview** (`/`): compare **This month** vs **Last 30 days** across company totals (**Sales**, **Gross profit**, **Operating profit**, **Cash received** — always separated), inspect the SVG daily/weekly trend, click any `(?)` info icon to view formulas or open **Definitions** (`/reports/definitions`), sort the **Branch ranking** table (notice Uttara `UT` sits below Dhanmondi `DM` and Mirpur `MP` due to higher lease + flagged shrinkage), and browse all **15 Action Center rule types**.
   - Open **Monthly costs** (`/costs`): inspect confirmed monthly entries vs yellow **Unconfirmed** schedule badges on the current month, click **Edit** on a cell to adjust an amount and watch the live debounced **What-if profit preview** calculate operating profit before/after without saving, or open **Version history** to verify immutable audit versions. Notice **Dhanmondi Rent** steps up from `45,000` to `52,000` in month `M-1` while earlier months preserve `45,000`.
   - Open **Cost allocation** (`/costs/allocation`) and **Capital ledger** (`/capital`) to view the `CUSTOM_PERCENT` -> `EQUAL` allocation rule history, monthly paisa-exact split preview across `DM`/`MP`/`UT`/`WH`, and the `15,00,000` initial capital investment + `1,20,000` owner draw.
   - Open **Reports** (`/reports`) to explore **Profit & Loss** (including `Export P&L CSV`), **Products** (including `Export Products CSV`), **Branches**, **Staff**, and **Stock**.
2. **Sign in as Dhanmondi Manager (`manager-dm`)**:
   - Verify **Overview**, **Reports**, and **Monthly costs** are automatically scoped to assigned branches (`DM` and `MP`) with `UT` hidden, and **no company totals, central overhead rules, owner capital ledger, or per-employee salary lines** appear anywhere.
3. **Sign in as Cashier (`cashier`)**:
   - Verify **Overview** shows only the **Today at my branch** shift/receipt strip with zero financial/profit cards or finance sidebar links.
4. **Update Business Name (`business.name`)**:
   - Under **Settings → Business and receipt**, edit **Name** (e.g. `"Monoform"`) and click **Save**; both the top navigation header and customer POS receipts update immediately.

---

## 14. Multi-Tenant SaaS Isolation Verification (Phase 12)

- **Split local roles:** `scripts\setup-db.bat` configures `FLYWAY_USER` (`postgres`) for DDL migrations and `DB_USER` (`merqo_app`) with `NOSUPERUSER NOBYPASSRLS` for the running backend and test suite (`DatabaseRoleGuard` fails fast if a bypass-capable role is supplied).
- **Smoke verification (`scripts\smoke-local.ps1`):** boots the packaged backend, walks through Phases 4–11 on the demo business, provisions an isolated second business via the `dev`-only endpoint `POST /api/v1/dev/tenancy/businesses`, logs in as its owner, creates tenant-B records, and verifies HTTP isolation across both tenants. See [docs/TENANCY.md](docs/TENANCY.md) for architecture details.
