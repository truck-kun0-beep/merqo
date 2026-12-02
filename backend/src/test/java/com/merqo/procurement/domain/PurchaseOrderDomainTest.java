package com.merqo.procurement.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.merqo.access.AccessContext;
import com.merqo.access.AccountType;
import com.merqo.access.EffectivePermissions;
import com.merqo.access.Permission;
import com.merqo.common.error.ErrorCodes;
import com.merqo.procurement.domain.PurchaseOrderValidator.LineInput;

class PurchaseOrderDomainTest {

    @Nested
    @DisplayName("PurchaseOrderStatus & PurchaseOrderTransitions")
    class TransitionTests {

        @Test
        @DisplayName("checks status predicates")
        void statusPredicates() {
            assertTrue(PurchaseOrderStatus.DRAFT.isEditable());
            assertFalse(PurchaseOrderStatus.APPROVED.isEditable());

            assertTrue(PurchaseOrderStatus.APPROVED.isOnOrder());
            assertTrue(PurchaseOrderStatus.SENT.isOnOrder());
            assertTrue(PurchaseOrderStatus.PARTIALLY_RECEIVED.isOnOrder());
            assertFalse(PurchaseOrderStatus.DRAFT.isOnOrder());
            assertFalse(PurchaseOrderStatus.RECEIVED.isOnOrder());

            assertTrue(PurchaseOrderStatus.APPROVED.isReceivable());
            assertTrue(PurchaseOrderStatus.SENT.isReceivable());
            assertTrue(PurchaseOrderStatus.PARTIALLY_RECEIVED.isReceivable());
            assertFalse(PurchaseOrderStatus.DRAFT.isReceivable());
            assertFalse(PurchaseOrderStatus.CLOSED_SHORT.isReceivable());

            assertTrue(PurchaseOrderStatus.RECEIVED.isTerminal());
            assertTrue(PurchaseOrderStatus.CLOSED_SHORT.isTerminal());
            assertTrue(PurchaseOrderStatus.CANCELLED.isTerminal());
            assertFalse(PurchaseOrderStatus.PARTIALLY_RECEIVED.isTerminal());
        }

        @Test
        @DisplayName("verifies every PurchaseOrderTransitions pair")
        void everyTransitionPair() {
            Map<PurchaseOrderStatus, Set<PurchaseOrderStatus>> expected =
                    Map.of(
                            PurchaseOrderStatus.DRAFT,
                            Set.of(PurchaseOrderStatus.APPROVED, PurchaseOrderStatus.CANCELLED),
                            PurchaseOrderStatus.APPROVED,
                            Set.of(
                                    PurchaseOrderStatus.SENT,
                                    PurchaseOrderStatus.PARTIALLY_RECEIVED,
                                    PurchaseOrderStatus.RECEIVED,
                                    PurchaseOrderStatus.CANCELLED),
                            PurchaseOrderStatus.SENT,
                            Set.of(
                                    PurchaseOrderStatus.PARTIALLY_RECEIVED,
                                    PurchaseOrderStatus.RECEIVED,
                                    PurchaseOrderStatus.CANCELLED),
                            PurchaseOrderStatus.PARTIALLY_RECEIVED,
                            Set.of(
                                    PurchaseOrderStatus.PARTIALLY_RECEIVED,
                                    PurchaseOrderStatus.RECEIVED,
                                    PurchaseOrderStatus.CLOSED_SHORT),
                            PurchaseOrderStatus.RECEIVED,
                            Set.of(),
                            PurchaseOrderStatus.CLOSED_SHORT,
                            Set.of(),
                            PurchaseOrderStatus.CANCELLED,
                            Set.of());

            for (PurchaseOrderStatus from : PurchaseOrderStatus.values()) {
                for (PurchaseOrderStatus to : PurchaseOrderStatus.values()) {
                    boolean allowed = expected.get(from).contains(to);
                    assertEquals(
                            allowed,
                            PurchaseOrderTransitions.isAllowed(from, to),
                            from + " -> " + to);
                    if (allowed) {
                        assertDoesNotThrow(() -> PurchaseOrderTransitions.require(from, to));
                    } else {
                        ProcurementRuleException ex =
                                assertThrows(
                                        ProcurementRuleException.class,
                                        () -> PurchaseOrderTransitions.require(from, to));
                        assertEquals(ErrorCodes.INVALID_TRANSITION, ex.getErrorCode());
                    }
                }
            }
        }
    }

