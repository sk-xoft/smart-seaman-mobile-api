package com.seaman.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seaman.constant.AppStatus;
import com.seaman.entity.PaymentTransactionEntity;
import com.seaman.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Date;
import java.util.List;

@Repository
public class DocumentRenewalPaymentRepository extends CommonRepository {
    private static final String ATTEMPT_SELECT = "SELECT a.id,a.request_id,r.request_no,a.transaction_no, "
            + "a.idempotency_key,a.fingerprint AS input_fingerprint,a.provider_ref_id AS provider_reference, "
            + "a.amount_satang / 100.00 AS amount,a.input_json,a.charge_json,a.status,a.creation_state, "
            + "a.is_legacy AS legacy,a.review_required,a.created_at,a.sent_at,a.failures, "
            + "(COALESCE(s.review_required,0) OR r.is_active<>'YES') AS request_review_required, "
            + "(s.paid_attempt_id IS NOT NULL) AS request_paid, 'THB' AS currency,'OMISE' AS provider "
            + "FROM mobile_payment_attempts a JOIN m_document_request r ON r.id=a.request_id "
            + "LEFT JOIN mobile_payment_request_state s ON s.request_id=a.request_id ";
    private final ObjectMapper json = new ObjectMapper();

    private List<PaymentTransactionEntity> attempts(String condition, MapSqlParameterSource parameters) {
        BeanPropertyRowMapper<PaymentTransactionEntity> mapper = new BeanPropertyRowMapper<>(PaymentTransactionEntity.class);
        return template.query(ATTEMPT_SELECT + condition, parameters,
                (rs, index) -> hydrateAttempt(mapper.mapRow(rs, index)));
    }

    PaymentTransactionEntity hydrateAttempt(PaymentTransactionEntity row) {
        try {
            JsonNode input = json.readTree(row.getInputJson());
            row.setPaymentMethod(input.path("paymentMethod").asText(""));
            row.setChannel(row.getPaymentMethod().startsWith("mobile_banking_") ? "MOBILE_BANKING" : "PROMPTPAY");
            row.setDescription("Document renewal " + row.getRequestNo());
            if (row.getChargeJson() != null) {
                JsonNode c = json.readTree(row.getChargeJson());
                row.setProviderChargeId(emptyToNull(c.path("id").asText("")));
                row.setProviderStatus(c.path("status").asText(""));
                row.setProviderSourceId(emptyToNull(c.path("SourceID").asText("")));
                row.setProviderTransactionId(emptyToNull(c.path("TransactionID").asText("")));
                row.setProviderResponse(emptyToNull(c.path("Raw").asText("")));
                row.setReturnUri(emptyToNull(c.path("ReturnURI").asText("")));
                row.setAuthorizeUri(emptyToNull(c.path("AuthorizeURI").asText("")));
                row.setQrCodeDownloadUri(emptyToNull(c.path("QRCodeURI").asText("")));
                row.setFailureCode(emptyToNull(c.path("FailureCode").asText("")));
                row.setFailureMessage(emptyToNull(c.path("FailureMessage").asText("")));
                row.setIsLivemode(c.path("livemode").asBoolean());
                row.setProviderExpired(c.path("expired").asBoolean());
                String expiry = c.path("expires_at").asText("");
                if (!expiry.isEmpty() && !expiry.startsWith("0001-01-01")) row.setExpiresAt(Date.from(Instant.parse(expiry)));
            }
            return row;
        } catch (Exception ex) {
            throw new BusinessException(HttpStatus.INTERNAL_SERVER_ERROR, AppStatus.EXCEPTION_TECHNICAL, "paymentAttempt");
        }
    }

    private String emptyToNull(String value) { return value.isEmpty() ? null : value; }

    private PaymentTransactionEntity first(List<PaymentTransactionEntity> rows) { return rows.isEmpty() ? null : rows.get(0); }

    public PaymentTransactionEntity readPayment(String id) {
        PaymentTransactionEntity payment = first(attempts("WHERE a.id=:id", new MapSqlParameterSource("id", id)));
        if (payment == null) throw new BusinessException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
        return payment;
    }

    public PaymentTransactionEntity findLatestOwnedPayment(String requestId, String mobileUserUuid) {
        return first(attempts("WHERE a.request_id=:requestId AND r.mobile_user_uuid=:mobileUserUuid "
                        + "ORDER BY (a.id=s.paid_attempt_id) DESC,(a.id=s.active_attempt_id) DESC,a.created_at DESC,a.id DESC LIMIT 1",
                new MapSqlParameterSource("requestId", requestId).addValue("mobileUserUuid", mobileUserUuid)));
    }

