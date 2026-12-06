# Merqo — Phase 8B Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

## Slices
- [x] **Step 0**: Housekeeping (`git status`, `git log --oneline -5`, PostgreSQL on 5432, baseline `scripts\run-tests.bat` exited 0: all backend, frontend, and ESLint tests passed)
- [x] **Slice A**: Login branding fix — removed `businessName` from public `GET /api/v1/auth/status` & its OpenAPI/frontend `AuthStatus` types; added `businessName` (`business.name` setting with `'Merqo'` blank fallback) to authenticated `GET /api/v1/auth/me` (`CurrentUser`); kept `LoginPage`, setup notice, `ServerWakingUp` (`/logo.png`), forced `ChangePasswordPage` / logged-out `NotFoundPage` header, and `index.html` `<title>Merqo</title>` / favicon fixed to `Merqo`; updated `AppShell` header & `OrderShippingCard` packing slip to read `user?.businessName`, and `SettingsPage` to invalidate `SESSION_QUERY_KEY` (`['session', 'me']`) on save; verified via Jackson whole-body test `AuthAndScopingIntegrationTest#businessNameNeverLeaksOnPublicEndpointsAndAppearsOnAuthMe`, `SecretsNeverLeakIntegrationTest`, `Phase8HardeningIntegrationTest` (`11/11`), Spotless (JDK 21), frontend lint, typecheck, and Vitest (`29` files / `148` tests).
- [~] **Slice B**: Support a second, real deployment from the same repository — configurable `BACKEND_ORIGIN` in `functions/api/[[path]].ts` with validation & `503` problem response + tests, `-FrontendUrl`/`-BackendUrl` on `scripts/check-live.ps1`, `render.yaml`/`.env.example` check, `DEMO_MODE=false` + `INITIAL_OWNER_*` fresh-DB verification, `docs/GO_LIVE.md`, `DEPLOY.md` update.
- [ ] **Finish**: Full `scripts\run-tests.bat`, Spotless, final commit, push `main`, live deployment check against demo (`scripts\check-live.ps1`), confirm login page shows `Merqo`.

NEXT STEP: Implement Slice B (second-deployment support across Pages Function, check-live.ps1, render.yaml/.env.example, fresh DEMO_MODE=false verification, GO_LIVE.md, and DEPLOY.md).
