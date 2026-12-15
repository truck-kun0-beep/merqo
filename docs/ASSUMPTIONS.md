# ASSUMPTIONS.md

**Every decision taken where the brief left room, and why.**

The rule from the brief: choose the simplest reasonable option, record it here
and report it. If two requirements conflicted, the work stopped and the
student was asked.

---

## A1 - Spring Boot 4.1.3 instead of 3.x

**Decision:** the backend uses Spring Boot **4.1.3** (Spring Framework 7.0.11).

**Reason:** the brief says "latest stable Spring Boot that supports Java 21".
Spring Boot 4.2.0 is the newest release, but 4.1.3 is the newest patch of the
current stable line and is what `springdoc-openapi` 3.2.0 is built and tested
against. Spring Boot 4 requires Java 17 or newer and supports up to Java 27, so
Java 21 is fully supported.

**Effect:** the starter names changed in Spring Boot 4. The pom uses
`spring-boot-starter-webmvc` (the new name for the MVC starter),
`spring-boot-starter-jackson` for JSON, and the test starters
`spring-boot-webmvc-test`, `spring-boot-data-jpa-test` and
`spring-boot-security-test`.

---

## A2 - The frontend talks to its own origin through a Cloudflare Pages Function

**Decision:** the browser calls `/api/v1/...` on the Pages domain. A Pages
Function forwards the request to the Render backend.

**Reason:** the frontend and the backend are on different hosts. A direct call
would make the session cookie a third party cookie, which Chrome, Edge, Firefox
and Safari block by default. The brief requires login to work in all four
browsers, including with third party cookies blocked.

**Alternative that was not taken:** calling the backend directly with a bearer
token in `localStorage`. The brief forbids tokens in `localStorage`, and it is
also weaker: `localStorage` is readable by any script on the page.

**Fallback if it cannot work:** serve the frontend from Render as a static site
and put the backend behind the same origin there. Documented in
[docs/TROUBLESHOOTING.md](TROUBLESHOOTING.md).

---

## A3 - Sessions are stored in PostgreSQL

**Decision:** the session lives in the `SPRING_SESSION` tables, created by
Flyway.

**Reason:** a free Render instance restarts often. With an in-memory session,
every restart would log the user out and the instructor would notice. With a
database session, a login survives a restart and a sleep.

**Detail:** the tables are created by the Flyway migration, not by Spring
Session's own schema initialiser, because the brief says Flyway owns the
schema. The Spring Session property `spring.session.jdbc.initialize-schema` is
therefore left at its default (`embedded`), which means it does nothing for
PostgreSQL, and the tables come from `V1__baseline_schema.sql` instead.

---

## A4 - The correlation id filter is registered explicitly

**Decision:** `CorrelationIdFilter` is a plain class and a separate
`CorrelationIdFilterConfiguration` registers it as a servlet filter.

**Reason:** as a Spring `@Component` the filter would be registered twice, once
by Spring Boot and once by the servlet container, and it would run at an
unpredictable point in the filter chain. The explicit registration makes the
order and the URL pattern obvious.

---

## A5 - The health endpoint reports the database separately

**Decision:** `GET /api/v1/health` returns the application status, the service
name, the UTC time, the Asia/Dhaka business time and a separate database
object with its own status.

**Reason:** the dashboard honesty rule says sales, profit and cash are always
separate labelled numbers. The same rule is applied to health: "the application
is up" and "the database is up" are two different facts and are never merged
into one green light.

---

## A6 - `CORS` is kept even though the proxy makes it unnecessary in production

**Decision:** the CORS filter stays in every profile.

**Reason:** it costs nothing, it keeps direct API access usable for debugging
with `curl` or the browser, and it is driven entirely by the `CORS_ORIGINS`
environment variable, so it can be emptied in production if desired.

---

## A7 - The money rounding happens when the amount is created

**Decision:** `Money.of(33.335)` produces `33.34`. The unit price is rounded
before it is multiplied by a quantity.

**Reason:** the brief says one shared, tested money utility with scale 2 and
HALF_UP. A price on the shelf is a two decimal amount. Rounding it once when it
enters the system means every later calculation is exact and there is only one
place where a rounding decision can be made.

**Consequence:** `3 x 33.335` gives `100.02`, not `100.01`. This is the correct
behaviour for a shop and it is proven by the test
`MoneyTest.roundsUnitPriceBeforeMultiplying`.

---

## A8 - The error format is RFC 7807 with extra fields

**Decision:** `ProblemDetail` follows RFC 7807 and adds `errorCode`,
`correlationId`, `timestamp`, `fieldErrors` and `errors`.

**Reason:** the brief asks for RFC 7807 problem details **with stable error
codes**. RFC 7807 itself has no field for a machine readable code, so
`errorCode` is added next to the standard fields. The standard fields keep the
format recognisable for other tools.

---

## A9 - The frontend uses Vitest with jsdom

**Decision:** the frontend tests run in jsdom with Vitest and Testing Library.

**Reason:** the brief asks for Vitest and React Testing Library. jsdom is the
standard environment for these tests and does not need a browser to be
installed.

---

## A10 - The frontend build output goes to `frontend/dist`

**Decision:** the Vite output directory is `dist` inside `frontend/`.

**Reason:** Cloudflare Pages needs the build output directory relative to the
project root. With the root directory set to `frontend`, the output directory
is simply `dist`.

---

## A11 - `render.yaml` declares only the backend, not the database

**Decision:** the Blueprint contains one web service and no database.

**Reason:** Render's free Postgres expires after 30 days, so the project uses
Supabase. A Blueprint that declared a database would create exactly the wrong
kind of database.

**Note:** the Blueprint still requires the database values to be entered in the
dashboard (`sync: false`), because a secret must never be in a file that goes
into git.

---

## A12 - The DEMO_MODE default differs per profile

**Decision:** `application.yml` has `demo-mode: false`, `application-dev.yml`
has `true` and `application-test.yml` has `true`.

**Reason:** the deployed instructor instance sets `DEMO_MODE=true` explicitly as
an environment variable, so the default only matters for a local run. The
default is `false` in the base configuration because a real shop must never
accidentally start in demo mode.

---

## A13 - The Dockerfile is at the repository root, not in `backend/`

**Decision:** the Dockerfile is at the root and copies `backend/` into the
build stage.

