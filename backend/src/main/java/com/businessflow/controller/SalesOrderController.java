package com.businessflow.controller;

import com.businessflow.entity.SalesOrderEntity;
import com.businessflow.repository.ProductRepository;
import com.businessflow.repository.SalesOrderRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/sales-orders")
public class SalesOrderController {
    private static final Set<String> STATES = Set.of("Borrador", "Confirmada", "Despachada", "Entregada");
    private final SalesOrderRepository orders;
    private final ProductRepository products;

    public SalesOrderController(SalesOrderRepository orders, ProductRepository products) {
        this.orders = orders;
        this.products = products;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Order> list() {
        return orders.findAll(Sort.by(Sort.Direction.DESC, "id")).stream().map(Order::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Order create(@RequestBody Create request) {
        String customer = request.customerName() == null ? "" : request.customerName().trim();
        if (customer.isBlank() || customer.length() > 255) {
            throw badRequest("Ingresa un cliente de hasta 255 caracteres.");
        }
        if (request.status() == null || !STATES.contains(request.status())) {
            throw badRequest("Estado de orden no válido.");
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
        var product = products.findById(productId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró el producto."));
        Double catalogPrice = product.getPrice();
        if (catalogPrice == null || !Double.isFinite(catalogPrice) || catalogPrice < 0
                || product.getName() == null || product.getName().isBlank()
                || product.getSku() == null || product.getSku().isBlank()) {
            throw badRequest("El producto no tiene datos válidos para registrar la orden.");
        }
        BigDecimal unitPrice;
        BigDecimal total;
        try {
            unitPrice = BigDecimal.valueOf(catalogPrice).setScale(4, RoundingMode.UNNECESSARY);
            total = unitPrice.multiply(BigDecimal.valueOf(quantity));
            if (unitPrice.precision() > 19 || total.precision() > 19) throw new ArithmeticException();
        } catch (ArithmeticException ex) {
            throw badRequest("El importe excede la precisión admitida para registrar la orden.");
        }
        return Order.from(orders.save(new SalesOrderEntity(customer, productId, product.getName(),
                product.getSku(), quantity, unitPrice, total, request.status())));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejectOrder(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    public record Create(String customerName, BigDecimal productId, BigDecimal quantity, String status) { }
    public record Order(Long id, String customer, Long productId, String product, String sku,
                        int quantity, BigDecimal unitPrice, BigDecimal total, String status) {
        static Order from(SalesOrderEntity e) {
            return new Order(e.getId(), e.getCustomerName(), e.getProductId(), e.getProductName(),
                    e.getProductSku(), e.getQuantity(), e.getUnitPrice(), e.getTotal(), e.getStatus());
        }
    }
}
