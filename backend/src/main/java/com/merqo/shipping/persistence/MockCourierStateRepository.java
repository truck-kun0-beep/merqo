package com.merqo.shipping.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.merqo.shipping.domain.Courier;

/**
 * The database access for the simulator state of the mock courier.
 *
 * <p>Responsibility: read and write the {@code mock_courier_state} table.
 *
 * <p>OOP concept: the interface is the contract the service depends on.
 */
public interface MockCourierStateRepository extends JpaRepository<MockCourierState, UUID> {

    /**
     * The state of one simulated parcel.
     *
     * @param consignmentId the identifier of the parcel
     * @return the state, if the simulator knows the parcel
     */
    Optional<MockCourierState> findByConsignmentId(String consignmentId);

    /**
     * The state of the parcel that Merqo booked with the reference it sent.
     *
     * @param courier the courier
     * @param merchantRef the reference Merqo sent
     * @return the state, if the simulator knows the parcel
     */
    Optional<MockCourierState> findByCourierAndMerchantRef(Courier courier, String merchantRef);

    /**
     * Every simulated parcel of one courier.
     *
     * @param courier the courier
     * @return the states
     */
    List<MockCourierState> findByCourier(Courier courier);
}
