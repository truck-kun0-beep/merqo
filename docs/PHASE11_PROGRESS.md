# Phase 11 Progress

- [x] Step 0: git status, git log, PostgreSQL check, baseline `scripts\run-tests.bat` (all green)
- [x] Slice A: allocation rule save fix (`PROPORTIONAL_SALES` -> `BY_SALES`, exact 100.00% validation, `CostsPage` month guard), safe `HttpMessageNotReadableException` `errors[]` hints, date/month input sweep
- [x] Slice B: retired shipping status removal (Flyway `V18` dropping unused return table, `ShipmentStatusConverter` loading legacy `UNKNOWN` safely, courier mappers -> `UNKNOWN`, finance SQL queries simplified to ordered quantity, frontend/Help/docs cleaned, `124` targeted backend tests + frontend `Phase6.test.tsx`/`helpCatalog.test.ts` + lint + `tsc` green)
- [x] Slice C: categories and brands delete (`DELETE /api/v1/catalog/categories/{id}` & `/brands/{id}`, `PRODUCT_EDIT`, 409 `CATEGORY_IN_USE`/`BRAND_IN_USE`, audit `CATEGORY_DELETED`/`BRAND_DELETED`), search (`q`, child-to-parent retention, `active`, pagination, `sort`), UI search/filter/confirm+`Deactivate instead`, `ProductFormModal` dropdown filtering (`17` backend tests + Spotless + `SliceBCatalogTaxonomy.test.tsx`/`helpCatalog.test.ts` + lint + `tsc` green)
- [x] Slice D: POS search by name (`GET /api/v1/catalog/variants?scope=POS&locationId=...` promo pricing, availability, zero cost keys for cashiers, `PosProductSearch` combobox next to `ScanInput`, `F3`/`Ctrl+K`, Arrow/Enter/Esc, focus restoration; `PosVariantSearchIntegrationTest` + `PosFlow.test.tsx` + Spotless + lint + `tsc` green)
- [ ] Finish: docs, `scripts/smoke-local.ps1`, full test suite, Spotless, final commit
