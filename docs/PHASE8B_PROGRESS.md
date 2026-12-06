# Merqo — Phase 8B Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

## Slices
- [ ] **Step 0**: Housekeeping (`git status`, `git log --oneline -5`, PostgreSQL on 5432, baseline `scripts\run-tests.bat`)
- [ ] **Slice A**: Login branding fix — remove `businessName` from public `/auth/status`, return it on authenticated `/auth/me`, keep public/logged-out UI & browser tab/favicon fixed to `Merqo`, display `businessName` only in signed-in header (with immediate invalidation from Settings) and receipts, verify no public endpoint leaks settings, backend + frontend tests, docs.
- [ ] **Slice B**: Support a second, real deployment from the same repository — configurable `BACKEND_ORIGIN` in `functions/api/[[path]].ts` with validation & `503` problem response + tests, `-FrontendUrl`/`-BackendUrl` on `scripts/check-live.ps1`, `render.yaml`/`.env.example` check, `DEMO_MODE=false` + `INITIAL_OWNER_*` fresh-DB verification, `docs/GO_LIVE.md`, `DEPLOY.md` update.
- [ ] **Finish**: Full `scripts\run-tests.bat`, Spotless, final commit, push `main`, live deployment check against demo (`scripts\check-live.ps1`), confirm login page shows `Merqo`.

NEXT STEP: Complete Step 0 housekeeping and baseline suite verification.
