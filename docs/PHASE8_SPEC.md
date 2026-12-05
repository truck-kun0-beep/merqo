Merqo, Phase 8: Editable costs, allocation, profit reports, dashboards, Action Center

The master brief and Phases 1 to 7B and all their rules remain in force. You work alone in G:\Merqo on main, backend and frontend. This is the last planned feature phase: do not invent new modules. Out of scope: payroll or salary payment records, tax filing, a double-entry ledger, forecasting, scheduled email or SMS, dismissing or snoozing insights, and any AI feature.

0. Operating rules (follow exactly)
First action: save this prompt verbatim as docs/PHASE8_SPEC.md, create docs/PHASE8_PROGRESS.md with the slice list, commit both.
Read each file at most once, in full. Never read in line ranges. Never re-read a file already read.
Write whole files with one create call. Avoid many tiny edits.
Decide and write. If anything fails twice, stop, write the exact error and a NEXT STEP line into the progress file, commit, and end the turn.
Run only the test classes you changed. Run the full suite at the end of a slice group and once at the end through scripts\run-tests.bat.
After each slice: tests, mvnw -o -B spotless:apply, frontend lint, typecheck and tests (when frontend changed), update the progress file, then git add -A and git commit -m "Phase 8: <slice>". Never end a turn with uncommitted work. Mark a slice done only when its tests pass. Another agent may continue after you.
Never edit an applied Flyway migration (use the next free version). Adding columns must not update rows of append-only tables.
Never create locations in tests (Phase 1 asserts exactly 4). Every test creates its own data (own variants, sales, orders, cost rows) and uses explicit date ranges that contain only its own data (use a far-past or far-future year per test class so shared demo data never interferes), or scopes by its own location-free keys.
Privacy tests parse responses with Jackson and assert keys are absent. Never use JSONPath != null filters.
Reproduce first, then fix for anything that looks like a bug found along the way, and test the real request bodies the screens send.
Step 0: git status, git log --oneline -5, check PostgreSQL on 5432 (start G:\tools\pgtx2\bin\pg_ctl.exe -D G:/pgdata if down), confirm Phase 7B is committed and pushed (if not, push it and run scripts\check-live.ps1 first; fix any failure before Phase 8), run scripts\run-tests.bat once and make sure it is green.
1. Scope

In scope: cost categories; effective-dated cost schedules and monthly actual entries (a grid); central (shared) costs and allocation rules; capital entries; the pure-Java profit engine; aggregated fact queries; the P&L, branch ranking, product profitability, staff, stock, debts, investment and online-performance reports; CSV export; the rules-based Action Center; the what-if preview; demo history; the matching screens (dashboard, costs, allocation, capital, reports, Action Center); definitions page; smoke and live checks.

2. Hard rules
Phase 1 to 7B rules apply: default deny (the enumeration test must cover every new endpoint), AccessContext checks in services, client location ids never trusted, 404 for out-of-scope, 403 for missing permission in scope, repositories take location-id sets, owner-aware visibility, RFC 7807, rules in plain Java testable with new, Money, UTC storage with Asia/Dhaka days, audit of sensitive actions.
Derived, never stored: every profit figure, margin, cost-for-a-period, allocation result, stock value, ranking, insight. Only the inputs are stored (cost versions, allocation rule versions, capital entries).
Append-only with database triggers (reuse merqo_reject_append_only_mutation()): cost_entry_versions, cost_schedule_versions, allocation_rule_versions, allocation_rule_shares, capital_entries. "Latest version wins" is decided by an identity column seq (never by timestamps alone, the Windows clock ties). cost_categories is mutable master data (audited). Test triggers and the absence of update and delete code paths.
Cost and profit are sensitive. Visibility is decided only by FinanceVisibility (plain Java, section 4) and enforced in every endpoint family. Absent fields are absent, never zero. Per-employee pay lines need COST_EDIT_FIXED (owner). Company-wide figures (company totals, central costs, capital, ranking across branches the caller cannot see) need DASHBOARD_COMPANY_VIEW (owner only).
Reports never load entities in a loop. SQL repositories return aggregated facts (grouped by Asia/Dhaka date, location, channel, variant); plain Java classes compute everything else. Test that the number of SQL statements of a report does not grow with data volume. Range limit 366 Dhaka days (RANGE_TOO_LARGE). The host has 512 MB RAM and a 500 MB database: no caches, no materialized tables.
Exact money: Money only, whole-number quantities, shared rounding. Allocation parts always sum exactly to the whole (largest-remainder; reuse the Phase 3 algorithm through one shared utility in common, refactor carefully and keep the Phase 3 tests green).
No new environment variables, no new runtime dependencies, no web research.
3. Definitions (implement exactly; write them to docs/DEFINITIONS.md and show them in the UI)

