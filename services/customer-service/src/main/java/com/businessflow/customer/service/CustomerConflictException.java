package com.businessflow.customer.service;

public class CustomerConflictException extends RuntimeException {
    public CustomerConflictException() {
        super("Ya existe un cliente con ese RUT");
    }

    public CustomerConflictException(String message) {
        super(message);
    }
}