**Reason:** Render needs one Dockerfile with one build context. The root
context lets the image build the Maven project and still keep the repository
layout with `backend/` and `frontend/` side by side.

---

## A14 - Virtual threads are enabled

**Decision:** `spring.threads.virtual.enabled=true`.

**Reason:** request handling spends most of its time waiting for the
database. Virtual threads make that cheap, which matters on a small instance
with 512 MB of RAM.

---

## A15 - The demo data is written by the backend, not by a script

**Decision:** the demo locations, the demo accounts and the demo permission
templates are written by the `DemoSeeder` inside the backend, at every start
when `DEMO_MODE=true`. `scripts\seed-demo.bat` only starts the backend once so
the seed runs; it does not write rows itself.

**Reason:** the seed has to know the permission templates, the assignments and
the delegations, and those rules live in the access module. A script that wrote
the same rows by hand would be a second, weaker copy of those rules. Every
contributor looks the rows up by their stable demo key, so the seed is
idempotent: starting the backend twice gives the same rows as starting it once,
and a real shop that is not in demo mode is never touched.

---

## A16 - No card was needed for any step

**Decision:** Supabase, Cloudflare Pages and Render's free web services were
used, and no payment card was entered at any point.

**Reason:** the brief forbids working around a card requirement. Nothing in
the bootstrap needed one, so nothing was worked around. The deployment guide
still documents what to do if Render asks for a card, and the hand-back report
records that the live deployment has to be confirmed by the student.

---

## A17 - The PostgreSQL session pooler is mandatory on Supabase

**Decision:** the deployment guide only documents the **session mode** pooler.

**Reason:** the transaction mode pooler hands out a different backend
connection per transaction, which breaks prepared statements and row locking.
The stock locking requirement in the brief depends on `SELECT ... FOR UPDATE`
working. The session pooler also supports IPv4, which the direct connection may
not.

---

## A18 - No hardware or live API was called

**Decision:** nothing in this prompt touches a barcode scanner, a receipt
printer, Pathao, Steadfast, bKash or Nagad.

**Reason:** the brief says the student has no hardware and no live API access,
and that mocks and simulators are the proof. The live adapters for those
services are still "unimplemented" and will be marked as such.

---

## A19 - The public allow list is the only way to open an endpoint

**Decision:** the security chain ends with `anyRequest().authenticated()`, and
the endpoints that may be called without signing in are the six names in
`SecurityConfiguration.PUBLIC_ENDPOINTS`. The list is data in one place, and
`PublicEndpointPolicyTest` proves against the real application context that no
business endpoint is on it and that every name on it maps to an endpoint that
really answers.

**Reason:** the brief asks for a default deny. A rule that is written as
"everything is closed except this list" cannot be widened by forgetting
something, and the test turns the rule into something the build checks instead
of something a reviewer has to remember.

**Alternative that was not taken:** annotating every public endpoint with
`@PermitAll` in the controllers. That would spread the rule over many files,
and a developer who forgets the annotation would open an endpoint silently.

---

## A20 - The proxy decides the address of the caller, not the browser

**Decision:** the Cloudflare Pages Function drops every forwarded header the
browser sent (`X-Forwarded-For`, `X-Real-IP`, `Forwarded`, `Client-IP`) and
writes the address Cloudflare saw (`CF-Connecting-IP`) instead. The backend
reads the address of the caller from `X-Forwarded-For` and never from the
socket, and it trusts that header only because the proxy is the only thing that
can reach it in production.

**Reason:** the address of the caller is written into every audit row and it is
counted in the login throttle. A browser may send any `X-Forwarded-For` it
likes, so a proxy that passed the header on would let anybody lock every
account of the shop with twenty failures and write a false address into the
audit log. Cloudflare overwrites `CF-Connecting-IP` on every request, so the
value that reaches the backend is the address of the real caller.

**Alternative that was not taken:** trusting the header as it came. It is the
usual shortcut and it is only safe when nothing else can reach the backend.
The Render URL is public, so it is not safe here.

**Known limitation:** somebody who calls the Render URL directly is seen as the
address of Cloudflare. That is written down in
[docs/ARCHITECTURE.md](ARCHITECTURE.md) and it is the price of the free tier.

---

## A21 - A gateway status is not a business error

**Decision:** the frontend treats `502`, `503` and `504` the same way as a
network failure. The user sees the waking screen and the request retries on
its own, and no red error box is shown.

**Reason:** those statuses only mean that the free backend is asleep or busy.
They carry no business meaning, so showing them as a failed request would
tell the user that something is wrong with their account when nothing is wrong
at all. The proxy answers with a problem detail in the same shape as the
backend, so the frontend has one rule and not three.

---

## A22 - Quantities are whole numbers

**Decision:** every quantity is a whole number of pieces, held as an `int` or a
`long`. There are no fractional pieces anywhere.

**Reason:** the brief says so, and it is the right model for a shop that sells
whole shirts and whole shoes. The cost of a piece may have decimals, because
money always has decimals, but the count of pieces never does.

**Effect:** the columns `on_hand`, `reserved`, `in_inspection`,
`quantity_delta`, `requested_qty`, `approved_qty`, `dispatched_qty`,
`received_qty`, `shortage_qty`, `system_qty_at_start`, `counted_qty` and
`reorder_point` are all `INT`. The CSV import refuses a row whose opening
quantity is not a whole number with "The opening quantity must be a whole
number."

---

## A23 - The cost method is latest cost

**Decision:** the current cost of a variant is the newest row of
`variant_cost_history`. The cost is never stored on the variant itself.

**Reason:** the cost table is append only, so the newest row is the current
cost and the cost is never in two places at once. It is also the simplest
method that can be explained in a viva and proved by a query.

**Known limitation:** this is a **latest cost** method, not a weighted average.
When the price of a purchase changes, the newest row wins, so the value of the
old stock changes with it. Phase 7 (suppliers and procurement) may replace
this with a weighted average costing. That change is written down here so the
decision is visible.

---

## A24 - A stock transfer never reserves stock

**Decision:** a transfer does not reserve anything. The request moves nothing,
the approval moves nothing and reserves nothing, and only the dispatch takes
the stock off the shelf of the source. Only the receive puts it on the shelf of
the destination.

