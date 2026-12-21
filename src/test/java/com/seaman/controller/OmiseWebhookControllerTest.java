package com.seaman.controller;

import com.seaman.service.OmiseWebhookService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class OmiseWebhookControllerTest {
    @Test
    void mapsWebhookOutcomesToGoHttpStatuses() {
        OmiseWebhookService service = mock(OmiseWebhookService.class);
        OmiseWebhookController controller = new OmiseWebhookController(service);
        String body = "{}";
        assertEquals(HttpStatus.OK, controller.omise(body, null, null).getStatusCode());

        doThrow(new OmiseWebhookService.WebhookFailure(HttpStatus.BAD_REQUEST))
                .when(service).handle(body, null, null);
        assertEquals(HttpStatus.BAD_REQUEST, controller.omise(body, null, null).getStatusCode());

        doThrow(new OmiseWebhookService.WebhookFailure(HttpStatus.UNAUTHORIZED))
                .when(service).handle(body, null, null);
        assertEquals(HttpStatus.UNAUTHORIZED, controller.omise(body, null, null).getStatusCode());

        doThrow(new IllegalStateException("provider unavailable"))
                .when(service).handle(body, null, null);
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, controller.omise(body, null, null).getStatusCode());
    }
}
