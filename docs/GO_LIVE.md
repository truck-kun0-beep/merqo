# Merqo — Real Production Go-Live Guide

Use this guide when launching a **real store deployment** from this repository alongside (and completely isolated from) the public demo deployment.

> [!CAUTION]
> **Read these three rules before starting:**
> 1. **Never reuse the demo Supabase database for real shop data.** Create a brand-new Supabase project with its own password.
> 2. **Never put passwords, `DATABASE_URL` strings, `INTEGRATION_SECRET_KEY`, courier tokens, or production screenshots into Git, chat, or issue tickets.**
> 3. **Remember the one-owner rule.** PostgreSQL enforces at most one `OWNER` account via a partial unique index. There is no public registration or second-owner setup endpoint.

---

## 1. Create a New Supabase Database

1. Sign in to <https://supabase.com> and click **New project** (keep your existing demo project untouched).
2. Fill in the details:
   - **Project name:** choose a clearly distinct name for the real shop (for example `monoform-prod` — **not** `merqo`).
   - **Database password:** generate a strong unique password and save it in your password manager.
   - **Region:** pick the region closest to your business and Render service (for example **Singapore (`ap-southeast-1`)** or **Mumbai (`ap-south-1`)**) and write the exact region down.
   - **Plan:** Free.
3. Wait ~2 minutes for provisioning.
4. Click **Connect** (top bar) → choose **Session Pooler** (port `5432`, **not** Transaction Pooler `:6543`, because Merqo uses prepared statements and `FOR UPDATE` stock locks).
5. Note the Session Pooler details:
   - **Host:** `aws-0-<REGION>.pooler.supabase.com`
   - **Port:** `5432`
   - **Database:** `postgres`
   - **Migration owner (`FLYWAY_USER`):** `postgres.<NEW_PROJECT_REF>`
   - **Runtime app role (`DB_USER`):** `merqo_app.<NEW_PROJECT_REF>`
   - **JDBC URL format:**
     ```text
     jdbc:postgresql://aws-0-<REGION>.pooler.supabase.com:5432/postgres
     ```