**Reason:** a reservation would freeze the stock of the source while the
transfer waits, and the source may still sell the last piece in the meantime.
Because only the dispatch moves the stock, the source is checked at the moment
the goods really leave, and a dispatch that asks for more than there is
answers `409 INSUFFICIENT_STOCK`.

**Effect:** the goods in transit are **derived** from the lines
(`dispatched - received - shortage`) and are never stored as stock anywhere.

---

## A25 - An unusual adjustment is flagged, never approved

**Decision:** an adjustment is flagged as unusual when its value at cost is
above the setting `threshold.unusual_adjustment_value`. The flag is written on
the adjustment and nothing else happens.

**Reason:** there is no approval workflow for an adjustment in this version.
The brief of Phase 8 reads the flag in the Action Center, so the flag is
written now and the workflow comes with that phase. The threshold is a
business value, so it comes from the `settings` table and never from a
constant in the code.

**Known limitation:** until Phase 8 exists, an unusual adjustment is only a
mark on a document. Nobody is told about it and nothing waits for a decision.

---

## A26 - The bulk selector of a promotion is a snapshot

**Decision:** the bulk selector of a promotion (all the variants of a product,
a category or a brand) is expanded to concrete variant ids when the promotion
is created. A variant that is created later is **not** covered automatically.

**Reason:** the expansion is written once, in the `promotion_variants` table,
so the price of a line is a lookup and not a query over a whole category. The
price of a variant that did not exist when the promotion was created is
therefore the normal price.

**Effect:** the promotion screen shows the list of the variants it covers, so
the owner can see what is covered and extend it by hand.

---

## A27 - The prefix `MQ-` is reserved for the Merqo document numbers

**Decision:** the prefix `MQ-` is reserved for the document numbers of Merqo,
such as a receipt number or a transfer number, and it may never be used as a
barcode.

**Reason:** a barcode that looks like a document number would make a scan
ambiguous, and the document numbers are the ones a customer or a courier may
read out loud. The rule is applied twice: `BarcodeRules.isValid` refuses the
prefix in the code, and the check constraint
`ck_variant_barcodes_no_reserved_prefix` refuses it in the database, so even a
direct SQL write cannot take it.

**Effect:** the answer of a refused barcode says why in one sentence: "The
prefix MQ- is reserved for Merqo document numbers."

---

## A28 - A variant may not be active without a primary barcode

**Decision:** a variant that is created without a barcode is saved **inactive**.
Activating it is refused with `409 BARCODE_REQUIRED` until it has a primary
barcode. The primary barcode of an active variant may not be removed.

**Reason:** a sellable variant without a code cannot be scanned, so it cannot
be sold at the counter. Saving it inactive instead of refusing the creation
keeps the work of the user: the variant exists and can be given its barcode
later, and the screen shows that it is not sellable yet.

**Effect:** one table holds the primary code and the alternates, so a code is
unique across both kinds and a duplicate is refused with
`409 BARCODE_IN_USE`.

---

## A29 - The tax rate of a product wins over the global rate

**Decision:** the current tax rate of a product is the override on the
product (`products.tax_rate_percent`). A product without a rate of its own
falls back to the global setting `tax.rate_percent`.

**Reason:** some goods have another rate than the shop, and the rate belongs
to the product, not to the shop. The rule lives in `TaxPolicy.effectiveRate`,
so the service, the preview and the tests all apply the same one.

**Effect:** whether the prices carry the tax is decided by the global setting
`tax.inclusive`, and the price calculator is told which of the two applies.

---

## A30 - The cost fields are absent, not zero

**Decision:** the purchase cost, the margin and the value of the stock are
only part of an answer when the caller holds `COST_VIEW` or `PRICE_EDIT` at
that location. For everybody else the fields are simply not in the answer.

**Reason:** zero is a number, and a number is read as a fact. A screen could
not tell the difference between "this variant costs nothing" and "you are not
allowed to know the cost", and a margin computed from it would be wrong
instead of missing. The brief asks for the fields to be absent, and the rule
is in one place: `CatalogService.maySeeCost` and
`CatalogService.requireCostVisibility`.

---

## A31 - The goods in transit are derived, never stored

**Decision:** a transfer that is on the way is derived from the lines of the
transfer. It is never stored as stock in any table.

**Reason:** a stored number can fall out of step with the other numbers. When
a part of the goods arrives, the received quantity changes, and a stored "in
transit" column would have to be updated in the same transaction or it would
lie. `TransferLine.getInTransit` computes it from the three stored numbers
every time, so there is nothing to keep in step.

**Effect:** the same reasoning applies to the available stock of a balance:
it is `onHand - reserved`, not a column of its own.

---

## A32 - A location may have more than one open stock count

**Decision:** starting a stock count never looks at the counts that are already
open. A location may have several counts in progress at the same time, and
every one of them is its own document with its own number.

**Reason:** the Phase 2 rules do not forbid it, and the rule that was in the
code broke four required flows: a count that was never applied blocked the
next count of the same branch forever. Two counters may also count two
categories of the same branch at the same time, which is a normal thing to do
in a shop with more than one stock taker.

**Effect:** the check "there is already a count in progress at this location"
is gone from `StockService.startCount`. The count number comes from the
sequence `count_number_sequence`, so every count still has its own number.

---

## A33 - The movement history has a stable order

**Decision:** the movement history is ordered by the creation moment and then
by the sequence number of the row. The sequence number is written by the
database (`stock_movements.seq`), never by the application.

**Reason:** the clock of Windows has a resolution of about fifteen
milliseconds, so two movements of the same request can carry the same moment.
Ordering by the moment alone left the order between them undefined, and a
test that reads the newest movement first then read the wrong row.

**Effect:** the column was added in the Flyway version `V5`, which never edits
an applied migration. The append only trigger of the table is still in place
and still blocks every UPDATE and every DELETE.

---

## A34 - The refused answer names the records that are in the way

**Decision:** the answer of a refused request always has the same shape. It
carries `fieldErrors`, `errors` and `conflicts`. The first two are empty for
every failure but a validation failure, and the third is empty for every
failure but a promotion conflict. A promotion conflict names every promotion
that is in the way, the variants the two promotions share and the SKUs of those
variants.

**Reason:** the brief asks for the conflicting promotions and the variants on a
`409 PROMOTION_CONFLICT`, and a shopkeeper needs the SKU of the goods, not the
id of a variant. The extra field keeps the one error format of the project: the
frontend has one `ProblemDetail` type and one `ApiError`, and the field is
empty instead of absent for every other failure.

