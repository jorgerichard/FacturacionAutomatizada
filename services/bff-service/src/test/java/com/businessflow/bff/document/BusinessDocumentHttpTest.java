package com.businessflow.bff.document;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import com.sun.net.httpserver.HttpExchange;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeMessage;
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
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    void preservesExactAmountsThroughDirectInvoiceAndReceiptDownload() throws IOException {
        String expected = "999.999.999.999.999,9999";
        assertPdf(get("/api/invoices/50/pdf", "allowed"), "factura-FAC-00050.pdf", expected);
        assertPdf(get("/api/invoices/51/pdf", "allowed"), "factura-FAC-00051.pdf", expected);
        assertPdf(get("/api/receipts/exact-amount/pdf", "allowed"), "boleta-exact-amount.pdf", expected);
        assertPdf(get("/api/receipts/legacy-amount/pdf", "allowed"), "boleta-legacy-amount.pdf", expected);
        assertPdf(get("/api/invoices/52/pdf", "allowed"), "factura-FAC-00052.pdf", "Sin registro");
    }

    @Test
    void rejectsConflictingOrMalformedAmountsAndJsonWithoutAnAttachment() {
        for (String path : java.util.List.of(
                "/api/invoices/53/pdf", "/api/invoices/54/pdf", "/api/invoices/55/pdf",
                "/api/receipts/conflict-amount/pdf", "/api/receipts/malformed-amount/pdf",
                "/api/receipts/trailing-json/pdf")) {
            assertNoPdf(get(path, "allowed"), HttpStatus.BAD_GATEWAY);
        }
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

    @Test
    void mailsBothDownloadedPdfsToAnIsolatedLocalSmtpMailbox() throws Exception {
        String testMailbox = "documentos@example.test";
        var sandbox = new GreenMail(new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));
        sandbox.start();
        try {
            sandbox.setUser(testMailbox, testMailbox, "local-only");
            var smtp = new JavaMailSenderImpl();
            smtp.setHost("127.0.0.1");
            smtp.setPort(sandbox.getSmtp().getPort());
            smtp.getJavaMailProperties().setProperty("mail.smtp.connectiontimeout", "3000");
            smtp.getJavaMailProperties().setProperty("mail.smtp.timeout", "3000");
            smtp.getJavaMailProperties().setProperty("mail.smtp.writetimeout", "3000");

            var invoice = get("/api/invoices/42/pdf", "allowed");
            var receipt = get("/api/receipts/receipt-43/pdf", "allowed");
            assertThat(invoice.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(receipt.getStatusCode()).isEqualTo(HttpStatus.OK);

            sendPreview(smtp, testMailbox, BusinessDocumentMail.DocumentType.INVOICE, invoice);
            sendPreview(smtp, testMailbox, BusinessDocumentMail.DocumentType.RECEIPT, receipt);

            assertThat(sandbox.waitForIncomingEmail(4000, 2)).isTrue();
            MimeMessage[] received = sandbox.getReceivedMessages();
            assertThat(received).hasSize(2);
            assertMail(received[0], testMailbox, "Factura interna", invoice);
            assertMail(received[1], testMailbox, "Comprobante interno de boleta", receipt);
        } finally {
            sandbox.stop();
        }
    }

    @Test
    void rejectsNonPdfOrMismatchedFilenameBeforePreparingMail() {
        var smtp = new JavaMailSenderImpl();
        assertThatThrownBy(() -> BusinessDocumentMail.compose(smtp.createMimeMessage(),
                BusinessDocumentMail.DocumentType.INVOICE, "pruebas@example.test", "documentos@example.test",
                "factura-FAC-00042.pdf", "not a PDF".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BusinessDocumentMail.compose(smtp.createMimeMessage(),
                BusinessDocumentMail.DocumentType.RECEIPT, "pruebas@example.test", "documentos@example.test",
                "factura-FAC-00042.pdf", "%PDF-1.4".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void sendPreview(JavaMailSenderImpl smtp, String mailbox, BusinessDocumentMail.DocumentType type,
                             ResponseEntity<byte[]> response) throws Exception {
        smtp.send(BusinessDocumentMail.compose(smtp.createMimeMessage(), type, "pruebas@example.test", mailbox,
                response.getHeaders().getContentDisposition().getFilename(), response.getBody()));
    }

    private void assertMail(MimeMessage message, String mailbox, String subject, ResponseEntity<byte[]> original)
            throws Exception {
        assertThat(message.getSubject()).isEqualTo(subject + " | BusinessFlow");
        assertThat(message.getAllRecipients()).extracting(Object::toString).containsExactly(mailbox);
        assertThat(message.getContent()).isInstanceOf(Multipart.class);
        Multipart contents = (Multipart) message.getContent();
        assertThat(contents.getCount()).isEqualTo(2);
        assertThat(contents.getBodyPart(0).getContent().toString()).contains("no es válido como DTE del SII");
        var attachment = contents.getBodyPart(1);
        assertThat(attachment.getDisposition()).isEqualToIgnoringCase(Part.ATTACHMENT);
        assertThat(attachment.isMimeType("application/pdf")).isTrue();
        assertThat(attachment.getFileName()).isEqualTo(original.getHeaders().getContentDisposition().getFilename());
        try (var stream = attachment.getInputStream()) {
            assertThat(stream.readAllBytes()).isEqualTo(original.getBody());
        }
    }

    @Test
    void manualMailIsDisabledByDefault() {
        assertThat(http.getForObject("/api/document-emails/availability", Map.class)).containsEntry("enabled", false);
        assertThat(http.postForEntity("/api/document-emails/factura/42/preview", null, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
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
                case "/api/invoices/50" -> """
                    {"id":50,"number":"FAC-00050","total":999999999999999.9999,
                     "totalExact":"999999999999999.9999","paymentStatus":"Pagada"}
                    """;
                case "/api/invoices/51" -> """
                    {"id":51,"number":"FAC-00051","total":999999999999999.9999,"paymentStatus":"Pagada"}
                    """;
                case "/api/invoices/52" -> """
                    {"id":52,"number":"FAC-00052","total":null,"totalExact":null,"paymentStatus":"Pendiente"}
                    """;
                case "/api/invoices/53" -> """
                    {"id":53,"total":999999999999999.9999,"totalExact":"999999999999999.9998"}
                    """;
                case "/api/invoices/54" -> """
                    {"id":54,"total":"24.5678","totalExact":"24.5678"}
                    """;
                case "/api/invoices/55" -> """
                    {"id":55,"total":24.5678,"totalExact":null}
                    """;
                case "/api/receipts/exact-amount" -> """
                    {"id":"exact-amount","amount":999999999999999.9999,"amountExact":"999999999999999.9999",
                     "currency":"CLP","status":"VALIDATED"}
                    """;
                case "/api/receipts/legacy-amount" -> """
                    {"id":"legacy-amount","amount":999999999999999.9999,"currency":"CLP","status":"VALIDATED"}
                    """;
                case "/api/receipts/conflict-amount" -> """
                    {"id":"conflict-amount","amount":999999999999999.9999,"amountExact":"999999999999999.9998"}
                    """;
                case "/api/receipts/malformed-amount" -> """
                    {"id":"malformed-amount","amount":24000,"amountExact":"24,000"}
                    """;
                case "/api/receipts/trailing-json" -> """
                    {"id":"trailing-json","amount":24000} {"amount":1}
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
