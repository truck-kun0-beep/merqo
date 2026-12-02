package com.merqo.procurement.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository for {@link Supplier} master records. */
public interface SupplierRepository extends JpaRepository<Supplier, UUID> {

    Optional<Supplier> findByDemoKey(String demoKey);

    List<Supplier> findByDemoKeyNotNull();

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Supplier s where s.id = :id")
    Optional<Supplier> findByIdForUpdate(@Param("id") UUID id);

    @Query("select s from Supplier s order by lower(s.name) asc")
    List<Supplier> findAllOrderedByName();
}
