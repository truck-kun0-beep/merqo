package com.merqo.shipping.domain;

import java.util.Map;
import java.util.TreeMap;

/**
 * Decides how many pieces of an order line may still come back.
 *
 * <p>Responsibility: hold the rule of a return to origin. For every line of the order it knows how
 * many pieces were sent, how many came back already, and how many may still be received.
 *
 * <p>The rules:
 *
 * <ul>
 *   <li>The quantity that may still be received is the shipped quantity minus the quantity that was
 *       received already.
 *   <li>A quantity of zero or less is refused, because a return always moves something.
 *   <li>A quantity above the remaining amount is refused with {@code RETURN_QUANTITY_EXCEEDED},
 *       because more cannot come back than was sent.
 *   <li>The return is complete when every line is fully received or the return was closed short.
 * </ul>
 *
 * <p>OOP concept: <b>Policy object</b> — the return rule is unit tested on its own and the
 * receiving service never repeats it.
 */
public final class ShipmentReturnRules {

    /**
     * The return position of one order line.
     *
     * @param orderLineId the line of the order
     * @param shippedQuantity how many pieces of this line were sent
     * @param receivedQuantity how many pieces of this line came back already
     */
    public record ReturnLine(Long orderLineId, int shippedQuantity, int receivedQuantity) {

        /**
         * How many pieces of this line may still come back.
         *
         * @return the remaining quantity
         */
        public int receivableQuantity() {
            return Math.max(0, shippedQuantity - receivedQuantity);
        }
    }

    /**
     * The position of the whole return.
     *
     * @param lines the lines of the order
     * @param closed whether the return was closed short
     * @return the position
     */
    public record ReturnPosition(ReturnLine[] lines, boolean closed) {

        /**
         * Whether everything that was sent has come back.
         *
         * @return {@code true} when no line may still receive anything
         */
        public boolean isComplete() {
            if (closed) {
                return true;
            }
            for (ReturnLine line : lines) {
                if (line.receivableQuantity() > 0) {
                    return false;
                }
            }
            return true;
        }

        /**
         * The total number of pieces that may still come back.
         *
         * @return the outstanding quantity
         */
        public int outstandingQuantity() {
            int total = 0;
            for (ReturnLine line : lines) {
                total += line.receivableQuantity();
            }
            return total;
        }
    }

    private ShipmentReturnRules() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Builds the return position of an order.
     *
     * @param shippedQuantities how many pieces of every line were sent
     * @param receivedQuantities how many pieces of every line came back already
     * @param closed whether the return was closed short
     * @return the position
     */
    public static ReturnPosition position(
            Map<Long, Integer> shippedQuantities,
            Map<Long, Integer> receivedQuantities,
            boolean closed) {
        Map<Long, ReturnLine> lines = new TreeMap<>();
        for (Map.Entry<Long, Integer> entry : shippedQuantities.entrySet()) {
            int shipped = entry.getValue() == null ? 0 : entry.getValue();
            int received =
                    receivedQuantities == null
                            ? 0
                            : receivedQuantities.getOrDefault(entry.getKey(), 0);
            lines.put(entry.getKey(), new ReturnLine(entry.getKey(), shipped, received));
        }
        return new ReturnPosition(lines.values().toArray(new ReturnLine[0]), closed);
    }

    /**
     * Checks one quantity that staff want to receive.
     *
     * @param line the line of the order
     * @param quantity how many pieces came back
     * @throws ShippingRuleException when the quantity is zero, negative or too large
     */
    public static void requireReceivable(ReturnLine line, int quantity) {
        if (line == null) {
            throw new ShippingRuleException(
                    "RETURN_QUANTITY_EXCEEDED", 422, "The order line of this return is unknown.");
        }
        if (quantity <= 0) {
            throw new ShippingRuleException(
                    "VALIDATION_FAILED", 422, "The received quantity must be greater than zero.");
        }
        if (quantity > line.receivableQuantity()) {
            throw new ShippingRuleException(
                    "RETURN_QUANTITY_EXCEEDED",
                    422,
                    "Only "
                            + line.receivableQuantity()
                            + " piece(s) of this line may still come"
                            + " back.");
        }
    }

    /**
     * Whether the return of an order is finished.
     *
     * @param position the position of the return
     * @return {@code true} when everything came back or the return was closed short
     */
    public static boolean isComplete(ReturnPosition position) {
        return position != null && position.isComplete();
    }
}
