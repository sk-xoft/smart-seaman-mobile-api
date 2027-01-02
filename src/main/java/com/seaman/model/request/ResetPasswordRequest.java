package com.seaman.model.request;

import lombok.Data;

import jakarta.validation.constraints.NotBlank;

@Data
public class ResetPasswordRequest {

    @NotBlank
    private String email;
}
