package com.merqo.shipping.adapter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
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
import com.merqo.shipping.domain.LocationCandidate.LocationKind;
import com.merqo.shipping.domain.LocationOption;
import com.merqo.shipping.domain.PathaoStatusMapper;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.domain.TrackingResult;

/**
 * Live Pathao Courier API adapter built from the official Pathao Merchant API documentation (see
 * {@code docs/COURIERS.md} section 1).
 */
public class PathaoAdapter implements CourierProvider {

    private static final int DELIVERY_TYPE_NORMAL = 48;
    private static final int ITEM_TYPE_PARCEL = 2;
    private static final DateTimeFormatter DHAKA_LOCAL_DT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final CourierProperties courierProperties;
    private final CourierHttpSupport http;
    private final PathaoStatusMapper statusMapper = new PathaoStatusMapper();

    private final Object tokenLock = new Object();
    private String cachedAccessToken;
    private String cachedRefreshToken;
    private Instant tokenExpiresAt;

    public PathaoAdapter(CourierProperties courierProperties, ObjectMapper objectMapper) {
        this.courierProperties = courierProperties;
        this.http = new CourierHttpSupport(objectMapper);
    }

    @Override
    public Courier courier() {
        return Courier.PATHAO;
    }

    @Override
    public boolean isConfigured() {
        return courierProperties.getPathao().isConfigured();
    }

    @Override
    public boolean supportsCancel() {
        // Pathao Merchant API documentation defines no parcel cancellation endpoint.
        return false;
    }

    @Override
    public BookingResult createShipment(BookingRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Booking request is required.");
        }
        requireConfigured();
        CourierProperties.Pathao cfg = courierProperties.getPathao();

        int storeId = parseIntField(cfg.getStoreId(), "store_id");
        int cityId = parseIntField(request.cityId(), "recipient_city");
        int zoneId = parseIntField(request.zoneId(), "recipient_zone");

        double weight =
                request.weightKg() == null
                        ? 0.5
                        : Math.max(0.5, Math.min(10.0, request.weightKg().doubleValue()));
        int codAmount =
                request.codAmount() == null
                        ? 0
                        : request.codAmount().setScale(0, RoundingMode.HALF_UP).intValueExact();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("store_id", storeId);
        if (request.merchantRef() != null && !request.merchantRef().isBlank()) {
            body.put("merchant_order_id", request.merchantRef());
        }
        body.put("recipient_name", request.recipientName());
        body.put("recipient_phone", request.recipientPhone());
        body.put("recipient_address", request.recipientAddress());
        body.put("recipient_city", cityId);
        body.put("recipient_zone", zoneId);
        if (request.areaId() != null && !request.areaId().isBlank()) {
            body.put("recipient_area", parseIntField(request.areaId(), "recipient_area"));
        }
        body.put("delivery_type", DELIVERY_TYPE_NORMAL);
        body.put("item_type", ITEM_TYPE_PARCEL);
        if (request.note() != null && !request.note().isBlank()) {
            body.put("special_instruction", request.note());
        }
        if (request.itemSummary() != null && !request.itemSummary().isBlank()) {
            body.put("item_description", request.itemSummary());
        }
        body.put("item_weight", weight);
        body.put("amount_to_collect", codAmount);

        JsonNode root = postWithTokenRetry("/aladdin/api/v1/orders", body);
        JsonNode data = root.path("data");
        String consignmentId = textOrNull(data.get("consignment_id"));
        if (consignmentId == null) {
            throw new CourierRejectedException(
                    CourierHttpSupport.extractSanitizedMessage(
                            root, "Pathao rejected the parcel booking."));
        }

