package com.merqo.finance.domain.policy;

/**
 * Stable UI navigation target identifying the concrete record behind an Action Center insight.
 *
 * <p>Responsibility: carry entity type and identifier so the frontend can route users straight to
 * the affected product, order, supplier, purchase order, branch report, or queue.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — decouples rule output from frontend URL strings.
 *
 * @param entityType logical entity type (for example {@code ORDER}, {@code PRODUCT}, {@code
 *     SUPPLIER}, {@code PURCHASE_ORDER}, {@code LOCATION}, {@code STOCK_ADJUSTMENT}, {@code
 *     PAYMENT})
 * @param entityId record identifier string (UUID or queue tab key)
 */
public record InsightTarget(String entityType, String entityId) {}