**Effect:** the new class `com.merqo.common.error.PromotionConflictException`
extends `ConflictException`, so the status stays 409 and the code stays
`PROMOTION_CONFLICT`. The frontend field is optional, so an answer from an
older backend is still read correctly. The list of the conflicts is copied when
the exception is created, so a reported conflict cannot be changed afterwards.

---

## A35 - The sign out is a flag, not an emptied cache

**Decision:** the session provider carries a `signedOut` flag. The flag is
raised when the user signs out and when the server answers "who am I?" with a
401. The signed in user is read from the cache only while the flag is down.

**Reason:** `setQueryData` with `undefined` writes nothing at all, and
`queryClient.clear()` removes the cached answer without telling the observer
that the session ended. The shell therefore kept showing the user of the
cached answer after the sign out, and the user was sent to the login page
while the signed in shell was still on the screen. The flag is the one thing
both the sign out and the 401 can set, and the screens read it, so the sign
out takes effect on the very next render.

**Effect:** `isLoading` is also false once the flag is raised, so the screen
does not show "checking the session" for a moment after every sign out. The
flag is lowered again by a sign in, so a second sign in in the same tab works.

**Known limitation:** the flag lives in memory. A reload of the page starts a
new session provider with the flag down, and the session call decides again.
That is correct, because a reload asks the server who the user is.

---

## A36 - The live check reads every Set-Cookie header on its own

**Decision:** the live check reads the `Set-Cookie` headers with
`GetValues('Set-Cookie')` and not with the indexer of the header collection.

**Reason:** the indexer of a repeated header joins the values into one string
with a comma. The answer of the sign in carries two `Set-Cookie` headers, so
the indexer handed back one string that holds both cookies. The strict jar
built from that string held neither of them, and the check reported "no
session cookie was written" on a deployment that was completely fine. The
check now reads the headers one by one, the way the browser reads them.

**Effect:** the same fix was applied to `tools\local-signout-check.ps1`, the
script that walks the sign out through the local proxy. That script builds its
strict jar from the `Set-Cookie` headers of the sign in answer and not from the
jar of the session, so it proves the same thing the browser proves. The two
scripts now report the same thing about the same deployment.

---

## A37 - Single-use SHA-256 approval tokens and dedicated PIN throttle

**Decision:** manager discount overrides use `POST /api/v1/pos/approvals` to mint a 128-bit random URL-safe token (stored only as its SHA-256 hex digest in `approval_tokens`, valid for 5 minutes) instead of accepting the manager's raw PIN on `POST /api/v1/pos/sales`. Failed PIN checks are persisted via `PinAttemptRecorder` in a `REQUIRES_NEW` transaction so failures survive request rollback.

**Reason:** passing a raw manager PIN inside `POST /pos/sales` mixes credential verification and throttling with checkout idempotency and retries. Single-use tokens bound to `(cashier, location, maxDiscountPercent)` are consumed atomically inside the sale transaction (`SELECT ... FOR UPDATE`), so concurrent checkouts cannot replay one token.

---

## A38 - Cash session response wrapping & backward-compatible input aliases

**Decision:** `GET /api/v1/pos/sessions/current` returns `{ "session": CashSessionSummary | null }` to match the Phase 2 frontend TypeScript contract, while `/pos/sessions`, `/pos/sales`, `/pos/sales/lookup`, and `/pos/sales/{id}/returns` follow the Phase 3 `/api/v1/pos/**` routes. `SaleController` also accepts legacy Phase 2 field aliases (`amountGiven`, `trxId`, `cardReference`, `manualDiscount`) alongside `tendered`, `reference`, and flat discount fields.

**Reason:** keeps existing frontend components aligned with live endpoints without breaking Phase 2 frontend contract shapes while removing client-trusted pricing fields.

---

## A39 - Largest-remainder whole-bill discount & last-unit return allocation

**Decision:** whole-bill discounts (`PERCENT` or `FIXED` allocated across lines by `DiscountAllocator`) distribute rounding cents using the largest-remainder method weighted by pre-bill line subtotal so allocated parts sum **exactly** to the bill discount. Similarly, `ReturnRules.lineRefundAmount` refunds proportional cents per returned unit and assigns any rounding remainder to the final returned unit so a full return equals `sale_line.line_total` to the exact paisa.

**Reason:** rounding every line or returned unit independently creates penny drift between order totals and cash drawer reconciliation.

---

## A40 - Inspection intake keeps `SUM(stock_movements.quantity_delta) == on_hand`

**Decision:** when a return line uses `disposition = INSPECTION`, `InventoryLedger.receiveToInspection` increases only `in_inspection` (leaving `on_hand` unchanged) and writes a `StockMovement` with `quantityDelta = 0` (`RETURN_INSPECTION`). Resolving inspection via `POST /api/v1/inventory/inspections/resolve` decreases `in_inspection` by `quantity`, increases `on_hand` by `accepted` (`quantity` for `RESTOCK`, `0` for `WRITE_OFF`), and records `quantityDelta = accepted`.

**Reason:** `in_inspection` items are quarantined off the sellable shelf, and keeping `quantityDelta = accepted` ensures `SUM(stock_movements.quantity_delta) == inventory_balances.on_hand` always holds as an exact mathematical invariant (proven by `PosHardeningIntegrationTest`).

---

## A41 - Six append-only POS tables and immutable closed cash sessions

**Decision:** `sales`, `sale_lines`, `sale_payments`, `sale_returns`, `sale_return_lines`, and `receipt_reprints` share the existing PostgreSQL trigger function `merqo_reject_append_only_mutation()`. `cash_sessions` uses a dedicated trigger `merqo_protect_cash_session()` so an `OPEN` session can be closed once and then becomes immutable (`CLOSED` rows cannot be updated, and no session row can be deleted).

**Reason:** sales, payments, returns, and duplicate print logs are financial audit records ("a sale is final; corrections are returns"), while cash sessions transition cleanly `OPEN -> CLOSED` once and freeze forever.

---

## A42 - Explicit `Clock` / `Instant` and PIN bypass strictly gated by `DEMO_MODE=true`

