package com.merqo.tenancy;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Atomic per-business human-number allocator backed by {@code business_counters}.
 *
 * <p>Replaces global PostgreSQL sequences for orders, receipts, POs, GRNs, transfers, counts,
 * adjustments, refunds, payments, shipments, settlements, ledger entries, returns, cash sessions,
 * and employee codes.
 */
@Service
public class NumberService {

    public static final String ORDER_NUMBER = "order_number";
    public static final String RECEIPT_NUMBER = "receipt_number";
    public static final String PO_NUMBER = "po_number";
    public static final String GOODS_RECEIPT_NUMBER = "goods_receipt_number";
    public static final String TRANSFER_NUMBER = "transfer_number";
    public static final String COUNT_NUMBER = "count_number";
    public static final String ADJUSTMENT_NUMBER = "adjustment_number";
    public static final String REFUND_NUMBER = "refund_number";
    public static final String PAYMENT_NUMBER = "payment_number";
    public static final String SHIPMENT_NUMBER = "shipment_number";
    public static final String SETTLEMENT_NUMBER = "settlement_number";
    public static final String SUPPLIER_LEDGER_NUMBER = "supplier_ledger_number";
    public static final String RETURN_NUMBER = "return_number";
    public static final String CASH_SESSION_NUMBER = "cash_session_number";
    public static final String EMPLOYEE_CODE = "employee_code";

    private static final String INCREMENT_SQL =
            """
            INSERT INTO business_counters (business_id, counter_name, value)
            VALUES (?, ?, 1)
            ON CONFLICT (business_id, counter_name)
            DO UPDATE SET value = business_counters.value + 1
            RETURNING value
            """;

    private final JdbcTemplate jdbcTemplate;

    public NumberService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Atomically allocates and returns the next positive sequential number for the active tenant's
     * named counter.
     *
     * @param counterName logical counter name (see constants on {@link NumberService})
     * @return next positive counter value starting at 1 per business
     */
    public long next(String counterName) {
        if (counterName == null || counterName.isBlank()) {
            throw new IllegalArgumentException("counterName must not be blank.");
        }
        UUID businessId = TenantContext.require();
        Long nextValue =
                jdbcTemplate.queryForObject(INCREMENT_SQL, Long.class, businessId, counterName);
        if (nextValue == null || nextValue <= 0) {
            throw new IllegalStateException(
                    "Counter " + counterName + " returned invalid value: " + nextValue);
        }
        return nextValue;
    }
}