All periods are inclusive Asia/Dhaka days. A fact belongs to the day (Dhaka) of its event.

Net sales = product revenue excluding tax and excluding delivery charges, after discounts, minus returns.
POS: sale lines at the sale's date: line_total - tax (read the Phase 3 entity and state exactly how inclusive and exclusive tax are handled).
POS returns: at the return's date, returned quantity x sale line net unit price (reduces net sales).
Online and manual orders: recognized at the DELIVERED date (Phase 6 status history), at the order's fulfilment location (Phase 7B; the order desk if null). Line revenue = quantity x unit price, less the order-level discount_total spread over lines by the shared largest-remainder utility, for delivered quantity (ordered minus quantities returned in the Phase 6 partial-delivery resolution). Refused, returned and cancelled orders have no sales.
Delivery income = shipping_fee of orders recognized as delivered. Shown as its own line.
COGS = quantity x unit cost snapshot, recognized with the sales it belongs to. POS: sale_lines.unit_cost_snapshot. Online: the new order_lines.unit_cost_snapshot (set when the order becomes SHIPPED, from the variant's cost as of that moment; an idempotent startup backfill fills it for already shipped or delivered orders using the cost history as of the ship date). POS returns reverse COGS at the return date at the original line snapshot, for both dispositions (restock and inspection).
Gross profit = net sales - COGS. Gross margin % = gross profit / net sales x 100 (null when net sales is 0).
Inventory shrinkage (cost, positive = loss) = value of ADJUSTMENT_OUT, ADJUSTMENT_IN (gain, negative), COUNT_CORRECTION and INSPECTION_WRITE_OFF stock movements at the location, valued at the movement's unit cost or, when absent, the variant's cost as of the movement date (cost history lookup), excluding OPENING_BALANCE and adjustments whose reason is DATA_CORRECTION.
Courier fees = courier_settlement_lines.fee of settlements received in the period, attributed to the order's fulfilment location.
Operating expenses = the effective cost amounts (below) of the period plus shrinkage plus courier fees. Show each as its own line.
Operating profit = gross profit + delivery income - operating expenses. Operating margin % against net sales.
Cash received (net of refunds) = POS sale payments + verified online order payments + courier settlement amounts received - POS refunds - online refund payouts, by the date each money event happened. It is a different number from sales and from profit and must always be labelled separately. Money paid out for expenses is not tracked here (say so on the definitions page).
Debts: supplier payable (Phase 7 ledger, needs canSeeLedger); COD with courier = collected minus settled gross (Phase 5, needs COD_SETTLEMENT_MANAGE); customer advances held = netHeld of orders that are not delivered; refunds due (Phase 5/6 rule).
Stock value at cost = (on_hand + in_inspection) x current cost per location (current cost = latest cost history). Also shown: in-inspection part, goods with couriers (units shipped but not delivered, at their snapshot cost), transfers in transit (dispatched minus received minus shortage, at current cost).
Return on stock = gross profit of the period / current stock value at cost x 100 (state plainly that it uses the current value, not the period average).
Capital = sum of owner investments minus withdrawals from capital_entries (manual, owner only).
Cost month and proration. Costs are per calendar month (Dhaka). For a range, each month's amount is multiplied by days of the range inside that month / days in that month, rounded HALF_UP per cell per month.
Effective cost for a cell (location, category, employee optional) in a month: the latest cost_entry_versions row for that cell and month if one exists (source = ENTRY, confirmed); otherwise the latest cost_schedule_versions row whose effective_month is at or before that month (source = SCHEDULE, unconfirmed); otherwise 0 (source = NONE). A schedule amount of 0 ends a cost. Changing rent from 50,000 to 55,000 effective December leaves earlier months at 50,000.
Central costs (location null) are allocated per month across all active branches plus the online-fulfillment warehouse by the latest allocation rule effective for that month (EQUAL default, BY_SALES = net sales of the range inside that month with fallback to equal when the total is 0, CUSTOM_PERCENT summing to exactly 100). Parts sum exactly to the central amount. Branch operating profit includes its allocated share; company operating profit is the sum of locations.
Channels: POS, ONLINE, MANUAL. Profit by channel excludes allocated central costs and location costs (they belong to the location); show channel gross profit only.
4. Pure Java domain classes (viva core)

Framework-free, full unit tests, Javadoc naming the responsibility and the OOP concept.

Class	Responsibility
PeriodRange (record)	From and to Dhaka dates; validates order and the 366-day limit; previous() is the preceding range of equal length; days per month overlap; conversion to UTC instants
CostMonth (record)	A Dhaka calendar month with parse (2026-11), first and last day, days in month, add months; rejects invalid text
CostKind (enum), CostCategory (record)	FIXED or VARIABLE, code, label. Seeded categories: RENT, MANAGER_PAY, STAFF_PAY (fixed); ELECTRICITY, INTERNET, WATER, PACKAGING, TRANSPORT, MARKETING, OTHER (variable)
EffectiveCostResolver	Given the entry versions and schedule versions of one cell, returns EffectiveCost(amount, source, unconfirmed) per the definition
CostEditPolicy	Decides if a caller may write an entry or schedule: fixed category or central cost or allocation rule needs COST_EDIT_FIXED; variable category needs COST_EDIT_VARIABLE at the location; months older than the previous Dhaka month need COST_EDIT_FIXED and a note; a note is required when changing an existing non-zero amount by more than 50% (setting-free constant is acceptable here: document it); amount between 0 and 99,999,999.99
CostProrator	The proration rule
AllocationMethod (enum) and CostAllocator	Allocates one central amount over target locations by method; largest-remainder; CUSTOM_PERCENT validation (ALLOCATION_INVALID); deterministic tie-break by location id
LargestRemainder (common)	The shared exact-split utility, now also used by DiscountAllocator (Phase 3) and CostAllocator
ProfitFacts and ProfitCalculator	Facts in (net sales, delivery income, COGS, shrinkage, courier fees, cost lines, cash movements), ProfitLines out (all figures in the definitions, margins null on zero sales). Pure arithmetic with Money
PeriodComparison	Delta amount and percent against the previous range; percent null when the previous value is 0
ProductProfitRow	Per variant or product: units, net sales, COGS, gross profit, margin %, units returned, return rate %, discount given, discount % of list; handles zero sales
BranchRanker	Orders location rows by a chosen metric with a deterministic tie-break; computes sales per employee (active assignments, at least 1) and cancellation rate (null when no orders)
StockValuation	Value at cost, in-inspection part, with couriers, in transit; never negative units
ReturnOnStock	The formula, null when stock value is 0
FinanceVisibility	From an AccessContext and a location: canSeeSales, canSeeProfit (COST_VIEW and (DASHBOARD_VIEW or FINANCE_REPORT_VIEW) at the location, or owner), canSeeCosts (COST_VIEW), canSeeEmployeePay (COST_EDIT_FIXED or owner), canSeeCompany (DASHBOARD_COMPANY_VIEW or owner); profitLocations, salesLocations sets (owner-aware)
InsightRule (interface), Insight (record), Severity (enum)	Strategy: each rule inspects an InsightContext (scope, clock, settings, period, repositories through narrow read interfaces) and returns insights with type, severity, locationId, title, detail, target (entity type and id for the UI link). Rules are Spring beans collected into a list (Observer-like discovery as in the guards)
Policies	DeadStockPolicy, OverstockPolicy, MarginDropPolicy (points, minimum units), WeakBranchPolicy, ExpenseGrowthPolicy, OrderFollowUpPolicy (due follow-up or older than N hours), each with boundary tests
CsvWriter	RFC 4180 output with a formula-injection guard (a cell starting with =, +, -, @ or tab gets a leading apostrophe), UTF-8, Money as plain decimals
5. Data model (next Flyway version, Supabase-compatible only)

UUID keys, TIMESTAMPTZ, NUMERIC(14,2), an identity seq on every versions table.

cost_categories (mutable master): code unique, label, kind, is_active, is_system, sort_order. Seed the ten above (insert only).
cost_entry_versions (append-only): location_id (nullable = central), category_id, employee_id (nullable, only for pay categories), month (first day of month, date), amount, note, set_by, set_at, seq.
cost_schedule_versions (append-only): location_id (nullable), category_id, employee_id (nullable), effective_month (date, first of month), amount, note, set_by, set_at, seq.
allocation_rule_versions (append-only): effective_month, method, note, set_by, set_at, seq. allocation_rule_shares (append-only): rule_id, location_id, percent (for CUSTOM_PERCENT).
capital_entries (append-only): entry_type (INVESTMENT, WITHDRAWAL), amount > 0, entry_date (Dhaka date, server date, no back-dating), note required, set_by, set_at.
order_lines.unit_cost_snapshot (nullable column, mutable table) plus the backfill component. Indexes for the fact queries (for example on sales(location_id, created_at), order_status_history(to_status, created_at), stock_movements(movement_type, created_at)), only those the queries need.
Settings (add to SettingKey): threshold.margin_min_units (integer 1 to 1000, default 5), threshold.expense_growth_percent (decimal 0 to 500, default 10). Existing thresholds are reused: dead stock days, margin drop points, supplier price rise percent, unconfirmed order hours, refusal risk count, COD gap days, unusual adjustment value, payment verification overdue hours, shipping stale days.
Audit actions to add: COST_ENTRY_SET, COST_SCHEDULE_SET, COST_CATEGORY_CREATED, COST_CATEGORY_UPDATED, ALLOCATION_RULE_SET, CAPITAL_ENTRY_RECORDED, REPORT_EXPORTED. Audit values hold old and new amounts, never employee names in free text.
6. API (/api/v1, session authenticated)

Common query parameters: from, to (Dhaka dates, inclusive; default this month), optional locationIds (must be a subset of what the caller may see, otherwise 404). Errors: INVALID_RANGE, RANGE_TOO_LARGE.

Costs

GET /costs/categories, POST /costs/categories and PUT /costs/categories/{id} (COST_EDIT_FIXED).
GET /costs/grid?month=&locationId= (COST_VIEW at the location; central needs company visibility): rows = categories (employee lines only with canSeeEmployeePay), per row amount, source, unconfirmed, scheduledAmount, and who and when last set. Without locationId the owner gets all locations in one response.
PUT /costs/entries (location, category, employee?, month, amount, note): writes a new version through CostEditPolicy; an unchanged amount is a no-op returning the existing state. POST /costs/schedules (location, category, employee?, effectiveMonth, amount, note): same policy.
GET /costs/history?locationId=&categoryId= (COST_VIEW): all versions (entries and schedules) newest first with who, when and the previous amount.
POST /costs/preview: body = a proposed change (an entry or schedule) and a range; returns the location's operating profit for the range before and after, with the cost lines, and writes nothing (needs the same visibility as the report).
GET /costs/allocation (company visibility) returns rule versions; POST /costs/allocation (COST_EDIT_FIXED) adds one (method, effectiveMonth, shares for custom). GET /costs/allocation/preview?month= shows the resulting split of the month's central costs.
GET /capital and POST /capital (owner only).

Reports (each section is gated; sections the caller cannot see are omitted or 403 for single-purpose endpoints, as stated)

GET /reports/overview: the four numbers (net sales, gross profit, operating profit, cash received) each with previous and PeriodComparison; plus delivery income, COGS, shrinkage, courier fees, operating expense total; a trend (daily net sales and gross profit, grouped weekly above 92 days); and scope (location ids used) and partial flag. Profit fields appear only for locations where canSeeProfit.
GET /reports/profit-loss: per location rows with the full ProfitLines and cost lines (employee lines hidden), company totals only with canSeeCompany, plus channels (gross profit by POS, ONLINE, MANUAL) and the allocated central share shown as its own line.
GET /reports/branches: ranking with net sales, gross profit, operating profit, margin, sales per employee, cancellation rate; sort by any metric; branches the caller cannot see never appear.
GET /reports/products?level=product|variant&q=&sort=&page=: ProductProfitRow, paginated, money fields gated by cost visibility, plus lowest margin and highest return rate sorts.
GET /reports/staff: per employee at visible locations: POS net sales, discounts given, orders confirmed, stock adjustments (count and value at cost with cost visibility), refunds processed.
GET /reports/stock: per location stock value (cost-gated), low stock count, dead stock list (top 50), overstock list, with couriers, in transit; owner also gets company totals.
GET /reports/debts (company visibility): supplier payables, COD with courier, advances held, refunds due; each part also requires its own Phase 5 or 7 permission and is omitted otherwise.
GET /reports/investment (company visibility): capital net, stock value, money tied up per location, return on stock; managers get stock value and return on stock for their locations only.
GET /reports/orders-performance: orders awaiting confirmation, confirm rate, decline, cancel, refuse and return rates, courier success rate per courier, COD outstanding (the last needs COD_SETTLEMENT_MANAGE), for the order desk and fulfilment locations the caller may see.
GET /reports/profit.csv and GET /reports/products.csv: same data and gating as the JSON, audited as REPORT_EXPORTED.
GET /reports/definitions returns the definitions text so the UI shows what the server uses.

Action Center

GET /action-center?severity=&type=&locationId=&limit=: a list of Insight from the rules, scoped to what the caller may see, sorted by severity then recency, at most 20 per type, with counts per type and severity. Nothing is stored. Each insight has a stable target for the UI link.

Rules (each is one InsightRule class; a rule runs only for locations or data the caller may see):

Type	Trigger
RESTOCK_NOW	available at or below the reorder point (LowStockPolicy); HIGH when available is 0
DEAD_STOCK	stock above 0, no POS or delivered sale for threshold.dead_stock_days, and the variant first received stock longer ago than that
MARGIN_DROPPING	product gross margin fell more than threshold.margin_drop_points against the previous period of equal length, both periods with at least threshold.margin_min_units units (cost-visible callers only)
SUPPLIER_PRICE_RISE	last purchase cost above the previous from the same supplier by more than threshold.supplier_price_rise_percent in the last 30 days (SupplierPriceRisePolicy, money-visible callers only)
WEAK_BRANCH	branch operating profit below the average of branches this period, or expenses growing faster than sales and at least threshold.expense_growth_percent (owner only)
ORDER_FOLLOW_UP	online order in PENDING_CONFIRMATION or FOLLOW_UP longer than threshold.unconfirmed_order_hours, or whose follow-up time is due
HIGH_REFUSAL_RISK	open order whose phone risk is HIGH
COD_GAP	CodGapPolicy (needs COD_SETTLEMENT_MANAGE)
UNUSUAL_ADJUSTMENT	flagged stock adjustments of the last 14 days
PAYMENT_OVERDUE	pending payments past payments.verification_overdue_hours
SHIPPING_EXCEPTION	the Phase 6 exceptions (stale, unknown status, review, mismatch, refused awaiting return)
REFUND_DUE	refunds due with no open request
SUPPLIER_OVERDUE	supplier bills overdue (needs canSeeLedger)
PO_AWAITING_APPROVAL	draft purchase orders waiting for approval (PO_APPROVE)
BELOW_COST_PRICE	selling price below current cost (cost-visible callers only)

Permissions used: DASHBOARD_VIEW, DASHBOARD_COMPANY_VIEW, FINANCE_REPORT_VIEW, COST_VIEW, COST_EDIT_VARIABLE, COST_EDIT_FIXED. Update PERMISSIONS.md (who should get which; do not rewrite seeded templates in a migration).

Error codes to add: INVALID_RANGE, RANGE_TOO_LARGE, COST_MONTH_INVALID, COST_NOTE_REQUIRED, COST_CATEGORY_UNKNOWN, ALLOCATION_INVALID, CAPITAL_ENTRY_INVALID.

7. Tests (all required)

Unit tests (no Spring) for every class in section 4. Include: PeriodRange (limit, previous range, month overlaps at month ends and in a leap February); EffectiveCostResolver (entry beats schedule, schedule applies forward only, rent 50,000 to 55,000 effective December, schedule 0 ends a cost, latest by seq); CostEditPolicy (fixed vs variable, central, old months, large change note); CostProrator (partial months, 30 and 31 day months); CostAllocator (equal over 3 with remainder, by sales, zero sales fallback, custom percent not 100, exact sum, tie-break); ProfitCalculator with a worked table (sales, discounts, returns, COGS, shrinkage, courier fees, delivery income, expenses); zero-sales margin null; PeriodComparison (previous 0); ProductProfitRow; BranchRanker ties and sales per employee; FinanceVisibility for owner, manager, cashier, finance staff (each combination of permissions); every policy at its threshold boundary; CsvWriter injection guard, quotes, commas, newlines.

Integration tests on real PostgreSQL (shared fixtures; never create locations; own data; isolated far-year ranges):

Known-answer scenarios: build one variant with cost 100 and price 200 and verify exact figures for: two POS sales (one with promotion, one with manual discount), a POS return restocked and one sent to inspection then written off, an online order delivered from the warehouse and one fulfilled from a branch (Phase 7B) with an order-level discount, a partially delivered order, a refused order (no sales), a courier settlement with fees, a stock adjustment loss, and costs for three months with a schedule change. Assert every line of ProfitLines for each location and for the company, including allocation of a central cost.
Oracle test: a fixed-seed random dataset (about 60 sales, 20 orders in varied states, returns, adjustments) and an independent plain-Java recomputation straight from the entities; the endpoint totals must equal it exactly.
Dhaka day boundary: a sale at 17:59:59Z and one at 18:00:00Z land on consecutive Dhaka days; range edges inclusive; delivery recognized on the delivered date, not the booked date.
Backfill: orders shipped or delivered before this phase get snapshots from cost history as of the ship date; running it twice changes nothing; a shipped order after this phase gets the snapshot at SHIPPED.
Costs: grid sources (ENTRY, SCHEDULE, NONE), unchanged-amount no-op, history order, fixed categories owner-only, variable editable by the Dhanmondi manager at Dhanmondi only (not Mirpur if unassigned, not central), old-month rule, preview equals the later real result and writes nothing, allocation rule versions apply from their month, categories CRUD.
Visibility and scope: a cashier gets 403 on every report and cost endpoint; the Dhanmondi manager sees Dhanmondi and Mirpur figures including their allocated central share, never Uttara (404 if requested), never company totals, never central costs, never per-employee pay lines, never capital; a finance-staff user with COST_VIEW and FINANCE_REPORT_VIEW but not DASHBOARD_COMPANY_VIEW sees assigned locations only; owner sees everything; a user with sales visibility but no cost permission gets no cost, profit, margin or value keys anywhere in the body (Jackson, whole body, every report endpoint); debts parts require their own permissions; swapped ids and location ids are 404; session-less 401.
Statement count: run the overview and product report on a small and a larger dataset and assert the same number of SQL statements (use Hibernate statistics or equivalent already on the classpath; add no dependency).
Action Center: one test per rule (positive and negative), severity ordering, scoping (a manager sees only their branches' insights and none of the owner-only rules), the cap of 20 per type, thresholds read from settings (change a setting and see the result change), cost-gated rules hidden from users without cost permission.
CSV: content equals the JSON figures, injection guard applied, audit row written, same gating.
Capital: owner only, server date, note required, net figure.
Append-only: triggers refuse UPDATE and DELETE on the five tables; repositories expose none; the Phase 2 to 7 trigger tests still pass.
Audit: a row for each action in section 5 with correct old and new values.
Demo seeding idempotent; nothing seeded when DEMO_MODE=false; Phase 1 to 7B suites and the default-deny enumeration still pass (update only tests that legitimately change, for example anything counting settings keys or permissions).

Concurrency: two simultaneous cost writes for one cell both succeed and the one with the higher seq wins deterministically; an identical double-submit writes at most one version; two allocation rule creations for the same month both persist and the later seq wins; a report running while a sale is being written returns a consistent snapshot (no exception, totals equal either the before or the after state).

Invariants (state the formulas in test names): for every location and range, grossProfit == netSales - COGS; operatingProfit == grossProfit + deliveryIncome - operatingExpenses; sum of allocated central parts == central amount for every month; company totals == sum of location rows; sum(product rows) net sales == location net sales for the same range; the four dashboard numbers equal the corresponding lines of the P&L for the same range and scope.

8. Slices (do in this order, commit each)

A1. Pure Java classes with unit tests, LargestRemainder refactor (Phase 3 tests green), new settings, error codes, FinanceVisibility, CsvWriter.
A2. Migration (tables, indexes, triggers, seed categories), entities and repositories, audit actions, order_lines.unit_cost_snapshot set at SHIPPED (find where Phase 6 does the transition), the backfill component, DEFINITIONS.md draft. Backfill and snapshot tests.
B. Costs: categories, grid, entries, schedules, history, allocation rules and preview endpoint, capital. Cost and visibility tests. (The what-if preview is completed in D once the engine exists; leave a clear NEXT STEP if you split it.)
C. Fact queries and the profit engine: aggregated SQL facts, ProfitCalculator wiring, GET /reports/overview and /reports/profit-loss, definitions endpoint. Known-answer, oracle, Dhaka boundary and statement-count tests.
D. Remaining reports: branches, products, staff, stock, debts, investment, orders-performance, CSV exports, the cost preview. Visibility and scope tests per endpoint family.
E. Action Center: the rule interface, 15 rules, endpoint, per-rule tests.
F. Hardening: triggers, audit, privacy sweep (Jackson whole-body checks for every new endpoint), concurrency, invariants, default-deny. Run the full suite.
G. Demo data through real services, idempotent, back-dated through the internal seeder-only method: extend history to about 60 days with about 120 POS sales and about 40 online orders (all states, some from branches, some delivered with automatic COD, some refused) across all locations, plus the stock needed to cover them; cost schedules and monthly entries for the last four months for every location and category (include one rent change, one unconfirmed month, one shared central cost with a CUSTOM_PERCENT rule and another month on EQUAL); two capital entries; enough variety that every Action Center rule shows at least one item for the owner. Back-dated data must not change current variant costs (document exceptions). Nothing seeded when DEMO_MODE=false. Run the full suite afterwards and fix tests that assumed less history.
H. Frontend 1 (read backend DTOs once each to match field names exactly): replace the Overview with the real dashboard: period selector (today, yesterday, last 7, last 30, this month, last month, custom), location filter limited to scope, four separate number cards (net sales, gross profit, operating profit, cash received), each with the change against the previous period and an info button showing its definition, an SVG trend (no new dependencies), branch ranking table with sortable columns, top products by profit, debts, investment and stock panels, orders-performance panel, Action Center list with severity badges and links to the exact records, and a "today at my branch" strip for cashiers. Panels absent in the response simply do not render (never show 0 for a hidden value); an empty state when the range has no data. A Definitions page from GET /reports/definitions. Settings: the two new thresholds in the existing alerts section. Loading, error and empty states, ৳ formatting, dates like 20 Nov 2026, 360 / 768 / 1280 px layouts. Vitest tests for: cards render only the fields present, comparison arrows, ranking sort, panels absent without data, the SVG trend point mapping, Action Center links, the definitions dialog, cashier strip.
I. Frontend 2: Costs page: month picker, grid (rows categories, columns locations, central column for the owner), inline edit with a modal asking for the amount, note and "effective from this month onward" (schedule) or "this month only" (entry), unconfirmed cells marked, history drawer, the what-if box that calls the preview as the user types (debounced) and shows operating profit before and after; Allocation page (rule list, add rule, split preview); Capital page (owner); Reports pages: P&L (locations, channels, central share line), Products (search, sorts, level toggle), Branch comparison, Staff, Stock, with CSV download buttons; a full Action Center page with filters by type, severity and location. Sidebar entries gated by permissions. Every new error code mapped to a clear message. Zod validation mirrors server rules (string form fields, numbers only at submit, the Phase 7B lesson). Vitest tests for: the grid edit flow sends the right body for entry vs schedule, the what-if call and display, old-month note requirement, hidden employee lines, permission hiding, CSV button gating, allocation percent total check. Lint, typecheck, tests, build clean.
J. Smoke, docs and finish:

Extend scripts/smoke-local.ps1 (mock modes, starts nothing): as owner read GET /reports/overview for a far-past range, then for today; perform a POS sale as the demo cashier (existing steps) and check that net sales rises by exactly the line net amount and gross profit by amount minus cost; set a cost entry and a schedule change and check the P&L expense line; set an allocation rule and check the split sums; record a capital entry; run POST /costs/preview and check it writes nothing; download profit.csv; fetch the Action Center and check at least one insight; then as manager-dm check that company totals, central costs and Uttara are absent. PASS or FAIL per step, no secrets. Run once against a locally started backend and report the output.
Extend scripts/check-live.ps1 with read-only steps as the demo owner: overview, profit-loss, branches, action-center, costs grid, definitions.
Update docs/DEFINITIONS.md (final), JAVA_GUIDE.md (every new class, a reporting class diagram, viva questions such as "Why is profit computed from facts in plain Java instead of in SQL?", "When is an online sale recognized and why?", "How does an effective-dated cost keep old months unchanged?", "How are shared costs allocated exactly to the paisa?", "What is the Strategy in the Action Center?", "How do you prove the dashboard totals are right?", "Why can a manager see allocated overhead but not company totals?"), ARCHITECTURE.md, ASSUMPTIONS.md (every choice in section 3, no payroll records, costs monthly with daily proration, return on stock uses the current value, shrinkage rules, courier fees from settlements, delivery income separate, cash received excludes expenses, no insight dismissal, central costs allocated over branches plus the online warehouse), PERMISSIONS.md, SETUP.md ("reading the dashboard with demo data"), TROUBLESHOOTING.md.
Confirm the migration is Supabase-compatible. Run scripts\run-tests.bat once (all suites green) and Spotless. Final commit, git push origin main, wait for the deploy, run scripts\check-live.ps1 and report PASS or FAIL per step. If push or live check cannot run, say so plainly with the exact error.
9. Acceptance checklist
[ ] Step 0 done (7B verified pushed and live), spec saved, progress file created.
[ ] Definitions are implemented as written, documented, and visible in the UI.
[ ] Costs are effective-dated, append-only, audited; old months keep old amounts; edit permissions follow CostEditPolicy.
[ ] Central costs are allocated exactly with the three methods and versioned rules.
[ ] Sales, gross profit, operating profit and cash received are always separate figures; the P&L, branches, products, staff, stock, debts, investment and orders-performance reports work and are scoped.
[ ] Online sales are recognized at delivery at the fulfilment location, with COGS snapshots (including backfill); returns, shrinkage and courier fees are handled as defined.
[ ] The oracle test and the invariants pass; report statements do not grow with data volume.
[ ] Managers see only their branches including allocated overhead, never company totals, central costs, employee pay or capital; no cost or profit key reaches anyone without permission (whole-body Jackson checks on every endpoint).
[ ] The Action Center has 15 rule classes with threshold-driven, scoped, tested results.
[ ] CSV export works, is gated, injection-safe and audited.
[ ] Five append-only tables with triggers and no update or delete path.
[ ] Demo history makes the dashboard look real, and every Action Center rule shows an item; idempotent and absent when DEMO_MODE=false.
[ ] Frontend dashboard, costs, allocation, capital, reports and Action Center screens exist; tests green; lint and build clean.
[ ] smoke-local.ps1 ran green with the Phase 8 steps; check-live.ps1 has read-only Phase 8 steps.
[ ] Full suite green from a clean database, Spotless clean, docs updated, migration Supabase-compatible, pushed and live-checked (or the exact failure recorded).
10. Hand-back (short, at the end of every session)
Slices done, partial, not started (from docs/PHASE8_PROGRESS.md).
Test results (the full-suite count if run).
Step 0 outcome, the push result and the check-live.ps1 output (PASS or FAIL per step).
The smoke-test output.
Any definition you had to interpret differently from section 3, and why.
The exact NEXT STEP for whoever continues.
Problems or questions for the student. Do not start new work.
correction: Skip all JAVA_GUIDE.md and viva-question items.
Dynamic Business Name in Navigation Header

The Business and Receipt settings already contain a Name field (business.name).

Its description says:

"Display name shown in the navigation header and printed on customer receipts."

Make sure this setting actually controls the business name displayed in the top navigation header.

Expected behavior

Keep the MERQO logo and platform branding unchanged.

Replace the hardcoded "Merqo Demo Store" text with the configured business.name value.

If the business name is changed to "Monoform" in Settings and saved, the navigation header should display "Monoform".

If changed to "ABC Electronics", the header should display "ABC Electronics".

The updated name should persist after refreshing or logging in again.

Apply the same business name consistently to customer receipts wherever the business display name is required.

The change should work across desktop and mobile layouts.

Do not hardcode individual store names into frontend components.

Use the existing settings/API/database source of truth.

If the business name is empty, use a sensible fallback rather than displaying undefined or a broken label.

Keep the existing DEMO badge where appropriate. It identifies demo mode and is separate from the business name.

Important: Do not remove the navigation header's business-name element. Make it dynamic and connected to the existing Business Name setting.
