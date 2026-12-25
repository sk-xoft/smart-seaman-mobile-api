package com.seaman.service;

import com.seaman.constant.AppStatus;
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
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DocumentRenewalPaymentService {
    private static final Logger log = LoggerFactory.getLogger(DocumentRenewalPaymentService.class);
    private final DocumentRenewalFoundationRepository foundationRepository;
    private final DocumentRenewalPaymentRepository paymentRepository;
    private final OmisePaymentClient omiseClient;
    private final HttpServletRequest httpServletRequest;

    @Value("${payment.worker-enabled:true}")
    private boolean workerEnabled = true;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.transaction.support.TransactionTemplate paymentTransactions;

    public DocumentRenewalPaymentResponse create(String requestId, DocumentRenewalPaymentRequest input) {
        if (!isUuid(requestId)) {
            throw new BusinessException(org.springframework.http.HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
        }
        UsersEntity user = currentUser();
        validatePaymentInput(input);
        omiseClient.checkAvailable();
        PaymentTransactionEntity replay = paymentRepository.findByIdempotencyKey(requestId, input.getIdempotencyKey(), user.getMobileUuid());
        if (replay != null) {
            validateReplay(replay, input);
            return map(reconcile(replay));
        }
        PaymentTransactionEntity previous = paymentRepository.findLatestOwnedPayment(requestId, user.getMobileUuid());
        if (previous != null) {
            reconcile(previous);
        }
        PaymentTransactionEntity payment = paymentTransactions.execute(transaction -> {
            DocumentRenewalRequestEntity request;
            try {
                request = foundationRepository.lockRequestForPayment(requestId);
            } catch (BusinessException ex) {
                if (AppStatus.DATA_NOT_FOUND.equals(ex.getCode())) {
                    throw new BusinessException(org.springframework.http.HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
                }
                throw ex;
            }
            if (!user.getMobileUuid().equals(request.getMobileUserUuid())) {
                throw new BusinessException(org.springframework.http.HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
            }
            PaymentTransactionEntity existing = paymentRepository.findByIdempotencyKey(
                    requestId, input.getIdempotencyKey(), user.getMobileUuid());
            if (existing != null) {
                validateReplay(existing, input);
                return existing;
            }
            paymentRepository.ensureRequestState(requestId);
            if (paymentRepository.hasReview(requestId) || paymentRepository.hasUnimportedLedger(requestId)) {
                throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT, "PAYMENT_RECONCILIATION_REQUIRED", "paymentReview");
            }
            if (paymentRepository.hasPaidAttempt(requestId)) {
                throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT, "PAYMENT_ALREADY_PAID", "payment");
            }
            if (!"YES".equals(request.getIsActive()) || !DocumentRenewalStatus.PAYMENT_PENDING.name().equals(request.getStatusCode())
                    || request.getAmount().signum() <= 0) {
                throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT,
                        "PAYMENT_REQUEST_NOT_PAYABLE", "documentStatus");
            }
            if (foundationRepository.countIncompleteRequestScopedItems(requestId) > 0) {
                throw new BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST,
                        "PAYMENT_DOCUMENTS_INCOMPLETE", "requestDocumentItems");
            }
            PaymentTransactionEntity latest = paymentRepository.findLatestOwnedPayment(requestId, user.getMobileUuid());
            if (latest != null && !"FAILED".equals(latest.getStatus()) && !"EXPIRED".equals(latest.getStatus())) {
                throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT,
                        "SUCCESS".equals(latest.getStatus()) ? "PAYMENT_ALREADY_PAID" : "PAYMENT_IN_PROGRESS", map(latest));
            }
            PaymentTransactionEntity entity = new PaymentTransactionEntity();
            entity.setId(UUID.randomUUID().toString());
            entity.setProviderReference(entity.getId());
            entity.setRequestId(requestId);
            entity.setRequestNo(request.getRequestNo());
            entity.setTransactionNo("PAY" + entity.getId().replace("-", "").substring(0, 20).toUpperCase(Locale.ROOT));
            entity.setChannel(channel(input.getPaymentMethod()));
            entity.setPaymentMethod(input.getPaymentMethod());
            entity.setAmount(request.getAmount());
            entity.setCurrency("THB");
            entity.setStatus("PROCESSING");
            entity.setProvider("OMISE");
            entity.setIdempotencyKey(input.getIdempotencyKey());
            entity.setInputFingerprint(fingerprint(input));
            entity.setCreationState("RESERVED");
            entity.setInputJson(inputJson(input));
            entity.setDescription("Document renewal " + request.getRequestNo());

            entity.setCreatedAt(new java.util.Date());
            paymentRepository.insert(entity);
            return entity;
        });
        return map(reconcile(payment));
    }

    private String inputJson(DocumentRenewalPaymentRequest input) {
        return encodeInput(input, input.getIdempotencyKey());
    }

    private String encodeInput(DocumentRenewalPaymentRequest input, String key) {
        try {
            java.util.Map<String, String> fields = new java.util.LinkedHashMap<>();
            fields.put("paymentMethod", orEmpty(input.getPaymentMethod()));
            fields.put("idempotencyKey", orEmpty(key));
            fields.put("returnUri", orEmpty(input.getReturnUri()));
            fields.put("platformType", orEmpty(input.getPlatformType()));
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(fields)
                    .replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026")
                    .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot serialize payment input", ex);
        }
    }

    String fingerprint(DocumentRenewalPaymentRequest input) {
        try {
            byte[] data = encodeInput(input, "").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder hex = new StringBuilder(64);
            for (byte value : digest) hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot fingerprint payment", ex);
        }
    }

    private String orEmpty(String value) { return value == null ? "" : value; }

    private void validateReplay(PaymentTransactionEntity existing, DocumentRenewalPaymentRequest input) {
        String expected = existing.getInputFingerprint();
        if (expected == null || expected.isEmpty()) {
            try {
                DocumentRenewalPaymentRequest stored = new com.fasterxml.jackson.databind.ObjectMapper()
                        .readValue(existing.getInputJson(), DocumentRenewalPaymentRequest.class);
                expected = fingerprint(stored);
            } catch (Exception ex) {
                throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT, "PAYMENT_RECONCILIATION_REQUIRED", "paymentReview");
            }
        }
        if (!expected.equals(fingerprint(input))) {
            throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT, "PAYMENT_IDEMPOTENCY_CONFLICT", "idempotencyKey");
        }
    }

    private String chargeJson(PaymentTransactionEntity payment, OmiseChargeResponse charge) {
        com.fasterxml.jackson.databind.node.ObjectNode data = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        data.put("id", charge.getId());
        data.put("ref_id", payment.getProviderReference());
        data.put("request_no", payment.getRequestNo());
        data.put("status", orEmpty(charge.getStatus()));
        data.put("amount", payment.getAmount().movePointRight(2).longValueExact());
        data.put("currency", "THB");
        data.put("livemode", Boolean.TRUE.equals(charge.getLivemode()));
        data.put("expired", "expired".equals(charge.getStatus()) || omiseClient.isChargeExpired(payment.getProviderResponse()));
        data.put("expires_at", charge.getExpiresAt() == null ? "0001-01-01T00:00:00Z" : charge.getExpiresAt().toInstant().toString());
        data.put("SourceID", orEmpty(charge.getSourceId()));
        data.put("TransactionID", orEmpty(charge.getTransactionId()));
        data.put("AuthorizeURI", orEmpty(charge.getAuthorizeUri()));
        data.put("ReturnURI", orEmpty(charge.getReturnUri()));
        data.put("QRCodeURI", orEmpty(charge.getQrCodeDownloadUri()));
        data.put("FailureCode", orEmpty(charge.getFailureCode()));
        data.put("FailureMessage", orEmpty(charge.getFailureMessage()));
        data.put("Raw", orEmpty(payment.getProviderResponse()));
        return data.toString();
    }

    public void reconcileWebhook(OmiseChargeResponse charge) {
        String reference = charge.getRaw().path("ref_id").asText("");
        if (reference.isEmpty()) {
            reference = charge.getRaw().path("metadata").path("payment_attempt_id").asText("");
        }
        PaymentTransactionEntity payment = paymentRepository.findByChargeOrReference(charge.getId(), reference);
        if (payment != null) {
            applyCharge(payment, charge);
        }
    }

    private PaymentTransactionEntity reconcile(PaymentTransactionEntity payment) {
        return reconcile(payment, true);
    }

    private PaymentTransactionEntity reconcile(PaymentTransactionEntity payment, boolean force) {
        if ("SUCCESS".equals(payment.getStatus())) {
            return payment;
        }
        omiseClient.checkAvailable();
        if (Boolean.TRUE.equals(payment.getReviewRequired())) {
            return payment;
        }
        String owner = UUID.randomUUID().toString();
        if (!(force ? paymentRepository.acquireReconciliation(payment.getId(), owner)
                : paymentRepository.acquireReconciliation(payment.getId(), owner, false))) {
            omiseClient.checkAuthenticationState();
            return paymentRepository.readPayment(payment.getId());
        }
        try {
            PaymentTransactionEntity latest = paymentRepository.readPayment(payment.getId());
            if ("SUCCESS".equals(latest.getStatus()) || Boolean.TRUE.equals(latest.getReviewRequired())) {
                return latest;
            }
            if ("RESERVED".equals(latest.getCreationState())) {
                boolean sent = Boolean.TRUE.equals(paymentTransactions.execute(transaction -> {
                    DocumentRenewalRequestEntity request = foundationRepository.lockRequestForPayment(latest.getRequestId());
                    if (!"YES".equals(request.getIsActive())
                            || !DocumentRenewalStatus.PAYMENT_PENDING.name().equals(request.getStatusCode())
                            || request.getAmount().compareTo(latest.getAmount()) != 0
                            || paymentRepository.hasReview(latest.getRequestId())
                            || paymentRepository.hasPaidAttempt(latest.getRequestId(), latest.getId())) {
                        paymentRepository.requireReview(latest.getRequestId(), latest.getId());
                        return false;
                    }
                    return paymentRepository.markSent(latest.getId(), owner);
                }));
                if (!sent) {
                    return paymentRepository.readPayment(latest.getId());
                }
                DocumentRenewalPaymentRequest input = new com.fasterxml.jackson.databind.ObjectMapper()
                        .readValue(latest.getInputJson(), DocumentRenewalPaymentRequest.class);
                return applyCharge(latest, omiseClient.createCharge(latest.getAmount(), latest.getRequestNo(), input, latest.getProviderReference()));
            }
            OmiseChargeResponse charge = latest.getProviderChargeId() == null
                    ? omiseClient.findCharge(latest.getProviderReference(), latest.getSentAt() == null ? latest.getCreatedAt() : latest.getSentAt())
                    : omiseClient.retrieveCharge(latest.getProviderChargeId());
            if (charge != null) {
                return applyCharge(latest, charge);
            }
        } catch (Exception ex) {
            if (ex instanceof BusinessException && "PAYMENT_UNAVAILABLE".equals(((BusinessException) ex).getCode())) {
                throw (BusinessException) ex;
            }
            if (ex instanceof org.springframework.dao.DataAccessException) throw (org.springframework.dao.DataAccessException) ex;
            log.warn("Payment reconciliation deferred for {} ({})", payment.getId(), ex.getClass().getSimpleName());
        } finally {
            paymentRepository.releaseReconciliation(payment.getId(), owner);
        }
        PaymentTransactionEntity unresolved = paymentRepository.readPayment(payment.getId());
        if ("PROCESSING".equals(unresolved.getStatus()) && unresolved.getCreatedAt() != null
                && unresolved.getCreatedAt().toInstant().plus(Duration.ofMinutes(15)).isBefore(Instant.now())) {
            log.error("Payment reconciliation overdue for {}", unresolved.getId());
        }
        return unresolved;
    }

    private PaymentTransactionEntity applyCharge(PaymentTransactionEntity payment, OmiseChargeResponse charge) {
        return paymentTransactions.execute(transaction -> {
            DocumentRenewalRequestEntity request = foundationRepository.lockRequestForPayment(payment.getRequestId());
            PaymentTransactionEntity current = paymentRepository.lockPayment(payment.getId());
            if (!omiseClient.matchesCharge(charge, current.getAmount(),
                    Boolean.TRUE.equals(current.getLegacy()) ? null : current.getProviderReference(), request.getRequestNo())
                    || (current.getProviderChargeId() != null && !current.getProviderChargeId().equals(charge.getId()))) {
                paymentRepository.retryForReview(current);
                current.setReviewRequired(true);
                return current;
            }
            if ("SUCCESS".equals(current.getStatus())) {
                return current;
            }
            String status = normalizeStatus(charge.getStatus());
            if (("FAILED".equals(current.getStatus()) || "EXPIRED".equals(current.getStatus())) && !"SUCCESS".equals(status)) {
                paymentRepository.finishTerminalCheck(current.getId());
                return current;
            }
            boolean canFulfill = "YES".equals(request.getIsActive())
                    && !Boolean.TRUE.equals(current.getReviewRequired())
                    && !paymentRepository.hasReview(current.getRequestId())
                    && !paymentRepository.hasPaidAttempt(current.getRequestId(), current.getId())
                    && request.getAmount().compareTo(current.getAmount()) == 0
                    && DocumentRenewalStatus.PAYMENT_PENDING.name().equals(request.getStatusCode());
            current.setStatus(status);
            current.setProviderChargeId(charge.getId());
            current.setProviderSourceId(charge.getSourceId());
            current.setProviderTransactionId(charge.getTransactionId());
            current.setProviderStatus(charge.getStatus());
            current.setProviderResponse(omiseClient.rawJson(charge.getRaw()));
            current.setReturnUri(charge.getReturnUri());
            current.setAuthorizeUri(charge.getAuthorizeUri());
            current.setFailureCode(charge.getFailureCode());
            current.setFailureMessage(charge.getFailureMessage());
            current.setIsLivemode(charge.getLivemode());
            current.setExpiresAt(charge.getExpiresAt());
            current.setPaidAt(charge.getPaidAt());
            current.setQrCodeDownloadUri(charge.getQrCodeDownloadUri());
            current.setProviderExpired("expired".equals(charge.getStatus()));
            current.setChargeJson(chargeJson(current, charge));
            if ("SUCCESS".equals(status) && !canFulfill) {
                paymentRepository.requireReview(current.getRequestId(), current.getId());
                current.setReviewRequired(true);
            }
            paymentRepository.updateFromProvider(current);
            if ("SUCCESS".equals(status) && canFulfill) {
                String target = foundationRepository.findActiveStatusId(DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW);
                foundationRepository.updateStatus(request.getId(), request.getDocumentStatusId(), target);
                foundationRepository.appendTransaction(request.getId(), com.seaman.constant.DocumentRenewalAction.PAYMENT_SUCCESS,
                        DocumentRenewalStatus.PAYMENT_PENDING, DocumentRenewalStatus.PENDING_DOCUMENT_REVIEW,
                        "Payment completed", request.getMobileUserUuid());
            }
            return current;
        });
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30000)
    public void reconcileDuePayments() {
        if (!workerEnabled || !omiseClient.hasSecretKey()) {
            return;
        }
        for (PaymentTransactionEntity payment : paymentRepository.duePayments()) {
            try {
                reconcile(payment, false);
            } catch (RuntimeException ex) {
                log.warn("Payment worker deferred {}", payment.getId());
            }
        }
    }

    public DocumentRenewalPaymentResponse status(String requestId, String transactionId) {
        UsersEntity user = currentUser();
        if (!isUuid(requestId) || !isUuid(transactionId)) {
            throw new BusinessException(org.springframework.http.HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
        }
        PaymentTransactionEntity payment = paymentRepository.findOwnedPayment(requestId, transactionId, user.getMobileUuid());
        reconcile(payment);
        return map(paymentRepository.findOwnedPayment(requestId, transactionId, user.getMobileUuid()));
    }

    public DocumentRenewalPaymentResponse current(String requestId) {
        if (!isUuid(requestId)) {
            throw new BusinessException(org.springframework.http.HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
        }
        UsersEntity user = currentUser();
        PaymentTransactionEntity payment = paymentRepository.findLatestOwnedPayment(
                requestId, user.getMobileUuid());
        if (payment == null) {
            throw new BusinessException(org.springframework.http.HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "paymentTransaction");
        }
        return map(reconcile(payment));
    }

    private void validatePaymentInput(DocumentRenewalPaymentRequest input) {
        String method = input.getPaymentMethod().trim().toLowerCase(Locale.ROOT);
        input.setPaymentMethod(method);
        input.setIdempotencyKey(input.getIdempotencyKey().trim());
        if (isMobileBanking(method)
                && (input.getReturnUri() == null || input.getReturnUri().trim().isEmpty())) {
            throw new BusinessException(AppStatus.MISSING_PARAMETER, "returnUri");
        }

    }

    private String channel(String paymentMethod) {
        return isMobileBanking(paymentMethod) ? "MOBILE_BANKING" : "PROMPTPAY";
    }

    private boolean isMobileBanking(String paymentMethod) {
        return paymentMethod != null && paymentMethod.startsWith("mobile_banking_");
    }

    String normalizeStatus(String providerStatus) {
        if ("successful".equals(providerStatus)) {
            return "SUCCESS";
        }
        if ("failed".equals(providerStatus)) {
            return "FAILED";
        }
        if ("expired".equals(providerStatus)) {
            return "EXPIRED";
        }
        if ("pending".equals(providerStatus)) {
            return "PENDING";
        }
        return "PROCESSING";
    }

    DocumentRenewalPaymentResponse map(PaymentTransactionEntity entity) {
        return map(entity, entity.getQrCodeDownloadUri() != null ? entity.getQrCodeDownloadUri()
                : omiseClient.qrCodeDownloadUri(entity.getProviderResponse()));
    }

    private DocumentRenewalPaymentResponse map(PaymentTransactionEntity entity, String qrCodeDownloadUri) {
        DocumentRenewalPaymentResponse response = new DocumentRenewalPaymentResponse();
        java.time.Instant now = java.time.Instant.now();
        boolean expired = "EXPIRED".equals(entity.getStatus())
                || Boolean.TRUE.equals(entity.getProviderExpired()) || omiseClient.isChargeExpired(entity.getProviderResponse())
                || (entity.getExpiresAt() != null && !now.isBefore(entity.getExpiresAt().toInstant()));
        response.setServerTime(now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
        response.setReturnUri(entity.getReturnUri());
        response.setQrExpired(expired);
        response.setRetryAfterSeconds(5);
        response.setNextAction("CHECK_PAYMENT");
        if (Boolean.TRUE.equals(entity.getReviewRequired()) || Boolean.TRUE.equals(entity.getRequestReviewRequired())) {
            response.setNextAction("CONTACT_SUPPORT");
            response.setRetryAfterSeconds(0);
        } else if ("SUCCESS".equals(entity.getStatus()) || Boolean.TRUE.equals(entity.getRequestPaid())) {
            response.setNextAction("COMPLETE");
            response.setRetryAfterSeconds(0);
        } else if ("FAILED".equals(entity.getStatus()) || "EXPIRED".equals(entity.getStatus())) {
            response.setNextAction("CREATE_NEW_QR");
            response.setRetryAfterSeconds(0);
        } else if ("PENDING".equals(entity.getStatus()) && !expired) {
            response.setNextAction("WAIT_FOR_PAYMENT");
        }
        response.setRequestId(entity.getRequestId());
        response.setRequestNo(entity.getRequestNo());
        response.setTransactionId(entity.getId());
        response.setTransactionNo(entity.getTransactionNo());
        response.setStatus(entity.getStatus());
        if ("CHECK_PAYMENT".equals(response.getNextAction())) {
            response.setStatus("PROCESSING");
        }
        response.setChannel(entity.getChannel());
        response.setPaymentMethod(entity.getPaymentMethod());
        response.setAmount(entity.getAmount());
        response.setCurrency(entity.getCurrency());
        response.setProvider(entity.getProvider());
        response.setProviderChargeId(entity.getProviderChargeId());
        response.setAuthorizeUri(entity.getAuthorizeUri());
        response.setQrCodeDownloadUri(qrCodeDownloadUri);
        if (Boolean.TRUE.equals(entity.getReviewRequired()) || Boolean.TRUE.equals(entity.getRequestReviewRequired())
                || Boolean.TRUE.equals(entity.getRequestPaid()) || expired || "SUCCESS".equals(entity.getStatus())
                || "FAILED".equals(entity.getStatus()) || "EXPIRED".equals(entity.getStatus())) {
            response.setQrCodeDownloadUri(null);
            response.setAuthorizeUri(null);
        }
        response.setExpiresAt(entity.getExpiresAt() == null ? null : entity.getExpiresAt().toInstant()
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
        response.setFailureCode(entity.getFailureCode());
        response.setFailureMessage(entity.getFailureMessage());
        return response;
    }

    private UsersEntity currentUser() {
        UsersEntity user = (UsersEntity) httpServletRequest.getAttribute("userObject");
        if (user == null || user.getMobileUuid() == null || user.getMobileUuid().trim().isEmpty()) {
            throw new BusinessException(AppStatus.USERNAME_IS_NOT_FOUND_SECURITY_CONTEXT, "userObject");
        }
        return user;
    }

    private boolean isUuid(String value) {
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return false;
        }
    }

}
