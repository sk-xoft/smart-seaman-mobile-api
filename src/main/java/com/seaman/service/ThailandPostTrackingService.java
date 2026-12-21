package com.seaman.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seaman.model.response.DocumentRenewalTimelineStatusResponse.Tracking;
import com.seaman.model.response.DocumentRenewalTimelineStatusResponse.TrackingEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.Map;
import java.util.Collections;

@Service
@RequiredArgsConstructor
public class ThailandPostTrackingService {
    private final ObjectMapper objectMapper;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Value("${THAILAND_POST_API_URL:https://trackapi.thailandpost.co.th}")
    private String baseUrl;
    @Value("${THAILAND_POST_TOKEN_KEY:}")
    private String tokenKey;
    private String token;
    private Instant tokenExpiry = Instant.EPOCH;

    public Tracking track(String trackingNo) {
        Tracking result = new Tracking();
        if (trackingNo.isEmpty() || "0".equals(trackingNo)) {
            result.setStatus("NO_TRACKING_NUMBER");
            return result;
        }
        if (tokenKey == null || tokenKey.trim().isEmpty()) {
            result.setStatus("NOT_CONFIGURED");
            return result;
        }
        if (!trackingNo.matches("[A-Z]{2}[0-9]{9}[A-Z]{2}")) {
            result.setStatus("INVALID_TRACKING_NUMBER");
            return result;
        }
        result.setStatus("UNAVAILABLE");
        try {
            JsonNode response = call("/post/api/v1/track", accessToken(),
                    Map.of("status", "all", "language", "TH", "barcode", Collections.singletonList(trackingNo)));
            JsonNode items = response.path("response").path("items");
            if (!items.isObject() || (response.has("status") && !response.path("status").asBoolean())) {
                return result;
            }
            for (JsonNode event : items.path(trackingNo)) {
                TrackingEvent mapped = new TrackingEvent();
                mapped.setTime(event.path("status_date").asText(""));
                mapped.setStatus(event.path("status_description").asText(""));
                mapped.setLocation(event.path("location").asText(""));
                mapped.setPostcode(event.path("postcode").asText(""));
                mapped.setStatusCode(event.path("status").asText(""));
                result.getEvents().add(mapped);
            }
            result.getEvents().sort(Comparator.comparing((TrackingEvent event) -> eventTime(event.getTime())).reversed());
            result.setStatus(result.getEvents().isEmpty() ? "NOT_FOUND" : "AVAILABLE");
            if (!result.getEvents().isEmpty()) result.getEvents().get(0).setCurrent(true);
            result.setLastUpdated(Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            // Tracking failures are represented in the response without exposing credentials or provider payloads.
        }
        return result;
    }

    private synchronized String accessToken() throws Exception {
        if (token != null && Instant.now().isBefore(tokenExpiry)) return token;
        JsonNode response = call("/post/api/v1/authenticate/token", tokenKey.trim(), Collections.emptyMap());
        String value = response.path("token").asText("");
        if (value.trim().isEmpty()) throw new IllegalStateException("Tracking token unavailable");
        Instant expiry = Instant.now().plusSeconds(900);
        try {
            Instant providerExpiry = OffsetDateTime.parse(response.path("expire").asText()).toInstant().minusSeconds(60);
            if (providerExpiry.isBefore(expiry)) expiry = providerExpiry;
        } catch (java.time.format.DateTimeParseException ignored) {
            // Use the bounded default lifetime.
        }
        token = value;
        tokenExpiry = expiry;
        return token;
    }

    private JsonNode call(String path, String authorization, Object payload) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl.trim().replaceAll("/+$", "") + path))
                .timeout(Duration.ofSeconds(4))
                .header("Authorization", "Token " + authorization)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload))).build();
        HttpResponse<java.io.InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (java.io.InputStream body = response.body()) {
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                synchronized (this) {
                    if (authorization.equals(token)) token = null;
                }
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) throw new IllegalStateException("Tracking unavailable");
            byte[] bytes = body.readNBytes(2 * 1024 * 1024 + 1);
            if (bytes.length > 2 * 1024 * 1024) throw new IllegalStateException("Tracking response too large");
            return objectMapper.readTree(bytes);
        }
    }

    private Instant eventTime(String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (java.time.format.DateTimeParseException ex) {
            try {
                return OffsetDateTime.parse(value, DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ssXXX")).toInstant();
            } catch (java.time.format.DateTimeParseException ignored) {
                return Instant.MIN;
            }
        }
    }
}
