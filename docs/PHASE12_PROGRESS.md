# Phase 12 Progress

Single-tenant Phase 11 baseline archived in branch `single-tenant-v1`. Multi-tenant SaaS Phase 12 proceeds on `main`.

- [ ] Step 0: git status, git log, PostgreSQL check, Phase 11 verified (`docs/PHASE11_PROGRESS.md`), `scripts\run-tests.bat` baseline green
- [ ] Slice A: Tenancy infrastructure (`businesses`, directory tables, `business_counters`, `TenantContext`, tenant-aware `DataSource`, `merqo_app` role & grants, startup role guard, `setup-db.bat` & test config, `TenantTestSupport`, context/pool-reuse/guard tests)
- [ ] Slice B: Schema migration (`business_id` everywhere via default trick, indexes, rewritten unique indexes & advisory locks, RLS + policies, counters seeded, `docs/TENANCY.md`, tenancy lint test)
- [ ] Slice C: Application changes (`TenantOwned` on tenant entities, `NumberService`, `TenantProvisioningService`, scoped advisory locks, native SQL / settings / audit / demo / integration / service scoping)
- [ ] Slice D: Authentication and entry points (`login_directory` login, session `business_id` + security context repository, `integration_key_directory`, `/demo/*` scoped, `INITIAL_OWNER_*` bootstrap, `GET /auth/me` business info + frontend header + suspended message)
- [ ] Slice E: Background work (poller, cost backfill, cleanup, startup jobs iterate ACTIVE businesses with fail-closed `TenantContext` + tests)
- [ ] Slice F: Isolation test suite (`TenantIsolationIntegrationTest`: GET endpoint sweep, reports/CSV/Action Center/native SQL totals, per-tenant uniqueness, integration API, tampered ID writes, session/suspension isolation, concurrency, statement-count tests)
- [ ] Slice G: Docs and deployment (`TENANCY.md`, `DEPLOY.md`, `GO_LIVE.md`, `SETUP.md`, `TROUBLESHOOTING.md`, `ARCHITECTURE.md`, `ASSUMPTIONS.md`, `smoke-local.ps1` multi-tenant smoke + local run, full `scripts\run-tests.bat`, Spotless, final commit)
