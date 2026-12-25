package com.businessflow.billing.integration;

public class CustomerNotFoundException extends RuntimeException {

    public CustomerNotFoundException(Long customerId) {
        super("Cliente no encontrado: " + customerId);
    }
}
