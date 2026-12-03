Merqo, Phase 7B: Fix pass (UI bugs, brands and categories, procurement screens, branch fulfilment, remove AI, settings layout)

The master brief and Phases 1 to 7 and all their rules remain in force, except where this prompt explicitly changes one (Slice D replaces the Phase 4 rule that only the online warehouse can fulfil online orders; Slice E removes the AI assistant). You work alone in G:\Merqo on main, backend and frontend. Do not start Phase 8.

0. Operating rules (follow exactly)
First action: save this entire prompt verbatim as docs/PHASE7B_SPEC.md and commit it. Create docs/PHASE7B_PROGRESS.md with the slice list and commit it.
Read each file at most once, in full. Never read in line ranges. Never re-read a file already read.
Write whole files with one create call. Avoid many tiny edits.
Decide and write. If anything fails twice, stop, write the exact error and a NEXT STEP line into the progress file, commit, and end the turn.
Run only the test classes you changed. Run the full suite at the end of a slice group and once at the end, through scripts\run-tests.bat.
After each slice: tests, mvnw -o -B spotless:apply, frontend lint, typecheck and tests, update the progress file, then git add -A and git commit -m "Phase 7B: <slice>". Never end a turn with uncommitted work. Mark a slice done only when its tests pass.
Never edit an applied Flyway migration (V13 or the next free number). Adding columns must not update existing rows of append-only tables.
Never create locations in tests (Phase 1 asserts exactly 4). Every test creates its own data.
Reproduce first. For every bug in slices A to C, first write a test that fails because of the bug, then fix it. The existing suites passed while these bugs existed, so the new tests must go through the same path the user takes: render the real page or form component with realistic data (a prefilled claim, a default role, a selected supplier), submit it, and assert the exact request body. Do not mock the component under test.
Step 0: git status, git log --oneline -5, check PostgreSQL on 5432 (start G:\tools\pgtx2\bin\pg_ctl.exe -D G:/pgdata if down), run scripts\run-tests.bat once, and make sure it is green before changing anything.
1. Slice A: four UI and validation bugs (reproduce, then fix)

A1. Record payment and Record COD collection fail with "Invalid input: expected string, received number". Open the real Record payment form on an order with a website claim (the prefill case) and the COD collection form. The Zod schema and the form values disagree on types (likely amount, or a numeric TrxID prefilled as a number). Fix the root cause: form fields hold strings, convert to numbers only at submit, and the schema validates the string form. Then audit every Zod schema and form in frontend/src for the same mismatch (amounts, quantities, references, ids that look numeric, selects whose values are numbers) and fix all of them. Add a test per form that submits it with prefilled and typed data. Include: record payment, verify payment, refund request and payout, COD collection, settlement, supplier payment and adjustment, opening balance, PO editor, receiving, quick purchase, stock adjustment, product and variant forms, promotion form, POS payment, approval PIN.

A2. Permission overrides can be added many times.

UI: a permission already present in the override list (same permission and same location scope) must not be addable again: disable it in the picker or replace the existing entry, and show it once.
Server: PUT /users/{id}/overrides rejects duplicate (permission, location) pairs with 422 VALIDATION_FAILED and a clear message, and there must be a database unique index on (user, permission, location) with null locations treated as equal (use two partial unique indexes or COALESCE). A migration must first remove existing duplicates (this table is mutable, deleting duplicates is allowed), keeping the latest.
Tests: UI cannot add twice; server rejects duplicates; a conflicting ALLOW and DENY for the same pair is also rejected with a clear message.

A3. Cannot assign staff or managers to a location ("primary manager exists"). Reproduce through the real People detail screen: assign a staff account to a branch that has a manager, assign a manager account to a branch with no manager, assign a manager to a branch that has one (replace flow), assign staff to the warehouse, assign a manager to the warehouse. Find whether the screen sends the wrong assignment type, or the server mis-evaluates AssignmentRules. Fix at the source, and:

The role dropdown offers only valid options for the account type and the location type (a staff account can only be staff there; warehouses accept only staff; a manager account can be manager or staff).
When the server returns PRIMARY_MANAGER_EXISTS, show a confirmation ("Replace the current manager of <branch>?") that retries with replaceExisting=true. Never show the raw message prefix "This assignment is not allowed: ...".
Map each assignment error code to its own clear message.
Tests: every case above at the HTTP level and through the rendered screen.

A4. Clicking one button turns every button in the section green. Seen in Shipping, Payments, Inventory, Suppliers (the Quick purchase page) and Settings > Integration. Find the shared cause: likely a Button or Tabs state shared across instances (a pending or success flag from one mutation applied to all, a group or :focus-within CSS rule, a module-level variable). Fix it in the shared component, not page by page. Add a test that renders two sibling buttons, clicks one, and asserts the other's class names do not change.

