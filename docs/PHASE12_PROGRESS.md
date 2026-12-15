# Phase 12 Progress

Single-tenant Phase 11 baseline archived in branch `single-tenant-v1`. Multi-tenant SaaS Phase 12 proceeds on `main`.

- [x] Step 0: git status, git log, PostgreSQL check, Phase 11 verified (`docs/PHASE11_PROGRESS.md`), `scripts\run-tests.bat` baseline green (`734` backend + `171` frontend + ESLint + Spotless)
- [x] Slice A: Tenancy infrastructure (`V19` creating `businesses`, `login_directory`, `integration_key_directory`, `business_counters`, `merqo_app` grants; `TenantContext`, `TenantAwareDataSource` with stale-socket eviction & `RESET app.business_id`, `DatabaseRoleGuard`, `setup-db.bat` & `run-tests.bat` split roles, `TenantTestSupport`; `20/20` tests + Spotless green)
- [x] Slice B: Schema migration (`V20` adding `business_id` via default-trick across 76 tables + `business_counters`, rewriting 103 non-PK unique rules, adding leading `business_id` indexes, enabling fail-closed RLS policies across all 77 tenant tables, seeding 15 `business_counters` from existing sequences; `docs/TENANCY.md`; `TenancySchemaLintIntegrationTest` + `5/5` tenancy tests + Spotless green)
- [ ] Slice C: Application changes (`TenantOwned` on tenant entities, `NumberService`, `TenantProvisioningService`, scoped advisory locks, native SQL / settings / audit / demo / integration / service scoping)
- [ ] Slice D: Authentication and entry points (`login_directory` login, session `business_id` + security context repository, `integration_key_directory`, `/demo/*` scoped, `INITIAL_OWNER_*` bootstrap, `GET /auth/me` business info + frontend header + suspended message)
- [ ] Slice E: Background work (poller, cost backfill, cleanup, startup jobs iterate ACTIVE businesses with fail-closed `TenantContext` + tests)
- [ ] Slice F: Isolation test suite (`TenantIsolationIntegrationTest`: GET endpoint sweep, reports/CSV/Action Center/native SQL totals, per-tenant uniqueness, integration API, tampered ID writes, session/suspension isolation, concurrency, statement-count tests)
- [ ] Slice G: Docs and deployment (`TENANCY.md`, `DEPLOY.md`, `GO_LIVE.md`, `SETUP.md`, `TROUBLESHOOTING.md`, `ARCHITECTURE.md`, `ASSUMPTIONS.md`, `smoke-local.ps1` multi-tenant smoke + local run, full `scripts\run-tests.bat`, Spotless, final commit)
