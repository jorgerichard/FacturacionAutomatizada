package com.businessflow.billing.controller;

import com.businessflow.billing.service.InvoiceReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/invoices/report")
public class InvoiceReportController {
    private final InvoiceReportService reports;

    public InvoiceReportController(InvoiceReportService reports) { this.reports = reports; }

    @GetMapping
    public InvoiceReportService.Report report(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") Long customerId,
            @RequestParam(defaultValue = "Emision") String basis,
            @RequestParam(defaultValue = "Todos") String status,
            @RequestParam(defaultValue = "0") int page) {
        return reports.report(from, to, customerId, basis, status, page);
    }
}
