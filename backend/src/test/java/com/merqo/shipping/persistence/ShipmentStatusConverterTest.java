package com.merqo.shipping.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.merqo.pos.PosIntegrationSupport;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;

/**
 * Verifies {@link ShipmentStatusConverter} loads retired legacy {@code PARTIAL_DELIVERED} values
 * from append-only {@code shipment_events} rows as {@link ShipmentStatus#UNKNOWN} without mutating
 * stored history.
 */
@SpringBootTest
@ActiveProfiles("test")
class ShipmentStatusConverterTest extends PosIntegrationSupport {

    @Autowired private ShipmentEventRepository eventRepository;

    @Test
    @DisplayName(
            "loads legacy PARTIAL_DELIVERED row from PostgreSQL as UNKNOWN without mutating it")
    void loadsLegacyPartialDeliveredAsUnknown() {
        ShipmentStatusConverter converter = new ShipmentStatusConverter();
        assertEquals(
                ShipmentStatus.UNKNOWN, converter.convertToEntityAttribute("PARTIAL_DELIVERED"));
        assertEquals(ShipmentStatus.DELIVERED, converter.convertToEntityAttribute("DELIVERED"));
        assertEquals(ShipmentStatus.UNKNOWN, converter.convertToEntityAttribute(null));

        ShipmentEvent anyExisting = eventRepository.findAll().getFirst();
        UUID shipmentId = anyExisting.getShipmentId();
        UUID legacyEventId = UUID.randomUUID();
        Instant ts = Instant.now().plusSeconds(3600);
        jdbcTemplate.update(
                """
                INSERT INTO shipment_events
                  (id, business_id, shipment_id, status, raw_status, source, occurred_at, recorded_at, needs_review)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'PARTIAL_DELIVERED', 'Partial Delivery', 'COURIER_POLL', ?, ?, true)
                """,
                legacyEventId,
                shipmentId,
                Timestamp.from(ts),
                Timestamp.from(ts));

        ShipmentEvent loaded = eventRepository.findById(legacyEventId).orElseThrow();
        assertEquals(ShipmentStatus.UNKNOWN, loaded.getStatus());
        String rawStored =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM shipment_events WHERE id = ?",
                        String.class,
                        legacyEventId);
        assertEquals("PARTIAL_DELIVERED", rawStored);
        assertEquals(Courier.PATHAO, Courier.fromString("pathao"));
    }
}
