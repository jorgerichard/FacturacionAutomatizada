package com.businessflow.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.businessflow.entity.SalesOrderEntity;
import com.businessflow.repository.SalesOrderRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

@Service
public class SalesReportService {
    private static final ZoneId CHILE = ZoneId.of("America/Santiago");
    private static final int PAGE_SIZE = 100;
    private final SalesOrderRepository orders;

    public SalesReportService(SalesOrderRepository orders) { this.orders = orders; }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(LocalDate start, LocalDate end, Long customerId, String status, int page) {
        if (start == null || end == null || start.isAfter(end) || start.getYear() < 1900 || end.getYear() > 2100
                || ChronoUnit.DAYS.between(start, end) > 365 || customerId == null || customerId < 0
                || !Set.of("Todos", "Confirmada", "Anulada").contains(status) || page < 0 || page > 100000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selecciona un intervalo de hasta 366 días y filtros válidos.");
        }
        LocalDateTime from = LocalDateTime.ofInstant(start.atStartOfDay(CHILE).toInstant(), ZoneOffset.UTC);
        LocalDateTime until = LocalDateTime.ofInstant(end.plusDays(1).atStartOfDay(CHILE).toInstant(), ZoneOffset.UTC);
        long confirmed = 0, cancelled = 0;
        BigDecimal confirmedTotal = BigDecimal.ZERO, cancelledTotal = BigDecimal.ZERO;
        if (!"Anulada".equals(status)) {
            confirmed = orders.reportCount(from, until, customerId, "Confirmada");
            confirmedTotal = zero(orders.reportTotal(from, until, customerId, "Confirmada"));
        }
        if (!"Confirmada".equals(status)) {
            cancelled = orders.reportCount(from, until, customerId, "Anulada");
            cancelledTotal = zero(orders.reportTotal(from, until, customerId, "Anulada"));
        }
        long undated = orders.reportUndated(customerId, status);
        var rows = orders.reportRows(from, until, customerId, status, PageRequest.of(page, PAGE_SIZE))
                .stream().map(Row::from).toList();
        return new Report(start.toString(), end.toString(), customerId, status, confirmed, confirmedTotal,
                cancelled, cancelledTotal, undated, page, PAGE_SIZE, confirmed + cancelled, rows);
    }

    private static BigDecimal zero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }

    public record Row(Long id, Long customerId, String customerName, String productName, String sku,
                      int quantity, BigDecimal total, String status, String confirmedAt, Long quotationId) {
        @JsonProperty("totalExact") public String totalExact() { return total == null ? null : total.stripTrailingZeros().toPlainString(); }
        static Row from(SalesOrderEntity sale) {
            return new Row(sale.getId(), sale.getCustomerId(), sale.getCustomerName(), sale.getProductName(),
                    sale.getProductSku(), sale.getQuantity(), sale.getTotal(), sale.getStatus(),
                    sale.getConfirmedAt().toInstant(ZoneOffset.UTC).toString(), sale.getQuotationId());
        }
    }

    public record Report(String from, String to, Long customerId, String status,
                         long confirmedCount, BigDecimal confirmedTotal,
                         long cancelledCount, BigDecimal cancelledTotal,
                         long undatedCount, int page, int pageSize, long totalRows, List<Row> rows) {
        @JsonProperty("confirmedTotalExact") public String confirmedTotalExact() { return confirmedTotal.stripTrailingZeros().toPlainString(); }
        @JsonProperty("cancelledTotalExact") public String cancelledTotalExact() { return cancelledTotal.stripTrailingZeros().toPlainString(); }
    }
}
