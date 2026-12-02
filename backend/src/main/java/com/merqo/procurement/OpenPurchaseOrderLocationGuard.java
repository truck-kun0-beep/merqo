package com.merqo.procurement;

import java.util.EnumSet;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.merqo.location.Location;
import com.merqo.location.LocationDeactivationGuard;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.persistence.PurchaseOrderRepository;

/**
 * Veto on deactivating a location that is the destination of an open purchase order.
 *
 * <p>Responsibility: refuse location deactivation while any non-terminal purchase order targets
 * that location.
 *
 * <p>OOP concept: <b>Strategy &amp; Open/Closed Principle</b> — discovered by Spring without
 * modifying {@code LocationService}.
 */
@Component
public class OpenPurchaseOrderLocationGuard implements LocationDeactivationGuard {

    private static final Set<PurchaseOrderStatus> OPEN_STATUSES =
            EnumSet.of(
                    PurchaseOrderStatus.DRAFT,
                    PurchaseOrderStatus.APPROVED,
                    PurchaseOrderStatus.SENT,
                    PurchaseOrderStatus.PARTIALLY_RECEIVED);

    private final PurchaseOrderRepository purchaseOrderRepository;

    public OpenPurchaseOrderLocationGuard(PurchaseOrderRepository purchaseOrderRepository) {
        this.purchaseOrderRepository = purchaseOrderRepository;
    }

    @Override
    public GuardResult check(Location location) {
        if (purchaseOrderRepository.existsByDestinationLocationIdAndStatusIn(
                location.getId(), OPEN_STATUSES)) {
            return GuardResult.refuse(
                    "This location is the destination of open purchase orders and cannot be"
                            + " deactivated yet.");
        }
        return GuardResult.allow();
    }
}
