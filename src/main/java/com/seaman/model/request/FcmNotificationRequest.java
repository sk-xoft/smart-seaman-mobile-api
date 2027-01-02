package com.seaman.model.request;

import lombok.Getter;
import lombok.Setter;
import jakarta.validation.constraints.NotBlank;

@Setter
@Getter
public class FcmNotificationRequest {

    @NotBlank
    private String tokenFcm;
}
