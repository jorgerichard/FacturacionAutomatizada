package com.businessflow.bff.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api")
public class BffController {

    public record InvoiceAmountRequest(Long customerId, BigDecimal total) { }
    public record ReceiptRecoveryRequest(String invoiceId, String customerId, BigDecimal amount, String currency) { }

    private final WebClient webClient = WebClient.builder().build();

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("service", "bff-service", "status", "UP");
    }

    @PostMapping("/auth/login")
    public Mono<ResponseEntity<Object>> login(@RequestBody Map<String, Object> body) {
        return webClient.post()
                .uri("http://auth-service:8081/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/auth/me")
    public Mono<ResponseEntity<Object>> me(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://auth-service:8081/api/auth/me")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/customers")
    public Mono<ResponseEntity<Object>> customers(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/customers")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/customers")
    public Mono<ResponseEntity<Object>> createCustomer(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                       @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/customers")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PutMapping("/customers/{id}")
    public Mono<ResponseEntity<Object>> updateCustomer(@PathVariable Long id,
                                                       @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                       @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.put()
                .uri("http://gateway-service:8080/api/customers/" + id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PutMapping("/customers/{id}/active")
    public Mono<ResponseEntity<Object>> setCustomerActive(@PathVariable Long id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) headers.set(HttpHeaders.AUTHORIZATION, authorization);
        return webClient.put()
                .uri("http://gateway-service:8080/api/customers/" + id + "/active")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/products")
    public Mono<ResponseEntity<Object>> products(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/products")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PutMapping("/products/{id}")
    public Mono<ResponseEntity<Object>> updateProduct(@PathVariable Long id,
                                                      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                      @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.put()
                .uri("http://gateway-service:8080/api/products/" + id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/dashboard")
    public Mono<ResponseEntity<Object>> dashboard(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.substring(7).isBlank()) {
            return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).<Object>build());
        }
        return Mono.zip(
                dashboardSource("/customers/count", authorization),
                dashboardSource("/dashboard", authorization),
                dashboardSource("/invoices/pending-count", authorization),
                dashboardSource("/invoices/collections-summary", authorization)
        ).map(values -> {
            var authStatus = List.of(values.getT1(), values.getT2(), values.getT3(), values.getT4()).stream()
                    .map(DashboardSource::authStatus).filter(Objects::nonNull).findFirst();
            if (authStatus.isPresent()) {
                return ResponseEntity.status(authStatus.get()).<Object>build();
            }
            JsonNode summary = values.getT4().body();
            Long undated = readCount(summary, "paidWithoutRegisteredDate");
            BigDecimal collected = undated == null ? null : exactCollected(summary);
            return ResponseEntity.ok((Object) new DashboardSummary(
                    readCount(values.getT1().body(), "count"),
                    readCount(values.getT2().body(), "productsCount"),
                    readCount(values.getT3().body(), "count"), null,
                    collected != null && collected.signum() >= 0 ? collected : null, undated));
        });
    }

    private static BigDecimal exactCollected(JsonNode summary) {
        if (summary == null) return null;
        JsonNode exact = summary.path("collectedThisMonthExact");
        if (!exact.isTextual() || exact.asText().length() > 400
                || !exact.asText().matches("[0-9]+(\\.[0-9]+)?")) return null;
        return new BigDecimal(exact.asText());
    }

    private static Long readCount(JsonNode body, String field) {
        if (body == null) return null;
        JsonNode count = body.path(field);
        return count.isIntegralNumber() && count.canConvertToLong() && count.longValue() >= 0
                ? count.longValue() : null;
    }

    private Mono<DashboardSource> dashboardSource(String path, String authorization) {
        DashboardSource unavailable = new DashboardSource(null, null);
        return webClient.get()
                .uri("http://gateway-service:8080/api" + path)
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .exchangeToMono(response -> {
                    HttpStatusCode status = response.statusCode();
                    if (status.value() == 401 || status.value() == 403) {
                        return response.releaseBody().thenReturn(new DashboardSource(null, status));
                    }
                    if (!status.is2xxSuccessful()) {
                        return response.releaseBody().thenReturn(unavailable);
                    }
                    return response.bodyToMono(JsonNode.class)
                            .map(json -> new DashboardSource(json, null)).defaultIfEmpty(unavailable);
                })
                .timeout(Duration.ofSeconds(3))
                .onErrorReturn(unavailable);
    }

    private record DashboardSource(JsonNode body, HttpStatusCode authStatus) {}

    public record DashboardSummary(Long customersCount, Long productsCount, Long pendingInvoicesCount,
                                   Double monthlySales, BigDecimal collectedThisMonth,
                                   Long paidWithoutRegisteredDate) {
        @JsonProperty("collectedThisMonthExact")
        public String collectedThisMonthExact() {
            return collectedThisMonth == null ? null : collectedThisMonth.stripTrailingZeros().toPlainString();
        }
    }

    @GetMapping("/inventory")
    public Mono<ResponseEntity<Object>> inventory(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/inventory")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/inventory/movements")
    public Mono<ResponseEntity<Object>> registerInventoryMovement(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/inventory/movements")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/sales-orders/report")
    public Mono<ResponseEntity<Object>> salesReport(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam String from, @RequestParam String to,
            @RequestParam(defaultValue = "0") Long customerId,
            @RequestParam(defaultValue = "Todos") String status,
            @RequestParam(defaultValue = "0") int page) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) headers.set(HttpHeaders.AUTHORIZATION, authorization);
        return webClient.get()
                .uri("http://gateway-service:8080/api/sales-orders/report?from={from}&to={to}&customerId={customerId}&status={status}&page={page}",
                        from, to, customerId, status, page)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/sales-orders")
    public Mono<ResponseEntity<Object>> salesOrders(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/sales-orders")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/sales-orders")
    public Mono<ResponseEntity<Object>> createSalesOrder(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/sales-orders")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/sales-orders/{id}/confirm")
    public Mono<ResponseEntity<Object>> confirmSalesOrder(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable Long id) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/sales-orders/{id}/confirm", id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/sales-orders/{id}/cancel")
    public Mono<ResponseEntity<Object>> cancelSalesOrder(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable Long id, @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/sales-orders/{id}/cancel", id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/sales-orders/{id}/cancellation")
    public Mono<ResponseEntity<Object>> salesCancellation(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable Long id) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/sales-orders/{id}/cancellation", id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/quotations")
    public Mono<ResponseEntity<Object>> quotations(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/quotations")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/quotations")
    public Mono<ResponseEntity<Object>> createQuotation(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                        @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/quotations")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/quotations/{id}/convert")
    public Mono<ResponseEntity<Object>> convertQuotation(@PathVariable Long id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) headers.set(HttpHeaders.AUTHORIZATION, authorization);
        return webClient.post()
                .uri("http://gateway-service:8080/api/quotations/{id}/convert", id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/invoices/report")
    public Mono<ResponseEntity<String>> invoiceReport(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam String from, @RequestParam String to,
            @RequestParam(defaultValue = "0") Long customerId,
            @RequestParam(defaultValue = "Emision") String basis,
            @RequestParam(defaultValue = "Todos") String status,
            @RequestParam(defaultValue = "0") int page) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) headers.set(HttpHeaders.AUTHORIZATION, authorization);
        return webClient.get()
                .uri("http://gateway-service:8080/api/invoices/report?from={from}&to={to}&customerId={customerId}&basis={basis}&status={status}&page={page}",
                        from, to, customerId, basis, status, page)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(String.class));
    }

    @GetMapping("/invoices")
    public Mono<ResponseEntity<Object>> invoices(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/invoices")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/invoices/{id}")
    public Mono<ResponseEntity<Object>> invoice(@PathVariable Long id,
                                                @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/invoices/" + id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/invoices/from-sale/{saleId}")
    public Mono<ResponseEntity<Object>> issueInvoiceFromSale(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable Long saleId, @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/invoices/from-sale/{saleId}", saleId)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/invoices")
    public Mono<ResponseEntity<Object>> createInvoice(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                      @RequestBody InvoiceAmountRequest body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/invoices")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @GetMapping("/receipts")
    public Mono<ResponseEntity<Object>> receipts(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.get()
                .uri("http://gateway-service:8080/api/receipts")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PostMapping("/receipts")
    public Mono<ResponseEntity<Object>> createReceipt(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                      @RequestBody ReceiptRecoveryRequest body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.post()
                .uri("http://gateway-service:8080/api/receipts")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PutMapping("/invoices/{id}")
    public Mono<ResponseEntity<Object>> updateInvoice(@PathVariable Long id,
                                                      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                      @RequestBody InvoiceAmountRequest body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.put()
                .uri("http://gateway-service:8080/api/invoices/" + id)
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @PutMapping("/invoices/{id}/payment-status")
    public Mono<ResponseEntity<Object>> updatePaymentStatus(@PathVariable Long id,
                                                            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                                            @RequestBody Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null && !authorization.isBlank()) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return webClient.put()
                .uri("http://gateway-service:8080/api/invoices/" + id + "/payment-status")
                .headers(httpHeaders -> httpHeaders.addAll(headers))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchangeToMono(response -> response.toEntity(Object.class));
    }

    @ExceptionHandler(WebClientResponseException.class)
    public ResponseEntity<Object> handleDownstreamError(WebClientResponseException ex) {
        return ResponseEntity.status(ex.getStatusCode())
                .body(Map.of("error", ex.getResponseBodyAsString()));
    }
}