    public PaymentTransactionEntity findOwnedPayment(String requestId, String transactionId, String mobileUserUuid) {
        PaymentTransactionEntity payment = first(attempts("WHERE a.request_id=:requestId AND a.id=:transactionId "
                        + "AND r.mobile_user_uuid=:mobileUserUuid", new MapSqlParameterSource("requestId", requestId)
                        .addValue("transactionId", transactionId).addValue("mobileUserUuid", mobileUserUuid)));
        if (payment == null) throw new BusinessException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
        return payment;
    }

    public PaymentTransactionEntity findByIdempotencyKey(String requestId, String idempotencyKey, String mobileUserUuid) {
        return first(attempts("WHERE a.request_id=:requestId AND a.idempotency_key=:idempotencyKey AND r.mobile_user_uuid=:mobileUserUuid",
                new MapSqlParameterSource("requestId", requestId).addValue("idempotencyKey", idempotencyKey).addValue("mobileUserUuid", mobileUserUuid)));
    }

    public void ensureRequestState(String requestId) {
        template.update("INSERT INTO mobile_payment_request_state(request_id) VALUES(:requestId) ON DUPLICATE KEY UPDATE request_id=VALUES(request_id)",
                new MapSqlParameterSource("requestId", requestId));
    }

    public boolean hasUnimportedLedger(String requestId) {
        Integer count = template.queryForObject("SELECT COUNT(*) FROM m_payment_transaction p LEFT JOIN mobile_payment_attempts a ON a.id=p.id "
                        + "WHERE p.request_id=:requestId AND p.transaction_type='CHARGE' AND a.id IS NULL",
                new MapSqlParameterSource("requestId", requestId), Integer.class);
        return count != null && count > 0;
    }

    public void insert(PaymentTransactionEntity entity) {
        MapSqlParameterSource p = parameters(entity);
        template.update("INSERT INTO mobile_payment_attempts(id,transaction_no,request_id,idempotency_key,fingerprint,provider_ref_id, "
                        + "amount_satang,input_json,status,creation_state,created_at,next_check_at) "
                        + "VALUES(:id,:transactionNo,:requestId,:idempotencyKey,:inputFingerprint,:providerReference,:amountSatang,:inputJson, "
                        + "'PROCESSING','RESERVED',NOW(6),NOW(6))", p);
        template.update("UPDATE mobile_payment_request_state SET active_attempt_id=:id WHERE request_id=:requestId", p);
    }

    public PaymentTransactionEntity lockByProviderChargeId(String chargeId) {
        PaymentTransactionEntity payment = first(attempts("WHERE a.provider_charge_id=:chargeId FOR UPDATE", new MapSqlParameterSource("chargeId", chargeId)));
        if (payment == null) throw new BusinessException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found");
        return payment;
    }

    public PaymentTransactionEntity lockPayment(String id) {
        // Caller has already locked the owning request, as in Go Apply.
        return readPayment(id);
    }

