package com.merqo.procurement.domain;

import java.util.Objects;
import java.util.UUID;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.common.error.ErrorCodes;

/**
 * Pure Java policy governing who may approve a draft purchase order.
 *
 * <p>Responsibility: enforce {@code PO_APPROVE} / owner authority and four-eyes separation of
 * duties ({@code SELF_APPROVAL_NOT_ALLOWED}) when {@code procurement.require_po_approval} is
 * enabled, while letting {@code PO_CREATE} holders self-approve when that setting is disabled.
 *
 * <p>OOP concept: <b>Policy Object</b> — decouples authorization and four-eyes rules from service
 * orchestration and persistence.
 */
public final class PoApprovalPolicy {

    private PoApprovalPolicy() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Asserts that the caller may approve a purchase order created by {@code createdByUserId}.
     *
     * @param actor caller access context
     * @param createdByUserId user id of the PO creator
     * @param requirePoApproval value of {@code procurement.require_po_approval}
     */
    public static void assertCanApprove(
            AccessContext actor, UUID createdByUserId, boolean requirePoApproval) {
        Objects.requireNonNull(actor, "Actor context must not be null");
        if (actor.isOwner()) {
            return;
        }
        if (requirePoApproval) {
            if (!actor.can(Permission.PO_APPROVE)) {
                throw new ProcurementRuleException(
                        ErrorCodes.FORBIDDEN,
                        403,
                        "You do not have permission to approve purchase orders.");
            }
            if (createdByUserId != null && Objects.equals(actor.getUserId(), createdByUserId)) {
                throw new ProcurementRuleException(
                        ErrorCodes.SELF_APPROVAL_NOT_ALLOWED,
                        403,
                        "The creator of a purchase order cannot approve their own draft.");
            }
            return;
        }

        if (!actor.can(Permission.PO_APPROVE) && !actor.can(Permission.PO_CREATE)) {
            throw new ProcurementRuleException(
                    ErrorCodes.FORBIDDEN,
                    403,
                    "You do not have permission to approve purchase orders.");
        }
    }
}
