package com.businessflow.customer.service;

public class CustomerNotFoundException extends RuntimeException {

    public CustomerNotFoundException(Long customerId) {
        super("Cliente no encontrado: " + customerId);
    }
}