    public void updateFromProvider(PaymentTransactionEntity entity) {
        MapSqlParameterSource p = parameters(entity);
        Integer exists = template.queryForObject("SELECT COUNT(*) FROM m_payment_transaction WHERE id=:id", p, Integer.class);
        if (exists == null || exists == 0) {
            template.update("INSERT INTO m_payment_transaction(id,request_id,transaction_no,transaction_type,channel,payment_method,amount,currency,status,provider, "
                            + "provider_charge_id,provider_source_id,provider_transaction_id,provider_status,provider_response,idempotency_key,description,return_uri,authorize_uri, "
                            + "failure_code,failure_message,is_livemode,expires_at) VALUES(:id,:requestId,:transactionNo,'CHARGE',:channel,:paymentMethod,:amount,'THB',:status,'OMISE', "
                            + ":providerChargeId,:providerSourceId,:providerTransactionId,:providerStatus,:providerResponse,:idempotencyKey,:description,:returnUri,:authorizeUri, "
                            + ":failureCode,:failureMessage,:isLivemode,:expiresAt)", p);
        }
        template.update("UPDATE m_payment_transaction SET status=:status,provider_charge_id=:providerChargeId,provider_source_id=:providerSourceId, "
                        + "provider_transaction_id=:providerTransactionId,provider_status=:providerStatus,provider_response=:providerResponse,return_uri=:returnUri, "
                        + "authorize_uri=:authorizeUri,failure_code=:failureCode,failure_message=:failureMessage,is_livemode=:isLivemode, "
                        + "expires_at=COALESCE(:expiresAt,expires_at),paid_at=CASE WHEN :status='SUCCESS' THEN COALESCE(paid_at,NOW()) ELSE paid_at END, "
                        + "failed_at=CASE WHEN :status='FAILED' THEN COALESCE(failed_at,NOW()) ELSE failed_at END,updated_at=NOW() WHERE id=:id", p);
        template.update("UPDATE mobile_payment_attempts SET provider_charge_id=:providerChargeId,charge_json=:chargeJson,status=:status,creation_state='CONFIRMED', "
                        + "review_required=(review_required OR :review),failures=0,last_checked_at=NOW(6), "
                        + "next_check_at=TIMESTAMPADD(SECOND,CASE WHEN :status IN ('FAILED','EXPIRED') THEN 300 ELSE 5 END,NOW(6)), "
                        + "lease_owner=NULL,lease_until=NULL WHERE id=:id", p);
        if ("SUCCESS".equals(entity.getStatus())) {
            template.update("UPDATE mobile_payment_request_state SET paid_attempt_id=COALESCE(paid_attempt_id,:id) WHERE request_id=:requestId", p);
        }
        if ("SUCCESS".equals(entity.getStatus()) || "FAILED".equals(entity.getStatus()) || "EXPIRED".equals(entity.getStatus())) {
            template.update("UPDATE mobile_payment_request_state SET active_attempt_id=NULL WHERE request_id=:requestId AND active_attempt_id=:id", p);
        }
    }

    public List<PaymentTransactionEntity> duePayments() {
        return attempts("WHERE a.review_required=0 AND a.status<>'SUCCESS' AND a.next_check_at<=NOW(6) "
                + "AND (a.lease_until IS NULL OR a.lease_until<NOW(6)) AND (a.status NOT IN ('FAILED','EXPIRED') OR a.created_at>DATE_SUB(NOW(6),INTERVAL 24 HOUR)) "
                + "ORDER BY a.next_check_at,a.id LIMIT 50", new MapSqlParameterSource());
    }

    public boolean acquireReconciliation(String id, String owner) {
        return acquireReconciliation(id, owner, true);
    }

    public boolean acquireReconciliation(String id, String owner, boolean force) {
        return template.update("UPDATE mobile_payment_attempts SET lease_owner=:owner,lease_until=DATE_ADD(NOW(6),INTERVAL 60 SECOND) "
                        + "WHERE id=:id AND (lease_until IS NULL OR lease_until<NOW(6)) AND review_required=0 AND status<>'SUCCESS' "
                        + "AND (last_checked_at IS NULL OR last_checked_at<=DATE_SUB(NOW(6),INTERVAL 5 SECOND)) "
                        + "AND (:force OR next_check_at<=NOW(6))",
                new MapSqlParameterSource("id", id).addValue("owner", owner).addValue("force", force)) == 1;
    }

    public void releaseReconciliation(String id, String owner) {
        template.update("UPDATE mobile_payment_attempts SET lease_owner=NULL,lease_until=NULL,last_checked_at=NOW(6), "
                        + "next_check_at=TIMESTAMPADD(SECOND,LEAST(300,30*POW(2,LEAST(failures,4))),NOW(6)),failures=failures+1 "
                        + "WHERE id=:id AND lease_owner=:owner", new MapSqlParameterSource("id", id).addValue("owner", owner));
    }

    public void finishTerminalCheck(String id) {
        template.update("UPDATE mobile_payment_attempts SET failures=0,last_checked_at=NOW(6), "
                        + "next_check_at=DATE_ADD(NOW(6),INTERVAL 300 SECOND),lease_owner=NULL,lease_until=NULL WHERE id=:id",
                new MapSqlParameterSource("id", id));
    }

    public boolean markSent(String id, String owner) {
        return template.update("UPDATE mobile_payment_attempts a JOIN mobile_payment_request_state s ON s.request_id=a.request_id "
                        + "SET a.creation_state='SENT',a.sent_at=NOW(6) WHERE a.id=:id AND a.lease_owner=:owner "
                        + "AND a.creation_state='RESERVED' AND s.active_attempt_id=a.id AND s.paid_attempt_id IS NULL AND s.review_required=0",
                new MapSqlParameterSource("id", id).addValue("owner", owner)) == 1;
    }

