package com.businessflow.billing.integration;

import org.springframework.http.HttpStatus;

public class CustomerServiceException extends RuntimeException {

    private final HttpStatus status;

    public CustomerServiceException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
