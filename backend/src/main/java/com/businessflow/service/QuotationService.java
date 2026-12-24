package com.businessflow.service;

import com.businessflow.dto.QuotationCreateRequest;
import com.businessflow.dto.QuotationResponse;
import com.businessflow.entity.QuotationEntity;
import com.businessflow.entity.SalesOrderEntity;
import com.businessflow.repository.QuotationRepository;
import com.businessflow.repository.ProductRepository;
import com.businessflow.repository.SalesOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class QuotationService {
    private final QuotationRepository quotations;
    private final ProductRepository products;
    private final SalesOrderRepository orders;
    private final RegisteredCustomerLookup customers;

    public QuotationService(QuotationRepository quotations, ProductRepository products, SalesOrderRepository orders,
                            RegisteredCustomerLookup customers) {
        this.quotations = quotations;
        this.products = products;
        this.orders = orders;
        this.customers = customers;
    }

    @Transactional(readOnly = true)
    public List<QuotationResponse> listQuotations() {
        var rows = quotations.findAll();
        if (rows.isEmpty()) return List.of();
        Map<Long, Long> links = orders.findByQuotationIdIn(rows.stream().map(QuotationEntity::getId).toList())
                .stream().collect(Collectors.toMap(SalesOrderEntity::getQuotationId, SalesOrderEntity::getId));
        return rows.stream().map(q -> toResponse(q, links.get(q.getId()))).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public QuotationResponse createQuotation(QuotationCreateRequest request) {
        if (request == null) throw badRequest("Cotización requerida.");
        var buyer = customers.resolve(request.customerId(), request.customerName());
        long productId;
        int quantity;
        try {
            productId = request.productId() == null ? 0 : request.productId().longValueExact();
            quantity = request.quantity() == null ? 0 : request.quantity().intValueExact();
        } catch (ArithmeticException ex) {
            throw badRequest("El producto y la cantidad deben ser enteros.");
        }
        if (productId <= 0 || quantity <= 0) throw badRequest("Selecciona producto y cantidad positiva.");
        var product = products.lockById(productId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Producto no encontrado."));
        String name = MasterDataValidation.required(product.getName(), "Producto");
        String sku = MasterDataValidation.required(product.getSku(), "SKU");
        if (!sku.equals(product.getSku())) throw badRequest("El SKU del catálogo requiere conciliación.");
        BigDecimal price;
        BigDecimal total;
        try {
            price = BigDecimal.valueOf(MasterDataValidation.price(product.getPrice())).setScale(4, RoundingMode.UNNECESSARY);
            total = price.multiply(BigDecimal.valueOf(quantity));
            if (price.precision() > 19 || total.precision() > 19) throw new ArithmeticException();
        } catch (ArithmeticException ex) {
            throw badRequest("Importe excede la precisión admitida.");
        }
        return toResponse(quotations.save(new QuotationEntity(buyer.id(), buyer.name(), productId, name, sku, quantity, price, total)), null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SalesOrderEntity convertToOrder(Long id) {
        var quote = quotations.lockById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Cotización no encontrada."));
        // Lock quotation first, then product. All concurrent conversions converge on one draft.
        var existing = orders.findByQuotationId(id);
        if (existing.isPresent()) return existing.get();
        if (!verifiedSnapshot(quote)) throw conflict("Cotización histórica sin precio y producto verificables. Crea una nueva.");
        if (quote.getCustomerId() != null) customers.require(quote.getCustomerId());
        var product = products.lockById(quote.getProductId()).orElseThrow(() ->
                conflict("Producto de la cotización no encontrado."));
        if (!quote.getProductSku().equals(product.getSku())) throw conflict("El SKU cambió; crea una nueva cotización.");
        return orders.saveAndFlush(SalesOrderEntity.fromQuotation(id, quote.getCustomerId(), quote.getCustomerName(),
                quote.getProductId(), quote.getProductName(), quote.getProductSku(),
                quote.getQuantity(), quote.getUnitPrice(), quote.getQuotedTotal()));
    }

    private boolean verifiedSnapshot(QuotationEntity q) {
        return q.getProductId() != null && q.getProductId() > 0
                && q.getProductSku() != null && !q.getProductSku().isBlank()
                && q.getQuantity() != null && q.getQuantity() > 0
                && q.getUnitPrice() != null && q.getUnitPrice().signum() >= 0
                && q.getQuotedTotal() != null
                && q.getQuotedTotal().compareTo(q.getUnitPrice().multiply(BigDecimal.valueOf(q.getQuantity()))) == 0
                && q.getCustomerName() != null && !q.getCustomerName().isBlank()
                && q.getProductName() != null && !q.getProductName().isBlank();
    }

    private QuotationResponse toResponse(QuotationEntity q, Long saleId) {
        BigDecimal total = q.getQuotedTotal() != null ? q.getQuotedTotal()
                : q.getTotal() != null && Double.isFinite(q.getTotal()) ? BigDecimal.valueOf(q.getTotal()) : null;
        return new QuotationResponse(q.getId(), q.getCustomerName(), q.getProductName(), q.getQuantity(), total,
                q.getProductId(), q.getProductSku(), q.getUnitPrice(), saleId, saleId == null && verifiedSnapshot(q), q.getCustomerId());
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
