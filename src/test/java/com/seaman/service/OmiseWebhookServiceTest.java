package com.seaman.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seaman.constant.DocumentRenewalAction;
import com.seaman.constant.DocumentRenewalStatus;
import com.seaman.entity.DocumentRenewalRequestEntity;
import com.seaman.entity.PaymentTransactionEntity;
import com.seaman.event.DocumentRenewalPaymentSucceededEvent;
import com.seaman.model.external.response.OmiseChargeResponse;
import com.seaman.repository.DocumentRenewalFoundationRepository;
import com.seaman.repository.DocumentRenewalPaymentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class OmiseWebhookServiceTest {

    @Test
    void successfulChargeCompleteTransitionsRequestOnce() throws Exception {
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[0]);
        DocumentRenewalPaymentService paymentService =
                mock(DocumentRenewalPaymentService.class);
        OmiseWebhookService service = new OmiseWebhookService(new ObjectMapper(), omise, paymentService);
        OmiseChargeResponse charge = new OmiseChargeResponse();
        charge.setId("chrg_test_1");
        charge.setStatus("successful");
        charge.setRaw(new ObjectMapper().readTree("{\"id\":\"chrg_test_1\",\"status\":\"successful\"}"));
        when(omise.retrieveCharge("chrg_test_1")).thenReturn(charge);
        when(omise.rawJson(charge.getRaw())).thenReturn("{\"id\":\"chrg_test_1\"}");
        PaymentTransactionEntity payment = new PaymentTransactionEntity();
        payment.setId("payment-id");
        payment.setRequestId("request-id");
        when(payments.lockByProviderChargeId("chrg_test_1")).thenReturn(payment);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setId("request-id");
        request.setRequestNo("260700001");
        request.setMobileUserUuid("mobile-user-uuid");
        request.setDocumentStatusId("payment-status-id");
        request.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        when(foundation.lockRequest("request-id")).thenReturn(request);
        when(foundation.findActiveStatusId(DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW))
                .thenReturn("review-status-id");

        service.handle("{\"key\":\"charge.complete\",\"data\":{\"id\":\"chrg_test_1\"}}",
                null, null);

        verify(paymentService).reconcileWebhook(charge);
    }

    @Test
    void duplicateSuccessfulWebhookOnlyUpdatesPaymentWhenRequestAlreadyAdvanced() throws Exception {
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[0]);
        DocumentRenewalPaymentService paymentService =
                mock(DocumentRenewalPaymentService.class);
        OmiseWebhookService service = new OmiseWebhookService(new ObjectMapper(), omise, paymentService);
        OmiseChargeResponse charge = new OmiseChargeResponse();
        charge.setId("chrg_test_1");
        charge.setStatus("successful");
        charge.setRaw(new ObjectMapper().readTree("{\"id\":\"chrg_test_1\",\"status\":\"successful\"}"));
        when(omise.retrieveCharge("chrg_test_1")).thenReturn(charge);
        when(omise.rawJson(charge.getRaw())).thenReturn("{\"id\":\"chrg_test_1\"}");
        PaymentTransactionEntity payment = new PaymentTransactionEntity();
        payment.setId("payment-id");
        payment.setRequestId("request-id");
        when(payments.lockByProviderChargeId("chrg_test_1")).thenReturn(payment);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setId("request-id");
        request.setStatusNameEn(DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW.getMasterNameEn());
        when(foundation.lockRequest("request-id")).thenReturn(request);

        service.handle("{\"key\":\"charge.complete\",\"data\":{\"id\":\"chrg_test_1\"}}",
                null, null);

        verify(paymentService).reconcileWebhook(charge);
    }

    @Test
    void missingWebhookSecretIsAcceptedAsInGo() {
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        DocumentRenewalPaymentService paymentService =
                mock(DocumentRenewalPaymentService.class);
        OmiseWebhookService service = new OmiseWebhookService(new ObjectMapper(), omise, paymentService);

        service.handle("{\"key\":\"other.event\"}", null, null);

        verifyNoInteractions(omise, payments, foundation, publisher);
    }

    @Test
    void invalidJsonIsBadRequest() {
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"prod"});
        DocumentRenewalPaymentService paymentService =
                mock(DocumentRenewalPaymentService.class);
        OmiseWebhookService service = new OmiseWebhookService(new ObjectMapper(), omise, paymentService);

        OmiseWebhookService.WebhookFailure failure = assertThrows(OmiseWebhookService.WebhookFailure.class,
                () -> service.handle("not-json", null, null));
        org.junit.jupiter.api.Assertions.assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, failure.getStatus());

        verifyNoInteractions(omise, payments, foundation, publisher);
    }

    @Test
    void configuredPlainTextSecretRequiresValidSignature() throws Exception {
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentService paymentService = mock(DocumentRenewalPaymentService.class);
        OmiseWebhookService service = new OmiseWebhookService(new ObjectMapper(), omise, paymentService);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "webhookSecret", "plain-secret!");
        String body = "{\"key\":\"other.event\"}";
        OmiseWebhookService.WebhookFailure failure = assertThrows(OmiseWebhookService.WebhookFailure.class,
                () -> service.handle(body, null, null));
        assertEquals(org.springframework.http.HttpStatus.UNAUTHORIZED, failure.getStatus());
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec("plain-secret!".getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        StringBuilder signature = new StringBuilder();
        for (byte value : mac.doFinal(("123." + body).getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            signature.append(String.format("%02x", value));
        }
        service.handle(body, signature.toString(), "123");
        verifyNoInteractions(omise, paymentService);
    }

    @Test
    void missingChargeIdReturnsServerErrorAsInGo() {
        OmiseWebhookService service = new OmiseWebhookService(new ObjectMapper(),
                mock(OmisePaymentClient.class), mock(DocumentRenewalPaymentService.class));
        OmiseWebhookService.WebhookFailure failure = assertThrows(OmiseWebhookService.WebhookFailure.class,
                () -> service.handle("{\"key\":\"charge.update\",\"data\":{}}", null, null));
        assertEquals(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatus());
    }
}
