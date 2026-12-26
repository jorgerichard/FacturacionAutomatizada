package com.businessflow.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.businessflow.entity.SalesOrderEntity;
import com.businessflow.entity.SalesOrderCancellationEntity;
import com.businessflow.repository.SalesOrderCancellationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import com.businessflow.repository.ProductRepository;
import com.businessflow.repository.SalesOrderRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import com.businessflow.service.InventoryService;
import com.businessflow.service.RegisteredCustomerLookup;
import com.businessflow.salesaudit.SalesAuditOutbox;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/sales-orders")
public class SalesOrderController {
    private final SalesOrderRepository orders;
    private final ProductRepository products;
    private final InventoryService inventory;
    private final SalesAuditOutbox audit;
    private final SalesOrderCancellationRepository cancellations;
    private final RegisteredCustomerLookup customers;

    public SalesOrderController(SalesOrderRepository orders, ProductRepository products, InventoryService inventory,
                                SalesAuditOutbox audit, SalesOrderCancellationRepository cancellations,
                                RegisteredCustomerLookup customers) {
        this.orders = orders;
        this.products = products;
        this.inventory = inventory;
        this.audit = audit;
        this.cancellations = cancellations;
        this.customers = customers;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Order> list() {
        return orders.findAll(Sort.by(Sort.Direction.DESC, "id")).stream().map(Order::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Order create(@RequestBody Create request) {
        if (request == null) throw badRequest("Orden requerida.");
        var buyer = customers.resolve(request.customerId(), request.customerName());
        if (!"Borrador".equals(request.status())) {
            throw badRequest("Las órdenes nuevas se guardan como borrador. Luego confirma explícitamente para descontar stock.");
        }
        long productId;
        int quantity;
        try {
            productId = request.productId() == null ? 0 : request.productId().longValueExact();
            quantity = request.quantity() == null ? 0 : request.quantity().intValueExact();
        } catch (ArithmeticException ex) {
            throw badRequest("El producto y la cantidad deben ser enteros.");
        }
        if (productId <= 0 || quantity <= 0) {
            throw badRequest("Selecciona un producto e ingresa una cantidad mayor que cero.");
        }
        var product = products.lockById(productId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró el producto."));
        BigDecimal catalogPrice = product.getPrice();
        if (catalogPrice == null || catalogPrice.signum() < 0
                || product.getName() == null || product.getName().isBlank()
                || product.getSku() == null || product.getSku().isBlank()) {
            throw badRequest("El producto no tiene datos válidos para registrar la orden.");
        }
        BigDecimal unitPrice;
        BigDecimal total;
        try {
            unitPrice = catalogPrice.setScale(4, RoundingMode.UNNECESSARY);
            total = unitPrice.multiply(BigDecimal.valueOf(quantity));
            if (unitPrice.precision() > 19 || total.precision() > 19) throw new ArithmeticException();
        } catch (ArithmeticException ex) {
            throw badRequest("El importe excede la precisión admitida para registrar la orden.");
        }
        return Order.from(orders.save(SalesOrderEntity.forBuyer(buyer.id(), buyer.name(), productId, product.getName(),
                product.getSku(), quantity, unitPrice, total, request.status())));
    }

    @PostMapping("/{id}/confirm")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Order confirm(@PathVariable Long id) {
        var order = orders.lockById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la orden."));
        if ("Confirmada".equals(order.getStatus()) && order.isInventoryApplied()) {
            return Order.from(order);
        }
        if (!"Borrador".equals(order.getStatus()) || order.isInventoryApplied()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La orden no es un borrador. Las órdenes históricas no descuentan stock retroactivamente.");
        }
        // Never use a draft's historical SKU to debit stock belonging to another product.
        var currentProduct = products.lockById(order.getProductId()).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.CONFLICT, "El producto de esta orden ya no existe."));
        if (!order.getProductSku().equals(currentProduct.getSku())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El SKU del borrador ya no coincide con el producto. Revisa la orden antes de confirmarla.");
        }
        Long stockItemId = inventory.deductForConfirmedSale(order.getProductSku(), order.getQuantity());
        order.markConfirmedWithInventory(stockItemId);
        audit.recordConfirmation(order);
        return Order.from(order);
    }

    @PostMapping("/{id}/cancel")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Cancellation cancel(@PathVariable Long id, @RequestBody CancellationRequest request, Principal principal) {
        var flag = request.confirmed();
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (flag == null || !flag.isBoolean() || !flag.booleanValue() || reason.isBlank() || reason.length() > 255) {
            throw badRequest("Confirma la anulación total e ingresa un motivo de hasta 255 caracteres.");
        }
        String actor = principal == null ? "" : principal.getName();
        if (actor.isBlank() || actor.length() > 255) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No se pudo verificar al administrador.");
        }

        var order = orders.lockById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la orden."));
        var previous = cancellations.findById(id);
        if (previous.isPresent()) {
            if (!reason.equals(previous.get().getReason())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta orden ya tiene una anulación registrada con otro motivo.");
            }
            return Cancellation.from(order, previous.get());
        }
        if (order.getInvoiceReservedCustomerId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La orden está facturada o tiene una emisión reservada. No se puede anular aquí.");
        }

        int restored = 0;
        if ("Confirmada".equals(order.getStatus()) && order.isInventoryApplied()
                && order.isCancellationGuardEnabled() && order.getStockItemId() != null) {
            inventory.restoreFromCancelledSale(order.getProductSku(), order.getStockItemId(), order.getQuantity());
            restored = order.getQuantity();
        } else if (!"Borrador".equals(order.getStatus()) || order.isInventoryApplied()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "No se puede anular una orden histórica sin verificar su stock y facturación.");
        }
        order.markCancelled();
        var saved = cancellations.save(new SalesOrderCancellationEntity(order.getId(), reason, actor,
                LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS), restored > 0 ? order.getProductSku() : null,
                restored > 0 ? order.getStockItemId() : null, restored));
        return Cancellation.from(order, saved);
    }

    @GetMapping("/{id}/cancellation")
    @Transactional(readOnly = true)
    public Cancellation cancellation(@PathVariable Long id) {
        var order = orders.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la orden."));
        var record = cancellations.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "La orden no tiene una anulación registrada."));
        return Cancellation.from(order, record);
    }

    public record CancellationRequest(String reason, JsonNode confirmed) { }

    public record Cancellation(Order order, String reason, String actor, String cancelledAt, int restoredQuantity) {
        static Cancellation from(SalesOrderEntity order, SalesOrderCancellationEntity record) {
            return new Cancellation(Order.from(order), record.getReason(), record.getActor(),
                    record.getCancelledAt().toInstant(ZoneOffset.UTC).toString(), record.getRestoredQuantity());
        }
    }

    @ExceptionHandler(InventoryService.MovementRejected.class)
    public ResponseEntity<Map<String, String>> rejectInventory(InventoryService.MovementRejected error) {
        return ResponseEntity.status(error.status()).body(Map.of("message", error.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejectOrder(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    public record Create(String customerName, BigDecimal productId, BigDecimal quantity, String status, BigDecimal customerId) { }
    public record Order(Long id, String customer, Long productId, String product, String sku,
                        int quantity, BigDecimal unitPrice, BigDecimal total, String status, boolean inventoryApplied, boolean cancellationEligible, boolean invoiceReserved, Long quotationId, Long customerId) {
        @JsonProperty("unitPriceExact") public String unitPriceExact() { return unitPrice == null ? null : unitPrice.stripTrailingZeros().toPlainString(); }
        @JsonProperty("totalExact") public String totalExact() { return total == null ? null : total.stripTrailingZeros().toPlainString(); }
        static Order from(SalesOrderEntity e) {
            return new Order(e.getId(), e.getCustomerName(), e.getProductId(), e.getProductName(),
                    e.getProductSku(), e.getQuantity(), e.getUnitPrice(), e.getTotal(), e.getStatus(), e.isInventoryApplied(),
                    e.getInvoiceReservedCustomerId() == null && (("Borrador".equals(e.getStatus()) && !e.isInventoryApplied())
                            || ("Confirmada".equals(e.getStatus()) && e.isCancellationGuardEnabled()
                            && e.isInventoryApplied() && e.getStockItemId() != null)),
                    e.getInvoiceReservedCustomerId() != null, e.getQuotationId(), e.getCustomerId());
        }
    }
}