    @Nested
    @DisplayName("PoApprovalPolicy")
    class ApprovalPolicyTests {

        @Test
        @DisplayName("owner may self-approve even when require_po_approval is true")
        void ownerCanSelfApprove() {
            UUID ownerId = UUID.randomUUID();
            AccessContext owner =
                    new AccessContext(
                            ownerId,
                            "owner",
                            AccountType.OWNER,
                            EffectivePermissions.forOwner(),
                            Set.of(),
                            false);
            assertDoesNotThrow(() -> PoApprovalPolicy.assertCanApprove(owner, ownerId, true));
        }

        @Test
        @DisplayName("non-owner creator cannot self-approve when require_po_approval is true")
        void nonOwnerCannotSelfApproveWhenRequired() {
            UUID staffId = UUID.randomUUID();
            AccessContext approver =
                    staffContext(staffId, Set.of(Permission.PO_CREATE, Permission.PO_APPROVE));
            ProcurementRuleException ex =
                    assertThrows(
                            ProcurementRuleException.class,
                            () -> PoApprovalPolicy.assertCanApprove(approver, staffId, true));
            assertEquals(ErrorCodes.SELF_APPROVAL_NOT_ALLOWED, ex.getErrorCode());
        }

        @Test
        @DisplayName("non-owner without PO_APPROVE cannot approve when required")
        void missingPoApproveRefused() {
            UUID creatorId = UUID.randomUUID();
            AccessContext creatorOnly =
                    staffContext(UUID.randomUUID(), Set.of(Permission.PO_CREATE));
            ProcurementRuleException ex =
                    assertThrows(
                            ProcurementRuleException.class,
                            () -> PoApprovalPolicy.assertCanApprove(creatorOnly, creatorId, true));
            assertEquals(ErrorCodes.FORBIDDEN, ex.getErrorCode());
        }

        @Test
        @DisplayName("PO_CREATE holder may self-approve when require_po_approval is false")
        void creatorCanSelfApproveWhenSettingOff() {
            UUID creatorId = UUID.randomUUID();
            AccessContext creator = staffContext(creatorId, Set.of(Permission.PO_CREATE));
            assertDoesNotThrow(() -> PoApprovalPolicy.assertCanApprove(creator, creatorId, false));
        }
    }

    @Nested
    @DisplayName("PurchaseOrderValidator")
    class ValidatorTests {

        @Test
        @DisplayName("rejects empty, >100 lines, duplicates, inactive entities, bad qty or cost")
        void validationCases() {
            UUID v1 = UUID.randomUUID();
            assertEquals(
                    ErrorCodes.SUPPLIER_INACTIVE,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            PurchaseOrderValidator.validateDraft(
                                                    false,
                                                    true,
                                                    List.of(
                                                            new LineInput(
                                                                    v1, true, 5, BigDecimal.TEN))))
                            .getErrorCode());

            assertEquals(
                    ErrorCodes.PO_EMPTY,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            PurchaseOrderValidator.validateDraft(
                                                    true, true, List.of()))
                            .getErrorCode());