**Decision:** `SaleService.createSaleForDemo`, `ReturnService.createReturnForDemo`, `CashSessionService.openForDemo`/`closeForDemo`, and `ApprovalService.setApprovalPinForDemo` exist strictly for `DemoPosContributor` (`@ConditionalOnProperty(name = "merqo.demo-mode", havingValue = "true")`) to back-date 14 days of demo history and seed demo PIN `1234` without exposing timestamp overrides on any HTTP controller.

**Reason:** public POS APIs must always stamp server `Clock` time and enforce PIN complexity/throttling, while realistic demo reports require multi-day sales history across branches.

---

## A43 - AES-GCM encrypted integration keys & hash-only webhook inbox

**Decision:** external integration secrets are encrypted with AES-GCM (`SecretCipher`, key derived from `INTEGRATION_SECRET_KEY`), while `integration_inbox` stores only a SHA-256 `payload_hash` and error summary (never raw customer PII payloads). Startup check `IntegrationKeyStartupCheck` allows empty keys only when zero clients exist.

**Reason:** webhook verification needs the shared HMAC secret, so irreversible hashing cannot verify incoming requests; AES-GCM protects resting secrets while keeping PII out of durable inbox logs.

---

## A44 - Derived online soft holds without a separate balance column

**Decision:** `PENDING_CONFIRMATION` and `FOLLOW_UP` order quantities are summed directly from `order_lines JOIN orders` (`OrderSoftHoldReader`) and subtracted inside `OnlineAvailabilityCalculator` alongside `inventory_balances.reserved` and `inventory_policies.online_safety_stock`. Hard reservations (`inventory_balances.reserved`) happen only upon staff confirmation (`POST /api/v1/orders/{id}/confirm`).

**Reason:** unconfirmed website orders are frequently declined or unreachable; deriving soft holds avoids drift on balance rows while preventing double-selling across concurrent shoppers.

---

## A45 - Default `PAYMENT_MODE=manual`, test `mock`, and fail-fast `live` stub

**Decision:** `application.yml` defaults `PAYMENT_MODE` to `manual`, `application-test.yml` uses `${PAYMENT_MODE:mock}`, and `PaymentVerifierRegistry` throws `IllegalStateException` at startup if `PAYMENT_MODE=live` is configured before real bKash/Nagad credentials arrive. `GET /api/v1/auth/status` returns `paymentMode` and `providerCheckEnabled`.

**Reason:** a shop starts safely without external gateway secrets while keeping the verification boundary replaceable behind `PaymentVerifier`.

---

## A46 - System-wide TrxID lock across POS and Online orders

**Decision:** `JpaPaymentReferenceGuard` serializes `(method, normalizedReference)` per database transaction via `pg_advisory_xact_lock(hashtext(...))` and queries both `sale_payments` and non-rejected `order_payments` (`BKASH`/`NAGAD`), backed by partial unique index `uq_order_payments_active_trx_id`. Calling `SaleService` invokes this shared guard before writing POS mobile wallet payments.

**Reason:** row-level unique indexes alone only protect one table; the advisory lock eliminates race conditions where the same TrxID is submitted concurrently to POS and online orders, while letting `REJECTED` order payments free the reference.

---

## A47 - Append-only decisions/events and derived payment position

**Decision:** `order_payments` rows are never updated when verified or rejected; decisions live in append-only `payment_decisions`, refunds derive current status from `refund_events` (`RefundRequest` / `RefundEvent`), and `OrderPaymentPositionCalculator` derives `verifiedPaid`, `shortfall`, `refundable`, `codWithCourier`, `readyForShipment`, and `refundDue` from immutable rows.

**Reason:** keeps all 7 Phase 5 ledger tables under PostgreSQL `merqo_reject_append_only_mutation()` triggers and prevents balance drift.

---

## A48 - Seeded `FINANCE_STAFF` permissions vs Phase 5 dual-control rules

**Decision:** `V3__seed_permission_templates.sql` grants `FINANCE_STAFF` `PAYMENT_VIEW`, `PAYMENT_VERIFY`, and `COD_SETTLEMENT_MANAGE` at assigned locations (`WH`). Additional permissions (`PAYMENT_RECORD`, `REFUND_REQUEST`, `REFUND_APPROVE`, `REFUND_PAY`) are granted explicitly via owner templates or `user_permission_overrides`. Non-owner staff cannot self-approve refunds (`SELF_APPROVAL_NOT_ALLOWED`) and cannot self-verify payments when `payments.require_separate_verifier=true`.

**Reason:** preserves applied `V3` migration untouched while enforcing segregation of duties.

---

## A49 - SQL CTE `UNION ALL` for Payments & History with explicit scope booleans

**Decision:** `PaymentHistoryRepository` executes one native SQL CTE combining `sale_payments`, `sale_returns`, `order_payments`, paid `refund_requests`, and `courier_settlements`, passing explicit `Boolean` flags and non-null empty filter strings alongside a single `BigDecimal` `MIN`/`MAX` bound handling.

**Reason:** ensures pagination (`page`, `size`) and `GET /payments/summary` match identically in SQL with PostgreSQL JDBC parameter typing safety.


## A50 - Polling + Manual Refresh Only (No Courier Webhooks)

**Decision:** Merqo retrieves parcel updates via scheduled background polling (`ShipmentStatusPoller`) and staff-triggered rate-limited `POST /api/v1/shipments/{id}/refresh`, with no unauthenticated inbound courier webhook receiver.

**Reason:** avoids exposing public webhook endpoints or trusting unverified third-party callback payloads in this phase while keeping one deterministic `applyStatus` path.

---

## A51 - No Customer-Initiated Post-Delivery Returns

**Decision:** Return-to-origin inspection (`ShipmentReturnService`) handles `REFUSED` (failed delivery returning to sender) parcels. Completed `DELIVERED` online orders do not accept post-delivery customer return requests.

**Reason:** scoped out of Phase 6 alongside supplier purchasing and cost/delivery-charge accounting.

---

## A52 - Latest-Cost Method Retained; Weighted Average Derived for Comparison

**Decision:** Merqo continues to determine current variant cost (`InventoryService`, `CatalogService`, Phase 3 POS cost snapshot) from the newest `variant_cost_history` row (latest-cost method). Phase 7 appends a `PURCHASE` cost-history row **only** when a goods receipt unit cost differs from the variant's current cost, while `PurchaseHistoryStats` derives quantity-weighted average unit cost across historical receipts for display in supplier search and purchase history.

