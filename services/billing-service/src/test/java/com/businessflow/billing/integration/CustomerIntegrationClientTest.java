package com.businessflow.billing.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class CustomerIntegrationClientTest {

    @Test
    void mapsOnlyDownstreamNotFoundToCustomerNotFound() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        server.expect(requestTo("http://customer-service/api/customers/7"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        CustomerIntegrationClient client = new CustomerIntegrationClient(restTemplate, "http://customer-service");

        assertThrows(CustomerNotFoundException.class, () -> client.findById(7L));
        server.verify();
    }

    @Test
    void mapsDownstreamServerFailureToBadGateway() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
        server.expect(requestTo("http://customer-service/api/customers/7"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        CustomerIntegrationClient client = new CustomerIntegrationClient(restTemplate, "http://customer-service");

        CustomerServiceException exception = assertThrows(
                CustomerServiceException.class,
                () -> client.findById(7L)
        );
        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatus());
        server.verify();
    }

    @Test
    void mapsConnectionFailureToServiceUnavailable() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.getForObject(anyString(), eq(CustomerIntegrationClient.Customer.class)))
                .thenThrow(new ResourceAccessException("connection failed"));
        CustomerIntegrationClient client = new CustomerIntegrationClient(restTemplate, "http://customer-service");

        CustomerServiceException exception = assertThrows(
                CustomerServiceException.class,
                () -> client.findById(7L)
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatus());
    }

    @Test
    void mapsSocketTimeoutToGatewayTimeout() {
        RestTemplate restTemplate = mock(RestTemplate.class);
        when(restTemplate.getForObject(anyString(), eq(CustomerIntegrationClient.Customer.class)))
                .thenThrow(new ResourceAccessException("request timed out", new SocketTimeoutException()));
        CustomerIntegrationClient client = new CustomerIntegrationClient(restTemplate, "http://customer-service");

        CustomerServiceException exception = assertThrows(
                CustomerServiceException.class,
                () -> client.findById(7L)
        );
        assertEquals(HttpStatus.GATEWAY_TIMEOUT, exception.getStatus());
    }
}
