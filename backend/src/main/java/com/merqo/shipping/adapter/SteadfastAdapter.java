package com.merqo.shipping.adapter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.merqo.shipping.config.CourierProperties;
import com.merqo.shipping.domain.BookingRequest;
import com.merqo.shipping.domain.BookingResult;
import com.merqo.shipping.domain.CancelResult;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierAuthException;
import com.merqo.shipping.domain.CourierProvider;
import com.merqo.shipping.domain.CourierRejectedException;
import com.merqo.shipping.domain.CourierUnavailableException;
import com.merqo.shipping.domain.CredentialCheck;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.SteadfastStatusMapper;
import com.merqo.shipping.domain.TrackingResult;

/**
 * Live Steadfast Courier API adapter built from the official Steadfast documentation (see {@code
 * docs/COURIERS.md} section 2).
 */
public class SteadfastAdapter implements CourierProvider {

    private final CourierProperties courierProperties;
    private final CourierHttpSupport http;
    private final SteadfastStatusMapper statusMapper = new SteadfastStatusMapper();

    public SteadfastAdapter(CourierProperties courierProperties, ObjectMapper objectMapper) {
        this.courierProperties = courierProperties;
        this.http = new CourierHttpSupport(objectMapper);
    }

    @Override
    public Courier courier() {
        return Courier.STEADFAST;
    }

    @Override
    public boolean isConfigured() {
        return courierProperties.getSteadfast().isConfigured();
    }

    @Override
    public boolean supportsCancel() {
        // Steadfast API documentation defines no parcel cancellation endpoint.
        return false;
    }

    @Override
    public BookingResult createShipment(BookingRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Booking request is required.");
        }
        requireConfigured();
        CourierProperties.Steadfast cfg = courierProperties.getSteadfast();

        BigDecimal cod =
                request.codAmount() == null
                        ? BigDecimal.ZERO
                        : request.codAmount().setScale(0, RoundingMode.HALF_UP);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("invoice", request.merchantRef());
        body.put("recipient_name", request.recipientName());
        body.put("recipient_phone", request.recipientPhone());
        body.put("recipient_address", request.recipientAddress());
        if (request.itemSummary() != null && !request.itemSummary().isBlank()) {
            body.put("item_description", request.itemSummary());
        }
        body.put("cod_amount", cod.toPlainString());
        if (request.note() != null && !request.note().isBlank()) {
            body.put("note", request.note());
        }

        JsonNode root =
                http.postJson(
                        cfg.getBaseUrl(),
                        "/api/v1/create_order",
                        authHeaders(cfg),
                        body,
                        "Steadfast");
        int apiStatus = root.path("status").asInt(0);
        JsonNode consignment = root.path("consignment");
        String consignmentId = textOrNull(consignment.get("consignment_id"));
        if (apiStatus != 200 || consignment.isMissingNode() || consignmentId == null) {
            String message =
                    CourierHttpSupport.extractSanitizedMessage(
                            root, "Steadfast rejected the parcel booking.");
            throw new CourierRejectedException(message);
        }