**Reason:** keeps one authoritative cost valuation model across POS and inventory while giving buyers full historical weighted-average comparison without storing derived numbers.

---

## A53 - No API Back-Dating; Demo History Strictly Internal

**Decision:** Goods receipt timestamps (`received_at`) and supplier ledger business dates (`entry_date`) are always stamped from the server `Clock` (`BusinessTime.today` in `Asia/Dhaka` for ledger dates). No HTTP controller accepts a client-supplied date/timestamp for receipts or ledger entries. Only internal helper methods (`PurchaseOrderService.createDraftInternal`, `ReceivingService`, `SupplierLedgerService` package/demo hooks) accept explicit `Instant` values for `DemoProcurementContributor` (`DEMO_MODE=true`).

**Reason:** prevents back-dated tampering with aging buckets, cost timelines, or financial periods while enabling realistic 90-day demo data.

---

## A54 - Supplier Returns Handled via Adjustment Credit + Stock Adjustment

**Decision:** Returning defective or excess stock to a supplier is not a dedicated stock document in Phase 7. Operators record an `ADJUSTMENT_CREDIT` on the supplier ledger alongside a Phase 2 stock adjustment (`StockService.createAdjustment`).

**Reason:** explicitly scoped out of Phase 7 (`PHASE7_SPEC.md` section 2).

---

## A55 - Supplier Advance Overpayments Allowed with Mandatory Note

**Decision:** Paying a supplier more than the current payable balance is permitted and moves the derived supplier balance negative (an **advance**). `SupplierPaymentRules` requires a non-blank explanatory `note` (`422 PAYMENT_NOTE_REQUIRED`) whenever the payment creates or increases an advance.

**Reason:** advance deposits to garment factories and mills are routine in Bangladesh, but require a written audit reason to prevent accidental overpayments.

---

## A56 - Receipt Pricing, Cost Override Authority & Variance Tolerance

**Decision:** Goods receipts default to each PO line's unit cost. Only the owner or a `PO_APPROVE` holder may override a line `unitCost` during receiving (others' unit-cost overrides are ignored or rejected). When an override differs from the PO line price by more than `procurement.price_variance_percent` (default `5%`), an explanatory line note is mandatory (`422 PRICE_VARIANCE_NOTE_REQUIRED`).

**Reason:** warehouse receivers count physical stock without altering financial pricing or seeing purchase money (`ProcurementVisibility`), while approvers can record urgent supplier price changes with an audit trail.

---

## A57 - Over-Receipt Tolerance, Unique Supplier Challans & Opening Balance Rules

**Decision:** Receiving accepts up to `ordered + floor(ordered * procurement.over_receipt_tolerance_percent / 100)` (default `10%`, `409 RECEIPT_EXCEEDS_ORDERED` above), requiring an explanatory line note for any quantity above `outstanding`. Each non-null supplier `challan_number` is unique per supplier (`ux_goods_receipts_supplier_challan`, `409 DUPLICATE_SUPPLIER_INVOICE`). Opening balances (`OPENING_PAYABLE` / `OPENING_ADVANCE`) may be recorded **only by the owner**, once per supplier, only on an empty ledger, with a required note (`OPENING_BALANCE_NOT_ALLOWED`).

**Reason:** stops duplicate supplier invoice billing and enforces clean initial ledger cutover.

---

## A58 - Single-Level PO Approval, Links-Only WhatsApp, Quick Purchase Composition & FIFO Aging

**Decision:** Purchase orders use at most a single approval step (`DRAFT -> APPROVED`), controlled by `PoApprovalPolicy` (`procurement.require_po_approval`, blocking non-owner self-approval with `403 SELF_APPROVAL_NOT_ALLOWED`). Supplier notifications generate `tel:` and `https://wa.me/...` links (URL length kept under 1,800 characters via deterministic item truncation) with zero automated WhatsApp/SMS/email dispatch. `POST /api/v1/purchase-orders/quick` atomically composes `PurchaseOrderService` and `ReceivingService` in one transaction without duplicating logic. `PayableAging` assigns due dates using `entry_date + payment_terms_days` (`0` if unset) and applies all credits (`PAYMENT`, `ADJUSTMENT_CREDIT`, `OPENING_ADVANCE`) FIFO to the oldest-due bills first.

**Reason:** satisfies every Phase 7 workflow rule cleanly while remaining explainable in viva and free of external messaging infrastructure.

---

## A59 - Online Orders May Be Fulfilled From Any Active Location (Replaces Phase 4 Desk-Only Rule)

**Decision:** Starting in Phase 7B (Slice D), online orders still route to and are managed by the online warehouse/desk (`orders.location_id`), but `confirm` and `PUT /api/v1/orders/{id}/fulfillment-location` may allocate stock from either the online desk or any active branch via `orders.fulfillment_location_id`. Website `/integration/v1/stock` uses `online.stock_sources` (`DESK_ONLY` default, or `ALL_FLAGGED` summed across locations marked `sells_online = true`).

**Reason:** avoids lost online sales when the central warehouse is out of an item that sits ready to ship in Dhanmondi or Uttara, while keeping POS counter concurrency and courier reservations strictly isolated per location.

---

## A60 - Branch "Available Quantity" & Read-Only Privacy on Online Orders

**Decision:** When `/orders/availability` or `/orders/{id}` displays stock across locations, locations where the caller lacks `INVENTORY_VIEW` expose only `available` (`max(0, onHand - reserved)`), with `onHand` and `reserved` omitted from JSON. Assigned branch users holding `ORDER_VIEW` may view orders allocated to their branch in a stripped read-only view (`readOnlyBranchView = true`, zero money/payment/phoneHistory/riskTier fields) and cannot confirm, edit, move, cancel, or book shipments.

**Reason:** online desk operators need to see whether a branch has enough stock to fulfil an order without peeking at confidential branch shelf or POS counter numbers, and branch staff need visibility into parcels they will pack without accessing customer financials or central payment controls.

---

## A61 - Removal of AI Assistant Scope (`AI_USE` / `LLM_MODE`)

**Decision:** The previously planned Phase 9 AI assistant, `Permission.AI_USE`, `Permission.Module.AI`, `LLM_MODE`, and all related documentation placeholders are removed (`V15__remove_ai_permission.sql` deletes `'AI_USE'` from `template_permissions` and `user_permission_overrides`).

