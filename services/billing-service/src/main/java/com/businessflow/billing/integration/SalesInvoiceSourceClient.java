package com.businessflow.billing.integration;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@Component
public class SalesInvoiceSourceClient {
    private final RestTemplate http;
    private final String salesUrl;

    public SalesInvoiceSourceClient(RestTemplateBuilder builder,
                                    @Value("${billing.sales-service-url:http://backend:8085}") String salesUrl) {
        this.http = builder.setConnectTimeout(Duration.ofSeconds(2)).setReadTimeout(Duration.ofSeconds(3)).build();
        this.salesUrl = salesUrl;
    }

    public Source requireConfirmed(Long id, String authorization) {
        return request(id, authorization, HttpMethod.GET, "/billing-eligibility", null);
    }

    public Source reserveForInvoice(Long id, Long customerId, String authorization) {
        return request(id, authorization, HttpMethod.POST, "/billing-reservation", Map.of("customerId", customerId));
    }

    private Source request(Long id, String authorization, HttpMethod method, String action, Map<String, Long> body) {
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new SourceRejected(HttpStatus.UNAUTHORIZED, "Se requiere una sesión de administrador.");
        }
        var headers = new HttpHeaders();
        // Forward the current identity to the backend so its own admin authorization is enforced.
        headers.set(HttpHeaders.AUTHORIZATION, authorization);
        if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            var source = http.exchange(salesUrl + "/internal/sales-orders/{id}" + action,
                    method, new HttpEntity<>(body, headers), Source.class, id).getBody();
            if (source == null || !id.equals(source.id()) || !"Confirmada".equals(source.status())
                    || !source.inventoryApplied() || source.total() == null || source.total().signum() <= 0) {
                throw new SourceRejected(HttpStatus.BAD_GATEWAY, "Ventas devolvió un origen de factura no válido.");
            }
            return source;
        } catch (HttpStatusCodeException e) {
            throw switch (e.getStatusCode().value()) {
                case 401 -> new SourceRejected(HttpStatus.UNAUTHORIZED, "Se requiere una sesión de administrador.");
                case 403 -> new SourceRejected(HttpStatus.FORBIDDEN, "Solo un administrador puede facturar una venta.");
                case 404 -> new SourceRejected(HttpStatus.NOT_FOUND, "No se encontró la orden.");
                case 409 -> new SourceRejected(HttpStatus.CONFLICT, "No se puede facturar una venta anulada, sin stock confirmado o reservada a otro cliente.");
                default -> new SourceRejected(HttpStatus.BAD_GATEWAY, "No se pudo verificar la venta en su servicio de origen.");
            };
        } catch (ResourceAccessException e) {
            throw new SourceRejected(HttpStatus.SERVICE_UNAVAILABLE, "Ventas no está disponible para verificar la orden.");
        } catch (RestClientException e) {
            throw new SourceRejected(HttpStatus.BAD_GATEWAY, "Ventas devolvió una respuesta no válida.");
        }
    }

    public record Source(Long id, String status, boolean inventoryApplied, BigDecimal total, Long customerId) {
        public Source(Long id, String status, boolean inventoryApplied, BigDecimal total) {
            this(id, status, inventoryApplied, total, null);
        }
    }

    public static final class SourceRejected extends RuntimeException {
        private final HttpStatus status;

        public SourceRejected(HttpStatus status, String message) {
            super(message);
            this.status = status;
        }

        public HttpStatus status() { return status; }
    }
}
