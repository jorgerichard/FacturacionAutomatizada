package com.businessflow.bff.document;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.mail.Multipart;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "businessflow.document-mail.enabled=true",
        "businessflow.document-mail.host=127.0.0.1",
        "businessflow.document-mail.from=remitente@example.test",
        "businessflow.document-mail.require-starttls=false"
})
class ManualDocumentMailHttpTest {
    private static final String MAILBOX = "cliente@example.test";
    private static final AtomicReference<String> invoiceEmail = new AtomicReference<>(MAILBOX);
    private static final String HIGH_AMOUNT = "999999999999999.9999";
    private static final String NEAR_AMOUNT = "999999999999999.9998";
    private static final AtomicReference<String> precisionInvoiceTotal = new AtomicReference<>(HIGH_AMOUNT);
    private static final HttpServer gateway = gateway();
    private static final GreenMail smtp = mailbox();

    @Autowired
    TestRestTemplate http;

    @Autowired
    DocumentMailHistory history;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) {
        props.add("businessflow.gateway-url", () -> "http://127.0.0.1:" + gateway.getAddress().getPort());
        props.add("businessflow.document-mail.port", () -> smtp.getSmtp().getPort());
    }

    @BeforeEach
    void readUnauthorizedPostAsHttpResponse() {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @AfterAll
    static void stop() {
        gateway.stop(0);
        smtp.stop();
    }

    @Test
    void confirmsInvoiceAndReceiptOnceAndOnlySendsToRegisteredAddress() throws Exception {
        smtp.purgeEmailFromAllMailboxes();
        assertThat(http.getForObject("/api/document-emails/availability", Map.class)).containsEntry("enabled", true);
        var invoice = post("/factura/42/preview", null, "admin");
        var receipt = post("/boleta/receipt-43/preview", null, "admin");
        assertThat(invoice.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(invoice.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(invoice.getBody()).containsEntry("recipient", MAILBOX)
                .containsEntry("filename", "factura-FAC-00042.pdf");
        assertThat(receipt.getBody()).containsEntry("recipient", MAILBOX)
                .containsEntry("filename", "boleta-receipt-43.pdf");
        assertThat(smtp.getReceivedMessages()).isEmpty();

        var invoiceApproval = Map.of("previewId", invoice.getBody().get("previewId"),
                "recipient", "dirección-ignorada@example.test");
        assertThat(post("/send", invoiceApproval, "second-admin-token").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(smtp.getReceivedMessages()).isEmpty();
        assertThat(post("/send", invoiceApproval, "admin").getBody()).containsEntry("status", "SMTP_ACCEPTED");
        assertThat(post("/send", invoiceApproval, "admin").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(post("/send", Map.of("previewId", receipt.getBody().get("previewId")), "admin").getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        assertThat(smtp.waitForIncomingEmail(4000, 2)).isTrue();
        assertThat(smtp.getReceivedMessages()).hasSize(2);
        for (var msg : smtp.getReceivedMessages()) {
            assertThat(msg.getAllRecipients()).extracting(Object::toString).containsExactly(MAILBOX);
            var attachment = ((Multipart) msg.getContent()).getBodyPart(1);
            assertThat(attachment.isMimeType("application/pdf")).isTrue();
            boolean invoiceAttachment = "factura-FAC-00042.pdf".equals(attachment.getFileName());
            UUID expectedAttempt = UUID.fromString((String) (invoiceAttachment ? invoice : receipt).getBody().get("previewId"));
            String expectedMessageId = "<businessflow-" + expectedAttempt + "@example.test>";
            assertThat(msg.getHeader("X-BusinessFlow-Attempt-ID")).containsExactly(expectedAttempt.toString());
            assertThat(msg.getMessageID()).isEqualTo(expectedMessageId);
            var entry = history.recent(invoiceAttachment ? "invoices" : "receipts",
                    invoiceAttachment ? "42" : "receipt-43").stream()
                    .filter(e -> expectedAttempt.equals(e.attemptId())).findFirst().orElseThrow();
            assertThat(entry.messageId()).isEqualTo(expectedMessageId);
            String title = invoiceAttachment
                    ? "Factura interna" : "Comprobante interno de boleta";
            try (var stream = attachment.getInputStream(); var doc = Loader.loadPDF(stream.readAllBytes())) {
                assertThat(new PDFTextStripper().getText(doc)).contains(title, "No válido como DTE del SII");
            }
        }
    }

    @Test
    void concurrentConfirmationsFromDifferentAdminsSendExactlyOneEmail() throws Exception {
        smtp.purgeEmailFromAllMailboxes();
        var first = post("/factura/47/preview", null, "admin");
        var second = post("/factura/47/preview", null, "second-admin-token");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        var go = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(() -> {
                go.await(5, TimeUnit.SECONDS);
                return post("/send", Map.of("previewId", first.getBody().get("previewId")), "admin").getStatusCode();
            });
            var b = executor.submit(() -> {
                go.await(5, TimeUnit.SECONDS);
                return post("/send", Map.of("previewId", second.getBody().get("previewId")), "second-admin-token").getStatusCode();
            });
            go.countDown();
            assertThat(java.util.List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(HttpStatus.ACCEPTED, HttpStatus.CONFLICT);
            assertThat(smtp.waitForIncomingEmail(4000, 1)).isTrue();
            assertThat(smtp.getReceivedMessages()).hasSize(1);
            assertThat(history.recent("invoices", "47")).extracting(DocumentMailHistory.Entry::state)
                    .containsExactly(DocumentMailHistory.State.SMTP_ACCEPTED);
            // A new, explicit preview after completion permits an intentional resend.
            var fresh = post("/factura/47/preview", null, "admin");
            assertThat(fresh.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(post("/send", Map.of("previewId", fresh.getBody().get("previewId")), "admin").getStatusCode())
                    .isEqualTo(HttpStatus.ACCEPTED);
            assertThat(smtp.waitForIncomingEmail(4000, 2)).isTrue();
            assertThat(smtp.getReceivedMessages()).hasSize(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void blocksNewPreviewAndOldConfirmationIfSmtpAttemptWasInterrupted() throws Exception {
        smtp.purgeEmailFromAllMailboxes();
        var preview = post("/factura/48/preview", null, "admin");
        assertThat(preview.getStatusCode()).isEqualTo(HttpStatus.OK);
        history.start(UUID.randomUUID(), "invoices", "48", history.snapshot("invoices", "48").revision());
        assertThat(post("/factura/48/preview", null, "second-admin-token").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(post("/send", Map.of("previewId", preview.getBody().get("previewId")), "admin").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(smtp.getReceivedMessages()).isEmpty();
        assertThat(history.recent("invoices", "48")).extracting(DocumentMailHistory.Entry::state)
                .containsExactly(DocumentMailHistory.State.STARTED);
    }

    @Test
    void smtpUnconfirmedPreventsFreshAndStaleHttpConfirmation() throws Exception {
        smtp.purgeEmailFromAllMailboxes();
        var preview = post("/factura/49/preview", null, "admin");
        assertThat(preview.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID attempt = UUID.randomUUID();
        history.start(attempt, "invoices", "49", history.snapshot("invoices", "49").revision());
        history.finish(attempt, DocumentMailHistory.State.SMTP_UNCONFIRMED);
        assertThat(post("/factura/49/preview", null, "second-admin-token").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(post("/send", Map.of("previewId", preview.getBody().get("previewId")), "admin").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(smtp.getReceivedMessages()).isEmpty();
        assertThat(history.recent("invoices", "49")).extracting(DocumentMailHistory.Entry::state)
                .containsExactly(DocumentMailHistory.State.SMTP_UNCONFIRMED);
    }

    @Test
    void blocksNoSessionUsersAndInconsistentOrUnpaidReceipts() {
        assertThat(post("/factura/42/preview", null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post("/factura/42/preview", null, "user").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(post("/boleta/mismatched/preview", null, "admin").getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post("/boleta/unpaid/preview", null, "admin").getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void invalidatesConfirmationIfCustomerAddressChanges() throws Exception {
        smtp.purgeEmailFromAllMailboxes();
        var preview = post("/factura/42/preview", null, "admin");
        var confirmation = Map.of("previewId", preview.getBody().get("previewId"));
        invoiceEmail.set("cambio@example.test");
        try {
            assertThat(post("/send", confirmation, "admin").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(smtp.getReceivedMessages()).isEmpty();
        } finally {
            invoiceEmail.set(MAILBOX);
        }
        assertThat(post("/send", confirmation, "admin").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void validatesAmountsWithoutRoundingAndRejectsContradictoryExactFields() throws Exception {
        smtp.purgeEmailFromAllMailboxes();
        precisionInvoiceTotal.set(HIGH_AMOUNT);
        assertThat(Double.parseDouble(HIGH_AMOUNT)).isEqualTo(Double.parseDouble(NEAR_AMOUNT));
        assertThat(post("/boleta/precision-near/preview", null, "admin").getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post("/boleta/precision-conflict/preview", null, "admin").getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post("/factura/46/preview", null, "admin").getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(smtp.getReceivedMessages()).isEmpty();

        var preview = post("/boleta/precision-equal/preview", null, "admin");
        assertThat(preview.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(post("/send", Map.of("previewId", preview.getBody().get("previewId")), "admin").getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        assertThat(smtp.waitForIncomingEmail(4000, 1)).isTrue();
        assertThat(smtp.getReceivedMessages()).hasSize(1);
    }

    @Test
    void invalidatesInvoicePreviewWhenAmountChangesByOneTenThousandth() throws Exception {
        smtp.purgeEmailFromAllMailboxes();
        precisionInvoiceTotal.set(HIGH_AMOUNT);
        var preview = post("/factura/45/preview", null, "admin");
        assertThat(preview.getStatusCode()).isEqualTo(HttpStatus.OK);
        var confirmation = Map.of("previewId", preview.getBody().get("previewId"));
        try {
            precisionInvoiceTotal.set(NEAR_AMOUNT);
            assertThat(post("/send", confirmation, "admin").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(smtp.getReceivedMessages()).isEmpty();
        } finally {
            precisionInvoiceTotal.set(HIGH_AMOUNT);
        }
        assertThat(post("/send", confirmation, "admin").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    private ResponseEntity<Map> post(String path, Object body, String token) {
        var headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return http.exchange("/api/document-emails" + path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private static HttpServer gateway() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/", ManualDocumentMailHttpTest::respond);
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static GreenMail mailbox() {
        var mail = new GreenMail(new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));
        mail.start();
        mail.setUser(MAILBOX, MAILBOX, "local-only");
        return mail;
    }

    private static void respond(HttpExchange request) throws IOException {
        try (request) {
            String auth = request.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer admin".equals(auth) && !"Bearer second-admin-token".equals(auth)
                    && !"Bearer user".equals(auth)) {
                request.sendResponseHeaders(401, -1);
                return;
            }
            String data = switch (request.getRequestURI().getPath()) {
                case "/api/auth/me" -> "Bearer user".equals(auth)
                        ? "{\"username\":\"user\",\"roles\":[\"USER\"]}"
                        : "{\"username\":\"qa-admin\",\"roles\":[\"ADMIN\"]}";
                case "/api/invoices/42" -> """
                        {"id":42,"number":"FAC-00042","customerId":7,"customerName":"Cliente ficticio",
                         "total":24000,"paymentStatus":"Pagada"}
                        """;
                case "/api/invoices/47" -> """
                        {"id":47,"number":"FAC-00047","customerId":7,"total":24000,"paymentStatus":"Pagada"}
                        """;
                case "/api/invoices/48" -> """
                        {"id":48,"number":"FAC-00048","customerId":7,"total":24000,"paymentStatus":"Pagada"}
                        """;
                case "/api/invoices/49" -> """
                        {"id":49,"number":"FAC-00049","customerId":7,"total":24000,"paymentStatus":"Pagada"}
                        """;
                case "/api/invoices/44" -> """
                        {"id":44,"number":"FAC-00044","customerId":7,"total":24000,"paymentStatus":"Pendiente"}
                        """;
                case "/api/invoices/45" -> """
                        {"id":45,"number":"FAC-00045","customerId":7,"customerName":"Cliente ficticio",
                         "total":%s,"paymentStatus":"Pagada"}
                        """.formatted(precisionInvoiceTotal.get());
                case "/api/invoices/46" -> """
                        {"id":46,"number":"FAC-00046","customerId":7,"total":%s,"totalExact":"%s","paymentStatus":"Pagada"}
                        """.formatted(HIGH_AMOUNT, NEAR_AMOUNT);
                case "/api/receipts/precision-near" -> """
                        {"id":"precision-near","invoiceId":"45","customerId":"7","amount":%s,
                         "currency":"CLP","status":"VALIDATED"}
                        """.formatted(NEAR_AMOUNT);
                case "/api/receipts/precision-conflict" -> """
                        {"id":"precision-conflict","invoiceId":"45","customerId":"7","amount":%s,"amountExact":"%s",
                         "currency":"CLP","status":"VALIDATED"}
                        """.formatted(HIGH_AMOUNT, NEAR_AMOUNT);
                case "/api/receipts/precision-equal" -> """
                        {"id":"precision-equal","invoiceId":"45","customerId":"7","amount":%s,"amountExact":"%s",
                         "currency":"CLP","status":"VALIDATED"}
                        """.formatted(HIGH_AMOUNT, HIGH_AMOUNT);
                case "/api/receipts/receipt-43" -> """
                        {"id":"receipt-43","invoiceId":"42","customerId":"7","amount":24000,
                         "currency":"CLP","status":"VALIDATED"}
                        """;
                case "/api/receipts/mismatched" -> """
                        {"id":"mismatched","invoiceId":"42","customerId":"8","amount":24000,
                         "currency":"CLP","status":"VALIDATED"}
                        """;
                case "/api/receipts/unpaid" -> """
                        {"id":"unpaid","invoiceId":"44","customerId":"7","amount":24000,
                         "currency":"CLP","status":"VALIDATED"}
                        """;
                case "/api/customers/7" -> "{\"id\":7,\"email\":\"" + invoiceEmail.get() + "\"}";
                default -> null;
            };
            if (data == null) {
                request.sendResponseHeaders(404, -1);
                return;
            }
            byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(200, bytes.length);
            request.getResponseBody().write(bytes);
        }
    }
}
