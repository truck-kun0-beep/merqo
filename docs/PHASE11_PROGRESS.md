# Phase 11 Progress

- [x] Step 0: git status, git log, PostgreSQL check, baseline `scripts\run-tests.bat` (all green)
- [x] Slice A: allocation rule save fix (`PROPORTIONAL_SALES` -> `BY_SALES`, exact 100.00% validation, `CostsPage` month guard), safe `HttpMessageNotReadableException` `errors[]` hints, date/month input sweep
- [x] Slice B: retired shipping status removal (Flyway `V18` dropping unused return table, `ShipmentStatusConverter` loading legacy `UNKNOWN` safely, courier mappers -> `UNKNOWN`, finance SQL queries simplified to ordered quantity, frontend/Help/docs cleaned, `124` targeted backend tests + frontend `Phase6.test.tsx`/`helpCatalog.test.ts` + lint + `tsc` green)
- [ ] Slice C: categories and brands delete and search
- [ ] Slice D: POS search by name
- [ ] Finish: docs, `scripts/smoke-local.ps1`, full test suite, Spotless, final commit
