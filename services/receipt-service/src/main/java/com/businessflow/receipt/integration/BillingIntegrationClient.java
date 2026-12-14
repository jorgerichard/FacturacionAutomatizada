package com.businessflow.receipt.integration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeoutException;

@Component
public class BillingIntegrationClient {

    private final RestTemplate restTemplate;
    private final String billingServiceUrl;

    @Autowired
    public BillingIntegrationClient(RestTemplateBuilder builder,
                                    @Value("${receipt.billing-service-url:http://billing-service:8084}") String billingServiceUrl) {
        this(builder
                .setConnectTimeout(Duration.ofSeconds(2))
                .setReadTimeout(Duration.ofSeconds(3))
                .build(), billingServiceUrl);
    }

    BillingIntegrationClient(RestTemplate restTemplate, String billingServiceUrl) {
        this.restTemplate = restTemplate;
        this.billingServiceUrl = billingServiceUrl;
    }

    @SuppressWarnings("rawtypes")
    public boolean validateInvoice(String invoiceId) {
        if (invoiceId == null || invoiceId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El ID de la factura es obligatorio");
        }

        final long numericInvoiceId;
        try {
            numericInvoiceId = Long.parseLong(invoiceId);
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El ID de la factura debe ser numérico");
        }

        try {
            ResponseEntity<Map> response = restTemplate.getForEntity(
                    billingServiceUrl + "/api/invoices/" + numericInvoiceId,
                    Map.class
            );
            return response.getStatusCode().is2xxSuccessful();
        } catch (HttpClientErrorException.NotFound ex) {
            return false;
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