6. Open **Supabase → SQL Editor** (signed in as `postgres`) and run the SQL below to create the restricted runtime role `merqo_app` and grant permissions on **both existing objects and future objects** (choose a strong password yourself — **never** use Supabase's `postgres` role as `DB_USER` because `postgres` owns tables and can bypass PostgreSQL Row Level Security):
   ```sql
   CREATE ROLE merqo_app WITH LOGIN PASSWORD '<CHOOSE_A_STRONG_PASSWORD>'
     NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;

   GRANT CONNECT ON DATABASE postgres TO merqo_app;
   GRANT USAGE ON SCHEMA public TO merqo_app;

   -- Existing tables, sequences, and functions (V1..V18+)
   GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO merqo_app;
   GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO merqo_app;
   GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO merqo_app;

   -- Future tables, sequences, and functions created by postgres migrations
   ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
     GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO merqo_app;
   ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
     GRANT USAGE, SELECT ON SEQUENCES TO merqo_app;
   ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
     GRANT EXECUTE ON FUNCTIONS TO merqo_app;
   ```

---

## 2. Generate Local Secrets (Do Not Paste Anywhere Public)

Before opening Render, generate fresh random secrets **locally on your computer** (never reuse demo values, and never paste the outputs into chat or commit them):

**PowerShell (Windows):**
```powershell
# Generate a 32-byte base64 key for INTEGRATION_SECRET_KEY:
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
```

Or with OpenSSL / Git Bash:
```bash
openssl rand -base64 32
```

Also choose a unique owner password of **at least 10 characters** (numbers, letters, symbols; not equal to the username). Keep both temporarily in your password manager until Step 3.

---

## 3. Create a New Render Web Service

1. Open <https://dashboard.render.com> → **New +** → **Web Service**.
2. Connect the **same GitHub repository** (`merqo`), branch `main`.
3. Configure the service:
   - **Name:** use a distinct real-store service name (for example `monoform-api`, **not** `merqo`).
   - **Region:** match your Supabase region (for example **Singapore**).
   - **Runtime:** **Docker** (`Dockerfile Path`: `./Dockerfile`, `Docker Context`: `.`).
   - **Plan:** Free.
   - **Health Check Path** *(under Advanced)*: `/api/v1/health/ping`.
4. Add **every** environment variable below before clicking **Create Web Service** (you can fill `PUBLIC_ORIGIN` / `CORS_ORIGINS` right after Step 4 creates your Cloudflare Pages URL):

| Environment Variable | Real Store Value Rule | Differs From Demo? |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `prod` | Same |
| `JAVA_TOOL_OPTIONS` | `-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k -XX:+ExitOnOutOfMemoryError` | Same |
| `DATABASE_URL` | `jdbc:postgresql://aws-0-<REGION>.pooler.supabase.com:5432/postgres` (new real Supabase host) | **Yes — new DB** |
| `FLYWAY_USER` | `postgres.<NEW_PROJECT_REF>` (DDL migration owner, runs Flyway only) | **Yes — migration role** |
| `FLYWAY_PASSWORD` | Password for the new Supabase `postgres` user | **Yes — new secret** |
| `DB_USER` | `merqo_app.<NEW_PROJECT_REF>` (non-privileged app role; startup fails if bypass/owner) | **Yes — app role** |
| `DB_PASSWORD` | Password created for `merqo_app` in Step 1.6 | **Yes — new secret** |
| `DEMO_MODE` | `false` (disables demo accounts, demo login, simulator, and sample seeders) | **Yes (`false` vs `true`)** |
| `INITIAL_BUSINESS_NAME` | First tenant business display name (defaults to `My Business`) | **Yes** |
| `INITIAL_OWNER_USERNAME` | Owner's chosen login handle (`3–40` chars, `a-z`, `0-9`, `.`, `_`, `-`) | **Yes** |
| `INITIAL_OWNER_EMAIL` | Optional real owner email (or omit) | **Yes** |
| `INITIAL_OWNER_PASSWORD` | Temporary initial password (`>= 10` characters); removed or rotated after first login | **Yes** |
| `PUBLIC_ORIGIN` | New Cloudflare Pages origin, e.g. `https://monoform.pages.dev` (no trailing slash) | **Yes — new URL** |
| `CORS_ORIGINS` | Same real Pages origin (comma-separated if a custom domain is added later) | **Yes — new URL** |
| `COURIER_MODE` | Start with `mock` until Pathao/Steadfast credentials are configured, then `live` | Same initially |
| `PAYMENT_MODE` | `manual` (enables manual verification & COD tracking without mock simulator; never set `live` until gateway integration exists) | **Yes (`manual` vs `mock`)** |
| `WEBSITE_MODE` | `generic` (once live webshop keys are created) or `mock` while testing locally | **Yes (for live store)** |
| `INTEGRATION_SECRET_KEY` | Fresh 32+ character local random value generated in Step 2 (AES-GCM master key) | **Yes — new secret** |
| `SESSION_SECURE_COOKIE` | `true` (default in `prod` profile) | Same |

5. Click **Create Web Service** and wait for the build to go **Live**.
6. Copy the new Render backend origin, e.g. `https://monoform-api.onrender.com` (no trailing slash).
7. Verify backend health in logs or shell (`GET https://<your-real-backend>.onrender.com/api/v1/health/ping` returns `"status":"UP","pong":true,"database":{"status":"UP"}`).

> **Note:** On a brand-new database with `DEMO_MODE=false`, `FLYWAY_USER` applies migrations `V1`–`V21` (and grants privileges to `merqo_app`), `DatabaseRoleGuard` verifies `DB_USER` (`merqo_app`) cannot bypass RLS, `OwnerBootstrapService` creates the first `Business` (`INITIAL_BUSINESS_NAME`) and **one** `OWNER` account (`mustChangePassword=true`), and zero demo locations or demo users are inserted. See [TENANCY.md](TENANCY.md) for the multi-tenant isolation model.

---

## 4. Create a New Cloudflare Pages Project

1. Open <https://dash.cloudflare.com> → **Workers & Pages** → **Create** → **Pages** → **Connect to Git**.
2. Select the **same `merqo` repository**.
3. Configure build settings:
   - **Project name:** distinct shop name (for example `monoform`, giving `https://monoform.pages.dev`).
   - **Production branch:** `main`.
   - **Root directory:** `frontend`.
   - **Build command:** `npm run build`.
   - **Build output directory:** `dist` (or `frontend/dist` depending on how Cloudflare resolves relative to root; match your working demo project setting).
4. Under **Settings → Environment variables → Production** (and Preview if used), add:

| Variable | Value |
| --- | --- |
| `BACKEND_ORIGIN` | `https://<your-real-backend>.onrender.com` *(strictly `https://`, bare origin, NO trailing `/` or `/api`)* |

> The Cloudflare Pages Function `functions/api/[[path]].ts` validates `BACKEND_ORIGIN`. If set to `http://`, given a path/slash, or left blank, requests fail safely with HTTP `503 INVALID_BACKEND_ORIGIN`. Leaving `BACKEND_ORIGIN` unset falls back to the demo backend `https://merqo.onrender.com`, so your demo project keeps working untouched.

5. Trigger a redeploy in Cloudflare Pages so `BACKEND_ORIGIN` takes effect.
6. Go back to Render (`monoform-api`) → **Environment** and ensure both `PUBLIC_ORIGIN` and `CORS_ORIGINS` match `https://<your-real-pages>.pages.dev` (plus your custom domain if attached).
7. Verify from your workstation with the existing smoke script:
   ```powershell
   scripts\check-live.ps1 -FrontendUrl https://<your-real-pages>.pages.dev -BackendUrl https://<your-real-backend>.onrender.com
   ```
   *(Note: Step 4 in `check-live.ps1` checks demo login; on a `DEMO_MODE=false` instance you should see `GET /api/v1/health/ping -> 200`, `<title>Merqo</title>`, `demoMode: false`, `GET /api/v1/auth/status` omitting `businessName`, and `GET /api/v1/demo/accounts -> 404`.)*

---

## 5. First Sign-In and Store Setup Checklist

Open `https://<your-real-pages>.pages.dev` in a private/incognito window. The login page shows the fixed **Merqo** product name and logo (never your store name).

1. **Sign in as the initial owner:** enter `INITIAL_OWNER_USERNAME` and `INITIAL_OWNER_PASSWORD`.
2. **Complete forced password change:** choose a permanent private password. Once saved, you can optionally remove `INITIAL_OWNER_PASSWORD` from Render env vars (it is ignored once an owner already exists, unless `RESET_OWNER_PASSWORD_ON_START=true`).
3. **Set business details in Settings (`/settings`):**
   - Set **Store name** (`business.name`, e.g. `Monoform`) → the signed-in top bar and printed receipts immediately reflect it while public login remains `Merqo`.
   - Set legal name, phone, email, address, VAT (`tax.rate_percent`, `tax.inclusive`), receipt footer, and paper width (`58 mm` or `80 mm`).
4. **Create locations (`/locations`):** a fresh `DEMO_MODE=false` database starts with **0 locations** — create your real Warehouse (mark **Online fulfillment**) and retail branches (mark **Sells online** where applicable).
5. **Create staff accounts (`/users`):** create managers, cashiers, order desk, and warehouse accounts with branch assignments and permission templates. Force-reset temp passwords on first login.
6. **Load catalog and opening stock:** create categories/brands/products manually or bulk-import via **CSV Import** (`/catalog/import`), then record opening inventory via **Quick Purchase** (`/purchase-orders/quick`) or **Stock Adjustments** (`/inventory`).
7. **Create website integration keys (`/settings/integrations`)** if connecting an external storefront; save the client key ID and generated HMAC secret outside Git.
8. **Configure monthly costs & allocation (`/costs`, `/costs/allocation`):** enter branch fixed/variable costs, recurring schedules, employee pay, and central cost allocation rules (`EQUAL`, `BY_SALES`, or `CUSTOM_PERCENT`).

---

## 6. Uptime Monitor (Real Service Only)

Render's free web services sleep after 15 minutes of inactivity.

- Set up **one** free HTTP monitor (e.g. UptimeRobot) on the **real backend only**:
  - **URL:** `https://<your-real-backend>.onrender.com/api/v1/health/ping`
  - **Interval:** `10 minutes`
  - **Timeout:** `60 seconds`
- **Do NOT put an uptime monitor on the demo service.** Keeping two services continuously awake can exceed Render's free monthly instance-hour allowance; let the demo sleep when idle and wake on demand (`ServerWakingUp` handles cold starts).

> [!IMPORTANT]
> **Re-check Render's current free-tier instance hour limits in the Render Billing/Usage dashboard before relying on a 24/7 ping monitor across this layout.**

---

## 7. Weekly Backup Routine and Restore

Supabase's free plan does not provide automatic point-in-time backups. Run a **weekly** backup from your local machine:

1. Store your **real** database connection values only in your local `.env` (never committed):
   ```dotenv
   DATABASE_URL=jdbc:postgresql://aws-0-<REGION>.pooler.supabase.com:5432/postgres
   FLYWAY_USER=postgres.<NEW_PROJECT_REF>
   FLYWAY_PASSWORD=<supabase-postgres-password>
   DB_USER=merqo_app.<NEW_PROJECT_REF>
   DB_PASSWORD=<merqo_app-password>
   ```
   *(Note: `scripts\backup-db.bat` and `scripts\restore-db.bat` connect as `FLYWAY_USER` so RLS does not hide tenant rows during pg_dump exports.)*
2. Run:
   ```bat
   scripts\backup-db.bat
   ```
3. Move the generated `backups\merqo-<timestamp>.dump` file to safe offline/encrypted storage (`backups/` is git-ignored; never commit dumps).

**Restoring a backup (destructive — replaces target DB):**
```bat
scripts\restore-db.bat backups\merqo-YYYYMMDD-HHMM.dump
```
Confirm with `YES` when prompted. Double-check `.env` points to the intended database before restoring.

---

## 8. Lost Owner Password Recovery

If the owner forgets their password and cannot sign in:

1. In **Render Dashboard → Environment** for the real backend:
   - Set `INITIAL_OWNER_PASSWORD` to a new strong temporary password (`>= 10` characters).
   - Set `RESET_OWNER_PASSWORD_ON_START=true`.
2. Save changes so Render restarts once. On startup `OwnerBootstrapService` resets the single `OWNER` password hash, sets `mustChangePassword=true`, and logs an audit row (`OWNER_PASSWORD_RESET_BY_ENV`).
3. **Immediately** go back to Render → Environment, **delete** `RESET_OWNER_PASSWORD_ON_START` (or set it to `false`), and clear `INITIAL_OWNER_PASSWORD`, triggering a clean restart.
4. Sign in with the temporary password and immediately set a new permanent password.

---

## 9. Switching Couriers and Payments Beyond Mock Mode

- **Shipping couriers (`COURIER_MODE`):**
  1. Keep `COURIER_MODE=mock` while testing without courier credentials.
  2. When Pathao and/or Steadfast merchant API credentials exist, add `PATHAO_BASE_URL`, `PATHAO_CLIENT_ID`, `PATHAO_CLIENT_SECRET`, `PATHAO_USERNAME`, `PATHAO_PASSWORD`, `PATHAO_STORE_ID` and/or `STEADFAST_BASE_URL`, `STEADFAST_API_KEY`, `STEADFAST_SECRET_KEY` in Render Environment.
  3. Set `COURIER_MODE=live`. (If one courier's vars are omitted in `live` mode, startup still succeeds and that courier safely reports unconfigured until credentials are added.)
  4. Verify connectivity read-only using `scripts\courier-probe.bat`.
- **Payments (`PAYMENT_MODE`):**
  - Real deployments run with `PAYMENT_MODE=manual` so staff record customer payment claims and verify them manually against bKash/Nagad/bank statements.
  - **Do not set `PAYMENT_MODE=live`** until a live payment gateway verifier adapter is implemented (`PaymentVerifierRegistry` fails startup intentionally in `live` mode otherwise).
