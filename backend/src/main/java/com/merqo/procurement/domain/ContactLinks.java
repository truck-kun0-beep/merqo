package com.merqo.procurement.domain;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import com.merqo.orders.domain.PhoneNumber;

/**
 * Pure Java builder for supplier call ({@code tel:}) and WhatsApp ({@code wa.me}) contact links.
 *
 * <p>Responsibility: turn raw phone and optional WhatsApp inputs into safe, clickable {@code
 * callUrl} and {@code whatsappUrl} strings without sending messages or coupling to web frameworks.
 *
 * <p>OOP concept: <b>Value Object &amp; Encapsulation</b> — immutable result record with static
 * factory methods encapsulating Bangladeshi mobile normalization and URL encoding.
 *
 * @param callUrl {@code tel:} URL for 6-to-20-digit cleaned numbers, or {@code null}
 * @param whatsappUrl {@code https://wa.me/<intlDigits>} (with optional {@code ?text=...}), or
 *     {@code null}
 * @param whatsappDigits international digits used for WhatsApp (e.g. {@code 8801712345678}), or
 *     {@code null}
 */
public record ContactLinks(String callUrl, String whatsappUrl, String whatsappDigits) {

    private static final Pattern VALID_TEL_CLEANED = Pattern.compile("^\\+?\\d{6,20}$");

    /**
     * Builds call and WhatsApp links without prefilled message text.
     *
     * @param phone raw phone number (nullable)
     * @param whatsappNumber raw WhatsApp number (nullable)
     * @return immutable {@link ContactLinks}
     */
    public static ContactLinks build(String phone, String whatsappNumber) {
        return build(phone, whatsappNumber, null);
    }

    /**
     * Builds call and WhatsApp links with optional URL-encoded prefilled message text.
     *
     * @param phone raw phone number (nullable)
     * @param whatsappNumber raw WhatsApp number (nullable)
     * @param messageText optional message body to append as {@code ?text=...}
     * @return immutable {@link ContactLinks}
     */
    public static ContactLinks build(String phone, String whatsappNumber, String messageText) {
        String callUrl = buildCallUrl(phone);
        String intlDigits = resolveWhatsappDigits(phone, whatsappNumber);
        String whatsappUrl = buildWhatsappUrl(intlDigits, messageText);
        return new ContactLinks(callUrl, whatsappUrl, intlDigits);
    }

    /**
     * URL-encodes message text for {@code wa.me} query parameters using RFC-safe {@code %20}
     * spaces.
     *
     * @param text raw message text
     * @return URL-encoded text
     */
    public static String encodeMessage(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * Returns whether a usable WhatsApp number was resolved.
     *
     * @return {@code true} when {@link #whatsappUrl()} is non-null
     */
    public boolean hasWhatsapp() {
        return whatsappUrl != null;
    }

    private static String buildCallUrl(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            return null;
        }
        String cleaned = rawPhone.trim().replaceAll("[\\s\\-().]", "");
        if (!VALID_TEL_CLEANED.matcher(cleaned).matches()) {
            return null;
        }
        int digitCount = cleaned.startsWith("+") ? cleaned.length() - 1 : cleaned.length();
        if (digitCount < 6 || digitCount > 20) {
            return null;
        }
        return "tel:" + cleaned;
    }

    private static String resolveWhatsappDigits(String rawPhone, String rawWhatsapp) {
        String candidate = (rawWhatsapp != null && !rawWhatsapp.isBlank()) ? rawWhatsapp : rawPhone;
        if (candidate == null || candidate.isBlank()) {
            return null;
        }
        PhoneNumber parsed = PhoneNumber.parse(candidate);
        if (!parsed.isValid()) {
            return null;
        }
        // Normalized BD mobile is 01[3-9]XXXXXXXX; international wa.me digits drop nothing and
        // prepend 88 -> 8801[3-9]XXXXXXXX.
        return "88" + parsed.normalized();
    }

    private static String buildWhatsappUrl(String intlDigits, String messageText) {
        if (intlDigits == null) {
            return null;
        }
        String base = "https://wa.me/" + intlDigits;
        if (messageText == null || messageText.isBlank()) {
            return base;
        }
        return base + "?text=" + encodeMessage(messageText);
    }
}