**Reason:** Phase 7B explicitly drops the AI assistant feature from this project.

---

## A62 - Duplicate/Conflicting Permission Overrides Blocked at Service and Database Layers

**Decision:** `V13__dedupe_user_permission_overrides.sql` cleans historical duplicates and enforces partial unique indexes over `(user_id, permission, location_id)` ignoring `effect`, while `UserService.replaceOverrides` validates pairs upfront with `422 VALIDATION_FAILED`.

**Reason:** prevents a user from accumulating duplicate rows or simultaneous `ALLOW` and `DENY` overrides on the same permission and scope.

---

## A63 - Costs Monthly with Daily Proration; No Payroll Run or Expense Disbursements

**Decision:** Direct and central operating costs (including `MANAGER_PAY` and `STAFF_PAY` per-employee amounts) are stored monthly and prorated across any report date range proportionally by `days_of_range_in_month / days_in_month` (`CostProrator`). Merqo does not model individual payroll disbursements, salary payment ledgers, expense cash-outflows, tax filing, or a double-entry general ledger. Cash received tracks money-in minus customer refunds only and explicitly states on the UI and `/reports/definitions` that expense payouts are excluded.

**Reason:** owners edit monthly rent, utilities, and pay schedules cleanly without building a separate payroll or AP disbursements module while keeping accrual operating profit and cash inflows strictly separated.

---

## A64 - Central Shared Overhead Allocated Across Active Branches and the Online Warehouse

**Decision:** Central (`location_id = NULL`) costs are split every calendar month across **all active locations eligible in the organization** (`BRANCH` locations plus `WAREHOUSE` locations — i.e., branches and the online warehouse) using the latest `allocation_rule_versions` row (`EQUAL`, `PROPORTIONAL_SALES`, or `CUSTOM_PERCENT`), rounded strictly to the paisa via shared `common.money.LargestRemainder`. Branch managers see only their assigned branch rows including that branch's allocated share, never raw central cost items, rules, or company totals.

**Reason:** online fulfillment uses warehouse space and central marketing overhead alongside brick-and-mortar branches, so including active warehouses prevents central overhead from vanishing or distorting branch margins, while preserving manager branch isolation.

---

## A65 - Current Cost Basis for Stock Valuation & Return on Stock (`RoS`)

**Decision:** Stock valuation (`on_hand + in_inspection` plus `in_transit` transfers) uses each variant's latest `variant_cost_history` row, while goods currently held by couriers use each shipped order line's frozen `unit_cost_snapshot`. **Return on Stock %** divides period gross profit by **current** stock valuation at cost (`null` when 0), not a period-average inventory snapshot.

**Reason:** avoids maintaining heavy historical daily stock valuation snapshots on a 500 MB database while providing a real-time capital-efficiency ratio.

---

## A66 - Inventory Shrinkage, Delivery Income & Courier Fees Rules

**Decision:** Inventory shrinkage counts `ADJUSTMENT_OUT` (loss), `ADJUSTMENT_IN` (negative/gain), `COUNT_CORRECTION`, and `INSPECTION_WRITE_OFF` stock movements at movement/variant cost, explicitly excluding `OPENING_BALANCE` rows and adjustments carrying reason `DATA_CORRECTION`. Courier delivery income (`orders.shipping_fee`) is recognized on the `DELIVERED` transition date (allocated to `fulfillment_location_id`) and displayed on its own P&L line outside net sales; courier fees (`courier_settlement_lines.fee`) are recognized on the settlement's `received_on` date as operating expenses.

**Reason:** keeps net sales strictly focused on product demand while giving full visibility into logistics cost recovery vs courier commissions and true physical shrinkage vs clerical data fixes.

---

## A67 - Rules-Based Action Center Without Dismissals or Forecasting

**Decision:** All 15 Action Center alerts derive dynamically on read from live operational/financial state and `settings` thresholds (including new `threshold.margin_min_units` and `threshold.expense_growth_percent`), ordered `HIGH -> MEDIUM -> LOW` and capped at 20 items per type. Alerts have no persistent dismiss, snooze, forecasting, scheduled email/SMS, or AI synthesis state — resolving the underlying condition (restocking, approving a PO, confirming an order, settling COD, verifying a payment, adjusting margin/price) clears the alert automatically.

**Reason:** avoids stale alert tables and guarantees the Action Center always reflects current facts and caller permissions (`COST_VIEW`-gated insights never leak to staff without cost access).

---

## A68 - Phase 8 Demo Data Preserves Phase 2 Variant Costs

**Decision:** `DemoFinanceContributor` (`DEMO_MODE=true`) back-dates ~60 days of POS sales (~125 total), online orders across `WH` and `DM`/`MP`/`UT` branches (~51 total), 4 months of cost schedules/entries (with rent change, unconfirmed current month, `CUSTOM_PERCENT` -> `EQUAL` allocation, and 2 capital entries), plus stock adjustments without mutating Phase 2 `variant_cost_history` rows. Dedicated clearance (`CL-900-BELT`), slow-archive (`AR-800-SCARF`), and low-stock (`SK-700-BLK`) demo variants satisfy `BELOW_COST_PRICE`, `DEAD_STOCK`, and `RESTOCK_NOW` so existing Phase 2–7 procurement/catalog cost assertions stay completely untouched.

**Reason:** lets reviewers inspect realistic multi-month charts and all 15 Action Center alerts out of the box without interfering with automated regression tests.

---

## A69 - Content Security Policy Retains `'unsafe-inline'` for Styles Only

**Decision:** Backend (`SecurityConfiguration`), Cloudflare Pages static `_headers`, and the Pages API proxy enforce `script-src 'self'`, `object-src 'none'`, and `frame-ancestors 'none'` while keeping `style-src 'self' 'unsafe-inline'` and `img-src 'self' data: blob:` so Tailwind utility/print styling and barcode/logo SVG rendering continue functioning without inline script execution (`dist/index.html` contains zero inline `<script>` tags).

**Reason:** delivers strong XSS and clickjacking protection on single-origin Cloudflare Pages deployments without breaking thermal receipt printing or barcode rendering.

---

## A70 - Request Payload, JSON Nesting & String Size Caps

