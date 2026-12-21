package com.businessflow.controller;

import com.businessflow.repository.SalesOrderRepository;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class SalesInvoiceSourceController {
    private final SalesOrderRepository orders;

    public SalesInvoiceSourceController(SalesOrderRepository orders) {
        this.orders = orders;
    }

    // Only Billing uses this private route; the Gateway only routes /api/sales-orders/**.
    @GetMapping("/internal/sales-orders/{id}/invoice-source")
    public Source source(@PathVariable Long id) {
        var order = orders.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la orden."));
        if (!"Confirmada".equals(order.getStatus()) || !order.isInventoryApplied()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Solo se puede facturar una venta confirmada con movimiento de stock registrado.");
        }
        return new Source(order.getId(), order.getStatus(), order.isInventoryApplied(), order.getTotal());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> reject(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    public record Source(Long id, String status, boolean inventoryApplied, BigDecimal total) { }
}