2. Slice B: brands and categories screens

The backend has category and brand endpoints, but no visible screen. Add them:

Sidebar: Catalog > Categories and Brands (gated by PRODUCT_VIEW to see, PRODUCT_CREATE or PRODUCT_EDIT to change).
Categories: tree view with parent (max depth 2 as the server enforces), create, rename, move, activate and deactivate, product counts; the server's CATEGORY_IN_USE shown clearly.
Brands: list, create, rename, activate and deactivate.
In the product create and edit form, category and brand dropdowns get a "+ New category" and "+ New brand" inline option that creates and selects it without leaving the form.
Tests: create, rename, deactivate blocked while products exist, inline creation selects the new item, permission hiding.
3. Slice C: procurement screens (product search, supplier filter, quick purchase, draft PO)

Reproduce first. Open the real PO editor and Quick purchase page as the owner and as a restricted user, submit a minimal valid PO and quick purchase, and capture exactly what fails (likely the A1 string/number mismatch, a missing idempotency key, or a permission check that does not match the screen). Fix the root cause on the backend or frontend as appropriate. Then:

Product search in the PO editor and Quick purchase: a normal search box (product name, product code, SKU, barcode, partial match, results as you type with debounce, keyboard selectable) next to the ScanInput. Reuse the Phase 2 variant search endpoint.
Supplier-aware filtering: after a supplier is chosen, the search and the picker default to that supplier's products: variants linked to the supplier plus variants the supplier ever delivered (from receipt history). A visible toggle "Show all products" removes the filter (and a small badge marks products not previously supplied by this supplier). Add the backend support you need (for example a supplierId filter on the variant search, or a dedicated GET /suppliers/{id}/orderable-variants?q= endpoint) with scope and money-visibility rules unchanged.
Quick purchase and draft PO must each work end to end for the owner. Add integration tests for the exact request bodies the screens send and Vitest tests that submit the real forms.
4. Slice D: online orders can be fulfilled from branches (replaces a Phase 4 rule)

New rule. Website orders still arrive at the online desk (the primary online-fulfillment warehouse), and online staff keep working there. But the stock for an order can be reserved and shipped from any active location that has stock, chosen by staff. Branch staff ship the parcel themselves (outside Merqo). Record this reversal in ASSUMPTIONS.md and in the Phase 4 section of ARCHITECTURE.md.

Data (new migration):

orders.fulfillment_location_id (nullable; null means the order desk location). Backfill is allowed (orders are mutable).
locations.sells_online (boolean, default false; set true for the current online-fulfillment warehouse). The existing single is_online_fulfillment flag stays as the order desk (where orders arrive and where order, payment and shipping permissions are checked).
Setting online.stock_sources with values DESK_ONLY (default) and ALL_FLAGGED.

Behavior:

Website availability (GET /integration/v1/stock): DESK_ONLY keeps today's formula. ALL_FLAGGED is max(0, sum over locations with sells_online of max(0, on_hand - reserved - location online_safety_stock) - soft_holds). Update OnlineAvailabilityCalculator (plain Java, unit tests for both modes, never negative). The owner toggles sells_online per location (owner only, audited) and the setting in Settings.
Staff view: GET /orders/availability?sku= and the order detail show, for each line, the availability at every active location (on hand, reserved, available, minus nothing for soft holds), and a computed list "can fully fulfil from: ...". Money and cost never appear. Branch stock numbers are shown to order staff only through this endpoint, in the form "available quantity" (not on hand), because order staff do not otherwise see branch stock. Document this.
Confirm takes an optional fulfillmentLocationId (default the desk location). It reserves all lines at that location, all or nothing (same INSUFFICIENT_STOCK rules, listing the lines). While CONFIRMED and before any shipment exists, staff can change the fulfilment location: PUT /orders/{id}/fulfillment-location (ORDER_CONFIRM), releasing the old reservation and reserving at the new one in one transaction, all or nothing, audited, with a history row.
Everything downstream uses the fulfilment location: cancel and decline release there; SHIPPED fulfils stock there (ONLINE_SHIPMENT movement at that location); returned parcels go to inspection at that location; the Phase 3 inspection screen works there. Permissions to see and act on an order are still checked at the desk location. A user holding ORDER_VIEW at the fulfilment location (for example a branch manager) may view the order read-only but cannot act on it (404 for others). Branch users must never see payments, customer phone history or COD data beyond what ORDER_VIEW already shows; keep the order detail response for them limited to items, status and the customer name and address needed to ship.
The phone-risk, payment, shipping and COD logic is unchanged.
Update the Phase 4, 5 and 6 invariant tests: reserved at each location equals the sum of confirmed and ready orders fulfilled from that location; the other invariants hold per location.
A POS sale at a branch cannot sell units reserved by an online order (already true through available stock; add a test for it).

