package com.merqo.shipping.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.merqo.shipping.domain.BookingOutcome;

/**
 * The database access for the booking attempts.
 *
 * <p>Responsibility: read and write the {@code courier_booking_attempts} table. The table is
 * mutable on purpose, so the repository may change a row.
 *
 * <p>OOP concept: the interface is the contract the service depends on.
 */
public interface CourierBookingAttemptRepository
        extends JpaRepository<CourierBookingAttempt, UUID> {

    /**
     * The attempt of one order that used one idempotency key.
     *
     * @param orderId the order
     * @param idempotencyKey the key
     * @return the attempt, if it exists
     */
    Optional<CourierBookingAttempt> findByOrderIdAndIdempotencyKey(
            UUID orderId, String idempotencyKey);

    /**
     * Every attempt of one order, newest first.
     *
     * @param orderId the order
     * @return the attempts
     */
    List<CourierBookingAttempt> findByOrderIdOrderByStartedAtDesc(UUID orderId);

    /**
     * The attempt of one order that is still running or has an unknown outcome.
     *
     * <p>The database holds at most one such attempt per order, because of the partial unique index
     * of the table.
     *
     * @param orderId the order
     * @param states the states that block a new attempt
     * @return the attempt, if there is one
     */
    Optional<CourierBookingAttempt> findFirstByOrderIdAndStateIn(
            UUID orderId, List<BookingOutcome> states);
}
