package com.businessflow.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class MasterDataValidation {
    private MasterDataValidation() {}

    static String required(String value, String label) {
        if (value == null || value.isBlank() || value.trim().length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " obligatorio, máximo 255 caracteres.");
        }
        return value.trim();
    }

    static Double price(Double value) {
        if (value == null || !Double.isFinite(value) || value < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El precio debe ser finito y no negativo.");
        }
        return value;
    }

    static ResponseStatusException duplicateSku() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "El SKU ya existe en este módulo.");
    }
}