            assertEquals(
                    ErrorCodes.PO_LINE_INVALID,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            PurchaseOrderValidator.validateDraft(
                                                    true,
                                                    true,
                                                    List.of(
                                                            new LineInput(
                                                                    v1, true, 2, BigDecimal.TEN),
                                                            new LineInput(
                                                                    v1, true, 3, BigDecimal.TEN))))
                            .getErrorCode());

            assertEquals(
                    ErrorCodes.PO_LINE_INVALID,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            PurchaseOrderValidator.validateDraft(
                                                    true,
                                                    true,
                                                    List.of(
                                                            new LineInput(
                                                                    v1, true, 0, BigDecimal.TEN))))
                            .getErrorCode());

            assertEquals(
                    ErrorCodes.PO_LINE_INVALID,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            PurchaseOrderValidator.validateDraft(
                                                    true,
                                                    true,
                                                    List.of(
                                                            new LineInput(
                                                                    v1,
                                                                    true,
                                                                    2,
                                                                    new BigDecimal("-1.00")))))
                            .getErrorCode());

            assertEquals(
                    ErrorCodes.PO_LINE_INVALID,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            PurchaseOrderValidator.validateDraft(
                                                    true,
                                                    true,
                                                    List.of(
                                                            new LineInput(
                                                                    v1,
                                                                    false,
                                                                    2,
                                                                    BigDecimal.ZERO))))
                            .getErrorCode());

            List<LineInput> tooMany = new ArrayList<>();
            for (int i = 0; i < 101; i++) {
                tooMany.add(new LineInput(UUID.randomUUID(), true, 1, BigDecimal.ONE));
            }
            assertEquals(
                    ErrorCodes.VALIDATION_FAILED,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () -> PurchaseOrderValidator.validateDraft(true, true, tooMany))
                            .getErrorCode());

            assertDoesNotThrow(
                    () ->
                            PurchaseOrderValidator.validateDraft(
                                    true,
                                    true,
                                    List.of(new LineInput(v1, true, 1, BigDecimal.ZERO))));
        }
    }

    @Nested
    @DisplayName("ProcurementVisibility")
    class VisibilityTests {

        @Test
        @DisplayName("checks money, ledger, and cost-override visibility for every permission")
        void visibilityRules() {
            AccessContext owner =
                    new AccessContext(
                            UUID.randomUUID(),
                            "owner",
                            AccountType.OWNER,
                            EffectivePermissions.forOwner(),
                            Set.of(),
                            false);
            assertTrue(ProcurementVisibility.canSeePurchaseMoney(owner));
            assertTrue(ProcurementVisibility.canSeeLedger(owner));
            assertTrue(ProcurementVisibility.canOverrideReceiptCost(owner));

            AccessContext poCreator = staffContext(UUID.randomUUID(), Set.of(Permission.PO_CREATE));
            assertTrue(ProcurementVisibility.canSeePurchaseMoney(poCreator));
            assertFalse(ProcurementVisibility.canSeeLedger(poCreator));
            assertFalse(ProcurementVisibility.canOverrideReceiptCost(poCreator));

            AccessContext poApprover =
                    staffContext(UUID.randomUUID(), Set.of(Permission.PO_APPROVE));
            assertTrue(ProcurementVisibility.canSeePurchaseMoney(poApprover));
            assertFalse(ProcurementVisibility.canSeeLedger(poApprover));
            assertTrue(ProcurementVisibility.canOverrideReceiptCost(poApprover));

            AccessContext finance =
                    staffContext(UUID.randomUUID(), Set.of(Permission.SUPPLIER_PAYMENT_RECORD));
            assertTrue(ProcurementVisibility.canSeePurchaseMoney(finance));
            assertTrue(ProcurementVisibility.canSeeLedger(finance));
            assertFalse(ProcurementVisibility.canOverrideReceiptCost(finance));

            AccessContext warehouseReceiver =
                    new AccessContext(
                            UUID.randomUUID(),
                            "warehouse",
                            AccountType.STAFF,
                            new EffectivePermissions(
                                    false,
                                    Set.of(Permission.SUPPLIER_VIEW),
                                    Map.of(Permission.PO_RECEIVE, Set.of(UUID.randomUUID()))),
                            Set.of(),
                            false);
            assertFalse(ProcurementVisibility.canSeePurchaseMoney(warehouseReceiver));
            assertFalse(ProcurementVisibility.canSeeLedger(warehouseReceiver));
            assertFalse(ProcurementVisibility.canOverrideReceiptCost(warehouseReceiver));

            AccessContext none = staffContext(UUID.randomUUID(), Set.of());
            assertFalse(ProcurementVisibility.canSeePurchaseMoney(none));
            assertFalse(ProcurementVisibility.canSeeLedger(none));
            assertFalse(ProcurementVisibility.canSeePurchaseMoney(null));
            assertFalse(ProcurementVisibility.canSeeLedger(null));
        }
    }

    private static AccessContext staffContext(UUID userId, Set<Permission> globals) {
        return new AccessContext(
                userId,
                "staff",
                AccountType.STAFF,
                new EffectivePermissions(false, globals, Map.of()),
                Set.of(),
                false);
    }
}
