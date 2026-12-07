Merqo, Phase 9-lite: Security sweep, zero-data screens, fresh-start check

The master brief and Phases 1 to 8B and all their rules remain in force. You work alone in G:\Merqo on main. This is a short hardening pass, no new business features. Out of scope: any setup screen, setup token, Getting started page, data export, hardware page, a second deployment, AI. Do not touch JAVA_GUIDE.md (cancelled). Do not start Phase 10.

0. Operating rules (follow exactly)
First action: save this prompt verbatim as docs/PHASE9_SPEC.md, create docs/PHASE9_PROGRESS.md with the slice list, commit both.
Read each file at most once, in full, never in line ranges. Write whole files with one create call. Decide and write. If anything fails twice, stop, write the exact error and a NEXT STEP into docs/PHASE9_PROGRESS.md, commit, and end the turn.
Run only the tests you changed; run the full suite once at the end through scripts\run-tests.bat. After each slice: tests, mvnw -o -B spotless:apply, frontend lint, typecheck and tests (when the frontend changed), update the progress file, git add -A, git commit -m "Phase 9: <slice>". Never end a turn with uncommitted work.
Never create locations in tests (Phase 1 asserts exactly 4). Privacy tests parse responses with Jackson and assert keys are absent.
Step 0: git status, git log --oneline -5, check PostgreSQL on 5432 (start G:\tools\pgtx2\bin\pg_ctl.exe -D G:/pgdata if down). Confirm Phase 8B is committed and pushed (read docs/PHASE8B_PROGRESS.md; if not, push it and run scripts\check-live.ps1 first, fixing any failure). Run scripts\run-tests.bat once; it must be green.
1. Slice A: security and robustness sweep

Check each item. Fix what is wrong, with a test for each fix, and write one line per item (OK, fixed, or documented limit) into docs/PHASE9_PROGRESS.md.

Security headers on API and frontend responses (via the Pages Function and/or the backend): X-Content-Type-Options: nosniff, Referrer-Policy, X-Frame-Options: DENY (or CSP frame-ancestors 'none'), and a conservative Content-Security-Policy that does not break the app. Check that the production build still loads with it (inline styles, fonts, the print stylesheet and the Receipt SVG must keep working), and note exactly what the policy allows.
Cookies: Secure, HttpOnly, SameSite=Lax still hold behind the proxy; session idle and absolute timeouts apply; logout invalidates the session server-side (a replayed old cookie gets 401).
Throttles survive a restart: login throttling, PIN throttling and integration rate limiting are database-backed (prove with a test that reads the stored rows, not by restarting the JVM).
Error bodies: unexpected exceptions return a generic RFC 7807 body with the correlation id, never a stack trace, SQL, class names or file paths (test with a deliberately failing endpoint in the test profile only).
Size limits: request body limits on the integration API, CSV import and JSON endpoints return a clean 413 or 422 instead of an error or a hang; deeply nested JSON is rejected safely.
Database recovery (important for the free host): after the database connection drops (Supabase pause, restart or a network blip), the app recovers without a manual restart. Configure the connection pool for this (validation or keepalive, a sensible max lifetime below the host's idle cut-off, a short connection timeout), and add a test that breaks a pooled connection (for example terminating the backend connection with pg_terminate_backend from a second connection) and shows the next request succeeds. The /health/ping endpoint must report DOWN while the database is unreachable and recover when it returns.
Dependencies: list direct backend and frontend dependencies with versions in docs/ARCHITECTURE.md and flag any that are end-of-life (say plainly if you cannot check online).
Secrets in git: confirm no .env, key or password is tracked (git ls-files | findstr /i "env secret key pem"), and that .env.example holds only placeholders.
2. Slice B: zero-data screens

A real shop starts empty, so every screen must work with no data.

The dashboard, all reports and the Action Center render cleanly with zero data: no NaN, no Infinity, no division by zero, no blank cards. Empty states say what to do next (for example "No sales yet. Open a cash session in Point of sale to make the first sale.") with a button to the right screen.
Add next-action empty states to the main list screens that lack one: Locations, Products, Inventory, Transfers, Suppliers, Purchase orders, Orders, Shipments, Payments, Sales history, Staff (People).
Backend: run each report endpoint against an empty far-year range and against a database with no sales at all, and assert valid JSON with zero figures and null margins (never an error).
Frontend tests: the zero-data dashboard, five list empty states, and the report pages with an empty response.
3. Slice C: fresh-start check (local, no deployment)
scripts/start-fresh.bat: creates a new empty local database merqo_fresh, starts the backend with DEMO_MODE=false, INITIAL_OWNER_USERNAME=owner, INITIAL_OWNER_PASSWORD=a-long-local-test-password-1, and mock courier, payment and website modes, then tells the student what to open. A matching scripts/stop-fresh.bat stops it and drops the database after confirmation.
scripts/smoke-fresh.ps1 (it starts nothing; a real cookie jar; PASS or FAIL per step; never prints secrets or session ids). Against that backend:
GET /auth/status shows demoMode: false; GET /demo/accounts returns 404.
The owner logs in and is forced to change the password; change it and log in again.
Set the business profile (name, phone, address, receipt footer).
Create a warehouse as the order desk and two branches; create a category and a brand.
Import a small CSV of 6 products with opening stock at the warehouse; check stock.
Create a manager and a cashier, assign them, and check the manager's scope.
As the cashier, open a cash session, make a sale, and fetch the receipt.
Send a signed website order through the integration API (create an integration key first), confirm it as the owner, and check the reservation.
Set a cost schedule, then read the overview: net sales is not zero and the four numbers are separate.
Download profit.csv and check it has a header and rows.
Read the Action Center and the dashboard endpoints with no errors.
Run it once yourself against a locally started fresh backend and put the full output in your report. Then drop the merqo_fresh database. Fix any bug it finds (with a test) before finishing.
4. Finish
Update TROUBLESHOOTING.md (database recovery after Supabase pause, security headers breaking something), ARCHITECTURE.md and ASSUMPTIONS.md briefly.
Extend scripts/check-live.ps1 (read-only) to check the security headers on the frontend and the API responses.
Run scripts\run-tests.bat once (all suites green) and Spotless. Final commit, git push origin main, wait for the deploy, run scripts\check-live.ps1 and report PASS or FAIL per step (the demo must keep working). If push or live check cannot run, say so plainly with the exact error.
5. Acceptance checklist
[ ] Step 0 done, spec saved, progress file created.
[ ] Security sweep items 1 to 8 each have a result line, and every fix has a test.
[ ] The database recovery test passes and the pool is configured for the free host.
[ ] Zero-data dashboard, reports and Action Center render cleanly; main lists have next-action empty states.
[ ] smoke-fresh.ps1 ran green against a fresh DEMO_MODE=false backend.
[ ] Full suite green from a clean database, Spotless clean, pushed, and check-live.ps1 passes on the demo.
6. Hand-back (short)
Slices done, partial, not started.
Test results (the full-suite count).
The security sweep results, one line per item.
The full smoke-fresh.ps1 output.
Push result and check-live.ps1 output (PASS or FAIL per step).
The exact NEXT STEP and any questions for the student. Do not start Phase 10.
