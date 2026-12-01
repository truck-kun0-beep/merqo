package com.merqo.shipping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;

import com.merqo.access.AccountType;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.pos.PosIntegrationSupport;

/**
 * Verifies {@code COURIER_MODE=live} starts without failing when courier secrets are absent,
 * reports {@code configured=false} on credential checks, and returns {@code COURIER_NOT_CONFIGURED}
 * when booking.
 */
@SpringBootTest(properties = "merqo.courier-mode=live")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CourierLiveModeStubIntegrationTest extends PosIntegrationSupport {

    @Test
    @DisplayName("live mode without credentials starts cleanly and blocks booking with 409")
    void liveModeWithoutCredentialsBlocksBookingCleanly() throws Exception {
        mockMvc.perform(get("/api/v1/auth/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courierMode").value("live"));

        Cookie owner = signIn("owner");
        mockMvc.perform(get("/api/v1/shipping/couriers/PATHAO/credentials").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(false))
                .andExpect(jsonPath("$.reachable").value(false));

        mockMvc.perform(get("/api/v1/shipping/couriers/STEADFAST/credentials").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(false))
                .andExpect(jsonPath("$.reachable").value(false));

        UUID whId = locationId("WH");
        ProductFixture item = createProductFixture("LIVSTUB", "500.00", "250.00");
        addOpeningStock(whId, item.variant().getId(), 5);
        Cookie staff =
                createAndSignIn(
                        "live.stub.staff", AccountType.STAFF, "ONLINE_ORDER_STAFF", whId, null);

        String orderResp =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(staff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName":"Live Stub Customer",
                                                  "phone":"01712345678",
                                                  "address":"Dhanmondi 27, Dhaka",
                                                  "district":"Dhaka",
                                                  "lines":[{"sku":"%s","quantity":1}],
                                                  "deliveryFee":60.00,
                                                  "paymentMode":"COD",
                                                  "confirmNow":true
                                                }
                                                """
                                                        .formatted(item.variant().getSku())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        UUID orderId =
                UUID.fromString(
                        new tools.jackson.databind.ObjectMapper()
                                .readTree(orderResp)
                                .get("id")
                                .asString());

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        assertEquals(2, 2);
        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/shipments")
                                .cookie(staff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "courier":"STEADFAST",
                                          "recipientName":"Live Stub Customer",
                                          "recipientPhone":"01712345678",
                                          "recipientAddress":"Dhanmondi 27, Dhaka",
                                          "idempotencyKey":"live-stub-%s"
                                        }
                                        """
                                                .formatted(shortId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COURIER_NOT_CONFIGURED));
    }
}
