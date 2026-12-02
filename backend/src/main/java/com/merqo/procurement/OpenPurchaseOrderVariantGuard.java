package com.merqo.procurement;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.VariantDeactivationGuard;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderRepository;

/**
 * Veto on deactivating a variant that is on an open purchase order.
 *
 * <p>Responsibility: refuse variant deactivation when any non-terminal purchase order ({@code
 * DRAFT}, {@code APPROVED}, {@code SENT}, or {@code PARTIALLY_RECEIVED}) references the variant.
 *
 * <p>OOP concept: <b>Strategy &amp; Open/Closed Principle</b> — discovered by Spring without
 * modifying {@code CatalogService}.
 */
@Component
public class OpenPurchaseOrderVariantGuard implements VariantDeactivationGuard {

    private static final Set<PurchaseOrderStatus> OPEN_STATUSES =
            EnumSet.of(
                    PurchaseOrderStatus.DRAFT,
                    PurchaseOrderStatus.APPROVED,
                    PurchaseOrderStatus.SENT,
                    PurchaseOrderStatus.PARTIALLY_RECEIVED);

    private final PurchaseOrderRepository purchaseOrderRepository;

    public OpenPurchaseOrderVariantGuard(PurchaseOrderRepository purchaseOrderRepository) {
        this.purchaseOrderRepository = purchaseOrderRepository;
    }

    @Override
    public GuardResult check(ProductVariant variant) {
        List<PurchaseOrder> open =
                purchaseOrderRepository.findOpenByVariantId(variant.getId(), OPEN_STATUSES);
        if (open.isEmpty()) {
            return GuardResult.allow();
        }
        return GuardResult.refuse(
                "The variant is on open purchase order "
                        + open.get(0).getPoNumber()
                        + ", so it may not be deactivated yet.");
    }
}
