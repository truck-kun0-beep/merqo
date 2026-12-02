package com.merqo.procurement;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Shared formatting and hashing helpers for the procurement module.
 *
 * <p>Responsibility: centralize human-readable sequence formatting ({@code PO-000001}, {@code
 * GRN-000001}, {@code LED-000001}), variant label assembly ({@code Black / M}), Dhaka timezone
 * constant, and deterministic SHA-256 request hashing for idempotency checks.
 */
final class ProcurementFormatting {

    static final ZoneId DHAKA_ZONE = ZoneId.of("Asia/Dhaka");

    private ProcurementFormatting() {}

    static String humanNumber(String prefix, long sequenceValue) {
        return String.format("%s-%06d", prefix, sequenceValue);
    }

    static String variantLabel(String color, String size, String otherAttribute) {
        List<String> parts = new ArrayList<>(3);
        if (color != null && !color.isBlank()) {
            parts.add(color.trim());
        }
        if (size != null && !size.isBlank()) {
            parts.add(size.trim());
        }
        if (otherAttribute != null && !otherAttribute.isBlank()) {
            parts.add(otherAttribute.trim());
        }
        return parts.isEmpty() ? null : String.join(" / ", parts);
    }

    static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String sha256Hex(String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
