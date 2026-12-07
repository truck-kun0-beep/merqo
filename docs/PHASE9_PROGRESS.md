# Merqo — Phase 9-lite Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

> Note: `JAVA_GUIDE.md` skipped (viva cancelled). Do not start Phase 10.

## Slices
- [ ] **Step 0**: Housekeeping (`git status`, `git log --oneline -5`, PostgreSQL on 5432, verify Phase 8B committed/pushed in `docs/PHASE8B_PROGRESS.md`, baseline `scripts\run-tests.bat`)
- [ ] **Slice A**: Security & robustness sweep (items 1–8: security headers + CSP, cookies/timeouts/logout replay, DB-backed throttles & rate limits, generic RFC 7807 error bodies, size/nesting limits, Hikari DB recovery + `/health/ping` DOWN/UP, direct dependencies inventory in `docs/ARCHITECTURE.md`, secrets-in-git audit)
- [ ] **Slice B**: Zero-data screens (empty dashboard/reports/Action Center rendering + next-action empty states on 11 list screens + backend empty-DB/far-year report tests + frontend zero-data tests)
- [ ] **Slice C**: Fresh-start check (`scripts/start-fresh.bat`, `scripts/stop-fresh.bat`, `scripts/smoke-fresh.ps1`, local run against `merqo_fresh`, bug fixes + tests, cleanup)
- [ ] **Finish**: Update `docs/TROUBLESHOOTING.md`, `docs/ARCHITECTURE.md`, `docs/ASSUMPTIONS.md`, extend `scripts/check-live.ps1` for security headers, full `scripts\run-tests.bat` + Spotless, commit, push, deploy, live check (`scripts\check-live.ps1`)

## Security Sweep Results (Slice A)
1. Security headers & CSP: *(pending)*
2. Cookies, timeouts & logout replay: *(pending)*
3. DB-backed throttles & rate limiting: *(pending)*
4. Generic RFC 7807 error bodies: *(pending)*
5. Request size & JSON nesting limits: *(pending)*
6. Database recovery & `/health/ping`: *(pending)*
7. Dependencies inventory & EOL check: *(pending)*
8. Secrets in git & `.env.example` check: *(pending)*

NEXT STEP: Commit Phase 9 spec/progress files, complete Step 0 checks and baseline `scripts\run-tests.bat`.
