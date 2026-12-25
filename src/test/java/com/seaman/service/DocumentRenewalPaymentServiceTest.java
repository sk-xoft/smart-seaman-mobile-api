package com.seaman.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seaman.constant.DocumentRenewalStatus;
import com.seaman.entity.DocumentRenewalRequestEntity;
import com.seaman.entity.PaymentTransactionEntity;
import com.seaman.entity.UsersEntity;
import com.seaman.exception.BusinessException;
import com.seaman.model.external.response.OmiseChargeResponse;
import com.seaman.model.request.DocumentRenewalPaymentRequest;
import com.seaman.model.response.DocumentRenewalPaymentResponse;
import com.seaman.repository.DocumentRenewalFoundationRepository;
import com.seaman.repository.DocumentRenewalPaymentRepository;
import org.junit.jupiter.api.Test;

import javax.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DocumentRenewalPaymentServiceTest {

    @Test
    void workerRequiresBothEnabledFlagAndKey() {
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentService service = paymentService(null, payments, omise, null);
        service.reconcileDuePayments();
        verifyNoInteractions(payments);
        when(omise.hasSecretKey()).thenReturn(true);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "workerEnabled", false);
        service.reconcileDuePayments();
        verifyNoInteractions(payments);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "workerEnabled", true);
        service.reconcileDuePayments();
        verify(payments).duePayments();
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void overdueSentPaymentIsLoggedWithoutCreatingAnotherCharge(org.springframework.boot.test.system.CapturedOutput output) {
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentService service = paymentService(null, payments, omise, null);
        PaymentTransactionEntity attempt = new PaymentTransactionEntity();
        attempt.setId("overdue-attempt");
        attempt.setCreationState("SENT");
        attempt.setStatus("PROCESSING");
        attempt.setProviderReference(attempt.getId());
        attempt.setCreatedAt(Date.from(java.time.Instant.now().minusSeconds(901)));
        when(omise.hasSecretKey()).thenReturn(true);
        when(payments.duePayments()).thenReturn(java.util.List.of(attempt));
        when(payments.acquireReconciliation(eq(attempt.getId()), anyString(), eq(false))).thenReturn(true);
        when(payments.readPayment(attempt.getId())).thenReturn(attempt);
        service.reconcileDuePayments();
        verify(omise).findCharge(attempt.getId(), attempt.getCreatedAt());
        verify(omise, never()).createCharge(any(), any(), any(), any());
        org.assertj.core.api.Assertions.assertThat(output.getAll()).contains("Payment reconciliation overdue for overdue-attempt");
    }

    @Test
    void webhookChargeMismatchUsesGoReviewRetry() throws Exception {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        DocumentRenewalPaymentService service = paymentService(foundation, payments, omise,
                mock(HttpServletRequest.class));
        PaymentTransactionEntity attempt = new PaymentTransactionEntity();
        attempt.setId("attempt-id");
        attempt.setRequestId("request-id");
        attempt.setProviderReference("attempt-id");
        attempt.setAmount(new BigDecimal("100.00"));
        when(payments.findByChargeOrReference("chrg_test_1", "attempt-id")).thenReturn(attempt);
        when(payments.lockPayment("attempt-id")).thenReturn(attempt);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setRequestNo("260700001");
        when(foundation.lockRequestForPayment("request-id")).thenReturn(request);
        OmiseChargeResponse charge = new OmiseChargeResponse();
        charge.setId("chrg_test_1");
        charge.setRaw(new ObjectMapper().readTree("{\"ref_id\":\"attempt-id\"}"));

        service.reconcileWebhook(charge);

        verify(payments).retryForReview(attempt);
        verify(payments, never()).updateFromProvider(any());
    }

    private DocumentRenewalPaymentService paymentService(DocumentRenewalFoundationRepository foundation,
            DocumentRenewalPaymentRepository payments, OmisePaymentClient omise, HttpServletRequest http) {
        DocumentRenewalPaymentService service = new DocumentRenewalPaymentService(foundation, payments, omise, http);
        org.springframework.transaction.support.TransactionTemplate transactions = mock(org.springframework.transaction.support.TransactionTemplate.class);
        when(transactions.execute(any())).thenAnswer(invocation -> {
            org.springframework.transaction.support.TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(org.springframework.transaction.TransactionStatus.class));
        });
        org.springframework.test.util.ReflectionTestUtils.setField(service, "paymentTransactions", transactions);
        return service;
    }

    @Test
    void refusesNewAttemptWhenLedgerContainsUnimportedCharge() {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service = paymentService(foundation, payments, omise, http);
        String requestId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("owner");
        when(http.getAttribute("userObject")).thenReturn(user);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setMobileUserUuid("owner");
        request.setIsActive("YES");
        request.setStatusCode("PAYMENT_PENDING");
        request.setAmount(new BigDecimal("125.50"));
        when(foundation.lockRequestForPayment(requestId)).thenReturn(request);
        when(payments.hasUnimportedLedger(requestId)).thenReturn(true);
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("promptpay");
        input.setIdempotencyKey("new-key");
        BusinessException failure = assertThrows(BusinessException.class, () -> service.create(requestId, input));
        assertEquals("PAYMENT_RECONCILIATION_REQUIRED", failure.getCode());
        verify(payments, never()).insert(any());
        verify(omise, never()).createCharge(any(), any(), any(), any());
    }

    @Test
    void fingerprintMatchesGoCanonicalJson() throws Exception {
        DocumentRenewalPaymentService service = paymentService(mock(DocumentRenewalFoundationRepository.class),
                mock(DocumentRenewalPaymentRepository.class), mock(OmisePaymentClient.class), mock(HttpServletRequest.class));
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("promptpay");
        input.setIdempotencyKey("one");
        String canonical = "{\"paymentMethod\":\"promptpay\",\"idempotencyKey\":\"\",\"returnUri\":\"\",\"platformType\":\"\"}";
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder expected = new StringBuilder();
        for (byte value : digest) expected.append(String.format("%02x", value & 0xff));
        assertEquals(expected.toString(), service.fingerprint(input));
        input.setIdempotencyKey("two");
        assertEquals(expected.toString(), service.fingerprint(input));
    }

    @Test
    void statusRereadsAfterLeaseAndReturnsCurrentOwnedState() throws Exception {
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service = paymentService(mock(DocumentRenewalFoundationRepository.class), payments, omise, http);
        String requestId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
        String transactionId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("owner");
        when(http.getAttribute("userObject")).thenReturn(user);
        PaymentTransactionEntity stale = new PaymentTransactionEntity();
        stale.setId(transactionId);
        stale.setRequestId(requestId);
        stale.setStatus("PENDING");
        PaymentTransactionEntity latest = new PaymentTransactionEntity();
        latest.setId(transactionId);
        latest.setStatus("SUCCESS");
        latest.setExpiresAt(new Date(1234));
        when(payments.findOwnedPayment(requestId, transactionId, "owner")).thenReturn(stale, latest);
        when(payments.acquireReconciliation(eq(transactionId), anyString())).thenReturn(true);
        when(payments.readPayment(transactionId)).thenReturn(latest);

        DocumentRenewalPaymentResponse response = service.status(requestId, transactionId);
        assertEquals("COMPLETE", response.getNextAction());
        assertEquals("1970-01-01T00:00:01Z", response.getExpiresAt());
        com.fasterxml.jackson.databind.JsonNode json = new ObjectMapper().valueToTree(response);
        assertEquals(false, json.has("providerSourceId"));
        assertEquals(false, json.has("paidAt"));
        assertEquals(false, json.has("returnUri"));
        assertEquals(false, json.has("providerChargeId"));
        verify(omise, never()).retrieveCharge(any());
        verify(omise, never()).findCharge(any(), any());
    }

    @Test
    void olderAttemptOfPaidRequestReturnsCompleteAndHidesQr() {
        DocumentRenewalPaymentService service = paymentService(mock(DocumentRenewalFoundationRepository.class),
                mock(DocumentRenewalPaymentRepository.class), mock(OmisePaymentClient.class), mock(HttpServletRequest.class));
        PaymentTransactionEntity payment = new PaymentTransactionEntity();
        payment.setStatus("FAILED");
        payment.setRequestPaid(true);
        payment.setAuthorizeUri("app://bank");
        assertEquals("COMPLETE", service.map(payment).getNextAction());
        assertEquals(null, service.map(payment).getAuthorizeUri());
        payment.setRequestReviewRequired(true);
        assertEquals("CONTACT_SUPPORT", service.map(payment).getNextAction());
    }

    @Test
    void expiredPendingQrIsHiddenUntilProviderConfirmsReplacementIsSafe() {
        DocumentRenewalPaymentService service = paymentService(
                mock(DocumentRenewalFoundationRepository.class), mock(DocumentRenewalPaymentRepository.class),
                mock(OmisePaymentClient.class), mock(HttpServletRequest.class));
        PaymentTransactionEntity payment = new PaymentTransactionEntity();
        payment.setStatus("PENDING");
        payment.setExpiresAt(new Date(0));
        payment.setAuthorizeUri("app://authorize");
        DocumentRenewalPaymentResponse response = service.map(payment);
        assertEquals(true, response.isQrExpired());
        assertEquals("PROCESSING", response.getStatus());
        assertEquals("CHECK_PAYMENT", response.getNextAction());
        assertEquals(5, response.getRetryAfterSeconds());
        assertEquals(null, response.getAuthorizeUri());
        assertEquals(null, response.getQrCodeDownloadUri());
    }

    @Test
    void successfulPaymentDirectsMobileToComplete() {
        DocumentRenewalPaymentService service = paymentService(
                mock(DocumentRenewalFoundationRepository.class), mock(DocumentRenewalPaymentRepository.class),
                mock(OmisePaymentClient.class), mock(HttpServletRequest.class));
        PaymentTransactionEntity payment = new PaymentTransactionEntity();
        payment.setStatus("SUCCESS");
        payment.setReturnUri("app://return");
        DocumentRenewalPaymentResponse response = service.map(payment);
        assertEquals("COMPLETE", response.getNextAction());
        assertEquals(0, response.getRetryAfterSeconds());
        assertEquals("app://return", response.getReturnUri());
    }


    @Test
    void currentPaymentReturnsLatestOwnedCharge() {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service = paymentService(foundation, payments, omise, http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("owner");
        when(http.getAttribute("userObject")).thenReturn(user);
        PaymentTransactionEntity payment = new PaymentTransactionEntity();
        payment.setId("payment-id");
        payment.setRequestId("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        when(payments.findLatestOwnedPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "owner"))
                .thenReturn(payment);

        when(payments.readPayment("payment-id")).thenReturn(payment);
        assertEquals("payment-id", service.current("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa").getTransactionId());
        verify(payments).findLatestOwnedPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "owner");
    }

    @Test
    void currentPaymentRejectsMissingOwnedCharge() {
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service = paymentService(
                mock(DocumentRenewalFoundationRepository.class), payments, mock(OmisePaymentClient.class), http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("owner");
        when(http.getAttribute("userObject")).thenReturn(user);

        assertThrows(BusinessException.class,
                () -> service.current("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"));
    }

    @Test
    void rejectsNewChargeWhilePreviousChargeIsPending() {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service = paymentService(foundation, payments, omise, http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("owner");
        when(http.getAttribute("userObject")).thenReturn(user);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        request.setStatusCode("PAYMENT_PENDING");
        request.setAmount(new BigDecimal("1500.00"));
        request.setMobileUserUuid("owner");
        request.setIsActive("YES");
        when(foundation.lockRequestForPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")).thenReturn(request);
        PaymentTransactionEntity pending = new PaymentTransactionEntity();
        pending.setStatus("PENDING");
        when(payments.findLatestOwnedPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "owner"))
                .thenReturn(pending);
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("promptpay");
        input.setIdempotencyKey("new-key");

        assertThrows(BusinessException.class,
                () -> service.create("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", input));
        verify(omise, never()).createCharge(any(), any(), any(), any());
    }

    @Test
    void createPromptPayUsesServerAmountAndPersistsOmiseCharge() throws Exception {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service =
                paymentService(foundation, payments, omise, http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("mobile-user-uuid");
        when(http.getAttribute("userObject")).thenReturn(user);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setId("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        request.setRequestNo("260700001");
        request.setAmount(new BigDecimal("1500.00"));
        request.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        request.setStatusCode("PAYMENT_PENDING");
        request.setAmount(new BigDecimal("1500.00"));
        request.setMobileUserUuid("mobile-user-uuid");
        request.setIsActive("YES");
        when(foundation.lockRequestForPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")).thenReturn(request);
        OmiseChargeResponse charge = new OmiseChargeResponse();
        charge.setId("chrg_test_1");
        charge.setSourceId("src_test_1");
        charge.setStatus("pending");
        charge.setQrCodeDownloadUri("https://api.omise.co/qr.svg");
        charge.setExpiresAt(new Date(System.currentTimeMillis() + 60000));
        charge.setRaw(new ObjectMapper().readTree("{\"id\":\"chrg_test_1\",\"status\":\"pending\"}"));
        when(omise.createCharge(eq(new BigDecimal("1500.00")), eq("260700001"), any(), anyString()))
                .thenReturn(charge);
        when(payments.acquireReconciliation(anyString(), anyString())).thenReturn(true);
        when(payments.markSent(anyString(), anyString())).thenReturn(true);
        request.setIsActive("YES");
        when(foundation.lockRequestForPayment(anyString())).thenReturn(request);
        when(omise.matchesCharge(any(), any(), any(), any())).thenReturn(true);
        doAnswer(invocation -> {
            PaymentTransactionEntity inserted = invocation.getArgument(0);
            when(payments.lockPayment(inserted.getId())).thenReturn(inserted);
            when(payments.readPayment(inserted.getId())).thenReturn(inserted);
            return null;
        }).when(payments).insert(any());
        when(omise.qrCodeDownloadUri(anyString())).thenReturn("https://api.omise.co/qr.svg");
        when(omise.rawJson(charge.getRaw())).thenReturn("{\"id\":\"chrg_test_1\"}");
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("promptpay");
        input.setIdempotencyKey("renewal-260700001-1");

        DocumentRenewalPaymentResponse response =
                service.create("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", input);

        assertEquals("260700001", response.getRequestNo());
        assertEquals("PENDING", response.getStatus());
        assertEquals("PROMPTPAY", response.getChannel());
        assertEquals("https://api.omise.co/qr.svg", response.getQrCodeDownloadUri());
        verify(payments).insert(argThat(entity ->
                new BigDecimal("1500.00").compareTo(entity.getAmount()) == 0
                        && "260700001".equals(entity.getRequestNo())
                        && "chrg_test_1".equals(entity.getProviderChargeId())
                        && "src_test_1".equals(entity.getProviderSourceId())));
    }

    @Test
    void retryWithSameIdempotencyKeyReturnsExistingPaymentWithoutNewCharge() {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service =
                paymentService(foundation, payments, omise, http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("mobile-user-uuid");
        when(http.getAttribute("userObject")).thenReturn(user);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setId("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        request.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        request.setStatusCode("PAYMENT_PENDING");
        request.setAmount(new BigDecimal("1500.00"));
        request.setMobileUserUuid("mobile-user-uuid");
        request.setIsActive("YES");
        when(foundation.lockRequestForPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")).thenReturn(request);
        PaymentTransactionEntity existing = new PaymentTransactionEntity();
        existing.setId("11111111-1111-1111-1111-111111111111");
        existing.setRequestId("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        existing.setRequestNo("260700001");
        existing.setStatus("PENDING");
        existing.setChannel("PROMPTPAY");
        existing.setPaymentMethod("promptpay");
        existing.setAmount(new BigDecimal("1500.00"));
        existing.setCurrency("THB");
        existing.setProvider("OMISE");
        existing.setInputJson("{\"paymentMethod\":\"promptpay\",\"idempotencyKey\":\"retry-key\",\"returnUri\":\"\",\"platformType\":\"\"}");
        when(payments.findByIdempotencyKey(
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "retry-key", "mobile-user-uuid"))
                .thenReturn(existing);
        when(payments.readPayment(existing.getId())).thenReturn(existing);
        when(omise.qrCodeDownloadUri(null)).thenReturn(null);
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("promptpay");
        input.setIdempotencyKey("retry-key");

        DocumentRenewalPaymentResponse response =
                service.create("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", input);

        assertEquals("11111111-1111-1111-1111-111111111111", response.getTransactionId());
        assertEquals("260700001", response.getRequestNo());
        verify(omise).qrCodeDownloadUri(null);
        verify(omise, never()).createCharge(any(), any(), any(), any());
        verify(payments, never()).insert(any());
    }

    @Test
    void rejectsMobileBankingWithoutReturnUri() {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service =
                paymentService(foundation, payments, omise, http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("mobile-user-uuid");
        when(http.getAttribute("userObject")).thenReturn(user);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setId("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        request.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        request.setStatusCode("PAYMENT_PENDING");
        request.setAmount(new BigDecimal("1500.00"));
        request.setMobileUserUuid("mobile-user-uuid");
        request.setIsActive("YES");
        when(foundation.lockRequestForPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")).thenReturn(request);
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("mobile_banking_kbank");
        input.setIdempotencyKey("renewal-260700001-kbank-1");

        assertThrows(RuntimeException.class,
                () -> service.create("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", input));
        verify(omise, never()).createCharge(any(), any(), any(), any());
        verify(payments, never()).insert(any());
    }

    @Test
    void rejectsPaymentWhenRequestScopedFilesAreIncomplete() {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service =
                paymentService(foundation, payments, omise, http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("mobile-user-uuid");
        when(http.getAttribute("userObject")).thenReturn(user);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setId("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        request.setStatusNameEn(DocumentRenewalStatus.PAYMENT_PENDING.getMasterNameEn());
        request.setStatusCode("PAYMENT_PENDING");
        request.setAmount(new BigDecimal("1500.00"));
        request.setMobileUserUuid("mobile-user-uuid");
        request.setIsActive("YES");
        when(foundation.lockRequestForPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")).thenReturn(request);
        when(foundation.countIncompleteRequestScopedItems("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"))
                .thenReturn(1);
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("promptpay");
        input.setIdempotencyKey("renewal-260700001-1");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.create("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", input));
        assertEquals("PAYMENT_DOCUMENTS_INCOMPLETE", exception.getCode());
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(payments, never()).insert(any());
        verify(payments, never()).markSent(any(), any());
        verify(omise, never()).createCharge(any(), any(), any(), any());
    }

    @Test
    void rejectsPaymentAttemptWhenRequestAlreadyAdvanced() {
        DocumentRenewalFoundationRepository foundation = mock(DocumentRenewalFoundationRepository.class);
        DocumentRenewalPaymentRepository payments = mock(DocumentRenewalPaymentRepository.class);
        OmisePaymentClient omise = mock(OmisePaymentClient.class);
        HttpServletRequest http = mock(HttpServletRequest.class);
        DocumentRenewalPaymentService service =
                paymentService(foundation, payments, omise, http);
        UsersEntity user = new UsersEntity();
        user.setMobileUuid("mobile-user-uuid");
        when(http.getAttribute("userObject")).thenReturn(user);
        DocumentRenewalRequestEntity request = new DocumentRenewalRequestEntity();
        request.setStatusNameEn(DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW.getMasterNameEn());
        request.setStatusCode("PENDING_DOCUMENT_REVIEW");
        request.setMobileUserUuid("mobile-user-uuid");
        request.setIsActive("YES");
        when(foundation.lockRequestForPayment("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")).thenReturn(request);
        DocumentRenewalPaymentRequest input = new DocumentRenewalPaymentRequest();
        input.setPaymentMethod("promptpay");
        input.setIdempotencyKey("renewal-260700001-1");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.create("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", input));
        assertEquals("PAYMENT_REQUEST_NOT_PAYABLE", exception.getCode());
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, exception.getStatus());
        verify(payments, never()).insert(any());
        verify(payments, never()).markSent(any(), any());
        verify(omise, never()).createCharge(any(), any(), any(), any());
    }
}
