package com.businessflow.receipt.integration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.net.SocketTimeoutException;
import java.net.HttpURLConnection;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeoutException;

@Component
public class BillingIntegrationClient {

    private final RestTemplate restTemplate;
    private final String billingServiceUrl;
    private final String internalToken;

    @Autowired
    public BillingIntegrationClient(RestTemplateBuilder builder,
                                    @Value("${receipt.billing-service-url:http://billing-service:8084}") String billingServiceUrl,
                                    @Value("${receipt.billing-source-token:}") String internalToken) {
        this(builder
                .requestFactory(() -> new SimpleClientHttpRequestFactory() {
                    @Override
                    protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                        super.prepareConnection(connection, method);
                        // Do not forward the dedicated token across a redirect.
                        connection.setInstanceFollowRedirects(false);
                    }
                })
                .setConnectTimeout(Duration.ofSeconds(2))
                .setReadTimeout(Duration.ofSeconds(3))
                .build(), billingServiceUrl, internalToken);
    }

    BillingIntegrationClient(RestTemplate restTemplate, String billingServiceUrl, String internalToken) {
        this.restTemplate = restTemplate;
        this.billingServiceUrl = billingServiceUrl.replaceAll("/+$", "");
        this.internalToken = internalToken;
    }

    public ReceiptSource requireReceiptSource(String invoiceId) {
        return requireSource(invoiceId, "/receipt-source");
    }

    public ReceiptSource requirePaymentEventSource(String invoiceId) {
        return requireSource(invoiceId, "/payment-event-source");
    }

    private ReceiptSource requireSource(String invoiceId, String action) {
        if (invoiceId == null || invoiceId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El ID de la factura es obligatorio");
        }

        final long numericInvoiceId;
        try {
            numericInvoiceId = Long.parseLong(invoiceId.trim());
            if (numericInvoiceId <= 0) throw new NumberFormatException("Non-positive id");
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El ID de la factura debe ser numérico");
        }

        if (internalToken == null || !internalToken.matches("[A-Za-z0-9_-]{32,128}")) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Consulta interna de pago no configurada");
        }

        try {
            var headers = new HttpHeaders();
            headers.set("X-BusinessFlow-Receipt-Token", internalToken);
            ResponseEntity<ReceiptSource> response = restTemplate.exchange(
                    billingServiceUrl + "/internal/invoices/" + numericInvoiceId + action,
                    HttpMethod.GET, new HttpEntity<Void>(headers), ReceiptSource.class
            );
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Respuesta de pago no exitosa.");
            }
            var source = response.getBody();
            if (source == null || source.invoiceId() == null || source.invoiceId() != numericInvoiceId
                    || source.customerId() == null || source.customerId() <= 0
                    || source.invoiceNumber() == null || source.invoiceNumber().isBlank()
                    || source.customerName() == null || source.customerName().isBlank()
                    || !ReceiptMoney.isValid(source.total())
                    || !"CLP".equals(source.currency()) || source.confirmedAt() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Respuesta de pago incompleta o inválida.");
            }
            return source;
        } catch (HttpClientErrorException.NotFound ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Factura no encontrada", ex);
        } catch (HttpClientErrorException.Conflict ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La factura no tiene un pago verificable.", ex);
        } catch (ResourceAccessException ex) {
            HttpStatus status = isTimeout(ex) ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.SERVICE_UNAVAILABLE;
            throw new ResponseStatusException(status, "Billing service is unavailable", ex);
        } catch (HttpStatusCodeException ex) {
            HttpStatus status = ex.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE
                    ? HttpStatus.SERVICE_UNAVAILABLE
                    : HttpStatus.BAD_GATEWAY;
            throw new ResponseStatusException(status, "Billing service returned an error", ex);
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Billing service returned an invalid response", ex);
        }
    }

    public record ReceiptSource(Long invoiceId, String invoiceNumber, Long customerId,
                                String customerName, BigDecimal total, String currency, Instant confirmedAt) { }

    private boolean isTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException
                    || cause instanceof HttpTimeoutException
                    || cause instanceof TimeoutException) {
                return true;
            }
        }
        return false;
    }
}
