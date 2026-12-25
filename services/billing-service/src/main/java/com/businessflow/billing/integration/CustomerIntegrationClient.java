package com.businessflow.billing.integration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;

@Component
public class CustomerIntegrationClient {

    private final RestTemplate restTemplate;
    private final String customerServiceUrl;

    @Autowired
    public CustomerIntegrationClient(
            RestTemplateBuilder builder,
            @Value("${billing.customer-service-url}") String customerServiceUrl) {
        this(builder
                .setConnectTimeout(Duration.ofSeconds(2))
                .setReadTimeout(Duration.ofSeconds(3))
                .build(), customerServiceUrl);
    }

    CustomerIntegrationClient(RestTemplate restTemplate, String customerServiceUrl) {
        this.restTemplate = restTemplate;
        this.customerServiceUrl = customerServiceUrl;
    }

    public Customer findById(Long customerId) {
        try {
            Customer customer = restTemplate.getForObject(
                    customerServiceUrl + "/api/customers/" + customerId,
                    Customer.class
            );
            if (customer == null || customer.id() == null || !customerId.equals(customer.id())
                    || customer.name() == null || customer.name().isBlank() || customer.active() == null) {
                throw new CustomerServiceException(
                        HttpStatus.BAD_GATEWAY,
                        "Customer service returned an invalid customer response"
                );
            }
            return customer;
        } catch (HttpClientErrorException.NotFound ex) {
            throw new CustomerNotFoundException(customerId);
        } catch (ResourceAccessException ex) {
            if (isTimeout(ex)) {
                throw new CustomerServiceException(
                        HttpStatus.GATEWAY_TIMEOUT,
                        "Customer service request timed out"
                );
            }
            throw new CustomerServiceException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Customer service is unavailable"
            );
        } catch (HttpStatusCodeException ex) {
            HttpStatus status = ex.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE
                    ? HttpStatus.SERVICE_UNAVAILABLE
                    : HttpStatus.BAD_GATEWAY;
            throw new CustomerServiceException(status, "Customer service returned an error");
        } catch (RestClientException ex) {
            throw new CustomerServiceException(
                    HttpStatus.BAD_GATEWAY,
                    "Customer service returned an invalid response"
            );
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

    public record Customer(Long id, String name, String rut, String email, Boolean active) {
        public Customer(Long id, String name, String rut, String email) {
            this(id, name, rut, email, true);
        }
    }
}
