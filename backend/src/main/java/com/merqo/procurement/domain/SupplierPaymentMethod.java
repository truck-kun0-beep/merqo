package com.merqo.procurement.domain;

/**
 * Payment methods supported when paying a supplier.
 *
 * <p>Responsibility: provide a closed enum of supplier payment methods and indicate whether a
 * payment reference is mandatory.
 *
 * <p>OOP concept: <b>Enum with Behaviour</b> — each method knows whether it requires a reference.
 */
public enum SupplierPaymentMethod {
    CASH(false),
    BANK(true),
    BKASH(true),
    NAGAD(true),
    OTHER(true);

    private final boolean referenceRequired;

    SupplierPaymentMethod(boolean referenceRequired) {
        this.referenceRequired = referenceRequired;
    }

    /**
     * Whether this payment method requires a non-blank normalized reference.
     *
     * @return {@code false} for {@code CASH}, {@code true} for all other methods
     */
    public boolean isReferenceRequired() {
        return referenceRequired;
    }
}