        String trackingCode = textOrNull(consignment.get("tracking_code"));
        String rawStatus = textOrNull(consignment.get("status"));
        ShipmentStatus mapped = statusMapper.map(rawStatus);
        return new BookingResult(
                Courier.STEADFAST,
                consignmentId,
                trackingCode,
                request.merchantRef(),
                rawStatus,
                mapped,
                cod);
    }

    @Override
    public Optional<BookingResult> findByMerchantRef(String merchantRef) {
        if (merchantRef == null || merchantRef.isBlank()) {
            return Optional.empty();
        }
        requireConfigured();
        CourierProperties.Steadfast cfg = courierProperties.getSteadfast();
        String path = "/api/v1/trackings_by_invoice/" + CourierHttpSupport.urlEncode(merchantRef);

        JsonNode root;
        try {
            root = http.getJson(cfg.getBaseUrl(), path, authHeaders(cfg), "Steadfast");
        } catch (CourierRejectedException ex) {
            return Optional.empty();
        }

        JsonNode tracking = root.path("tracking");
        if (!tracking.isArray() || tracking.isEmpty()) {
            return Optional.empty();
        }
        String consignmentId = null;
        for (JsonNode item : tracking) {
            String candidate = textOrNull(item.get("consignment_id"));
            if (candidate != null) {
                consignmentId = candidate;
                break;
            }
        }
        if (consignmentId == null) {
            return Optional.empty();
        }

        TrackingResult current = track(consignmentId);
        return Optional.of(
                new BookingResult(
                        Courier.STEADFAST,
                        consignmentId,
                        null,
                        merchantRef.trim(),
                        current.rawStatus(),
                        current.status(),
                        null));
    }

    @Override
    public TrackingResult track(String consignmentId) {
        if (consignmentId == null || consignmentId.isBlank()) {
            throw new IllegalArgumentException("Consignment id is required.");
        }
        requireConfigured();
        CourierProperties.Steadfast cfg = courierProperties.getSteadfast();
        String path = "/api/v1/status_by_cid/" + CourierHttpSupport.urlEncode(consignmentId);

        JsonNode root = http.getJson(cfg.getBaseUrl(), path, authHeaders(cfg), "Steadfast");
        if (root.has("status") && root.path("status").asInt(200) != 200) {
            throw new CourierRejectedException(
                    CourierHttpSupport.extractSanitizedMessage(
                            root, "Steadfast did not find the requested parcel."));
        }
        String rawStatus = textOrNull(root.get("delivery_status"));
        ShipmentStatus mapped = statusMapper.map(rawStatus);
        return new TrackingResult(
                Courier.STEADFAST, consignmentId.trim(), rawStatus, mapped, null, null, null);
    }

    @Override
    public CancelResult cancel(String consignmentId) {
        throw new UnsupportedOperationException(
                "Steadfast API does not support parcel cancellation.");
    }

    @Override
    public List<LocationOption> fetchCities() {
        return List.of();
    }

    @Override
    public List<LocationOption> fetchZones(String cityId) {
        return List.of();
    }

    @Override
    public List<LocationOption> fetchAreas(String zoneId) {
        return List.of();
    }

    @Override
    public CredentialCheck checkCredentials() {
        if (!isConfigured()) {
            return new CredentialCheck(
                    Courier.STEADFAST,
                    false,
                    false,
                    "Steadfast credentials are not configured in the environment.");
        }
        CourierProperties.Steadfast cfg = courierProperties.getSteadfast();
        try {
            JsonNode root =
                    http.getJson(
                            cfg.getBaseUrl(), "/api/v1/get_balance", authHeaders(cfg), "Steadfast");
            if (root.has("status") && root.path("status").asInt(200) != 200) {
                return new CredentialCheck(
                        Courier.STEADFAST,
                        true,
                        false,
                        "Steadfast rejected the configured credentials.");
            }
            return new CredentialCheck(
                    Courier.STEADFAST, true, true, "Connected to Steadfast API.");
        } catch (CourierAuthException ex) {
            return new CredentialCheck(
                    Courier.STEADFAST,
                    true,
                    false,
                    "Steadfast rejected the configured credentials.");
        } catch (CourierRejectedException ex) {
            return new CredentialCheck(Courier.STEADFAST, true, false, ex.getMessage());
        } catch (CourierUnavailableException ex) {
            return new CredentialCheck(
                    Courier.STEADFAST, true, false, "Steadfast API is unreachable.");
        }
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new IllegalStateException("Steadfast credentials are not configured.");
        }
    }

    private static Map<String, String> authHeaders(CourierProperties.Steadfast cfg) {
        return Map.of(
                "api-key", cfg.getApiKey().trim(),
                "secret-key", cfg.getSecretKey().trim());
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        String text = node.asString();
        return text == null || text.isBlank() ? null : text.trim();
    }
}
