package com.seaman.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seaman.model.external.response.OmiseChargeResponse;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(RestTemplate.class, () -> new RestTemplate())
            .withBean(ObjectMapper.class, () -> new ObjectMapper())
            .withUserConfiguration(OmisePaymentClient.class);

    @ParameterizedTest
    @CsvSource({"skey_test_example,false", "skey_live_example,true"})
    void checksChargeMode(String key, boolean live) {
        runner.withPropertyValues("omise.secret-key=" + key, "omise.live-mode=" + live).run(context -> {
            OmisePaymentClient client = context.getBean(OmisePaymentClient.class);
            OmiseChargeResponse charge = new OmiseChargeResponse();
            charge.setId("charge");
            var raw = new ObjectMapper().createObjectNode().put("amount", 100).put("currency", "THB");
            charge.setRaw(raw.put("livemode", live));
            assertThat(client.matchesCharge(charge, BigDecimal.ONE, null, null)).isTrue();
            raw.put("livemode", !live);
            assertThat(client.matchesCharge(charge, BigDecimal.ONE, null, null)).isFalse();
        });
    }

    @ParameterizedTest
    @CsvSource({"skey_test_example,true", "skey_live_example,false", "pkey_test_example,false"})
    void rejectsUnsafeConfiguration(String key, boolean live) {
        runner.withPropertyValues("omise.secret-key=" + key, "omise.live-mode=" + live).run(context ->
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                        .hasStackTraceContaining("OMISE_SECRET_KEY"));
    }

    @ParameterizedTest
    @CsvSource({"0,15", "-1,15", "invalid,15", "1,1", "1440,1440"})
    void normalizesExpiry(String value, long expected) {
        runner.withPropertyValues("omise.qr-expire-minutes=" + value, "omise.secret-key=").run(context -> {
            OmisePaymentClient client = context.getBean(OmisePaymentClient.class);
            assertThat(client.hasSecretKey()).isFalse();
            assertThat(ReflectionTestUtils.getField(client, "qrExpireMinutes")).isEqualTo(expected);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"1441", "99999"})
    void rejectsExcessiveExpiry(String value) {
        runner.withPropertyValues("omise.qr-expire-minutes=" + value).run(context ->
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                        .hasStackTraceContaining("PAYMENT_QR_EXPIRE_MINUTES"));
    }
}
