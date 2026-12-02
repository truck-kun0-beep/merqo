package com.merqo.procurement.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.merqo.procurement.domain.LedgerEntryType;
import com.merqo.procurement.domain.SupplierPaymentMethod;

/**
 * Append-only repository for {@link SupplierLedgerEntry}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface SupplierLedgerEntryRepository extends JpaRepository<SupplierLedgerEntry, UUID> {

    @Query(value = "SELECT nextval('supplier_ledger_number_sequence')", nativeQuery = true)
    long nextLedgerSequence();

    Optional<SupplierLedgerEntry> findByDemoKey(String demoKey);

    List<SupplierLedgerEntry> findByDemoKeyNotNull();

    Optional<SupplierLedgerEntry> findBySupplierIdAndIdempotencyKey(
            UUID supplierId, String idempotencyKey);

    boolean existsBySupplierIdAndEntryTypeAndMethodAndReference(
            UUID supplierId,
            LedgerEntryType entryType,
            SupplierPaymentMethod method,
            String reference);

    long countBySupplierId(UUID supplierId);

    List<SupplierLedgerEntry> findBySupplierIdOrderByEntryDateAscCreatedAtAsc(UUID supplierId);

    List<SupplierLedgerEntry> findBySupplierIdOrderByEntryDateDescCreatedAtDesc(UUID supplierId);

    List<SupplierLedgerEntry> findBySupplierIdIn(Collection<UUID> supplierIds);
}
