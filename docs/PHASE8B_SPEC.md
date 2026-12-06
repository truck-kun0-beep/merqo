Merqo, Phase 8B: Login branding fix and second-deployment support

The master brief and Phases 1 to 8 and all their rules remain in force. You work alone in G:\Merqo on main, backend and frontend. Do not start Phase 9. Do not touch JAVA_GUIDE.md (the viva is cancelled).

0. Operating rules
First action: save this prompt verbatim as docs/PHASE8B_SPEC.md and commit.
Read each file at most once, in full, never in line ranges. Write whole files with one create call. Decide and write. If anything fails twice, stop, write the exact error and a NEXT STEP into docs/PHASE8B_PROGRESS.md, commit, and end the turn.
Run only the test classes you changed; run the full suite once at the end through scripts\run-tests.bat. After each slice: tests, mvnw -o -B spotless:apply, frontend lint, typecheck and tests, update the progress file, git add -A, git commit -m "Phase 8B: <slice>". Never end a turn with uncommitted work.
Never create locations in tests (Phase 1 asserts exactly 4). Privacy tests parse responses with Jackson and assert keys are absent.
Step 0: git status, git log --oneline -5, check PostgreSQL on 5432 (start G:\tools\pgtx2\bin\pg_ctl.exe -D G:/pgdata if down), run scripts\run-tests.bat once; it must be green.
1. Slice A: the login page must never show the business name

The bug: the owner changed business.name in Settings to "Monoform". The public login page (shown to everyone, including logged-out devices) now shows that name next to the Merqo logo. The business name must appear only inside the signed-in app.

Required behavior:

GET /auth/status (public) no longer returns businessName. It keeps setupRequired, demoMode and whatever else is not business data. Remove the field from the DTO, the OpenAPI, the frontend types and the docs.
GET /auth/me (authenticated) returns businessName (the business.name setting, falling back to "Merqo" when blank).
The login page, the setup notice, the forced change-password page, the "waking up" screen, the not-found page for logged-out users, the browser tab title (index.html <title>) and the favicon all use the fixed product name Merqo and the existing Merqo logo. They never read the business setting.
Inside the app, the header shows the business name from /auth/me (fallback "Merqo"). When Settings saves a new name, the header updates immediately (invalidate the /auth/me query). The business name is still printed on receipts exactly as today. After logout the UI returns to the fixed Merqo branding.
No other public endpoint may expose business.name or any business setting. Check GET /demo/accounts and the integration endpoints and fix any leak.

Tests:

Backend: set business.name to a distinctive value, then assert (Jackson whole-body) that GET /auth/status contains no businessName key and the distinctive string appears nowhere in it; GET /auth/me for a logged-in user contains it; the same check for GET /demo/accounts; the default-deny enumeration still passes.
Frontend: render the login page with a status mock and assert the heading is "Merqo" even when the signed-in user's business name is "Monoform"; render the app header with /auth/me returning "Monoform" and assert it shows that name; saving Settings updates the header; the document title is "Merqo".
2. Slice B: support a second, real deployment from the same repository
The Cloudflare Pages Function functions/api/[[path]].ts reads the backend address from an environment variable BACKEND_ORIGIN. If it is not set, it falls back to the current https://merqo.onrender.com, so the existing demo deployment keeps working with no changes. Validate the value (must be https:// and a bare origin) and fail with a clean 503 problem body when invalid. Never forward arbitrary client-chosen hosts. Add or update a test for the function if the repo has a harness for it, otherwise a unit-level test of the origin validation helper.
Update scripts/check-live.ps1 to accept -FrontendUrl and -BackendUrl parameters (defaults unchanged) and update render.yaml and .env.example if relevant.
Verify, with a test or a documented local check, that with DEMO_MODE=false and INITIAL_OWNER_USERNAME, INITIAL_OWNER_EMAIL (optional) and INITIAL_OWNER_PASSWORD (at least 10 characters) set, a fresh empty database starts, creates exactly one owner, GET /auth/status shows demoMode: false, GET /demo/accounts returns 404, and the owner can log in. (Existing tests may already cover this; point to them in the progress file or add what is missing.)
Write docs/GO_LIVE.md, a click-by-click guide for the real deployment, kept separate from the demo:
A new Supabase project (name it differently from the demo one; record the region and the session-mode connection string format).
A new Render web service from the same repository, with a table of every environment variable and its value rule: DEMO_MODE=false, INITIAL_OWNER_USERNAME, INITIAL_OWNER_EMAIL, INITIAL_OWNER_PASSWORD, PUBLIC_ORIGIN, CORS_ORIGINS, the database variables, COURIER_MODE=mock, PAYMENT_MODE=manual, WEBSITE_MODE, INTEGRATION_SECRET_KEY (explain how to generate a random value locally without pasting it into any chat or document), and which variables must differ from the demo service.
A new Cloudflare Pages project from the same repository with BACKEND_ORIGIN set to the new Render URL.
First login with the owner account, change the password, set the business name in Settings, and work through setup (locations, staff, products or CSV import, stock, integration key, costs).
The free uptime monitor on /api/v1/health/ping every 10 minutes for the real service only; the demo service is left unpinged so Render's free hours are not used up. Tell the student to re-check Render's current free-tier hour limits before relying on this layout.
A weekly scripts\backup-db.bat routine and a restore note.
Lost owner password: RESET_OWNER_PASSWORD_ON_START steps and removing the flag afterwards.
A clear warning: never reuse the demo database for real data, never put keys or passwords in git, chat or screenshots, and remember the one-owner rule.
How to switch courier and payment modes from mock when real credentials exist.
Update DEPLOY.md with a short pointer to GO_LIVE.md and a table showing which settings differ between the demo and real deployments.
3. Finish
Run scripts\run-tests.bat once (all backend and frontend suites green) and Spotless. Final commit, git push origin main, wait for the deploy, run scripts\check-live.ps1 against the demo and report PASS or FAIL per step (the demo must keep working and the login page must show "Merqo"). If the push or the live check cannot run, say so plainly with the exact error.
4. Acceptance checklist
[ ] The public status endpoint no longer returns the business name; the login page always shows Merqo and the Merqo logo; the tab title is Merqo.
[ ] The header shows the business name inside the app and updates when Settings is saved; receipts still print it.
[ ] No public endpoint leaks business settings (tested).
[ ] The Pages Function uses BACKEND_ORIGIN with a safe fallback; the demo is unaffected.
[ ] A fresh DEMO_MODE=false backend with INITIAL_OWNER_* creates one owner and works (tested or pointed to existing tests).
[ ] GO_LIVE.md is complete and click-by-click.
[ ] Full suite green from a clean database, Spotless clean, pushed, live check run (or the exact failure recorded).
5. Hand-back (short)
Slices done, partial, not started.
Test results (the full-suite count).
Push result and the check-live.ps1 output (PASS or FAIL per step).
Where each acceptance item is proven (test names).
The exact NEXT STEP and any questions for the student. Do not start Phase 9.
