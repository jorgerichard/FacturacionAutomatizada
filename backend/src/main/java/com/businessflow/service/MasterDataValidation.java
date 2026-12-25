package com.businessflow.service;

import java.math.RoundingMode;
import java.math.BigDecimal;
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

    static BigDecimal price(BigDecimal value) {
        if (value == null || value.signum() < 0
                || value.compareTo(new BigDecimal("999999999999999.9999")) > 0
                || value.stripTrailingZeros().scale() > 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El precio debe ser no negativo, con hasta cuatro decimales y dentro de DECIMAL(19,4).");
        }
        return value.setScale(4, RoundingMode.UNNECESSARY);
    }

    static ResponseStatusException duplicateSku() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "El SKU ya existe en este módulo.");
    }
}
