package com.merqo.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads and writes the cost history.
 *
 * <p>Responsibility: the only place that writes SQL about the cost history.
 *
 * <p><b>There is no update method and no delete method.</b> The table is append only, and the type
 * itself says so: a caller cannot rewrite the history even by accident.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Interface as the guard</b> - the append only rule is part of the type.
 *   <li><b>Abstraction</b> - the services depend on this contract, not on Spring Data.
 * </ul>
 */
public interface VariantCostHistoryRepository extends JpaRepository<VariantCostHistory, UUID> {

    /**
     * The cost history of one variant, newest first.
     *
     * @param variantId the variant
     * @return the rows
     */
    List<VariantCostHistory> findByVariantIdOrderByEffectiveFromDesc(UUID variantId);

    /**
     * The latest cost of one variant.
     *
     * @param variantId the variant
     * @return the row, if there is one
     */
    default java.util.Optional<VariantCostHistory> findLatest(UUID variantId) {
        List<VariantCostHistory> rows = findByVariantIdOrderByEffectiveFromDesc(variantId);
        return rows.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(rows.get(0));
    }

    /**
     * Resolves the effective variant unit cost at or before {@code asOf}.
     *
     * @param variantId variant id
     * @param asOf cutoff timestamp
     * @return effective unit cost at {@code asOf}, if any history existed at or before that instant
     */
    @Query(
            value =
                    """
                    SELECT value
                    FROM variant_cost_history
                    WHERE variant_id = :variantId
                      AND effective_from <= :asOf
                    ORDER BY effective_from DESC, created_at DESC
                    LIMIT 1
                    """,
            nativeQuery = true)
    Optional<BigDecimal> findCostAsOf(
            @Param("variantId") UUID variantId, @Param("asOf") Instant asOf);
}
