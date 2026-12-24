package com.businessflow.controller;

import com.businessflow.repository.SalesOrderRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class SalesInvoiceSourceController {
    private final SalesOrderRepository orders;

    public SalesInvoiceSourceController(SalesOrderRepository orders) {
        this.orders = orders;
    }

    // Only Billing uses this private route; the Gateway only routes /api/sales-orders/**.
    @GetMapping("/internal/sales-orders/{id}/billing-eligibility")
    public Source source(@PathVariable Long id) {
        var order = orders.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la orden."));
        return eligible(order);
    }

    // The same row lock as cancel makes claim-or-cancel indivisible in Sales' MySQL.
    @PostMapping("/internal/sales-orders/{id}/billing-reservation")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Source reserve(@PathVariable Long id, @RequestBody ReservationRequest request) {
        long customerId;
        try {
            customerId = request.customerId() == null ? 0 : request.customerId().longValueExact();
        } catch (ArithmeticException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Se requiere un cliente registrado.");
        }
        if (customerId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Se requiere un cliente registrado.");
        }
        var order = orders.lockById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la orden."));
        Source source = eligible(order);
        if (order.getCustomerId() != null && !order.getCustomerId().equals(customerId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La factura debe pertenecer al cliente registrado de la venta.");
        }
        if (order.getInvoiceReservedCustomerId() == null) {
            order.reserveInvoiceCustomer(customerId, LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS));
        } else if (!order.getInvoiceReservedCustomerId().equals(customerId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La emisión está reservada para otro cliente.");
        }
        return source;
    }

    private static Source eligible(com.businessflow.entity.SalesOrderEntity order) {
        if (!"Confirmada".equals(order.getStatus()) || !order.isInventoryApplied()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Solo se puede facturar una venta confirmada con movimiento de stock registrado.");
        }
        BigDecimal total = order.getTotal();
        double billingTotal = total == null ? 0 : total.doubleValue();
        if (total == null || total.signum() <= 0 || !Double.isFinite(billingTotal)
                || BigDecimal.valueOf(billingTotal).compareTo(total) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El monto confirmado no es facturable sin pérdida.");
        }
        return new Source(order.getId(), order.getStatus(), order.isInventoryApplied(), total, order.getCustomerId());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> reject(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    public record ReservationRequest(BigDecimal customerId) { }

    public record Source(Long id, String status, boolean inventoryApplied, BigDecimal total, Long customerId) { }
}
