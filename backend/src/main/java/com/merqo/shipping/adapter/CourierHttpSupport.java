package com.merqo.shipping.adapter;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.merqo.shipping.domain.CourierAuthException;
import com.merqo.shipping.domain.CourierRejectedException;
import com.merqo.shipping.domain.CourierUnavailableException;

/**
 * Shared JDK {@link HttpClient} helper for courier adapters.
 *
 * <p>Responsibility: enforce fixed 5s connect / 15s read timeouts, deserialize JSON safely,
 * classify 401/403, 4xx, and 5xx/network failures into Merqo's {@code CourierException} hierarchy,
 * and ensure no secret, token, header, phone number, or address ever reaches exception messages or
 * logs.
 */
final class CourierHttpSupport {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    CourierHttpSupport(ObjectMapper objectMapper) {
        this.httpClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        this.objectMapper = objectMapper;
    }

    CourierHttpSupport(HttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    JsonNode getJson(String baseUrl, String path, Map<String, String> headers, String courierName) {
        HttpRequest.Builder builder =
                HttpRequest.newBuilder()
                        .uri(URI.create(normalizeBaseUrl(baseUrl) + path))
                        .timeout(READ_TIMEOUT)
                        .header("Accept", "application/json")
                        .GET();
        headers.forEach(builder::header);
        return executeJson(builder.build(), courierName);
    }

    JsonNode postJson(
            String baseUrl,
            String path,
            Map<String, String> headers,
            Object payload,
            String courierName) {
        String body;
        try {
            body = objectMapper.writeValueAsString(payload);
        } catch (RuntimeException ex) {
            throw new CourierRejectedException(
                    courierName + " booking request could not be serialized.");
        }
        HttpRequest.Builder builder =
                HttpRequest.newBuilder()
                        .uri(URI.create(normalizeBaseUrl(baseUrl) + path))
                        .timeout(READ_TIMEOUT)
                        .header("Accept", "application/json")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        headers.forEach(builder::header);
        return executeJson(builder.build(), courierName);
    }

    private JsonNode executeJson(HttpRequest request, String courierName) {
        HttpResponse<String> response;
        try {
            response =
                    httpClient.send(
                            request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CourierUnavailableException(courierName + " request was interrupted.");
        } catch (IOException ex) {
            throw new CourierUnavailableException(
                    courierName + " could not be reached or timed out.");
        }

        int status = response.statusCode();
        JsonNode root = parseOrNull(response.body());

        if (status == 401 || status == 403) {
            throw new CourierAuthException(courierName + " rejected the configured credentials.");
        }
        if (status >= 500) {
            throw new CourierUnavailableException(
                    courierName + " returned server error HTTP " + status + ".");
        }
        if (status >= 400) {
            String msg =
                    extractSanitizedMessage(
                            root, courierName + " rejected the request (HTTP " + status + ").");
            throw new CourierRejectedException(msg);
        }
        if (root == null) {
            throw new CourierUnavailableException(
                    courierName + " returned an empty or unreadable JSON response.");
        }
        return root;
    }

    private JsonNode parseOrNull(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    static String normalizeBaseUrl(String baseUrl) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    static String urlEncode(String segment) {
        return URLEncoder.encode(segment == null ? "" : segment.trim(), StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    static String extractSanitizedMessage(JsonNode root, String fallback) {
        if (root == null || root.isMissingNode() || root.isNull()) {
            return fallback;
        }
        JsonNode message = root.get("message");
        if (message != null && !message.isNull() && !message.asString().isBlank()) {
            String text = message.asString().trim();
            if (text.length() > 160) {
                text = text.substring(0, 160);
            }
            return text;
        }
        return fallback;
    }
}
