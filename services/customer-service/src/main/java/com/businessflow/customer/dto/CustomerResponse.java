package com.businessflow.customer.dto;

public record CustomerResponse(Long id, String name, String rut, String email, boolean active) {}