**Decision:** Non-multipart JSON requests are bounded to **1 MB** (`RequestSizeLimitFilter`, returning `413 PAYLOAD_TOO_LARGE`), signed `/integration/**` raw requests are capped at **256 KB** (`CachedBodyHttpServletRequest`), multipart uploads are capped at **1 MB**, and Jackson `StreamReadConstraints` limits JSON depth to **100** levels and document/string lengths to **1 MB** (`400 BAD_REQUEST`).

**Reason:** bounds heap allocation against malformed deep/oversized payloads on 512 MB hosts far above any legitimate Merqo business document or catalog CSV batch.

---

## A71 - Free-Tier Hikari Recovery Timeouts & Fresh-Start (`DEMO_MODE=false`) Baseline

**Decision:** HikariCP (`maxLifetime: 240s`, `keepaliveTime: 60s`, `connectionTimeout: 5s`, `validationTimeout: 2s`, `maximumPoolSize: 5`) and pgJDBC (`connectTimeout=5s`, `socketTimeout=15s`, `tcpKeepAlive=true`) expire and probe sockets conservatively inside free-tier host timeouts, paired with a single retry in `HealthController.ping()` (`GET /api/v1/health/ping`). Fresh installations (`DEMO_MODE=false`) seed only `owner` (with forced initial password change), cost categories, and default settings with zero sample locations or catalog rows, verified locally via `scripts/start-fresh.bat` + `scripts/smoke-fresh.ps1`.

**Reason:** keeps connection pools resilient across idle PostgreSQL pauses while proving a clean non-demo onboarding path without introducing a separate setup-token wizard or Getting Started module.

---

## A72 - Static Lazy-Loaded TypeScript Help Center Over External Docs / CMS

**Decision:** Built the Help center (`/about/*`) as lazy-loaded TypeScript data, pure-TS search (`HelpSearchIndex` with synonyms, prefixes, and 1-edit typo matching on words >= 5 chars), and inline React SVG diagrams in `frontend/src/help/` without adding any markdown renderer, search dependency, or CMS backend endpoints. Public signed-out visits use `PublicHelpShell` and perform zero network requests; signed-in visits reuse `AppShell` to power `"Only things I can do"` filtering and permission-aware `"Open this screen"` links.

**Reason:** guarantees zero broken links or drift against real routes/permissions via Vitest build-time validation (`validateHelpCatalog`), preserves free-tier bundle budgets (~52 KB gzipped chunk), and keeps signed-out browsing completely private.

---

## A73 - Help Content Excludes Unbuilt Phase 9 Optional Screens

**Decision:** Per Phase 10 Step 0 scope accuracy rules, help topics omit unbuilt features (public web setup token wizard, Getting started checklist page, full-database owner data export page, and Hardware check page), documenting owner bootstrap accurately via `INITIAL_OWNER_*` environment variables and CSV downloads via **Reports**.

**Reason:** ensures every sentence in `/about` accurately describes the real running Merqo application without misleading operators or reviewers.

---

## A74 - Phase 11 Practical Adjustments

**Decision:** (1) Unreferenced categories (no active or inactive products, sub-categories, supplier links, or stock count headers) and unreferenced brands (no active or inactive products) may be physically deleted (`DELETE /api/v1/catalog/categories/{id}`, `/brands/{id}`, audited via `CATEGORY_DELETED` / `BRAND_DELETED` with the name), while referenced entries return `409 CATEGORY_IN_USE` / `BRAND_IN_USE` advising deactivation; (2) Split-parcel delivery workflows were retired (`V18` drops `shipment_partial_returns`), with legacy `shipment_events` rows safely reading as `ShipmentStatus.UNKNOWN` via `ShipmentStatusConverter` without mutating append-only history, and Finance treating shipped-and-accepted online order lines as full ordered quantity; (3) `GET /api/v1/catalog/variants` accepts `scope=POS` + `locationId` to supply promo-adjusted selling prices and branch stock availability with zero cost keys for non-cost callers; (4) `AllocationMethod.BY_SALES` is standardized end to end and `HttpMessageNotReadableException` exposes safe `field: expectation` entries in `errors[]` without echoing values.

**Reason:** aligns master-data cleanup, shipping resolution, POS counter search, and cost-allocation UX with daily shop workflows while preserving financial immutability and cost privacy.

---

## A75 - Shared Schema with Fail-Closed PostgreSQL RLS & Split Database Roles

**Decision:** All tenant businesses share the single `public` PostgreSQL schema (`V19`, `V20`), isolated by `business_id UUID NOT NULL REFERENCES businesses(id)` on all 77 tenant-owned tables (`TenantOwned`), fail-closed PostgreSQL Row Level Security policies (`business_id = NULLIF(current_setting('app.business_id', true), '')::uuid`), HikariCP connection-lease binding/reset in `TenantAwareDataSource`, and a split role model (`FLYWAY_USER` for DDL migrations only; non-privileged `merqo_app` runtime role enforced by `DatabaseRoleGuard`). Only 8 explicit platform tables (`businesses`, `login_directory`, `integration_key_directory`, `login_attempts`, `integration_rate_attempts`, `spring_session`, `spring_session_attributes`, `flyway_schema_history`) omit `business_id` and RLS, enforced at build time by `TenancySchemaLintIntegrationTest`.

**Reason:** enforces tenant isolation in the database engine itself even across complex native `GROUP BY` / CTE analytics SQL without duplicating schemas or breaking free-tier connection limits.

---

## A76 - Directory-Based Pre-Auth Lookup, Per-Business Counters & Scope Boundaries

**Decision:** Login and HMAC authentication resolve tenant identity strictly via global directory tables (`login_directory` keeping usernames/emails globally unique across businesses, and `integration_key_directory`), never by bypassing RLS. Global human document sequences are replaced by `business_counters` via `NumberService` (small numeric gaps accepted), all 103 non-PK unique rules and advisory locks include `business_id`, and suspended businesses return `403 TENANT_SUSPENDED` on the next request. Public self-signup, billing/plan gating, custom domains, platform admin UI, per-tenant export, and public storefront remain out of scope for Phase 12 (`PHASE12_SPEC.md` section 3).

**Reason:** delivers complete multi-tenant data and credential isolation cleanly while keeping usernames unique for single-identifier sign-in (`identifier`) before onboarding workflows arrive in Phase 13.
