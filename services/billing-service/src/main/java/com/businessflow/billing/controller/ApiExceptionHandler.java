package com.businessflow.billing.controller;

import com.businessflow.billing.integration.CustomerNotFoundException;
import com.businessflow.billing.integration.CustomerServiceException;
import com.businessflow.billing.integration.SalesInvoiceSourceClient.SourceRejected;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(CustomerNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleCustomerNotFound(CustomerNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(CustomerServiceException.class)
    public ResponseEntity<Map<String, Object>> handleCustomerServiceError(CustomerServiceException ex) {
        return error(ex.getStatus(), ex.getMessage());
    }

    @ExceptionHandler(SourceRejected.class)
    public ResponseEntity<Map<String, Object>> handleSaleInvoiceError(SourceRejected ex) {
        return error(ex.status(), ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
        HttpStatus status = ex.getMessage() != null && ex.getMessage().startsWith("Factura no encontrada")
                ? HttpStatus.NOT_FOUND
                : HttpStatus.BAD_REQUEST;

        return error(status, ex.getMessage() == null ? "Solicitud inválida" : ex.getMessage());
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
