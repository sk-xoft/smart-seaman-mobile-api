package com.seaman.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seaman.model.external.response.OmiseChargeResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

@Service
@RequiredArgsConstructor
public class OmiseWebhookService {
    private static final Logger log = LoggerFactory.getLogger(OmiseWebhookService.class);

    private final ObjectMapper objectMapper;
    private final OmisePaymentClient omiseClient;
    private final DocumentRenewalPaymentService paymentService;

    @Value("${omise.webhook-secret:}")
    private String webhookSecret;

    public void handle(String rawBody, String signature, String timestamp) {
        if (!verifySignature(rawBody, signature, timestamp)) {
            throw new WebhookFailure(HttpStatus.UNAUTHORIZED);
        }
        JsonNode event = parse(rawBody);
        String key = text(event, "key");
        String eventId = text(event, "id");
        log.info("Omise webhook received: eventId={}, key={}, hasSignature={}, hasTimestamp={}",
                eventId, key, signature != null, timestamp != null);
        if (!java.util.Arrays.asList("charge.complete", "charge.create", "charge.update", "charge.expire").contains(key)) {
            return;
        }
        String chargeId = text(event.path("data"), "id");
        if (chargeId == null || chargeId.trim().isEmpty()) {
            throw new WebhookFailure(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        paymentService.reconcileWebhook(omiseClient.retrieveCharge(chargeId));
    }

    private boolean verifySignature(String rawBody, String signature, String timestamp) {
        if (webhookSecret == null || webhookSecret.trim().isEmpty()) {
            return true;
        }
        if (signature == null || timestamp == null) {
            return false;
        }
        try {
            byte[] secret;
            try {
                secret = Base64.getDecoder().decode(webhookSecret.trim());
            } catch (IllegalArgumentException ex) {
                secret = webhookSecret.getBytes(StandardCharsets.UTF_8);
            }
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] digest = mac.doFinal((timestamp + "." + rawBody)
                    .getBytes(StandardCharsets.UTF_8));
            String expected = hex(digest);
            for (String value : signature.split(",")) {
                if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        value.trim().getBytes(StandardCharsets.UTF_8))) {
                    return true;
                }
            }
        } catch (Exception ex) {
            log.warn("Omise webhook signature verification error={}", ex.getClass().getSimpleName());
            return false;
        }
        return false;
    }

    private JsonNode parse(String rawBody) {
        JsonNode event;
        try {
            event = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw new WebhookFailure(HttpStatus.BAD_REQUEST);
        }
        if (event == null) {
            throw new WebhookFailure(HttpStatus.BAD_REQUEST);
        }
        if (event.isNull()) {
            return event;
        }
        if (!event.isObject() || (event.hasNonNull("key") && !event.path("key").isTextual())
                || (event.hasNonNull("data") && !event.path("data").isObject())
                || (event.path("data").hasNonNull("id") && !event.path("data").path("id").isTextual())) {
            throw new WebhookFailure(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        return event;
    }

    private String text(JsonNode node, String field) {
        return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(String.format("%02x", value));
        }
        return builder.toString();
    }

    public static class WebhookFailure extends RuntimeException {
        private final HttpStatus status;

        public WebhookFailure(HttpStatus status) {
            this.status = status;
        }

        public HttpStatus getStatus() {
            return status;
        }
    }
}
