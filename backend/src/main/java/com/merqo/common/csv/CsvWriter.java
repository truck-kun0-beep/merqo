package com.merqo.common.csv;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.merqo.common.money.Money;

/**
 * Generates RFC 4180 compliant UTF-8 CSV exports with spreadsheet formula-injection protection.
 *
 * <p>Responsibility: serialize headers, text cells, integers, and plain decimal {@link Money}
 * values safely without formula execution or delimiter corruption.
 *
 * <p>OOP concept: <b>Builder &amp; Encapsulation</b> — hides escaping, quoting, CRLF line endings,
 * and formula neutralization behind a simple row-appending API.
 */
public final class CsvWriter {

    private static final String CRLF = "\r\n";

    private final StringBuilder out = new StringBuilder();

    /**
     * Appends one CSV row of pre-typed cell values.
     *
     * @param cells values in column order ({@link Money}, numbers, strings, or {@code null})
     * @return this writer for fluent chaining
     */
    public CsvWriter row(Object... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(formatCellValue(cells[i]));
        }
        out.append(CRLF);
        return this;
    }

    /**
     * Appends one CSV row from a list of string cells.
     *
     * @param cells raw string cell values in column order
     * @return this writer for fluent chaining
     */
    public CsvWriter row(List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(encodeTextCell(cells.get(i)));
        }
        out.append(CRLF);
        return this;
    }

    /**
     * Formats any cell object cleanly: {@link Money} as plain decimal, {@link BigDecimal} as plain
     * string, numbers verbatim, and text via {@link #encodeTextCell(String)}.
     *
     * @param cell cell value (nullable)
     * @return RFC 4180 formatted cell
     */
    public static String formatCellValue(Object cell) {
        if (cell == null) {
            return "";
        }
        if (cell instanceof Money money) {
            return money.amount().toPlainString();
        }
        if (cell instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (cell instanceof Number || cell instanceof Boolean) {
            return cell.toString();
        }
        return encodeTextCell(cell.toString());
    }

    /**
     * Encodes one text cell per RFC 4180 after applying formula-injection neutralization.
     *
     * <p>Any text starting with {@code =}, {@code +}, {@code -}, {@code @}, or tab ({@code \t}) is
     * prefixed with an apostrophe ({@code '}) before CSV quoting so spreadsheet tools treat it as
     * literal text.
     *
     * @param raw raw cell text (nullable)
     * @return safe, RFC 4180 encoded CSV field
     */
    public static String encodeTextCell(String raw) {
        if (raw == null) {
            return "";
        }
        String safe = guardFormula(raw);
        boolean needsQuotes =
                safe.indexOf(',') >= 0
                        || safe.indexOf('"') >= 0
                        || safe.indexOf('\n') >= 0
                        || safe.indexOf('\r') >= 0;
        if (!needsQuotes) {
            return safe;
        }
        StringBuilder quoted = new StringBuilder(safe.length() + 4);
        quoted.append('"');
        for (int i = 0; i < safe.length(); i++) {
            char c = safe.charAt(i);
            if (c == '"') {
                quoted.append("\"\"");
            } else {
                quoted.append(c);
            }
        }
        quoted.append('"');
        return quoted.toString();
    }

    /**
     * Prepends a leading apostrophe when {@code raw} starts with {@code =}, {@code +}, {@code -},
     * {@code @}, or {@code \t}.
     *
     * @param raw raw string
     * @return guarded string
     */
    public static String guardFormula(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        char first = raw.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t') {
            return "'" + raw;
        }
        return raw;
    }

    /**
     * Returns the complete CSV text.
     *
     * @return CSV content with CRLF line endings
     */
    public String toCsvString() {
        return out.toString();
    }

    /**
     * Returns the UTF-8 encoded CSV bytes.
     *
     * @return UTF-8 bytes
     */
    public byte[] toUtf8Bytes() {
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }
}
