package com.seaman.repository;

import com.seaman.entity.PaymentTransactionEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DocumentRenewalPaymentRepositoryTest {
    private NamedParameterJdbcTemplate template;
    private DocumentRenewalPaymentRepository repository;

    @BeforeEach
    void setUp() {
        template = mock(NamedParameterJdbcTemplate.class);
        repository = new DocumentRenewalPaymentRepository();
        ReflectionTestUtils.setField(repository, "template", template);
    }

    @SuppressWarnings("unchecked")
    @Test
    void ownedPaymentLookupScopesByRequestTransactionAndMobileUser() {
        when(template.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(Collections.singletonList(new PaymentTransactionEntity()));

        repository.findOwnedPayment("request-id", "payment-id", "mobile-user-uuid");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> parameters =
                ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template).query(sql.capture(), parameters.capture(), any(RowMapper.class));
        assertTrue(sql.getValue().contains("a.request_id=:requestId"));
        assertTrue(sql.getValue().contains("a.id=:transactionId"));
        assertTrue(sql.getValue().contains("r.mobile_user_uuid=:mobileUserUuid"));
        assertTrue(sql.getValue().contains("r.is_active<>'YES'"));
        assertTrue(sql.getValue().contains("AS request_review_required"));
        assertTrue(sql.getValue().contains("AS request_paid"));
        assertTrue(sql.getValue().contains("FROM mobile_payment_attempts a"));
        assertEquals("request-id", parameters.getValue().getValue("requestId"));
        assertEquals("payment-id", parameters.getValue().getValue("transactionId"));
        assertEquals("mobile-user-uuid", parameters.getValue().getValue("mobileUserUuid"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void idempotencyLookupScopesByRequestAndMobileUser() {
        when(template.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(Collections.emptyList());

        repository.findByIdempotencyKey("request-id", "retry-key", "mobile-user-uuid");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(template).query(sql.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        assertTrue(sql.getValue().contains("a.request_id=:requestId"));
        assertTrue(sql.getValue().contains("a.idempotency_key=:idempotencyKey"));
        assertTrue(sql.getValue().contains("r.mobile_user_uuid=:mobileUserUuid"));
        assertTrue(sql.getValue().contains("LEFT JOIN mobile_payment_request_state"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void webhookProviderChargeLookupUsesForUpdateLock() {
        when(template.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(Collections.singletonList(new PaymentTransactionEntity()));

        repository.lockByProviderChargeId("chrg_test_1");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(template).query(sql.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        assertTrue(sql.getValue().contains("FROM mobile_payment_attempts a"));
        assertTrue(sql.getValue().contains("a.provider_charge_id=:chargeId"));
        assertTrue(sql.getValue().contains("FOR UPDATE"));
    }

    @Test
    void reservationWritesOnlySharedAttemptAndRequestState() {
        PaymentTransactionEntity attempt = new PaymentTransactionEntity();
        attempt.setId("attempt-id");
        attempt.setRequestId("request-id");
        attempt.setProviderReference("attempt-id");
        attempt.setAmount(new java.math.BigDecimal("125.50"));
        repository.insert(attempt);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(template, times(2)).update(sql.capture(), params.capture());
        assertTrue(sql.getAllValues().get(0).contains("INSERT INTO mobile_payment_attempts"));
        assertTrue(sql.getAllValues().get(1).contains("UPDATE mobile_payment_request_state"));
        assertEquals(12550L, params.getAllValues().get(0).getValue("amountSatang"));
        assertTrue(sql.getAllValues().stream().noneMatch(query -> query.contains("m_payment_transaction")));
    }

    @Test
    void markSentRequiresSharedLeaseAndActiveAttempt() {
        when(template.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);
        assertTrue(repository.markSent("attempt-id", "lease-id"));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(template).update(sql.capture(), any(MapSqlParameterSource.class));
        assertTrue(sql.getValue().contains("a.lease_owner=:owner"));
        assertTrue(sql.getValue().contains("s.active_attempt_id=a.id"));
        assertTrue(sql.getValue().contains("s.paid_attempt_id IS NULL"));
    }


    @Test
    void readsGoAttemptJsonEvenBeforeLedgerExists() {
        PaymentTransactionEntity attempt = new PaymentTransactionEntity();
        attempt.setRequestNo("260700001");
        attempt.setInputJson("{\"paymentMethod\":\"promptpay\",\"idempotencyKey\":\"key\",\"returnUri\":\"\",\"platformType\":\"\"}");
        attempt.setChargeJson("{\"id\":\"chrg_test_123\",\"status\":\"pending\",\"expires_at\":\"2026-12-22T09:00:00Z\",\"QRCodeURI\":\"https://example.test/qr\"}");
        PaymentTransactionEntity result = repository.hydrateAttempt(attempt);
        assertEquals("PROMPTPAY", result.getChannel());
        assertEquals("chrg_test_123", result.getProviderChargeId());
        assertEquals("https://example.test/qr", result.getQrCodeDownloadUri());
        assertEquals(java.time.Instant.parse("2026-12-22T09:00:00Z"), result.getExpiresAt().toInstant());
    }

    @Test
    void chargeMismatchSchedulesReviewRetryOnSharedAttempt() {
        PaymentTransactionEntity attempt = new PaymentTransactionEntity();
        attempt.setId("attempt-id");
        attempt.setRequestId("request-id");
        repository.retryForReview(attempt);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(template, times(2)).update(sql.capture(), any(MapSqlParameterSource.class));
        assertTrue(sql.getAllValues().get(0).contains("mobile_payment_request_state SET review_required=1"));
        assertTrue(sql.getAllValues().get(1).contains("failures=failures+1"));
        assertTrue(sql.getAllValues().get(1).contains("next_check_at=TIMESTAMPADD"));
        assertTrue(sql.getAllValues().get(1).contains("lease_owner=NULL"));
    }

}
