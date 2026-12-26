package com.businessflow.service;

import org.springframework.beans.factory.annotation.Value;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.Duration;

@Component
public class RegisteredCustomerLookup {
    private final RestTemplate http;
    private final String url;

    public RegisteredCustomerLookup(RestTemplateBuilder builder,
            @Value("${businessflow.customer-service-url:http://customer-service:8082}") String url) {
        this.http = builder.setConnectTimeout(Duration.ofSeconds(2)).setReadTimeout(Duration.ofSeconds(3)).build();
        this.url = url;
    }

    public Buyer resolve(BigDecimal requestedId, String prospectName) {
        if (requestedId == null) {
            // Existing API keeps the prospect/name-only contract. Never infer a customer ID from text.
            return new Buyer(null, MasterDataValidation.required(prospectName, "Cliente sin vincular"));
        }
        long id;
        try { id = requestedId.longValueExact(); }
        catch (ArithmeticException error) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID de cliente inválido."); }
        if (id <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID de cliente inválido.");
        return require(id);
    }

    public Buyer require(Long id) {
        try {
            Buyer customer = http.getForObject(url + "/api/customers/{id}", Buyer.class, id);
            if (customer == null || !id.equals(customer.id()) || customer.name() == null
                    || customer.name().isBlank() || customer.name().length() > 255 || customer.active() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Respuesta de Cliente no válida.");
            }
            if (!Boolean.TRUE.equals(customer.active())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "El cliente está archivado; reactívalo antes de crear una operación.");
            }
            return customer;
        } catch (HttpClientErrorException.NotFound error) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cliente registrado no encontrado.");
        } catch (ResourceAccessException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se pudo consultar el cliente registrado.");
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "No se pudo verificar el cliente registrado.");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Buyer(Long id, String name, Boolean active) {
        public Buyer(Long id, String name) { this(id, name, true); }
    }
}