        String rawStatus = textOrNull(data.get("order_status"));
        ShipmentStatus mapped = statusMapper.map(rawStatus);
        return new BookingResult(
                Courier.PATHAO,
                consignmentId,
                null,
                request.merchantRef(),
                rawStatus,
                mapped,
                BigDecimal.valueOf(codAmount));
    }

    @Override
    public Optional<BookingResult> findByMerchantRef(String merchantRef) {
        // Pathao Aladdin API documentation exposes lookup by consignment_id (/orders/{id}/info),
        // not a merchant_order_id search endpoint.
        return Optional.empty();
    }

    @Override
    public TrackingResult track(String consignmentId) {
        if (consignmentId == null || consignmentId.isBlank()) {
            throw new IllegalArgumentException("Consignment id is required.");
        }
        requireConfigured();
        String path =
                "/aladdin/api/v1/orders/" + CourierHttpSupport.urlEncode(consignmentId) + "/info";
        JsonNode root = getWithTokenRetry(path);
        JsonNode data = root.path("data");
        String slug = textOrNull(data.get("order_status_slug"));
        String label = textOrNull(data.get("order_status"));
        String rawStatus = slug != null ? slug : label;
        ShipmentStatus mapped = statusMapper.map(rawStatus);
        Instant updatedAt = parsePathaoTimestamp(textOrNull(data.get("updated_at")));
        return new TrackingResult(
                Courier.PATHAO, consignmentId.trim(), rawStatus, mapped, updatedAt, null, null);
    }

    @Override
    public CancelResult cancel(String consignmentId) {
        throw new UnsupportedOperationException("Pathao API does not support parcel cancellation.");
    }

    @Override
    public List<LocationOption> fetchCities() {
        requireConfigured();
        JsonNode root = getWithTokenRetry("/aladdin/api/v1/city-list");
        return extractLocations(root, LocationKind.CITY, "city_id", "city_name", null);
    }

    @Override
    public List<LocationOption> fetchZones(String cityId) {
        if (cityId == null || cityId.isBlank()) {
            return List.of();
        }
        requireConfigured();
        String cleanCityId = cityId.trim();
        JsonNode root =
                getWithTokenRetry(
                        "/aladdin/api/v1/cities/"
                                + CourierHttpSupport.urlEncode(cleanCityId)
                                + "/zone-list");
        return extractLocations(root, LocationKind.ZONE, "zone_id", "zone_name", cleanCityId);
    }

    @Override
    public List<LocationOption> fetchAreas(String zoneId) {
        if (zoneId == null || zoneId.isBlank()) {
            return List.of();
        }
        requireConfigured();
        String cleanZoneId = zoneId.trim();
        JsonNode root =
                getWithTokenRetry(
                        "/aladdin/api/v1/zones/"
                                + CourierHttpSupport.urlEncode(cleanZoneId)
                                + "/area-list");
        return extractLocations(root, LocationKind.AREA, "area_id", "area_name", cleanZoneId);
    }

    @Override
    public CredentialCheck checkCredentials() {
        if (!isConfigured()) {
            return new CredentialCheck(
                    Courier.PATHAO,
                    false,
                    false,
                    "Pathao credentials are not configured in the environment.");
        }
        try {
            getWithTokenRetry("/aladdin/api/v1/stores");
            return new CredentialCheck(Courier.PATHAO, true, true, "Connected to Pathao API.");
        } catch (CourierAuthException ex) {
            return new CredentialCheck(
                    Courier.PATHAO, true, false, "Pathao rejected the configured credentials.");
        } catch (CourierRejectedException ex) {
            return new CredentialCheck(Courier.PATHAO, true, false, ex.getMessage());
        } catch (CourierUnavailableException ex) {
            return new CredentialCheck(Courier.PATHAO, true, false, "Pathao API is unreachable.");
        }
    }

    private JsonNode getWithTokenRetry(String path) {
        CourierProperties.Pathao cfg = courierProperties.getPathao();
        String token = ensureAccessToken(cfg, false);
        try {
            return http.getJson(
                    cfg.getBaseUrl(), path, Map.of("Authorization", "Bearer " + token), "Pathao");
        } catch (CourierAuthException ex) {
            String fresh = ensureAccessToken(cfg, true);
            return http.getJson(
                    cfg.getBaseUrl(), path, Map.of("Authorization", "Bearer " + fresh), "Pathao");
        }
    }

    private JsonNode postWithTokenRetry(String path, Object body) {
        CourierProperties.Pathao cfg = courierProperties.getPathao();
        String token = ensureAccessToken(cfg, false);
        try {
            return http.postJson(
                    cfg.getBaseUrl(),
                    path,
                    Map.of("Authorization", "Bearer " + token),
                    body,
                    "Pathao");
        } catch (CourierAuthException ex) {
            String fresh = ensureAccessToken(cfg, true);
            return http.postJson(
                    cfg.getBaseUrl(),
                    path,
                    Map.of("Authorization", "Bearer " + fresh),
                    body,
                    "Pathao");
        }
    }

    private String ensureAccessToken(CourierProperties.Pathao cfg, boolean forceReissue) {
        synchronized (tokenLock) {
            Instant now = Instant.now();
            if (!forceReissue
                    && cachedAccessToken != null
                    && tokenExpiresAt != null
                    && now.isBefore(tokenExpiresAt.minusSeconds(60))) {
                return cachedAccessToken;
            }
            if (!forceReissue && cachedRefreshToken != null) {
                try {
                    return issueTokenWithRefresh(cfg, cachedRefreshToken);
                } catch (CourierAuthException | CourierRejectedException ex) {
                    cachedRefreshToken = null;
                }
            }
            return issueTokenWithPassword(cfg);
        }
    }

    private String issueTokenWithPassword(CourierProperties.Pathao cfg) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", cfg.getClientId().trim());
        body.put("client_secret", cfg.getClientSecret().trim());
        body.put("username", cfg.getUsername().trim());
        body.put("password", cfg.getPassword());
        body.put("grant_type", "password");
        return parseTokenResponse(requestToken(cfg, body));
    }

    private String issueTokenWithRefresh(CourierProperties.Pathao cfg, String refreshToken) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", cfg.getClientId().trim());
        body.put("client_secret", cfg.getClientSecret().trim());
        body.put("refresh_token", refreshToken);
        body.put("grant_type", "refresh_token");
        return parseTokenResponse(requestToken(cfg, body));
    }

    private JsonNode requestToken(CourierProperties.Pathao cfg, Map<String, Object> body) {
        try {
            return http.postJson(
                    cfg.getBaseUrl(), "/aladdin/api/v1/issue-token", Map.of(), body, "Pathao");
        } catch (CourierRejectedException ex) {
            throw new CourierAuthException("Pathao rejected the configured credentials.");
        }
    }

    private String parseTokenResponse(JsonNode root) {
        String access = textOrNull(root.get("access_token"));
        if (access == null) {
            throw new CourierAuthException("Pathao did not return an access token.");
        }
        cachedAccessToken = access;
        String refresh = textOrNull(root.get("refresh_token"));
        if (refresh != null) {
            cachedRefreshToken = refresh;
        }
        long expires = root.path("expires_in").asLong(0L);
        if (expires > 1_000_000_000L) {
            tokenExpiresAt = Instant.ofEpochSecond(expires);
        } else if (expires > 0L) {
            tokenExpiresAt = Instant.now().plusSeconds(expires);
        } else {
            tokenExpiresAt = Instant.now().plusSeconds(3600);
        }
        return access;
    }

    private static List<LocationOption> extractLocations(
            JsonNode root,
            LocationKind kind,
            String idField,
            String nameField,
            String parentExternalId) {
        JsonNode listNode = root.path("data").path("data");
        if (!listNode.isArray()) {
            listNode = root.path("data");
        }
        if (!listNode.isArray()) {
            return List.of();
        }
        List<LocationOption> options = new ArrayList<>();
        for (JsonNode entry : listNode) {
            String extId = textOrNull(entry.get(idField));
            String name = textOrNull(entry.get(nameField));
            if (extId != null && name != null) {
                options.add(new LocationOption(kind, extId, name, parentExternalId));
            }
        }
        return List.copyOf(options);
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new IllegalStateException("Pathao credentials are not configured.");
        }
    }

    private static int parseIntField(String value, String fieldName) {
        try {
            return Integer.parseInt(value.trim());
        } catch (RuntimeException ex) {
            throw new CourierRejectedException(
                    "Invalid integer for Pathao field '" + fieldName + "'.");
        }
    }

    private static Instant parsePathaoTimestamp(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (RuntimeException ignored) {
            try {
                return Instant.parse(raw);
            } catch (RuntimeException ignored2) {
                try {
                    return LocalDateTime.parse(raw, DHAKA_LOCAL_DT)
                            .toInstant(ZoneOffset.ofHours(6));
                } catch (RuntimeException ignored3) {
                    return null;
                }
            }
        }
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        String text = node.asString();
        return text == null || text.isBlank() ? null : text.trim();
    }
}
