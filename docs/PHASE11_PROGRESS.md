# Merqo — Phase 11 Progress

Status legend: `[x]` done, `[~]` in progress / partial, `[ ]` not started

> Note: `JAVA_GUIDE.md` untouched. Do not start Phase 12.

## Slices
- [ ] **Step 0**: Save `docs/PHASE11_SPEC.md` and `docs/PHASE11_PROGRESS.md`, commit both, check `git status`, `git log --oneline -5`, PostgreSQL on 5432, run `scripts\run-tests.bat`
- [ ] **Slice A**: Allocation rule cannot be saved + `HttpMessageNotReadableException` field hints + frontend date/month sweep
- [ ] **Slice B**: Remove partial delivery completely (backend, migrations, courier mapping, legacy converter, finance, frontend, Help Center, smoke script)
- [ ] **Slice C**: Categories and brands delete and search (`PRODUCT_EDIT`, `409 CATEGORY_IN_USE`/`BRAND_IN_USE`, audit, tree search, frontend UI)
- [ ] **Slice D**: Search by name in Point of Sale (debounced search, keyboard nav, stock/promo display, focus return to scan input)
- [ ] **Finish**: Update docs & Help Center, extend & run `scripts/smoke-local.ps1`, run `scripts\run-tests.bat` + Spotless, final commit, push & `scripts/check-live.ps1`

NEXT STEP: Complete Step 0 baseline checks and `scripts\run-tests.bat`.
