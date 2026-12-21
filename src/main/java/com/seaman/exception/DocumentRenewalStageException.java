package com.seaman.exception;

import org.springframework.http.HttpStatus;

public class DocumentRenewalStageException extends BusinessException {
    public DocumentRenewalStageException(HttpStatus status, String code, String description) {
        super(status, code, description);
    }
}
