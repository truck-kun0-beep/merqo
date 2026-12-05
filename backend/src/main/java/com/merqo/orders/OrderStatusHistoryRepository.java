package com.merqo.orders;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.merqo.orders.domain.OrderStatus;

/** Append-only repository for {@link OrderStatusHistory}. Never declares updates or deletes. */
public interface OrderStatusHistoryRepository extends JpaRepository<OrderStatusHistory, UUID> {

    List<OrderStatusHistory> findByOrderIdOrderByCreatedAtAsc(UUID orderId);

    List<OrderStatusHistory> findByOrderIdInAndToStatusOrderByCreatedAtAsc(
            Collection<UUID> orderIds, OrderStatus toStatus);
}
