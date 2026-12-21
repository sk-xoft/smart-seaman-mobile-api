package com.seaman.model.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
public class DocumentRenewalPaymentResponse {
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String returnUri;
    private String serverTime;
    private boolean qrExpired;
    private String nextAction;
    private int retryAfterSeconds;
    private String requestId;
    private String requestNo;
    private String transactionId;
    private String transactionNo;
    private String status;
    private String channel;
    private String paymentMethod;
    private BigDecimal amount;
    private String currency;
    private String provider;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String providerChargeId;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String expiresAt;

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String authorizeUri;

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String qrCodeDownloadUri;

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String failureCode;

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private String failureMessage;
}
