package com.merqo.shipping.persistence;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import com.merqo.shipping.domain.ShipmentStatus;

/**
 * Tolerant JPA converter for {@link ShipmentStatus}.
 *
 * <p>Reads any retired or unrecognized legacy value stored in append-only {@code shipment_events}
 * rows as {@link ShipmentStatus#UNKNOWN} so historical rows continue to load without mutating
 * append-only history.
 */
@Converter
public class ShipmentStatusConverter implements AttributeConverter<ShipmentStatus, String> {

    @Override
    public String convertToDatabaseColumn(ShipmentStatus attribute) {
        return attribute == null ? null : attribute.name();
    }

    @Override
    public ShipmentStatus convertToEntityAttribute(String dbData) {
        if (dbData == null || dbData.isBlank()) {
            return ShipmentStatus.UNKNOWN;
        }
        try {
            return ShipmentStatus.valueOf(dbData.trim());
        } catch (IllegalArgumentException ex) {
            return ShipmentStatus.UNKNOWN;
        }
    }
}