Tests (all required): unit tests for the calculator in both modes and edge cases; confirm at the desk, confirm at a branch, insufficient at the chosen location with no partial reservation, change location (release and re-reserve atomically, failure leaves the old reservation), cancel releases at the right location, ship removes stock at the branch, a returned parcel lands in inspection at the branch, a branch manager can view but not act, a branch cashier gets 404, website availability in both modes, the toggle is owner-only and audited, concurrency: two orders confirming the last unit at the same branch give one success; a POS sale racing an online confirm for the last unit gives one success; a confirm racing a location change keeps a consistent state.

Frontend: the order detail availability panel (per location table, "can fully fulfil from" chips), a fulfilment-location dropdown on Confirm (defaults to the desk, preselects a location that can fully fulfil when the desk cannot, with a clear message), the change-location action while confirmed, the fulfilment location shown on the order list and detail and on the packing slip ("Ship from: Dhanmondi"), an owner section in Locations and Settings for sells online and the stock-source setting, an INSUFFICIENT_STOCK message that suggests locations that can fulfil. Vitest tests for each.

Demo data: extend the Phase 4 demo contributor so one confirmed demo order ships from Dhanmondi and one pending order is only available at Dhanmondi (so the feature can be shown). Idempotent, nothing seeded when DEMO_MODE=false.

5. Slice E: remove the AI assistant completely

The AI assistant is a future idea and is no longer in this project.

Delete the ai package, any AI endpoints, AI frontend code, and anything that mentions it in the sidebar, overview and routes.
Remove the AI_USE permission from the Permission enum, PERMISSIONS.md, the templates and the frontend. Add a migration that deletes AI_USE rows from template_permissions and user_permission_overrides (mutable tables). Update any test that asserts the permission count or the catalogue.
Remove the LLM_MODE variable and any AI key placeholders from .env.example, DEPLOY.md, SETUP.md, config and README. Remove Phase 9 from the roadmap in every document, and remove AI wording from JAVA_GUIDE.md, ARCHITECTURE.md and the master brief copy in docs/ if one exists.
Test: the permission catalogue contains no AI entry; the default-deny enumeration passes; no remaining reference with grep -ri "AI assistant\|AI_USE\|LLM_MODE" across the repo (report the grep result).
6. Slice F: settings page layout (no behavior changes)

Restructure the Settings screen into clear sections with business-friendly labels and short help text. Do not change setting keys, defaults or validation.

Inventory and profit alerts: default reorder point, dead stock days, margin drop (percentage points), supplier price rise (%), stock adjustment alert amount (BDT).
Orders and returns: order confirmation reminder (hours), COD refusal alert count, return window (days), default follow-up interval (minutes), and the new online stock source setting.
Payments and COD: require a separate verifier (toggle), payment verification deadline (hours), COD settlement delay (days).
Shipping: default parcel weight (kg), stale shipment threshold (days).
Procurement: require PO approval (toggle), price variance (%), over-receipt tolerance (%).
Business and receipt: name, address, phone, tax, receipt footer and paper width (as today).
Advanced (collapsed by default, with a warning that these are technical): signature window (seconds) and courier status polling (minutes).
Percent and unit suffixes in the inputs, validation messages from the server, one Save per section, unsaved-changes warning. Tests: sections render, Advanced is collapsed by default, a save sends only changed keys, server validation errors display.
7. Final slice G: finish
Run scripts\run-tests.bat once (all backend and frontend suites green) and Spotless. Update docs/JAVA_GUIDE.md (changed classes, viva questions such as "How is the order's fulfilment location chosen and why is the reservation moved atomically?", "Why is the order desk separate from the fulfilment location?"), ARCHITECTURE.md, ASSUMPTIONS.md, PERMISSIONS.md, SETUP.md, TROUBLESHOOTING.md.
Extend scripts/smoke-local.ps1: confirm an order from a branch and ship it from there; create a brand and a category; create a draft PO from the supplier-filtered list; run a quick purchase; assign a staff account to a branch; reject a duplicate override. PASS or FAIL per step, no secrets. Run it once against a locally started backend and report the output.
git push origin main, wait for the deploy, run scripts\check-live.ps1, report PASS or FAIL per step. If push or the live check cannot run, say so plainly with the exact error.
8. Hand-back (short, end of every session)
Slices done, partial, not started (from the progress file).
For each bug in A to C: the root cause you found, in one sentence each.
Full-suite test counts.
The grep result from Slice E.
Smoke output, push result and check-live.ps1 output.
The exact NEXT STEP.
Questions for the student. Do not start Phase 8.