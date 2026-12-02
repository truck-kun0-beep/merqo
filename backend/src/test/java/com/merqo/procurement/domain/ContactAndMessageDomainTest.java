package com.merqo.procurement.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.merqo.procurement.domain.PurchaseMessageBuilder.BuiltMessage;
import com.merqo.procurement.domain.PurchaseMessageBuilder.MessageLine;

class ContactAndMessageDomainTest {

    @Nested
    @DisplayName("ContactLinks")
    class ContactLinksTests {

        @Test
        @DisplayName("builds tel and wa.me URLs for valid BD mobile and +880 format")
        void validMobileAndIntlPrefix() {
            ContactLinks local = ContactLinks.build("01712345678", null);
            assertEquals("tel:01712345678", local.callUrl());
            assertEquals("https://wa.me/8801712345678", local.whatsappUrl());

            ContactLinks intl = ContactLinks.build("+880 1812-345678", "01911-223344");
            assertEquals("tel:+8801812345678", intl.callUrl());
            assertEquals("https://wa.me/8801911223344", intl.whatsappUrl());
        }

        @Test
        @DisplayName("builds call link for landline but omits WhatsApp when no valid mobile")
        void landlineAndFallback() {
            ContactLinks landline = ContactLinks.build("02-9881234", null);
            assertEquals("tel:029881234", landline.callUrl());
            assertNull(landline.whatsappUrl());
            assertFalse(landline.hasWhatsapp());

            ContactLinks withSeparateWa = ContactLinks.build("02-9881234", "+8801711002233");
            assertEquals("tel:029881234", withSeparateWa.callUrl());
            assertEquals("https://wa.me/8801711002233", withSeparateWa.whatsappUrl());
        }

        @Test
        @DisplayName("rejects too short or too long phone numbers")
        void tooShortOrTooLong() {
            ContactLinks shortNum = ContactLinks.build("12345", null);
            assertNull(shortNum.callUrl());
            assertNull(shortNum.whatsappUrl());

            ContactLinks longNum = ContactLinks.build("123456789012345678901", null);
            assertNull(longNum.callUrl());
            assertNull(longNum.whatsappUrl());
        }

        @Test
        @DisplayName(
                "URL-encodes spaces, ampersands, and newlines without plus-for-space ambiguity")
        void urlEncodesSpecialCharacters() {
            ContactLinks links = ContactLinks.build("01712345678", null, "Hello A & B\nOrder x 2");
            assertEquals(
                    "https://wa.me/8801712345678?text=Hello%20A%20%26%20B%0AOrder%20x%202",
                    links.whatsappUrl());
        }
    }

    @Nested
    @DisplayName("PurchaseMessageBuilder")
    class PurchaseMessageBuilderTests {

        @Test
        @DisplayName("builds single-line message with and without prices and deterministic order")
        void singleLineAndDeterministicOrder() {
            List<MessageLine> unordered =
                    List.of(
                            new MessageLine("Zebra Cap", "Free", "CAP-1", 5, new BigDecimal("200")),
                            new MessageLine(
                                    "Black Tee", "Black / M", "TEE-M", 30, new BigDecimal("350.5")),
                            new MessageLine(
                                    "Black Tee",
                                    "Black / L",
                                    "TEE-L",
                                    20,
                                    new BigDecimal("350.5")));

            BuiltMessage withoutPrices =
                    PurchaseMessageBuilder.build(
                            "Karim Bhai", "Merqo Store", "PO-000012", unordered, false);
            assertFalse(withoutPrices.truncated());
            assertTrue(withoutPrices.text().startsWith("Hello Karim Bhai,\n"));
            assertTrue(withoutPrices.text().contains("PO-000012"));
            assertTrue(withoutPrices.text().contains("- Black Tee - Black / L x 20\n"));
            assertTrue(withoutPrices.text().contains("- Black Tee - Black / M x 30\n"));
            assertFalse(withoutPrices.text().contains("350.50"));
            assertTrue(
                    withoutPrices.text().indexOf("Black Tee - Black / L")
                            < withoutPrices.text().indexOf("Black Tee - Black / M"));
            assertTrue(
                    withoutPrices.text().indexOf("Black Tee - Black / M")
                            < withoutPrices.text().indexOf("Zebra Cap"));

            BuiltMessage withPrices =
                    PurchaseMessageBuilder.build(
                            "Karim Bhai", "Merqo Store", null, unordered, true);
            assertTrue(withPrices.text().contains("Order inquiry from Merqo Store:"));
            assertTrue(withPrices.text().contains("- Black Tee - Black / M x 30 @ BDT 350.50"));
        }

        @Test
        @DisplayName("truncates long line lists to keep encoded WhatsApp URL under 1800 characters")
        void enforcesLengthCap() {
            List<MessageLine> many = new ArrayList<>();
            for (int i = 1; i <= 60; i++) {
                many.add(
                        new MessageLine(
                                "Cotton Polo Shirt Item " + i,
                                "Navy Blue / XL",
                                "SKU-" + i,
                                10 + i,
                                new BigDecimal("425.00")));
            }

            BuiltMessage built =
                    PurchaseMessageBuilder.build(
                            "Tariq", "Merqo Apparels", "PO-000099", many, true, "8801712345678");
            assertTrue(built.truncated());
            assertTrue(built.text().contains("more items, see PO PO-000099)"));

            ContactLinks links = ContactLinks.build("01712345678", null, built.text());
            assertNotNull(links.whatsappUrl());
            assertTrue(
                    links.whatsappUrl().length() < PurchaseMessageBuilder.MAX_ENCODED_URL_LENGTH,
                    "Expected wa.me URL < 1800 chars, got " + links.whatsappUrl().length());
        }
    }
}
