package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import com.merqo.common.money.Money;

/**
 * Pure Java builder for English WhatsApp/supplier purchase order and inquiry messages.
 *
 * <p>Responsibility: format deterministic purchase order or restock inquiry messages, optionally
 * include unit prices, and truncate the item list so the resulting {@code wa.me} URL stays strictly
 * under 1,800 characters.
 *
 * <p>OOP concept: <b>Builder / Pure Function &amp; Value Object</b> — transforms immutable line
 * records into a deterministic message string without external dependencies.
 */
public final class PurchaseMessageBuilder {

    /** Maximum length allowed for the full URL-encoded {@code wa.me} link. */
    public static final int MAX_ENCODED_URL_LENGTH = 1800;

    private static final int DEFAULT_WHATSAPP_PREFIX_LENGTH =
            "https://wa.me/8801700000000?text=".length();

    private PurchaseMessageBuilder() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Immutable item line to render in a supplier message.
     *
     * @param productName product name (e.g. {@code Black Tee})
     * @param variantLabel variant attributes label (e.g. {@code Black / M}), nullable
     * @param sku variant SKU for deterministic tie-breaking, nullable
     * @param quantity whole quantity requested (&gt; 0)
     * @param unitCost optional unit cost (included only when requested and permitted)
     */
    public record MessageLine(
            String productName,
            String variantLabel,
            String sku,
            int quantity,
            BigDecimal unitCost) {

        /** Canonical constructor validating required product name and positive quantity. */
        public MessageLine {
            if (productName == null || productName.isBlank()) {
                throw new IllegalArgumentException("Product name must not be blank.");
            }
            if (quantity <= 0) {
                throw new IllegalArgumentException("Quantity must be positive.");
            }
        }
    }

    /**
     * Built message together with whether the item list was truncated to fit the URL cap.
     *
     * @param text plain English message text
     * @param truncated {@code true} when lines were omitted with a {@code (+N more items...)}
     *     suffix
     */
    public record BuiltMessage(String text, boolean truncated) {}

    /**
     * Builds the message text using the default WhatsApp prefix length budget.
     *
     * @param contactName supplier contact name (nullable)
     * @param businessName buyer business name
     * @param poNumber optional PO number (e.g. {@code PO-000001})
     * @param lines item lines
     * @param includePrices whether unit prices should be rendered
     * @return built message
     */
    public static BuiltMessage build(
            String contactName,
            String businessName,
            String poNumber,
            List<MessageLine> lines,
            boolean includePrices) {
        return build(contactName, businessName, poNumber, lines, includePrices, null);
    }

    /**
     * Builds the message text ensuring {@code https://wa.me/<digits>?text=<encoded>} stays strictly
     * below {@value #MAX_ENCODED_URL_LENGTH} characters.
     *
     * @param contactName supplier contact name (nullable)
     * @param businessName buyer business name
     * @param poNumber optional PO number (nullable)
     * @param lines item lines
     * @param includePrices whether unit prices should be rendered
     * @param whatsappDigits optional resolved international digits for exact prefix budgeting
     * @return built message
     */
    public static BuiltMessage build(
            String contactName,
            String businessName,
            String poNumber,
            List<MessageLine> lines,
            boolean includePrices,
            String whatsappDigits) {
        Objects.requireNonNull(lines, "Lines must not be null");
        String safeBusiness =
                (businessName == null || businessName.isBlank()) ? "Merqo" : businessName.trim();
        String safePo = (poNumber == null || poNumber.isBlank()) ? null : poNumber.trim();

        List<MessageLine> sorted =
                lines.stream()
                        .sorted(
                                Comparator.comparing(
                                                (MessageLine l) -> l.productName().trim(),
                                                String.CASE_INSENSITIVE_ORDER)
                                        .thenComparing(
                                                l ->
                                                        l.variantLabel() == null
                                                                ? ""
                                                                : l.variantLabel().trim(),
                                                String.CASE_INSENSITIVE_ORDER)
                                        .thenComparing(
                                                l -> l.sku() == null ? "" : l.sku().trim(),
                                                String.CASE_INSENSITIVE_ORDER))
                        .toList();

        List<String> renderedLines = new ArrayList<>(sorted.size());
        for (MessageLine line : sorted) {
            renderedLines.add(formatLine(line, includePrices));
        }

        int prefixLength =
                whatsappDigits == null
                        ? DEFAULT_WHATSAPP_PREFIX_LENGTH
                        : ("https://wa.me/" + whatsappDigits + "?text=").length();

        String full = assemble(contactName, safeBusiness, safePo, renderedLines, 0);
        if (prefixLength + ContactLinks.encodeMessage(full).length() < MAX_ENCODED_URL_LENGTH) {
            return new BuiltMessage(full, false);
        }

        for (int keep = renderedLines.size() - 1; keep >= 0; keep--) {
            int omitted = renderedLines.size() - keep;
            String candidate =
                    assemble(
                            contactName,
                            safeBusiness,
                            safePo,
                            renderedLines.subList(0, keep),
                            omitted);
            if (prefixLength + ContactLinks.encodeMessage(candidate).length()
                    < MAX_ENCODED_URL_LENGTH) {
                return new BuiltMessage(candidate, true);
            }
        }

        String minimal =
                assemble(contactName, safeBusiness, safePo, List.of(), renderedLines.size());
        return new BuiltMessage(minimal, true);
    }

    private static String formatLine(MessageLine line, boolean includePrices) {
        StringBuilder sb = new StringBuilder("- ").append(line.productName().trim());
        if (line.variantLabel() != null && !line.variantLabel().isBlank()) {
            sb.append(" - ").append(line.variantLabel().trim());
        }
        sb.append(" x ").append(line.quantity());
        if (includePrices && line.unitCost() != null) {
            sb.append(" @ BDT ").append(Money.of(line.unitCost()).amount().toPlainString());
        }
        return sb.toString();
    }

    private static String assemble(
            String contactName,
            String businessName,
            String poNumber,
            List<String> includedLines,
            int omittedCount) {
        StringBuilder sb = new StringBuilder();
        if (contactName != null && !contactName.isBlank()) {
            sb.append("Hello ").append(contactName.trim()).append(",\n");
        } else {
            sb.append("Hello,\n");
        }

        if (poNumber != null) {
            sb.append("Purchase order from ")
                    .append(businessName)
                    .append(" (PO ")
                    .append(poNumber)
                    .append("):\n");
        } else {
            sb.append("Order inquiry from ").append(businessName).append(":\n");
        }

        for (String line : includedLines) {
            sb.append(line).append('\n');
        }
        if (omittedCount > 0) {
            if (poNumber != null) {
                sb.append("(+")
                        .append(omittedCount)
                        .append(" more items, see PO ")
                        .append(poNumber)
                        .append(")\n");
            } else {
                sb.append("(+").append(omittedCount).append(" more items)\n");
            }
        }
        sb.append("Please confirm availability, unit price and expected delivery date.");
        return sb.toString();
    }
}
