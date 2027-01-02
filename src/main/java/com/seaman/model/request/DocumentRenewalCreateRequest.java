package com.seaman.model.request;

import lombok.Getter;
import lombok.Setter;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Getter
@Setter
public class DocumentRenewalCreateRequest {
    @NotBlank(message = "documentCode")
    @Size(max = 10, message = "documentCode")
    @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "documentCode")
    private String documentCode;

    @NotBlank(message = "deliveryAddressId")
    private String deliveryAddressId;
}
