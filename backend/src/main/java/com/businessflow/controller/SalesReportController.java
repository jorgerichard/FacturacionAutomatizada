package com.businessflow.controller;

import com.businessflow.service.SalesReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/sales-orders/report")
public class SalesReportController {
    private final SalesReportService reports;

    public SalesReportController(SalesReportService reports) { this.reports = reports; }

    @GetMapping
    public SalesReportService.Report report(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") Long customerId,
            @RequestParam(defaultValue = "Todos") String status,
            @RequestParam(defaultValue = "0") int page) {
        return reports.report(from, to, customerId, status, page);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> rejected(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }
}
