package com.merqo.procurement.persistence;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/**
 * Purchase order line item carrying variant snapshot fields at PO creation/draft update time.
 * Received and outstanding quantities are always derived from {@code goods_receipt_lines}.
 */
@Entity
@Table(name = "purchase_order_lines")
public class PurchaseOrderLine extends TenantOwned {

    @Id private UUID id;

    @Column(name = "purchase_order_id", nullable = false)
    private UUID purchaseOrderId;

    @Column(name = "variant_id", nullable = false)
    private UUID variantId;

    @Column(name = "product_name_snapshot", nullable = false, length = 160)
    private String productNameSnapshot;

    @Column(name = "sku_snapshot", nullable = false, length = 60)
    private String skuSnapshot;

    @Column(name = "barcode_snapshot", length = 64)
    private String barcodeSnapshot;

    @Column(name = "color_snapshot", length = 60)
    private String colorSnapshot;

    @Column(name = "size_snapshot", length = 60)
    private String sizeSnapshot;

    @Column(name = "quantity_ordered", nullable = false)
    private int quantityOrdered;

    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 2)
    private BigDecimal unitCost;

    @Column(name = "line_order", nullable = false)
    private int lineOrder;

    protected PurchaseOrderLine() {}

    public PurchaseOrderLine(
            UUID id,
            UUID purchaseOrderId,
            UUID variantId,
            String productNameSnapshot,
            String skuSnapshot,
            String barcodeSnapshot,
            String colorSnapshot,
            String sizeSnapshot,
            int quantityOrdered,
            BigDecimal unitCost,
            int lineOrder) {
        this.id = id;
        this.purchaseOrderId = purchaseOrderId;
        this.variantId = variantId;
        this.productNameSnapshot = productNameSnapshot;
        this.skuSnapshot = skuSnapshot;
        this.barcodeSnapshot = barcodeSnapshot;
        this.colorSnapshot = colorSnapshot;
        this.sizeSnapshot = sizeSnapshot;
        this.quantityOrdered = quantityOrdered;
        this.unitCost = unitCost;
        this.lineOrder = lineOrder;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPurchaseOrderId() {
        return purchaseOrderId;
    }

    public UUID getVariantId() {
        return variantId;
    }

    public String getProductNameSnapshot() {
        return productNameSnapshot;
    }

    public String getSkuSnapshot() {
        return skuSnapshot;
    }

    public String getBarcodeSnapshot() {
        return barcodeSnapshot;
    }

    public String getColorSnapshot() {
        return colorSnapshot;
    }

    public String getSizeSnapshot() {
        return sizeSnapshot;
    }

    public int getQuantityOrdered() {
        return quantityOrdered;
    }

    public BigDecimal getUnitCost() {
        return unitCost;
    }

    public int getLineOrder() {
        return lineOrder;
    }
}
