package com.merqo.procurement.persistence;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/**
 * Append-only goods receipt line item recording received quantity, unit cost snapshot, PO line cost
 * snapshot, and variance/over-receipt notes. Protected by a database trigger refusing {@code
 * UPDATE} and {@code DELETE}.
 */
@Entity
@Table(name = "goods_receipt_lines")
public class GoodsReceiptLine extends TenantOwned {

    @Id private UUID id;

    @Column(name = "goods_receipt_id", nullable = false)
    private UUID goodsReceiptId;

    @Column(name = "purchase_order_line_id", nullable = false)
    private UUID purchaseOrderLineId;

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

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "unit_cost", nullable = false, precision = 14, scale = 2)
    private BigDecimal unitCost;

    @Column(name = "po_unit_cost", nullable = false, precision = 14, scale = 2)
    private BigDecimal poUnitCost;

    @Column(name = "price_changed_note", columnDefinition = "text")
    private String priceChangedNote;

    @Column(name = "over_receipt_note", columnDefinition = "text")
    private String overReceiptNote;

    protected GoodsReceiptLine() {}

    public GoodsReceiptLine(
            UUID id,
            UUID goodsReceiptId,
            UUID purchaseOrderLineId,
            UUID variantId,
            String productNameSnapshot,
            String skuSnapshot,
            String barcodeSnapshot,
            String colorSnapshot,
            String sizeSnapshot,
            int quantity,
            BigDecimal unitCost,
            BigDecimal poUnitCost,
            String priceChangedNote,
            String overReceiptNote) {
        this.id = id;
        this.goodsReceiptId = goodsReceiptId;
        this.purchaseOrderLineId = purchaseOrderLineId;
        this.variantId = variantId;
        this.productNameSnapshot = productNameSnapshot;
        this.skuSnapshot = skuSnapshot;
        this.barcodeSnapshot = barcodeSnapshot;
        this.colorSnapshot = colorSnapshot;
        this.sizeSnapshot = sizeSnapshot;
        this.quantity = quantity;
        this.unitCost = unitCost;
        this.poUnitCost = poUnitCost;
        this.priceChangedNote = priceChangedNote;
        this.overReceiptNote = overReceiptNote;
    }

    public UUID getId() {
        return id;
    }

    public UUID getGoodsReceiptId() {
        return goodsReceiptId;
    }

    public UUID getPurchaseOrderLineId() {
        return purchaseOrderLineId;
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

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitCost() {
        return unitCost;
    }

    public BigDecimal getPoUnitCost() {
        return poUnitCost;
    }

    public String getPriceChangedNote() {
        return priceChangedNote;
    }

    public String getOverReceiptNote() {
        return overReceiptNote;
    }
}
