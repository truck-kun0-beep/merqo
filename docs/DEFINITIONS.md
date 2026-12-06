# Merqo Financial & Operational Definitions

All reporting periods are inclusive **Asia/Dhaka** (`UTC+06:00`) calendar days (`[00:00:00 Dhaka of from, 00:00:00 Dhaka of to + 1)` in UTC). Every fact belongs to the Asia/Dhaka business date of its event.

## Sales, Tax, and Delivery Income

- **Net sales**: Product revenue **excluding tax** and **excluding delivery charges**, after discounts, minus returns:
  - **POS sales** (at the sale's creation date): `sale_lines.line_total - sale_lines.tax_amount`.
    - *Tax-exclusive*: `SaleCalculator` computes `lineSubtotal` after line & allocated whole-bill discounts, then adds `taxAmount = lineSubtotal * rate / 100` (`lineTotal = lineSubtotal + taxAmount`), so `lineTotal - taxAmount = lineSubtotal`.
    - *Tax-inclusive*: `SaleCalculator` treats `lineSubtotal` as tax-inclusive (`lineTotal = lineSubtotal`) and extracts `taxAmount = lineSubtotal * rate / (100 + rate)`, so `lineTotal - taxAmount` strips the included VAT/tax cleanly.
  - **POS returns** (at the return's creation date): `sale_return_lines.quantity * sale_lines.net_unit_price`, reducing net sales.
  - **Online and manual orders** (recognized on the **`DELIVERED` transition date** from `order_status_history`, attributed to `orders.fulfillment_location_id` or the online order desk `orders.location_id` if null):
    - Line revenue = `deliveredQuantity * order_lines.unit_price`, minus the order-level `discount_total` spread proportionally across original lines via the shared `LargestRemainder` allocator, scaled to `deliveredQuantity` (`ordered - partial_return_quantity`).
    - Orders in `PENDING_CONFIRMATION`, `FOLLOW_UP`, `CONFIRMED`, `READY_TO_SHIP`, `SHIPPED`, `DECLINED`, `CANCELLED`, `REFUSED`, or `RETURNED` contribute **0** to net sales.
- **Delivery income**: `orders.shipping_fee` of orders recognized as `DELIVERED` in the period, shown on its own line (excluded from net sales).

## COGS, Gross Profit, Shrinkage, and Operating Profit

- **COGS**: `quantity * unit_cost_snapshot`, matched to the same event dates and locations as recognized net sales:
  - **POS**: `sale_lines.unit_cost_snapshot` at the sale date. POS returns reverse COGS (`returned_qty * unit_cost_snapshot`) at the return date for both `RESTOCK` and `INSPECTION` dispositions.
  - **Online/manual orders**: `order_lines.unit_cost_snapshot`, stamped when the order transitions to `SHIPPED` from the variant's `variant_cost_history` as of that ship timestamp (and idempotently backfilled on startup for pre-existing shipped/delivered orders from `variant_cost_history` as of the ship date). Recognized at `DELIVERED` for delivered quantity.
- **Gross profit**: `net_sales - cogs`.
- **Gross margin %**: `(gross_profit / net_sales) * 100` (`null` when `net_sales = 0`).
- **Inventory shrinkage** (cost, positive = loss): Sum of stock movements of types `ADJUSTMENT_OUT` (+loss), `ADJUSTMENT_IN` (-gain), `COUNT_CORRECTION`, and `INSPECTION_WRITE_OFF` at the location during the period, valued at each movement's unit cost snapshot (or variant cost as of movement timestamp), **excluding** `OPENING_BALANCE` movements and adjustments whose reason is `DATA_CORRECTION`.
- **Courier fees**: `courier_settlement_lines.fee` of settlements received (`received_on`) in the period, attributed to the order's fulfilment location.
- **Operating expenses**: Effective period operating costs (prorated direct + allocated central share) + inventory shrinkage + courier fees. Each category and adjustment type appears on its own line.
- **Operating profit**: `gross_profit + delivery_income - operating_expenses`.
- **Operating margin %**: `(operating_profit / net_sales) * 100` (`null` when `net_sales = 0`).

## Cash Received vs Profit

- **Cash received (net of refunds)**: `pos_sale_payments + verified_online_order_payments + courier_settlements_received - pos_refunds - online_refund_payouts`, each counted on the Dhaka date the cash movement occurred.
- **Note**: Cash received is distinct from both accrual net sales and operating profit. Money paid out for store operating expenses or supplier bills is **not** subtracted here because expense disbursements are not tracked in cash movements.

## Monthly Costs, Proration, and Central Allocation

- **Cost resolution (per cell & calendar month)**:
  1. Latest append-only `cost_entry_versions` row (`seq` max) for that cell & month (`source = ENTRY`, confirmed).
  2. Otherwise, latest `cost_schedule_versions` row whose `effective_month <= target_month` (`effective_month` desc, `seq` desc; `source = SCHEDULE`, unconfirmed). A schedule of `0.00` ends the cost.
  3. Otherwise `0.00` (`source = NONE`).
- **Period proration**: For each Dhaka calendar month overlapping the report range, the month's effective cost is multiplied by `days_of_range_in_month / days_in_month`, rounded `HALF_UP` to 2 decimal places per cell per month.
- **Central cost allocation**: Costs with `location_id = NULL` are allocated monthly across all active branches plus the online-fulfillment warehouse using the latest `allocation_rule_versions` row effective at or before that month (`EQUAL` default, `PROPORTIONAL_SALES` proportional to month-overlap net sales with `EQUAL` fallback when total sales = 0, or `CUSTOM_PERCENT` summing to 100.00%). All shares use `LargestRemainder` with location-id tie-breaking so parts sum strictly to the whole.

## Stock Valuation, Debts, Capital, Channels, and Action Center

- **Stock value at cost**: `(on_hand + in_inspection) * current_unit_cost` (current cost = latest `variant_cost_history`). Also broken out: `in_inspection` value, **goods with couriers** (shipped, not yet delivered/returned, at line `unit_cost_snapshot`), and **transfers in transit** (`dispatched - received - shortage`, at current cost).
- **Return on stock %**: `(period_gross_profit / current_stock_value_at_cost) * 100` (`null` when stock value = 0). Uses **current** stock valuation at cost, not a period average.
- **Debts**: Supplier payables (permission `SUPPLIER_VIEW`), COD held by couriers (`collected - settled gross`, permission `COD_SETTLEMENT_MANAGE`), customer advances held (`netHeld` on non-delivered orders), and refunds due.
- **Capital**: Sum of `INVESTMENT` minus `WITHDRAWAL` rows in `capital_entries` (owner-only, non-backdated Dhaka date).
- **Channels**: `POS`, `ONLINE`, and `MANUAL` report sales, COGS, and gross profit only; direct and allocated operating costs belong to locations, not channels.
- **Action Center alerts**: 15 independent `InsightRule` strategies evaluate inventory (`RESTOCK_NOW`, `DEAD_STOCK`, `UNUSUAL_ADJUSTMENT`, `BELOW_COST_PRICE`), margin/profit (`MARGIN_DROPPING`, `WEAK_BRANCH`), order/payment/shipping (`ORDER_FOLLOW_UP`, `HIGH_REFUSAL_RISK`, `PAYMENT_OVERDUE`, `COD_GAP`, `SHIPPING_EXCEPTION`, `REFUND_DUE`), and procurement (`SUPPLIER_PRICE_RISE`, `SUPPLIER_OVERDUE`, `PO_AWAITING_APPROVAL`) live from database facts and `settings` thresholds (`threshold.margin_drop_points`, `threshold.margin_min_units`, `threshold.expense_growth_percent`, `threshold.dead_stock_days`, etc.), capped at 20 items per type, sorted `HIGH -> MEDIUM -> LOW`, without dismiss/snooze state.
