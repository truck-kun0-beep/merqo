Merqo, Phase 11: Practical fixes

You work in the repository you are opened in (the new repo). Earlier rules remain in force: default deny, AccessContext checks, 404 out of scope and 403 missing permission, rules in plain Java, Money, append-only history, RFC 7807 errors. Do not touch JAVA_GUIDE.md. Do not start Phase 12.

0. Operating rules
First action: save this prompt verbatim as docs/PHASE11_SPEC.md, create docs/PHASE11_PROGRESS.md, commit both.
Read each file at most once, in full, never in line ranges. Write whole files with one create call. If anything fails twice, stop, write the exact error and a NEXT STEP into the progress file, commit, and end the turn.
Run only the tests you changed; run the full suite once at the end via scripts\run-tests.bat. After each slice: tests, mvnw -o -B spotless:apply, frontend lint, typecheck and tests, progress file, git add -A, git commit -m "Phase 11: <slice>".
Never edit an applied Flyway migration (use the next free version). Never create locations in tests where an existing test asserts a fixed location count. Privacy tests use Jackson key checks, never JSONPath != null.
Reproduce first for every bug: write a test that fails because of the bug, through the same path the user takes (real rendered page, real request body), then fix it.
Step 0: git status, git log --oneline -5, check PostgreSQL on 5432 (start G:\tools\pgtx2\bin\pg_ctl.exe -D G:/pgdata if down), run scripts\run-tests.bat; it must be green. If it is not, stop and report the exact failures. Do not push unless a remote origin exists.
1. Slice A: allocation rule cannot be saved

Symptom (Costs, Allocation, "New allocation rule", active rule EQUAL from 2026-11): clicking "Save allocation rule" shows "The request could not be read. Check the JSON body and the HTTP method."

Find the real cause by reproducing it: the exact request the page sends versus what the allocation controller accepts. Check: the month format (2026-12 from a month input versus a full date), the method enum name, the shares array for each method, the HTTP method and path, and Jackson date handling.
Fix at the source. Test every method (EQUAL, BY_SALES, CUSTOM_PERCENT with shares summing to exactly 100) at the HTTP level with the exact body the screen sends, and by rendering the real page and submitting it.
Improve the generic handler for unreadable request bodies (HttpMessageNotReadableException): the problem response keeps the stable error code and adds a safe errors[] list with the field path and what was expected (for example effectiveMonth: expected a month like 2026-12). Never echo the submitted values or any stack trace. Test it.
Sweep: every other month or date input in the frontend (costs grid entry and schedule, cost preview, report date range, promotion dates, supplier and PO dates, cash session dates) must have a test that submits the real form and asserts the request body matches what the backend accepts. Fix any mismatch you find and list them.
2. Slice B: remove partial delivery completely

Partial delivery is not practical. Remove it everywhere:

Backend: PARTIAL_DELIVERED in ShipmentStatus, its mapper entries, the progression and OrderShipmentSync rules, the needs_review flag where it exists only for partial delivery, the resolve-partial endpoint and service, the shipment_partial_returns entity and table (new migration drops the table), partial-return handling in ShipmentReturnRules, error codes used only by it, the Demo Console and demo data for it, Action Center or exceptions list entries for it, OpenAPI.
Courier mapping: a courier status that means "partial delivery" now maps to UNKNOWN, which already appears in the Shipping exceptions list, so staff resolve it with the existing manual override (to DELIVERED or DELIVERY_FAILED). Keep unknown strings non-fatal.
Legacy rows: existing event rows may contain the old value. Loading them must never fail: add a tolerant converter that reads the legacy value as UNKNOWN. Do not update append-only rows.
Finance: the Phase 8 rule "delivered quantity = ordered minus partial returns" becomes simply the ordered quantity. Update the fact queries, docs/DEFINITIONS.md and every test that depended on partial deliveries (known-answer and oracle tests).
Frontend: the review dialog, the partial-delivery action, status pills, filters, mock data and tests. Help Center topics and glossary or FAQ entries.
Tests: no remaining reference (grep -ri "partial_deliver\|partialdeliver\|resolve-partial\|partial delivery" over backend, frontend, docs, scripts; report the result, allowing only a migration comment and the legacy converter test); a legacy value loads as UNKNOWN; a partial-delivery courier string becomes UNKNOWN and appears in exceptions; the smoke script no longer has partial steps.
3. Slice C: categories and brands, delete and search
Delete: a category or brand with no products (and, for a category, no child categories) can be physically deleted; otherwise return 409 CATEGORY_IN_USE or BRAND_IN_USE with a message that says to deactivate instead. Permission PRODUCT_EDIT. Audit CATEGORY_DELETED and BRAND_DELETED with the name. Update the Phase 2 "never delete" wording: unreferenced master data may be deleted.
Search: GET lists accept q (case-insensitive contains), active filter, pagination and sort by name; categories search matches children and returns their parents so the tree stays readable.
Frontend: a search box on Categories and Brands, an active filter, product counts, a Delete button shown only when allowed and a confirm dialog; if blocked, the server message plus a "Deactivate instead" button. The inline "+ New category / + New brand" in the product form keeps working and also searches.
Tests: delete unreferenced; blocked with products; blocked with child categories; audit rows; search and filters; permission 403; scope unchanged; frontend delete and search flows.
4. Slice D: search by name in the point of sale
On the POS screen add a product search box next to the scan input: type a product name, SKU, or part of a barcode and see results as you type (debounced, at most 20), each result showing name, size and colour, SKU, price with the active POS promotion, and available quantity at the cashier's location; out-of-stock results are shown disabled. Enter or click adds the line (or increases the quantity). Arrow keys move through results, Esc closes.
It must never steal focus from the scan input: after adding, focus returns to the scan input; F3 (or Ctrl+K) focuses the search box; the on-screen shortcut legend lists it.
Use the existing variant search endpoint scoped to POS and the cashier's location. If it does not return location availability and the POS promotion price, extend it (no cost fields for users without cost permission; Jackson key test).
Tests: results for name, SKU and partial barcode; disabled when out of stock; adding a line; focus returns to scan input after add; keyboard navigation; no cost keys for a cashier; scan flow unchanged.
5. Finish
Update Help Center topics, ASSUMPTIONS.md, DEFINITIONS.md, TROUBLESHOOTING.md briefly. Extend scripts/smoke-local.ps1: save an allocation rule of each method; delete an unused category and brand; search a product by name through the POS search endpoint; confirm there is no partial-delivery step. Run it once against a locally started backend and report the output.
Run scripts\run-tests.bat once (all green) and Spotless. Final commit. If a remote origin exists: push, wait for the deploy, run scripts\check-live.ps1 and report PASS or FAIL per step.
6. Acceptance
[ ] Step 0 green; spec and progress files saved.
[ ] Allocation rules save for all three methods; unreadable-body errors name the field; date and month inputs everywhere are tested.
[ ] Partial delivery is gone from code, data, docs and help; legacy values load as UNKNOWN; finance tests updated.
[ ] Categories and brands can be deleted when unused, searched and filtered.
[ ] POS search by name works without breaking scanning.
[ ] Full suite green, Spotless clean, smoke run reported.
7. Hand-back (short)
Slices done, partial, not started. 2. The root cause of the allocation bug in one sentence, plus the other date or month mismatches you fixed. 3. Full-suite counts. 4. The grep result from slice B. 5. Smoke output and push or live-check result. 6. The exact NEXT STEP. Do not start Phase 12.
correction, we are workig i the same repo as what were doing all along. forget about the new repo thing. work in merqo.
