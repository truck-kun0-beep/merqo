package com.merqo.tenancy;

import java.util.List;

import com.merqo.access.Permission;
import com.merqo.finance.domain.CostKind;

/**
 * Authoritative seed definitions for every newly provisioned business: system permission templates
 * (matching V3 + V15) and system cost categories (matching V17).
 */
public final class TenantSeedCatalog {

    private TenantSeedCatalog() {}

    public record TemplateSeed(
            String code, String name, String description, List<Permission> permissions) {}

    public record CostCategorySeed(String code, String label, CostKind kind, int sortOrder) {}

    public static final List<TemplateSeed> TEMPLATES =
            List.of(
                    new TemplateSeed(
                            "CASHIER",
                            "Cashier",
                            "Sells at the counter and handles the cash session.",
                            List.of(
                                    Permission.PRODUCT_VIEW,
                                    Permission.INVENTORY_VIEW,
                                    Permission.POS_SELL,
                                    Permission.POS_DISCOUNT,
                                    Permission.POS_CASH_SESSION,
                                    Permission.POS_REPRINT)),
                    new TemplateSeed(
                            "ONLINE_ORDER_STAFF",
                            "Online order staff",
                            "Handles online orders, shipments and payments.",
                            List.of(
                                    Permission.PRODUCT_VIEW,
                                    Permission.INVENTORY_VIEW,
                                    Permission.ORDER_VIEW,
                                    Permission.ORDER_CALL,
                                    Permission.ORDER_CONFIRM,
                                    Permission.ORDER_DECLINE,
                                    Permission.ORDER_CANCEL,
                                    Permission.ORDER_CREATE_MANUAL,
                                    Permission.SHIPMENT_VIEW,
                                    Permission.SHIPMENT_BOOK,
                                    Permission.SHIPMENT_UPDATE,
                                    Permission.PAYMENT_VIEW,
                                    Permission.PAYMENT_RECORD,
                                    Permission.PAYMENT_VERIFY)),
                    new TemplateSeed(
                            "INVENTORY_STAFF",
                            "Inventory staff",
                            "Looks after the product catalog and the stock.",
                            List.of(
                                    Permission.PRODUCT_VIEW,
                                    Permission.PRODUCT_CREATE,
                                    Permission.PRODUCT_EDIT,
                                    Permission.BARCODE_EDIT,
                                    Permission.INVENTORY_VIEW,
                                    Permission.INVENTORY_ADJUST,
                                    Permission.STOCK_COUNT,
                                    Permission.TRANSFER_VIEW,
                                    Permission.TRANSFER_REQUEST,
                                    Permission.TRANSFER_RECEIVE)),
                    new TemplateSeed(
                            "WAREHOUSE_STAFF",
                            "Warehouse staff",
                            "Receives goods and moves stock inside the warehouse.",
                            List.of(
                                    Permission.PRODUCT_VIEW,
                                    Permission.INVENTORY_VIEW,
                                    Permission.INVENTORY_ADJUST,
                                    Permission.STOCK_COUNT,
                                    Permission.TRANSFER_VIEW,
                                    Permission.TRANSFER_REQUEST,
                                    Permission.TRANSFER_APPROVE,
                                    Permission.TRANSFER_DISPATCH,
                                    Permission.TRANSFER_RECEIVE,
                                    Permission.PO_RECEIVE,
                                    Permission.SUPPLIER_VIEW)),
                    new TemplateSeed(
                            "FINANCE_STAFF",
                            "Finance staff",
                            "Verifies payments, settles cash on delivery and reads the cost prices.",
                            List.of(
                                    Permission.PAYMENT_VIEW,
                                    Permission.PAYMENT_VERIFY,
                                    Permission.COD_SETTLEMENT_MANAGE,
                                    Permission.SUPPLIER_VIEW,
                                    Permission.SUPPLIER_PAYMENT_RECORD,
                                    Permission.COST_VIEW,
                                    Permission.COST_EDIT_VARIABLE,
                                    Permission.FINANCE_REPORT_VIEW)),
                    new TemplateSeed(
                            "MANAGER",
                            "Manager",
                            "Runs a branch: looks after staff, stock, orders and the branch dashboard.",
                            List.of(
                                    Permission.PRODUCT_VIEW,
                                    Permission.DISCOUNT_MANAGE,
                                    Permission.INVENTORY_VIEW,
                                    Permission.TRANSFER_VIEW,
                                    Permission.TRANSFER_REQUEST,
                                    Permission.TRANSFER_RECEIVE,
                                    Permission.POS_SELL,
                                    Permission.POS_DISCOUNT,
                                    Permission.POS_DISCOUNT_APPROVE,
                                    Permission.POS_REFUND,
                                    Permission.POS_CASH_SESSION,
                                    Permission.POS_REPRINT,
                                    Permission.USER_VIEW,
                                    Permission.USER_CREATE,
                                    Permission.USER_EDIT,
                                    Permission.USER_DEACTIVATE,
                                    Permission.USER_ACCESS_MANAGE,
                                    Permission.LOCATION_VIEW,
                                    Permission.AUDIT_VIEW,
                                    Permission.PAYMENT_VIEW,
                                    Permission.COST_VIEW,
                                    Permission.COST_EDIT_VARIABLE,
                                    Permission.FINANCE_REPORT_VIEW,
                                    Permission.DASHBOARD_VIEW)),
                    new TemplateSeed(
                            "CUSTOM",
                            "Custom",
                            "An empty template for the owner to fill.",
                            List.of()));

    public static final List<CostCategorySeed> COST_CATEGORIES =
            List.of(
                    new CostCategorySeed("RENT", "Rent", CostKind.FIXED, 10),
                    new CostCategorySeed("MANAGER_PAY", "Manager Pay", CostKind.FIXED, 20),
                    new CostCategorySeed("STAFF_PAY", "Staff Pay", CostKind.FIXED, 30),
                    new CostCategorySeed("ELECTRICITY", "Electricity", CostKind.VARIABLE, 40),
                    new CostCategorySeed("INTERNET", "Internet", CostKind.VARIABLE, 50),
                    new CostCategorySeed("WATER", "Water", CostKind.VARIABLE, 60),
                    new CostCategorySeed("PACKAGING", "Packaging", CostKind.VARIABLE, 70),
                    new CostCategorySeed("TRANSPORT", "Transport", CostKind.VARIABLE, 80),
                    new CostCategorySeed("MARKETING", "Marketing", CostKind.VARIABLE, 90),
                    new CostCategorySeed("OTHER", "Other", CostKind.VARIABLE, 100));
}
