package com.businessflow.bff.document;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BusinessDocumentHttpTest {
    private static final AtomicInteger gatewayRequests = new AtomicInteger();
    private static final HttpServer gateway = createGateway();

    @Autowired
    TestRestTemplate http;

    @DynamicPropertySource
    static void configuracion(DynamicPropertyRegistry properties) {
        properties.add("businessflow.gateway-url", () -> "http://127.0.0.1:" + gateway.getAddress().getPort());
    }

    @AfterAll
    static void closeGateway() {
        gateway.stop(0);
    }

    @Test
    void downloadsPrivateInvoiceWithAccentsAmountAndPendingStatus() throws IOException {
        var response = get("/api/invoices/42/pdf", "allowed");
        assertPdf(response, "factura-FAC-00042.pdf", "Factura interna", "FAC-00042",
                "Inés Muñoz", "24.000", "Pendiente", "17/12/2026");
    }

    @Test
    void downloadsReceiptUsingRegisteredCurrencyAndLocalDateWithoutCallingItATaxDocument() throws IOException {
        var response = get("/api/receipts/receipt-43/pdf", "allowed");
        assertPdf(response, "boleta-receipt-43.pdf", "Comprobante interno de boleta",
                "receipt-43", "17/12/2026 09:00", "1.234,50 PEN", "Validado");
    }

    @Test
    void rejectsUnauthenticatedAndPreservesGatewayStatusWithoutPdf() {
        int before = gatewayRequests.get();
        var anonymous = http.getForEntity("/api/invoices/42/pdf", byte[].class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(gatewayRequests.get()).isEqualTo(before);
        assertNoPdf(get("/api/invoices/42/pdf", "expired"), HttpStatus.UNAUTHORIZED);
        assertNoPdf(get("/api/receipts/receipt-43/pdf", "forbidden"), HttpStatus.FORBIDDEN);
        assertNoPdf(get("/api/receipts/unknown/pdf", "allowed"), HttpStatus.NOT_FOUND);
        assertNoPdf(get("/api/invoices/999/pdf", "allowed"), HttpStatus.BAD_GATEWAY);
    }

    private ResponseEntity<byte[]> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
    }

    private void assertPdf(ResponseEntity<byte[]> response, String filename, String... bodyText) throws IOException {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(response.getHeaders().getContentDisposition().getType()).isEqualTo("attachment");
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo(filename);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        try (var pdf = Loader.loadPDF(response.getBody())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(1);
            assertThat(new PDFTextStripper().getText(pdf)).contains(bodyText).contains("No válido como DTE del SII");
        }
    }

    private void assertNoPdf(ResponseEntity<byte[]> response, HttpStatus status) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isNull();
        assertThat(response.getBody()).isNull();
    }

    private static HttpServer createGateway() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/", BusinessDocumentHttpTest::respond);
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void respond(HttpExchange request) throws IOException {
        gatewayRequests.incrementAndGet();
        try (request) {
            String token = request.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer allowed".equals(token)) {
                request.sendResponseHeaders("Bearer forbidden".equals(token) ? 403 : 401, -1);
                return;
            }
            String data = switch (request.getRequestURI().getPath()) {
                case "/api/invoices/42" -> """
                    {"id":42,"number":"FAC-00042","customerName":"Inés Muñoz","total":24000,
                    "paymentStatus":"Pendiente","dueDate":"17/12/2026"}
                    """;
                case "/api/receipts/receipt-43" -> """
                    {"id":"receipt-43","invoiceId":"42","customerId":"7","amount":1234.50,
                    "createdAt":"2026-12-17T12:00:00Z","currency":"PEN","status":"VALIDATED"}
                    """;
                case "/api/invoices/999" -> "{\"id\":42}";
                default -> null;
            };
            if (data == null) {
                request.sendResponseHeaders(404, -1);
                return;
            }
            byte[] response = data.getBytes(StandardCharsets.UTF_8);
            request.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            request.sendResponseHeaders(200, response.length);
            request.getResponseBody().write(response);
        }
    }
}