    public void requireReview(String requestId, String id) {
        template.update("UPDATE mobile_payment_request_state SET review_required=1 WHERE request_id=:requestId", new MapSqlParameterSource("requestId", requestId));
        template.update("UPDATE mobile_payment_attempts SET review_required=1 WHERE id=:id", new MapSqlParameterSource("id", id));
    }

    public void retryForReview(PaymentTransactionEntity payment) {
        MapSqlParameterSource params = new MapSqlParameterSource("requestId", payment.getRequestId())
                .addValue("id", payment.getId());
        template.update("UPDATE mobile_payment_request_state SET review_required=1 WHERE request_id=:requestId", params);
        template.update("UPDATE mobile_payment_attempts SET failures=failures+1,review_required=1,last_checked_at=NOW(6), "
                        + "next_check_at=TIMESTAMPADD(SECOND,LEAST(300,30*POW(2,LEAST(failures,4)))+FLOOR(RAND()*5),NOW(6)), "
                        + "lease_owner=NULL,lease_until=NULL WHERE id=:id", params);
    }

    public boolean hasPaidAttempt(String requestId, String excludedId) {
        Integer count = template.queryForObject("SELECT COUNT(*) FROM mobile_payment_request_state WHERE request_id=:requestId "
                        + "AND paid_attempt_id IS NOT NULL AND paid_attempt_id<>:excludedId", new MapSqlParameterSource("requestId", requestId).addValue("excludedId", excludedId), Integer.class);
        return count != null && count > 0;
    }

    public boolean hasPaidAttempt(String requestId) {
        Integer count = template.queryForObject("SELECT COUNT(*) FROM mobile_payment_request_state WHERE request_id=:requestId AND paid_attempt_id IS NOT NULL",
                new MapSqlParameterSource("requestId", requestId), Integer.class);
        return count != null && count > 0;
    }

    public boolean hasReview(String requestId) {
        Integer count = template.queryForObject("SELECT COUNT(*) FROM mobile_payment_request_state WHERE request_id=:requestId AND review_required=1",
                new MapSqlParameterSource("requestId", requestId), Integer.class);
        return count != null && count > 0;
    }

    public PaymentTransactionEntity findByChargeOrReference(String chargeId, String reference) {
        return first(attempts("WHERE a.provider_charge_id=:chargeId OR a.provider_ref_id=:reference LIMIT 1",
                new MapSqlParameterSource("chargeId", chargeId).addValue("reference", reference)));
    }

    private MapSqlParameterSource parameters(PaymentTransactionEntity entity) {
        return new MapSqlParameterSource()
                .addValue("id", entity.getId())
                .addValue("providerReference", entity.getProviderReference())
                .addValue("amountSatang", entity.getAmount() == null ? null : entity.getAmount().movePointRight(2).longValueExact())
                .addValue("chargeJson", entity.getChargeJson())
                .addValue("review", Boolean.TRUE.equals(entity.getReviewRequired()))
                .addValue("requestId", entity.getRequestId())
                .addValue("transactionNo", entity.getTransactionNo())
                .addValue("channel", entity.getChannel())
                .addValue("paymentMethod", entity.getPaymentMethod())
                .addValue("amount", entity.getAmount())
                .addValue("status", entity.getStatus())
                .addValue("providerChargeId", entity.getProviderChargeId())
                .addValue("providerSourceId", entity.getProviderSourceId())
                .addValue("providerTransactionId", entity.getProviderTransactionId())
                .addValue("providerStatus", entity.getProviderStatus())
                .addValue("providerResponse", entity.getProviderResponse())
                .addValue("idempotencyKey", entity.getIdempotencyKey())
                .addValue("inputFingerprint", entity.getInputFingerprint())
                .addValue("creationState", entity.getCreationState())
                .addValue("inputJson", entity.getInputJson())
                .addValue("description", entity.getDescription())
                .addValue("returnUri", entity.getReturnUri())
                .addValue("authorizeUri", entity.getAuthorizeUri())
                .addValue("failureCode", entity.getFailureCode())
                .addValue("failureMessage", entity.getFailureMessage())
                .addValue("isLivemode", Boolean.TRUE.equals(entity.getIsLivemode()) ? 1 : 0)
                .addValue("expiresAt", entity.getExpiresAt())
                .addValue("paidAt", entity.getPaidAt())
                .addValue("failedAt", entity.getFailedAt());
    }
}
