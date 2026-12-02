package com.merqo.procurement.domain;

/**
 * Lifecycle states of a supplier purchase order.
 *
 * <p>Responsibility: classify every PO state and expose behavioural predicates ({@link
 * #isOnOrder()}, {@link #isEditable()}, {@link #isReceivable()}, {@link #isCancellable()}, {@link
 * #isTerminal()}) so services and queries never scatter status-set checks across the code base.
 *
 * <p>OOP concept: <b>Enum with Behaviour &amp; Encapsulation</b> — each constant carries its own
 * lifecycle capabilities.
 */
public enum PurchaseOrderStatus {
    DRAFT(false, true, false, true, false),
    APPROVED(true, false, true, true, false),
    SENT(true, false, true, true, false),
    PARTIALLY_RECEIVED(true, false, true, false, false),
    RECEIVED(false, false, false, false, true),
    CLOSED_SHORT(false, false, false, false, true),
    CANCELLED(false, false, false, false, true);

    private final boolean onOrder;
    private final boolean editable;
    private final boolean receivable;
    private final boolean cancellable;
    private final boolean terminal;

    PurchaseOrderStatus(
            boolean onOrder,
            boolean editable,
            boolean receivable,
            boolean cancellable,
            boolean terminal) {
        this.onOrder = onOrder;
        this.editable = editable;
        this.receivable = receivable;
        this.cancellable = cancellable;
        this.terminal = terminal;
    }

    /**
     * Whether units on this PO count as on-order stock ({@code APPROVED}, {@code SENT}, {@code
     * PARTIALLY_RECEIVED}).
     *
     * @return {@code true} when open on order
     */
    public boolean isOnOrder() {
        return onOrder;
    }

    /**
     * Whether header and lines may still be modified ({@code DRAFT} only).
     *
     * @return {@code true} when editable
     */
    public boolean isEditable() {
        return editable;
    }

    /**
     * Whether goods may be received against this PO ({@code APPROVED}, {@code SENT}, {@code
     * PARTIALLY_RECEIVED}).
     *
     * @return {@code true} when receivable
     */
    public boolean isReceivable() {
        return receivable;
    }

    /**
     * Whether this PO may still be cancelled (before any goods receipt).
     *
     * @return {@code true} when cancellable
     */
    public boolean isCancellable() {
        return cancellable;
    }

    /**
     * Whether no further transitions are possible from this state.
     *
     * @return {@code true} for {@code RECEIVED}, {@code CLOSED_SHORT}, and {@code CANCELLED}
     */
    public boolean isTerminal() {
        return terminal;
    }
}
