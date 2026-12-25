package com.businessflow.billing.service;

import com.businessflow.billing.entity.InvoiceEntity;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.businessflow.billing.entity.PaymentReceiptEvent;
import com.businessflow.billing.repository.InvoiceRepository;
import com.businessflow.billing.repository.PaymentReceiptEventRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Service
public class InvoiceReportService {
    private static final ZoneId CHILE = ZoneId.of("America/Santiago");
    private static final int PAGE_SIZE = 100;
    // Bound worst-case materialization while due_date is a legacy string.
    private static final int MAX_ROWS = 20000;
    private static final List<String> STATES = List.of("Pagada", "Pendiente", "Vencida", "Sin vencimiento válido");
    private final InvoiceRepository invoices;
    private final PaymentReceiptEventRepository payments;

    public InvoiceReportService(InvoiceRepository invoices, PaymentReceiptEventRepository payments) {
        this.invoices = invoices;
        this.payments = payments;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(LocalDate from, LocalDate to, Long customerId, String basis, String status, int page) {
        if (from == null || to == null || from.isAfter(to) || from.getYear() < 1900 || to.getYear() > 2100
                || ChronoUnit.DAYS.between(from, to) > 365 || customerId == null || customerId < 0
                || !Set.of("Emision", "Pago").contains(basis)
                || (!"Todos".equals(status) && !STATES.contains(status))
                || ("Pago".equals(basis) && !Set.of("Todos", "Pagada").contains(status))
                || page < 0 || page > 100000) {
            throw new IllegalArgumentException("Selecciona un intervalo de hasta 366 días y filtros válidos.");
        }
        Instant start = from.atStartOfDay(CHILE).toInstant();
        Instant until = to.plusDays(1).atStartOfDay(CHILE).toInstant();
        LocalDate today = CollectionsCalendar.day(Instant.now());
        var limit = PageRequest.of(0, MAX_ROWS + 1);
        List<Row> rows;
        long undated;
        if ("Pago".equals(basis)) {
            var candidates = payments.reportPaid(start, until, customerId, limit);
            checkLimit(candidates.size());
            rows = candidates.stream().map(Row::paid).toList();
            undated = invoices.countUndatedPaid(customerId);
        } else {
            var candidates = invoices.reportIssued(LocalDateTime.ofInstant(start, ZoneOffset.UTC),
                    LocalDateTime.ofInstant(until, ZoneOffset.UTC), customerId, limit);
            checkLimit(candidates.size());
            rows = candidates.stream().map(i -> Row.issued(i, today))
                    .filter(r -> "Todos".equals(status) || status.equals(r.collectionStatus())).toList();
            undated = invoices.countUndatedIssued(customerId);
        }
        Map<String, Totals> byStatus = new LinkedHashMap<>();
        STATES.forEach(state -> byStatus.put(state, new Totals(0, BigDecimal.ZERO, 0)));
        Totals total = new Totals(0, BigDecimal.ZERO, 0);
        for (Row row : rows) {
            total = total.add(row);
            byStatus.compute(row.collectionStatus(), (key, previous) -> previous.add(row));
        }
        int offset = Math.min(page * PAGE_SIZE, rows.size());
        return new Report(from.toString(), to.toString(), today.toString(), customerId, basis, status, total,
                byStatus, undated, page, PAGE_SIZE, rows.size(),
                rows.subList(offset, Math.min(offset + PAGE_SIZE, rows.size())));
    }

    private static void checkLimit(int size) {
        if (size > MAX_ROWS) throw new IllegalArgumentException("Más de 20.000 documentos en el intervalo. Acota fechas o cliente.");
    }

    private static BigDecimal validAmount(Double value) {
        return value != null && Double.isFinite(value) && value > 0 ? BigDecimal.valueOf(value) : null;
    }

    public record Row(Long invoiceId, String number, Long customerId, String customerName, String date,
                      String dueDate, String collectionStatus, BigDecimal amount, Long saleOrderId) {
        @JsonProperty("amountExact")
        public String amountExact() { return amount == null ? null : amount.stripTrailingZeros().toPlainString(); }

        static Row issued(InvoiceEntity i, LocalDate today) {
            return new Row(i.getId(), i.getNumber(), i.getCustomerId(), i.getCustomerName(),
                    i.getIssuedAt().toInstant(ZoneOffset.UTC).toString(), i.getDueDate(),
                    CollectionsCalendar.status(i.getPaymentStatus(), i.getDueDate(), today),
                    validAmount(i.getTotal()), i.getSaleOrderId());
        }
        static Row paid(PaymentReceiptEvent e) {
            return new Row(e.getInvoiceId(), e.getInvoiceNumber(), e.getCustomerId(), e.getCustomerName(),
                    e.getConfirmedAt().toString(), null, "Pagada", validAmount(e.getTotal()), null);
        }
    }

    public record Totals(long count, BigDecimal knownAmount, long invalidAmountCount) {
        @JsonProperty("knownAmountExact")
        public String knownAmountExact() { return knownAmount.stripTrailingZeros().toPlainString(); }

        Totals add(Row row) {
            return new Totals(count + 1, knownAmount.add(row.amount() == null ? BigDecimal.ZERO : row.amount()),
                    invalidAmountCount + (row.amount() == null ? 1 : 0));
        }
    }

    public record Report(String from, String to, String asOf, Long customerId, String basis, String status,
                         Totals total, Map<String, Totals> byStatus, long undatedCount,
                         int page, int pageSize, long totalRows, List<Row> rows) {}
}
