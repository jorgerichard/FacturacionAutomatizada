package com.businessflow.customer.controller;

import com.businessflow.customer.service.CustomerNotFoundException;
import com.businessflow.customer.service.CustomerConflictException;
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
    public ResponseEntity<Map<String, Object>> handleNotFound(CustomerNotFoundException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", HttpStatus.NOT_FOUND.value());
        body.put("timestamp", Instant.now().toString());
        body.put("message", ex.getMessage());
        body.put("error", HttpStatus.NOT_FOUND.getReasonPhrase());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }

    @ExceptionHandler(CustomerConflictException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(CustomerConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("status", 409,
                "message", ex.getMessage(), "error", "Conflict", "timestamp", Instant.now().toString()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("timestamp", Instant.now().toString());
        body.put("message", ex.getMessage());
        body.put("error", "Bad Request");
        return ResponseEntity.badRequest().body(body);
    }
}
